package app.naghola.proxy;

import java.net.IDN;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

final class ProxyEntry {
    enum Kind {
        MTPROTO("MTProto"), SOCKS5("SOCKS5"), SOCKS4("SOCKS4"), SOCKS4A("SOCKS4a"),
        HTTP("HTTP"), CONNECT("HTTP CONNECT"), HTTPS("HTTPS"), WEB("WEB");

        final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    final Kind kind;
    final String host;
    final int port;
    final String secret;
    final String user;
    final String password;
    final String source;
    final String webUrl;
    final long timestamp;

    private ProxyEntry(Kind kind, String host, int port, String secret, String user, String password,
                       String source, String webUrl, long timestamp) {
        this.kind = kind;
        this.host = host;
        this.port = port;
        this.secret = secret;
        this.user = user;
        this.password = password;
        this.source = source;
        this.webUrl = webUrl;
        this.timestamp = timestamp;
    }

    static ProxyEntry network(Kind kind, String address, int port, String secret, String user,
                              String password, String source, long timestamp) {
        String host = hostName(address);
        if (port < 1 || port > 65535 || kind == Kind.WEB || user.length() > 255
                || password.length() > 255 || unsafe(user) || unsafe(password)) {
            throw new IllegalArgumentException("Invalid proxy");
        }
        if (kind == Kind.MTPROTO) secret = hex(decodeSecret(secret));
        return new ProxyEntry(kind, host, port, secret, user, password, source, "", timestamp);
    }

    static ProxyEntry web(String url, String source) {
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Invalid website");
        }
        return new ProxyEntry(Kind.WEB, hostName(uri.getHost()), 443, "", "", "", source,
                uri.toASCIIString(), 0);
    }

    static String hostName(String address) {
        String value = address.trim();
        if (value.startsWith("[") && value.endsWith("]")) value = value.substring(1, value.length() - 1);
        if (value.endsWith(".")) value = value.substring(0, value.length() - 1);
        if (value.indexOf(':') >= 0) {
            if (!value.matches("[0-9A-Fa-f:.]{2,45}")) throw new IllegalArgumentException("Invalid IPv6");
            return value.toLowerCase(Locale.ROOT);
        }
        value = IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        if (value.length() > 253 || value.indexOf('.') <= 0 || value.endsWith(".localhost")
                || value.endsWith(".local") || value.endsWith(".internal")) {
            throw new IllegalArgumentException("Invalid hostname");
        }
        return value;
    }

    static byte[] decodeSecret(String value) {
        if (value.length() > 550 || value.length() < 22) throw new IllegalArgumentException("Invalid secret");
        if (value.length() % 2 == 0 && value.matches("[0-9a-fA-F]+")) {
            byte[] hex = new byte[value.length() / 2];
            for (int i = 0; i < hex.length; i++) {
                hex[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
            }
            if (validSecret(hex)) return hex;
        }
        byte[] data = Base64.getDecoder().decode(value.replace('-', '+').replace('_', '/'));
        if (validSecret(data)) return data;
        throw new IllegalArgumentException("Invalid secret");
    }

    private static boolean validSecret(byte[] secret) {
        if (secret.length == 16 || (secret.length == 17 && secret[0] == (byte) 0xdd)) return true;
        if (secret.length <= 17 || secret.length > 270 || secret[0] != (byte) 0xee) return false;
        for (int i = 17; i < secret.length; i++) {
            if (secret[i] < 33 || secret[i] > 126) return false;
        }
        return true;
    }

    static String hex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        String alphabet = "0123456789abcdef";
        for (int i = 0; i < bytes.length; i++) {
            chars[2 * i] = alphabet.charAt((bytes[i] >>> 4) & 15);
            chars[2 * i + 1] = alphabet.charAt(bytes[i] & 15);
        }
        return new String(chars);
    }

    private static boolean unsafe(String value) {
        return value.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT);
    }

    boolean telegram() {
        return kind == Kind.MTPROTO || kind == Kind.SOCKS5;
    }

    String address() {
        return (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
    }

    String key() {
        return kind.name() + "|" + reusableLink();
    }

    String telegramQuery() {
        String value = "?server=" + encode(host) + "&port=" + port;
        if (kind == Kind.MTPROTO) return value + "&secret=" + secret;
        if (!user.isEmpty() || !password.isEmpty()) value += "&user=" + encode(user) + "&pass=" + encode(password);
        return value;
    }

    String telegramPath() {
        return kind == Kind.MTPROTO ? "proxy" : "socks";
    }

    String reusableLink() {
        if (telegram()) return "https://t.me/" + telegramPath() + telegramQuery();
        if (kind == Kind.WEB) return webUrl;
        String scheme = kind == Kind.CONNECT ? "http" : kind.name().toLowerCase(Locale.ROOT);
        String credentials = user.isEmpty() && password.isEmpty() ? "" : encode(user) + ":" + encode(password) + "@";
        return scheme + "://" + credentials + address();
    }

    String details(long milliseconds, String check) {
        StringBuilder value = new StringBuilder(kind.label);
        if (kind != Kind.WEB) value.append("\n").append(address());
        if (!secret.isEmpty()) value.append("\nSecret: ").append(secret);
        if (!user.isEmpty()) value.append("\nUsername: ").append(user);
        if (!password.isEmpty()) value.append("\nPassword: ").append(password);
        value.append("\n").append(milliseconds).append(" ms").append("\n").append(check)
                .append("\nSource: ").append(source).append("\n\n").append(reusableLink());
        return value.toString();
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
