package app.naghola.proxy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

final class NetworkScope {
    private static final String AGENT = "Naghola-proxy/1.0 (Android)";
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final Set<HttpURLConnection> downloads = ConcurrentHashMap.newKeySet();
    private volatile boolean stopped;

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

    Socket open(String host, int port, int timeout) throws IOException {
        requireActive();
        InetAddress[] resolved = InetAddress.getAllByName(host);
        IOException lastFailure = new UnknownHostException("No public address");
        for (InetAddress address : resolved) {
            requireActive();
            if (!publicAddress(address)) continue;
            Socket socket = new Socket(Proxy.NO_PROXY);
            sockets.add(socket);
            try {
                requireActive();
                socket.connect(new InetSocketAddress(address, port), timeout);
                socket.setSoTimeout(timeout);
                socket.setTcpNoDelay(true);
                return socket;
            } catch (IOException failure) {
                release(socket);
                lastFailure = failure;
            }
        }
        throw lastFailure;
    }

    private static boolean publicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] octets = address.getAddress();
        int first = octets[0] & 255;
        if (octets.length == 16) return (first & 0xfe) != 0xfc;
        int second = octets[1] & 255;
        return first != 0 && first < 224 && !(first == 100 && second >= 64 && second <= 127)
                && !(first == 198 && (second == 18 || second == 19));
    }

    void release(Socket socket) {
        sockets.remove(socket);
        try {
            socket.close();
        } catch (IOException ignored) {
            // A canceled socket may already be closed.
        }
    }

    String text(String url, int limit, int timeout) throws IOException {
        return fetch(url, limit, timeout, false);
    }

    void website(String url, int timeout) throws IOException {
        fetch(url, 0, timeout, true);
    }

    private String fetch(String url, int limit, int timeout, boolean website) throws IOException {
        URI current = URI.create(url);
        for (int redirects = 0; redirects <= 3; redirects++) {
            requireActive();
            if (!ProxySources.secureFeed(current)) throw new IOException("Non-HTTPS source");
            HttpURLConnection connection = (HttpURLConnection) current.toURL().openConnection();
            downloads.add(connection);
            try {
                requireActive();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(timeout);
                connection.setReadTimeout(timeout);
                connection.setUseCaches(false);
                connection.setRequestProperty("User-Agent", AGENT);
                connection.setRequestProperty("Connection", "close");
                int status = connection.getResponseCode();
                if (status >= 300 && status < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing redirect");
                    current = current.resolve(location);
                    continue;
                }
                if (status < 200 || status >= 300) throw new IOException("HTTP " + status);
                if (website) return "";
                try (InputStream stream = connection.getInputStream();
                     ByteArrayOutputStream body = new ByteArrayOutputStream(Math.min(8192, limit))) {
                    byte[] buffer = new byte[8192];
                    while (body.size() < limit) {
                        requireActive();
                        int count = stream.read(buffer, 0, Math.min(limit - body.size(), buffer.length));
                        if (count < 0) break;
                        body.write(buffer, 0, count);
                    }
                    return new String(body.toByteArray(), StandardCharsets.UTF_8);
                }
            } finally {
                downloads.remove(connection);
                connection.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    void cancel() {
        stopped = true;
        for (Socket socket : sockets) release(socket);
        if (downloads.isEmpty()) return;
        ArrayList<HttpURLConnection> active = new ArrayList<>(downloads);
        ExecutorService cleanup = Executors.newSingleThreadExecutor(threads("tg-network-close"));
        cleanup.execute(() -> active.forEach(HttpURLConnection::disconnect));
        cleanup.shutdown();
    }
}
