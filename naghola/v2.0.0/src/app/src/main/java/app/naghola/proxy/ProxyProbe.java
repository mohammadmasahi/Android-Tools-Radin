package app.naghola.proxy;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocket;

final class ProxyProbe {
    private static final byte[] TELEGRAM_IP = {(byte) 149, (byte) 154, (byte) 167, 51};
    private static final String TEST_HOST = "example.com";

    static long check(ProxyEntry entry, NetworkScope network, Relay relay, int timeout)
            throws IOException, GeneralSecurityException {
        long start = System.nanoTime();
        if (entry.kind == ProxyEntry.Kind.WEB) {
            network.fetch(entry.webUrl, 0, timeout, relay);
        } else {
            Socket socket = network.open(entry.host, entry.port, timeout, relay);
            ScheduledFuture<?> deadline = network.deadline(socket, timeout);
            try {
                verify(entry, socket);
            } finally {
                deadline.cancel(false);
                network.release(socket);
            }
        }
        network.requireActive();
        return elapsed(start);
    }

    static long elapsed(long start) {
        return Math.max(1, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    private static void verify(ProxyEntry entry, Socket socket) throws IOException, GeneralSecurityException {
        switch (entry.kind) {
            case MTPROTO:
                MtProtoProbe.check(socket.getInputStream(), socket.getOutputStream(),
                        ProxyEntry.decodeSecret(entry.secret), 2);
                return;
            case SOCKS5:
                Relay.socks5(socket, TELEGRAM_IP, 443, entry.user, entry.password);
                MtProtoProbe.check(socket.getInputStream(), socket.getOutputStream(), new byte[0], 0);
                return;
            case SOCKS4:
            case SOCKS4A:
                socks4(socket, entry.kind == ProxyEntry.Kind.SOCKS4A);
                tlsDestination(socket);
                return;
            case HTTP:
            case CONNECT:
                Relay.connectHttp(socket, TEST_HOST, 443, entry.user, entry.password);
                tlsDestination(socket);
                return;
            case HTTPS:
                try (SSLSocket proxy = NetworkScope.secure(socket, entry.host, entry.port)) {
                    proxy.startHandshake();
                    Relay.connectHttp(proxy, TEST_HOST, 443, entry.user, entry.password);
                    tlsDestination(proxy);
                }
                return;
            default:
                throw new IOException("Unsupported proxy");
        }
    }

    private static void tlsDestination(Socket socket) throws IOException {
        try (SSLSocket destination = NetworkScope.secure(socket, TEST_HOST, 443)) {
            destination.startHandshake();
        }
    }

    private static void socks4(Socket socket, boolean remoteDns) throws IOException {
        byte[] target = null;
        if (remoteDns) {
            target = new byte[]{0, 0, 0, 1};
        } else {
            for (InetAddress address : InetAddress.getAllByName(TEST_HOST)) {
                if (address instanceof Inet4Address) {
                    target = address.getAddress();
                    break;
                }
            }
        }
        if (target == null) throw new IOException("SOCKS4 needs IPv4");
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.write(new byte[]{4, 1, 1, (byte) 187});
        request.write(target);
        request.write(0);
        if (remoteDns) {
            request.write(TEST_HOST.getBytes(StandardCharsets.US_ASCII));
            request.write(0);
        }
        request.writeTo(socket.getOutputStream());
        DataInputStream in = new DataInputStream(socket.getInputStream());
        if (in.readUnsignedShort() != 0x005a) throw new IOException("SOCKS4 tunnel rejected");
        MtProtoProbe.read(in, 6);
    }
}
