package app.naghola.proxy;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Locale;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

final class ProxyProbe {
    private static final byte[] TELEGRAM_IP = {(byte) 149, (byte) 154, (byte) 167, 51};
    private static final int TELEGRAM_DC = 2;
    private static final String TEST_HOST = "example.com";

    static final class Result {
        final ProxyEntry entry;
        final long milliseconds;
        final String method;

        Result(ProxyEntry entry, long milliseconds, String method) {
            this.entry = entry;
            this.milliseconds = milliseconds;
            this.method = method;
        }
    }

    static Result check(ProxyEntry entry, NetworkScope network, ScheduledExecutorService timer, int timeout)
            throws IOException, GeneralSecurityException {
        long start = System.nanoTime();
        String method;
        if (entry.kind == ProxyEntry.Kind.WEB) {
            network.website(entry.webUrl, timeout);
            method = "HTTPS website response";
        } else {
            Socket socket = network.open(entry.host, entry.port, timeout);
            ScheduledFuture<?> deadline = null;
            try {
                deadline = timer.schedule(() -> network.release(socket), timeout, TimeUnit.MILLISECONDS);
                method = verifySocket(entry, socket);
            } finally {
                if (deadline != null) deadline.cancel(false);
                network.release(socket);
            }
        }
        network.requireActive();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        return new Result(entry, Math.max(1, elapsed), method);
    }

    private static String verifySocket(ProxyEntry entry, Socket socket)
            throws IOException, GeneralSecurityException {
        switch (entry.kind) {
            case MTPROTO:
                MtProtoProbe.check(socket.getInputStream(), socket.getOutputStream(),
                        ProxyEntry.decodeSecret(entry.secret), TELEGRAM_DC);
                return "Telegram req_pq_multi / resPQ";
            case SOCKS5:
                socks5(entry, socket);
                MtProtoProbe.check(socket.getInputStream(), socket.getOutputStream(), new byte[0], 0);
                return "SOCKS5 CONNECT + Telegram resPQ";
            case SOCKS4:
                socks4(socket);
                try (SSLSocket destination = secure(socket, TEST_HOST, 443)) {
                    destination.startHandshake();
                }
                return "SOCKS4 CONNECT + verified HTTPS";
            case HTTP:
                return forwardHttp(socket);
            case HTTPS:
                try (SSLSocket proxy = secure(socket, entry.host, entry.port)) {
                    proxy.startHandshake();
                    return forwardHttp(proxy);
                }
            default:
                throw new IOException("Unsupported proxy");
        }
    }

    private static void socks5(ProxyEntry entry, Socket socket) throws IOException {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        OutputStream out = socket.getOutputStream();
        boolean credentials = !entry.user.isEmpty() || !entry.password.isEmpty();
        out.write(credentials ? new byte[]{5, 2, 0, 2} : new byte[]{5, 1, 0});
        if (in.readUnsignedByte() != 5) throw new IOException("Not SOCKS5");
        int method = in.readUnsignedByte();
        if (method == 2 && credentials) {
            byte[] user = entry.user.getBytes(StandardCharsets.UTF_8);
            byte[] pass = entry.password.getBytes(StandardCharsets.UTF_8);
            if (user.length > 255 || pass.length > 255) throw new IOException("SOCKS5 credentials too long");
            ByteArrayOutputStream auth = new ByteArrayOutputStream();
            auth.write(1);
            auth.write(user.length);
            auth.write(user);
            auth.write(pass.length);
            auth.write(pass);
            auth.writeTo(out);
            if (in.readUnsignedShort() != 0x0100) throw new IOException("SOCKS5 authentication failed");
        } else if (method != 0) {
            throw new IOException("Unsupported SOCKS5 authentication");
        }
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.write(new byte[]{5, 1, 0, 1});
        request.write(TELEGRAM_IP);
        request.write(new byte[]{1, (byte) 187});
        request.writeTo(out);
        if (in.readUnsignedByte() != 5 || in.readUnsignedByte() != 0 || in.readUnsignedByte() != 0) {
            throw new IOException("SOCKS5 tunnel rejected");
        }
        int type = in.readUnsignedByte();
        int size;
        switch (type) {
            case 1: size = 4; break;
            case 3: size = in.readUnsignedByte(); break;
            case 4: size = 16; break;
            default: throw new IOException("Invalid SOCKS5 tunnel");
        }
        MtProtoProbe.read(in, size + 2);
    }

    private static void socks4(Socket socket) throws IOException {
        byte[] target = null;
        for (InetAddress address : InetAddress.getAllByName(TEST_HOST)) {
            if (address instanceof Inet4Address) {
                target = address.getAddress();
                break;
            }
        }
        if (target == null) throw new IOException("SOCKS4 needs IPv4");
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.write(new byte[]{4, 1, 1, (byte) 187});
        request.write(target);
        request.write(0);
        request.writeTo(socket.getOutputStream());
        DataInputStream in = new DataInputStream(socket.getInputStream());
        if (in.readUnsignedShort() != 0x005a) throw new IOException("SOCKS4 tunnel rejected");
        MtProtoProbe.read(in, 6);
    }

    private static String forwardHttp(Socket socket) throws IOException {
        String request = "CONNECT " + TEST_HOST + ":443 HTTP/1.1\r\nHost: " + TEST_HOST
                + ":443\r\n\r\n";
        socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
        byte[] headers = header(socket.getInputStream());
        String response = new String(headers, StandardCharsets.US_ASCII);
        if (!response.matches("(?s)^HTTP/1\\.[01] 200(?:\\s|$).*")) {
            throw new IOException("HTTP CONNECT rejected");
        }
        try (SSLSocket destination = secure(socket, TEST_HOST, 443)) {
            destination.startHandshake();
        }
        return "HTTP CONNECT + verified HTTPS";
    }

    private static byte[] header(InputStream in) throws IOException {
        ByteArrayOutputStream response = new ByteArrayOutputStream(256);
        int tail = 0;
        while (response.size() < 8192) {
            int next = in.read();
            if (next < 0) break;
            response.write(next);
            tail = (tail << 8) | next;
            if (tail == 0x0d0a0d0a) return response.toByteArray();
        }
        throw new IOException("Incomplete HTTP response");
    }

    private static SSLSocket secure(Socket underlying, String host, int port) throws IOException {
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket socket = (SSLSocket) factory.createSocket(underlying, host, port, true);
        SSLParameters params = socket.getSSLParameters();
        params.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(params);
        return socket;
    }
}
