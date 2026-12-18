package app.naghola.proxy;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

final class Relay {
    final boolean socks;
    final String host;
    final int port;
    final String username;
    final String password;

    Relay(boolean socks, String host, int port, String username, String password) {
        String validated = host.trim();
        if (validated.indexOf(':') >= 0 && !validated.startsWith("[")) validated = "[" + validated + "]";
        URI uri = URI.create("http://" + validated + ":" + port);
        if (uri.getHost() == null || uri.getRawUserInfo() != null || !uri.getRawPath().isEmpty()
                || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getPort() != port
                || port < 1 || port > 65535 || size(username) > 255 || size(password) > 255
                || username.contains(":")) {
            throw new IllegalArgumentException("Invalid upstream");
        }
        this.socks = socks;
        this.host = validated.replace("[", "").replace("]", "");
        this.port = port;
        this.username = username;
        this.password = password;
    }

    void connect(Socket socket, InetAddress target, int targetPort) throws IOException {
        if (socks) socks5(socket, target.getAddress(), targetPort, username, password);
        else connectHttp(socket, target.getHostAddress(), targetPort, username, password);
    }

    static void socks5(Socket socket, byte[] ip, int port, String user, String password) throws IOException {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        OutputStream out = socket.getOutputStream();
        boolean useAuth = !user.isEmpty() || !password.isEmpty();
        out.write(useAuth ? new byte[]{5, 2, 0, 2} : new byte[]{5, 1, 0});
        if (in.readUnsignedByte() != 5) throw new IOException("Not SOCKS5");
        int method = in.readUnsignedByte();
        if (method == 2 && useAuth) {
            byte[] username = user.getBytes(StandardCharsets.UTF_8);
            byte[] pass = password.getBytes(StandardCharsets.UTF_8);
            if (username.length > 255 || pass.length > 255) throw new IOException("SOCKS5 credentials");
            ByteArrayOutputStream auth = new ByteArrayOutputStream();
            auth.write(1);
            auth.write(username.length);
            auth.write(username);
            auth.write(pass.length);
            auth.write(pass);
            auth.writeTo(out);
            if (in.readUnsignedShort() != 0x0100) throw new IOException("SOCKS5 authentication failed");
        } else if (method != 0) {
            throw new IOException("Unsupported SOCKS5 authentication");
        }
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        request.write(new byte[]{5, 1, 0, (byte) (ip.length == 4 ? 1 : 4)});
        request.write(ip);
        request.write(new byte[]{(byte) (port >> 8), (byte) port});
        request.writeTo(out);
        if (in.readUnsignedByte() != 5 || in.readUnsignedByte() != 0 || in.readUnsignedByte() != 0) {
            throw new IOException("SOCKS5 tunnel rejected");
        }
        int length;
        switch (in.readUnsignedByte()) {
            case 1: length = 4; break;
            case 3: length = in.readUnsignedByte(); break;
            case 4: length = 16; break;
            default: throw new IOException("Invalid SOCKS5 tunnel");
        }
        MtProtoProbe.read(in, length + 2);
    }

    static void connectHttp(Socket socket, String host, int port, String user, String password) throws IOException {
        String authority = (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
        String auth = "";
        if (!user.isEmpty() || !password.isEmpty()) {
            byte[] bytes = (user + ":" + password).getBytes(StandardCharsets.UTF_8);
            auth = "Proxy-Authorization: Basic " + Base64.getEncoder().encodeToString(bytes) + "\r\n";
        }
        String request = "CONNECT " + authority + " HTTP/1.1\r\nHost: " + authority + "\r\n" + auth + "\r\n";
        socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
        String[] header = NetworkScope.headers(socket.getInputStream());
        if (!header[0].matches("HTTP/1\\.[01] 2\\d\\d(?: .*|$)")) throw new IOException("HTTP tunnel rejected");
    }

    private static int size(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }
}
