package app.naghola.proxy;

import android.net.Network;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

final class NetworkScope implements AutoCloseable {
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1, threads("naghola-timeout"));
    private final Set<DatagramSocket> datagrams = ConcurrentHashMap.newKeySet();
    private volatile boolean stopped;
    private volatile Network bound;

    NetworkScope() {
        deadlines.setRemoveOnCancelPolicy(true);
    }

    void bind(Network network) { bound = network; }

    long networkIdentity(){Network active=bound;return active==null?0:active.getNetworkHandle();}

    private volatile String dns="";
    private final ThreadLocal<Boolean> bootstrapDns=new ThreadLocal<>();

    void dns(String endpoint) { dns=endpoint==null ? "" : endpoint; }

    InetAddress[] addresses(String host) throws IOException {
        Network network = bound;
        String endpoint=dns;
        boolean literal=host.contains(":")||host.matches("[0-9.]+");
        if(!endpoint.isEmpty()&&!literal&&!Boolean.TRUE.equals(bootstrapDns.get())) {
            bootstrapDns.set(true);
            try{return DnsProfiles.resolve(this,host,endpoint);}
            finally{bootstrapDns.remove();}
        }
        return network == null ? InetAddress.getAllByName(host) : network.getAllByName(host);
    }

    void requireActive() throws IOException {
        if (stopped || Thread.currentThread().isInterrupted()) throw new IOException("Scan stopped");
    }

    static ThreadFactory threads(String name) {
        return task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    Socket open(String host, int port, int timeout, Relay relay) throws IOException {
        requireActive();
        IOException last = new IOException("No public address");
        for (InetAddress address : addresses(host)) {
            if (!publicAddress(address)) continue;
            Socket socket = new Socket(Proxy.NO_PROXY);
            sockets.add(socket);
            try {
                requireActive();
                if (bound != null) bound.bindSocket(socket);
                socket.setSoTimeout(timeout);
                socket.setTcpNoDelay(true);
                if (relay == null) {
                    socket.connect(new InetSocketAddress(address, port), timeout);
                } else {
                    socket.connect(new InetSocketAddress(addresses(relay.host)[0], relay.port), timeout);
                    ScheduledFuture<?> deadline = deadline(socket, timeout);
                    try {
                        relay.connect(socket, address, port);
                    } finally {
                        deadline.cancel(false);
                    }
                }
                return socket;
            } catch (IOException | RuntimeException failure) {
                release(socket);
                last = new IOException(failure);
            }
        }
        throw last;
    }

    DatagramSocket openUdp(String host, int port, int timeout) throws IOException {
        requireActive();
        for (InetAddress address : addresses(host)) {
            if (!publicAddress(address)) continue;
            DatagramSocket socket = new DatagramSocket();
            datagrams.add(socket);
            try {
                requireActive();
                if (bound != null) bound.bindSocket(socket);
                socket.connect(address, port);
                socket.setSoTimeout(timeout);
                return socket;
            } catch (IOException | RuntimeException failure) {
                release(socket);
                throw new IOException(failure);
            }
        }
        throw new IOException("No public address");
    }

    void release(DatagramSocket socket) {
        datagrams.remove(socket);
        socket.close();
    }

    static boolean publicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] octets = address.getAddress();
        int first = octets[0] & 255;
        if (octets.length == 16) return (first & 0xe0) == 0x20;
        int second = octets[1] & 255;
        return first != 0 && first < 224 && !(first == 100 && second >= 64 && second <= 127)
                && !(first == 198 && (second == 18 || second == 19))
                && !(first == 192 && second == 0);
    }

    ScheduledFuture<?> deadline(Socket socket, long timeout) {
        return deadlines.schedule(() -> release(socket), timeout, TimeUnit.MILLISECONDS);
    }

    void release(Socket socket) {
        sockets.remove(socket);
        try {
            socket.close();
        } catch (IOException ignored) {
            // The timer may already have closed the socket.
        }
    }

    String text(String url, int limit, int timeout, Relay relay) throws IOException {
        return new String(fetch(url, limit, timeout, relay), StandardCharsets.UTF_8);
    }

    byte[] fetch(String url, int limit, int timeout, Relay relay) throws IOException {
        return fetch(url, limit, timeout, relay, null);
    }

    byte[] fetch(String url, int limit, int timeout, Relay relay, ProxyEntry candidate) throws IOException {
        return fetch(url,limit,timeout,relay,candidate,"*/*");
    }

    byte[] fetchDns(String url,int limit,int timeout) throws IOException {
        return fetch(url,limit,timeout,null,null,"application/dns-message");
    }

    private byte[] fetch(String url,int limit,int timeout,Relay relay,ProxyEntry candidate,String accept) throws IOException {
        URI current = URI.create(url);
        for (int redirects = 0; redirects <= 4; redirects++) {
            requireActive();
            if (!ProxySources.secureFeed(current)) throw new IOException("Non-HTTPS source");
            String host = current.getHost();
            int port = current.getPort() < 0 ? 443 : current.getPort();
            Socket socket = candidate == null ? open(host, port, timeout, relay)
                    : open(candidate.host, candidate.port, timeout, relay);
            ScheduledFuture<?> deadline = deadline(socket, timeout * 3L);
            try (SSLSocket encrypted = secure(candidate == null ? socket
                    : ProxyProbe.tunnel(candidate, socket, host, port, this), host, port)) {
                encrypted.startHandshake();
                String path = current.getRawPath().isEmpty() ? "/" : current.getRawPath();
                if (current.getRawQuery() != null) path += "?" + current.getRawQuery();
                String request = "GET " + path + " HTTP/1.1\r\nHost: " + host + (port == 443 ? "" : ":" + port)
                        + "\r\nUser-Agent: Naghola-proxy/2.0\r\nAccept-Encoding: gzip\r\nConnection: close\r\n\r\n";
                encrypted.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
                InputStream input = new BufferedInputStream(encrypted.getInputStream(), 8192);
                String[] fields = headers(input);
                int status = Integer.parseInt(fields[0].split(" ", 3)[1]);
                if (status >= 300 && status < 400 && candidate == null) {
                    String destination = field(fields, "Location");
                    if (destination.isEmpty()) throw new IOException("Missing redirect");
                    current = current.resolve(destination);
                    continue;
                }
                if (status < 200 || status >= 300) throw new IOException("HTTP " + status);
                if (limit == 0) return new byte[0];
                if (field(fields, "Transfer-Encoding").equalsIgnoreCase("chunked")) input = new Chunked(input);
                if (field(fields, "Content-Encoding").equalsIgnoreCase("gzip")) input = new GZIPInputStream(input);
                try (InputStream body = input; ByteArrayOutputStream data = new ByteArrayOutputStream(8192)) {
                    byte[] buffer = new byte[8192];
                    while (data.size() < limit) {
                        requireActive();
                        int count = body.read(buffer, 0, Math.min(limit - data.size(), buffer.length));
                        if (count < 0) break;
                        data.write(buffer, 0, count);
                    }
                    return data.toByteArray();
                }
            } catch (IllegalArgumentException | IndexOutOfBoundsException bad) {
                throw new IOException("Invalid HTTPS response", bad);
            } finally {
                deadline.cancel(false);
                release(socket);
            }
        }
        throw new IOException("Too many redirects");
    }

    static SSLSocket secure(Socket socket, String host, int port) throws IOException {
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket tls = (SSLSocket) factory.createSocket(socket, host, port, true);
        SSLParameters parameters = tls.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        tls.setSSLParameters(parameters);
        return tls;
    }

    static String[] headers(InputStream input) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream(512);
        int last = 0;
        while (data.size() < 32768) {
            int next = input.read();
            if (next < 0) break;
            last = (last << 8) | next;
            data.write(next);
            if (last == 0x0d0a0d0a) return new String(data.toByteArray(), StandardCharsets.ISO_8859_1).split("\r\n");
        }
        throw new IOException("Incomplete HTTP headers");
    }

    private static String field(String[] headers, String name) {
        String prefix = name.toLowerCase(Locale.ROOT) + ":";
        for (String header : headers) {
            if (header.toLowerCase(Locale.ROOT).startsWith(prefix)) return header.substring(prefix.length()).trim();
        }
        return "";
    }

    @Override
    public void close() {
        stopped = true;
        for (Socket socket : sockets) release(socket);
        for (DatagramSocket socket : datagrams) release(socket);
        deadlines.shutdownNow();
    }

    private static final class Chunked extends InputStream {
        private final InputStream stream;
        private int remaining;
        private boolean ended;

        Chunked(InputStream stream) { this.stream = stream; }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (ended) return -1;
            if (remaining == 0) {
                StringBuilder line = new StringBuilder();
                int character;
                while ((character = stream.read()) != '\r') {
                    if (character < 0 || line.length() >= 100) throw new EOFException("Bad chunk header");
                    line.append((char) character);
                }
                if (stream.read() != '\n') throw new IOException("Bad chunk line");
                try {
                    remaining = Integer.parseInt(line.toString().split(";", 2)[0].trim(), 16);
                } catch (NumberFormatException error) {
                    throw new IOException("Bad chunk size", error);
                }
                if (remaining < 0) throw new IOException("Bad chunk size");
                if (remaining == 0) {
                    ended = true;
                    return -1;
                }
            }
            int got = stream.read(bytes, offset, Math.min(length, remaining));
            if (got < 0) throw new EOFException("Incomplete HTTP chunk");
            remaining -= got;
            if (remaining == 0 && (stream.read() != '\r' || stream.read() != '\n')) {
                throw new IOException("Bad chunk boundary");
            }
            return got;
        }

        @Override public void close() throws IOException { stream.close(); }
    }
}
