package app.naghola.proxy;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Comparator;
import java.util.Locale;

final class SeasonEntry {
    static final long NOT_RUN = -3;
    static final long FAILED = -2;
    static final long UNSUPPORTED = -1;

    static final String[] TYPES = {
            "MTProto Classic", "MTProto Padded", "MTProto Fake TLS", "SOCKS5",
            "HTTP Proxy", "HTTPS Proxy", "SOCKS4", "SOCKS4a", "HTTP CONNECT", "Web Proxy",
            "WireGuard", "OpenVPN", "IKEv2/IPsec", "L2TP/IPsec", "SSTP", "PPTP",
            "SoftEther", "OpenConnect", "Tinc", "Shadowsocks", "Shadowsocks 2022",
            "ShadowsocksR (SSR)", "VMess", "VLESS", "VLESS + REALITY", "Trojan", "Trojan-Go",
            "Hysteria", "Hysteria 2", "TUIC", "NaiveProxy", "ShadowTLS", "AnyTLS",
            "SSH Tunnel", "CONNECT-UDP (MASQUE)", "CONNECT-IP (MASQUE)"
    };

    static final Comparator<SeasonEntry> ORDER = Comparator.comparingInt(SeasonEntry::rank)
            .thenComparingLong(SeasonEntry::best)
            .thenComparing(entry -> entry.label, String.CASE_INSENSITIVE_ORDER);

    final ProxyEntry proxy;
    final String type;
    final String label;
    final String host;
    final int port;
    final String source;
    final String payload;
    final String extension;
    final String fileUrl;
    final boolean tcp;
    final long direct;
    final long via;
    final String region;
    final boolean tunnelVerified;

    private SeasonEntry(ProxyEntry proxy, String type, String label, String host, int port, String source,
                        String payload, String extension, String fileUrl, boolean tcp, long direct, long via) {
        this(proxy,type,label,host,port,source,payload,extension,fileUrl,tcp,direct,via,"",false);
    }

    private SeasonEntry(ProxyEntry proxy, String type, String label, String host, int port, String source,
                        String payload, String extension, String fileUrl, boolean tcp, long direct, long via, String region, boolean tunnelVerified) {
        this.proxy = proxy;
        this.region = ExitRegions.valid(region);
        this.tunnelVerified=tunnelVerified;
        this.type = type;
        this.label = label;
        this.host = host;
        this.port = port;
        this.source = source;
        this.payload = payload;
        this.extension = extension;
        this.fileUrl = fileUrl;
        this.tcp = tcp;
        this.direct = direct;
        this.via = via;
    }

    static SeasonEntry proxy(ProxyEntry entry) {
        String type;
        switch (entry.kind) {
            case MTPROTO:
                byte[] secret = ProxyEntry.decodeSecret(entry.secret);
                if (secret.length == 16) type = "MTProto Classic";
                else type = (secret[0] & 255) == 0xee ? "MTProto Fake TLS" : "MTProto Padded";
                break;
            case HTTP: type = "HTTP Proxy"; break;
            case HTTPS: type = "HTTPS Proxy"; break;
            case WEB: type = "Web Proxy"; break;
            default: type = entry.kind.label;
        }
        return new SeasonEntry(entry, type, entry.kind == ProxyEntry.Kind.WEB ? entry.source : entry.address(),
                entry.host, entry.port, entry.source, entry.reusableLink(), "", "", true, NOT_RUN, NOT_RUN);
    }

    static SeasonEntry config(String type, String label, String host, int port, String source,
                              String payload, String extension, String fileUrl, boolean tcp) {
        String endpoint = host.isEmpty() ? "" : ProxyEntry.hostName(host);
        if (!knownType(type) || port < 0 || port > 65535 || (port == 0 && !endpoint.isEmpty())
                || !(extension.isEmpty() || extension.matches("[a-z0-9]{1,8}"))) {
            throw new IllegalArgumentException("Invalid config");
        }
        if (!fileUrl.isEmpty() && (extension.isEmpty() || !ProxySources.secureFeed(java.net.URI.create(fileUrl)))) {
            throw new IllegalArgumentException("Invalid HTTPS config download");
        }
        String title = label.replaceAll("[\\p{Cntrl}\\p{Cf}]", "").trim();
        if (title.length() > 160) title = title.substring(0, 160);
        if (title.isEmpty()) title = endpoint.isEmpty() ? type : endpoint;
        return new SeasonEntry(null, type, title, endpoint, port, source, payload, extension, fileUrl,
                tcp && !endpoint.isEmpty(), NOT_RUN, NOT_RUN);
    }

    static boolean knownType(String name) {
        for (String type : TYPES) if (type.equals(name)) return true;
        return false;
    }

    SeasonEntry tested(long direct, long via) {
        return new SeasonEntry(proxy, type, label, host, port, source, payload, extension, fileUrl, tcp, direct, via, region,tunnelVerified && (direct>0 || via>0));
    }

    SeasonEntry located(String country) {
        return new SeasonEntry(proxy,type,label,host,port,source,payload,extension,fileUrl,tcp,direct,via,country,tunnelVerified);
    }

    SeasonEntry verified(boolean verified) {
        return new SeasonEntry(proxy,type,label,host,port,source,payload,extension,fileUrl,tcp,direct,via,region,verified);
    }

    boolean telegram() { return proxy != null && proxy.telegram(); }

    boolean isFile() { return !extension.isEmpty(); }

    boolean checked() { return direct != NOT_RUN; }

    boolean protocolChecked() { return tunnelVerified || proxy != null && proxy.kind != ProxyEntry.Kind.WEB; }

    boolean reachable() { return direct > 0 || via > 0; }

    long best() {
        return Math.min(direct > 0 ? direct : Long.MAX_VALUE, via > 0 ? via : Long.MAX_VALUE);
    }

    int rank() {
        if (reachable()) return protocolChecked() ? 0 : 1;
        if (direct == FAILED || via == FAILED) return 3;
        return 2;
    }

    String key() {
        if (proxy != null) return proxy.key();
        if (!fileUrl.isEmpty()) return type + "|" + fileUrl;
        if (isFile()) return type + "|" + payload;
        int hash = payload.indexOf('#');
        return type + "|" + (hash < 0 ? payload : payload.substring(0, hash));
    }

    String endpoint() {
        if (host.isEmpty()) return "";
        return (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
    }

    String details(boolean withRelay) {
        String status = "مستقیم  " + display(direct);
        if (withRelay) status += "\nبا پروکسی  " + display(via);
        if (reachable() && !protocolChecked()) status += "\n" + endpointStatus();
        return type + "\n" + label + "\n" + endpoint() + "\n" + source + "\n" + status
                + "\n\n" + (fileUrl.isEmpty() ? payload : fileUrl);
    }

    String endpointStatus() {
        if (proxy != null) return "پاسخ وب‌سایت";
        if (OpenVpnProbe.supports(this)) return "پاسخ اولیهٔ OpenVPN";
        return "فقط دسترسی TCP";
    }

    static String display(long time) {
        if (time > 0) return time + " ms";
        if (time == FAILED) return "بی‌پاسخ";
        if (time == UNSUPPORTED) return "بدون آزمون";
        return "در صف";
    }

    JSONObject json() throws JSONException {
        JSONObject row = new JSONObject();
        row.put("type", type).put("label", label).put("host", host).put("port", port).put("source", source)
                .put("payload", payload).put("extension", extension).put("fileUrl", fileUrl)
                .put("tcp", tcp).put("direct", direct).put("via", via).put("region",region).put("tunnel",tunnelVerified);
        if (proxy != null) {
            row.put("proxy", proxy.kind.name()).put("secret", proxy.secret)
                    .put("user", proxy.user).put("password", proxy.password);
        }
        return row;
    }

    static SeasonEntry restore(JSONObject row) throws JSONException {
        String source = row.getString("source");
        String host = row.getString("host");
        int port = row.getInt("port");
        SeasonEntry entry;
        if (row.has("proxy")) {
            ProxyEntry.Kind kind = ProxyEntry.Kind.valueOf(row.getString("proxy").toUpperCase(Locale.ROOT));
            ProxyEntry value = kind == ProxyEntry.Kind.WEB
                    ? ProxyEntry.web(row.getString("payload"), source)
                    : ProxyEntry.network(kind, host, port, row.optString("secret"), row.optString("user"),
                            row.optString("password"), source, 0);
            entry = proxy(value);
        } else {
            entry = config(row.getString("type"), row.getString("label"), host, port, source,
                    row.getString("payload"), row.optString("extension"), row.optString("fileUrl"), row.optBoolean("tcp"));
        }
        return entry.tested(row.optLong("direct", NOT_RUN), row.optLong("via", NOT_RUN)).located(row.optString("region")).verified(row.optBoolean("tunnel"));
    }
}
