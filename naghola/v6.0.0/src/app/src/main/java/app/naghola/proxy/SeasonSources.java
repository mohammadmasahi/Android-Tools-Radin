package app.naghola.proxy;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class SeasonSources {
    static final int LIMIT = 500;
    private static final int FEED_BYTES = 6 * 1024 * 1024;
    static final int MAX_CONFIG_BYTES = 262_144;
    private static final int TIMEOUT = 5500;
    private static final Pattern SHARE = Pattern.compile("[a-zA-Z][a-zA-Z0-9+.-]{1,24}://[^\\s<>\"']+");
    private static final Pattern REMOTE = Pattern.compile("(?mi)^\\s*remote\\s+(\\S+)\\s+(\\d{1,5})(?:\\s+(tcp\\S*|udp\\S*))?");
    private static final Pattern OVPN_TCP = Pattern.compile("(?mi)^\\s*proto\\s+tcp\\S*");
    private static final Pattern ENDPOINT = Pattern.compile("(?mi)^\\s*Endpoint\\s*=\\s*(\\S+)");
    private static final Pattern VPN_ROW = Pattern.compile("(?is)<tr(?:\\s[^>]*)?>\\s*(<td class=['\"]vg_table_row_.*?</tr>)");
    private static final Pattern VG_HOST = Pattern.compile("(?i)\\b(?:[a-z0-9-]+\\.)+opengw\\.net\\b");
    private static final Pattern VG_TCP = Pattern.compile("[?&]tcp=(\\d{1,5})");
    private static final Pattern SS_2022 = Pattern.compile("(?i)(^|[^a-z0-9])2022-blake3");

    static final class Batch {
        final List<SeasonEntry> rows;
        final boolean incomplete;

        Batch(List<SeasonEntry> rows, boolean incomplete) {
            this.rows = rows;
            this.incomplete = incomplete;
        }
    }

    static Batch load(ProxySources.Feed feed, NetworkScope net, Relay relay) throws IOException, JSONException {
        if ("WEB".equals(feed.format)) {
            return new Batch(Collections.singletonList(SeasonEntry.proxy(ProxyEntry.web(feed.url, feed.name))), false);
        }
        if ("CHANNEL".equals(feed.format)) return channel(feed, net, relay);

        int limit = feed.format.equals("OVPNFILE") || feed.format.equals("WGFILE") ? MAX_CONFIG_BYTES : FEED_BYTES;
        String body = net.text(feed.url, limit + 1, TIMEOUT, relay);
        if (limit == MAX_CONFIG_BYTES && body.getBytes(StandardCharsets.UTF_8).length > limit) {
            throw new IOException("Config exceeds supported size");
        }
        boolean limited = body.length() > limit;
        return new Batch(parse(feed, body), limited);
    }

    private static Batch channel(ProxySources.Feed feed, NetworkScope net, Relay relay) throws IOException {
        LinkedHashMap<String, SeasonEntry> distinct = new LinkedHashMap<>();
        long before = 0;
        boolean partial = false;
        for (int page = 0; page < 60 && distinct.size() < LIMIT; page++) {
            net.requireActive();
            String url = feed.url;
            if (before > 0) url += (url.contains("?") ? "&" : "?") + "before=" + before;
            ProxySources.Page parsed;
            try {
                parsed = ProxySources.channel(net.text(url, 700_000, TIMEOUT, relay), feed.name);
            } catch (IOException failure) {
                if (distinct.isEmpty()) throw failure;
                partial = true;
                break;
            }
            for (ProxyEntry proxy : ProxySources.newest(parsed.entries, LIMIT)) {
                SeasonEntry entry = SeasonEntry.proxy(proxy);
                distinct.putIfAbsent(entry.key(), entry);
                if (distinct.size() == LIMIT) break;
            }
            if (parsed.before < 2 || (before != 0 && parsed.before >= before)) break;
            if (page == 59 && distinct.size() < LIMIT) partial = true;
            before = parsed.before;
        }
        return new Batch(new ArrayList<>(distinct.values()), partial);
    }

    static List<SeasonEntry> parse(ProxySources.Feed feed, String body) throws JSONException {
        ArrayList<SeasonEntry> rows = new ArrayList<>();
        switch (feed.format) {
            case "LINKS":
                addProxies(rows, ProxySources.links(body, feed.name, 0));
                break;
            case "MTJSON":
                addProxies(rows, ProxySources.mtJson(body, feed.name));
                break;
            case "SUB":
                subscription(rows, body, feed.name);
                break;
            case "TGCONFIG":
                String decoded=body.replace("&amp;","&").replace("&#38;","&").replace("&#x26;","&");
                addProxies(rows,ProxySources.links(decoded,feed.name,0));
                subscription(rows,decoded,feed.name);
                break;
            case "CLASH":
                clash(rows, body, feed.name);
                break;
            case "VPNGATE":
                vpnGate(rows, body, feed.name);
                break;
            case "VPNDIRECTORY":
                vpnDirectory(rows, body, feed.name);
                break;
            case "CONFIGS":
                manifest(rows, body, feed.name);
                break;
            case "OVPNFILE":
            case "WGFILE":
                boolean wireguard = feed.format.equals("WGFILE");
                addProfile(rows, wireguard, feed.name, feed.name, body);
                break;
            default:
                addProxies(rows, ProxySources.addresses(body, feed.format, feed.name));
        }
        Map<String, SeasonEntry> unique = new LinkedHashMap<>();
        for (SeasonEntry row : rows) {
            unique.putIfAbsent(row.key(), row);
            if (unique.size() == LIMIT) break;
        }
        return new ArrayList<>(unique.values());
    }

    private static void addProxies(List<SeasonEntry> rows, List<ProxyEntry> proxies) {
        for (ProxyEntry proxy : proxies) rows.add(SeasonEntry.proxy(proxy));
    }

    private static void subscription(List<SeasonEntry> rows, String body, String source) {
        String content = body.trim();
        if (!content.contains("://")) {
            try {
                content = decode(content);
            } catch (IllegalArgumentException ignored) {
                return;
            }
        }
        Matcher links = SHARE.matcher(content);
        LinkedHashMap<String, SeasonEntry> unique = new LinkedHashMap<>();
        while (links.find() && unique.size() < LIMIT) {
            try {
                String url = links.group();
                List<ProxyEntry> telegram = ProxySources.links(url, source, 0);
                SeasonEntry entry = telegram.isEmpty() ? parseShare(url, source) : SeasonEntry.proxy(telegram.get(0));
                if (entry != null) unique.putIfAbsent(entry.key(), entry);
            } catch (IllegalArgumentException | JSONException ignored) {
                // Continue past malformed public entries.
            }
        }
        rows.addAll(unique.values());
    }

    static SeasonEntry parseShare(String link, String source) throws JSONException {
        int boundary = link.indexOf("://");
        String scheme = link.substring(0, boundary).toLowerCase(Locale.ROOT);
        String type;
        switch (scheme) {
            case "socks":
            case "socks5":
            case "socks5h":
            case "socks4":
            case "socks4a":
            case "http-connect":
            case "http":
            case "https":
                return proxyUri(scheme, link, source);
            case "vmess":
                JSONObject vmess = new JSONObject(decode(withoutFragment(link.substring(boundary + 3))));
                return SeasonEntry.config("VMess", vmess.optString("ps"), vmess.getString("add"),
                        vmess.getInt("port"), source, link, "", "", tcpTransport(vmess.optString("net")));
            case "ssr":
                String[] ssr = decode(withoutFragment(link.substring(boundary + 3))).split(":", 6);
                if (ssr.length != 6) throw new IllegalArgumentException("Invalid SSR");
                return SeasonEntry.config("ShadowsocksR (SSR)", ssr[0], ssr[0], Integer.parseInt(ssr[1]),
                        source, link, "", "", true);
            case "ss": return shadowsocks(link, source);
            case "vless": type = queryEquals(link, "security", "reality") ? "VLESS + REALITY" : "VLESS"; break;
            case "trojan": type = "Trojan"; break;
            case "trojan-go": type = "Trojan-Go"; break;
            case "hy":
            case "hysteria": type = "Hysteria"; break;
            case "hysteria2":
            case "hy2": type = "Hysteria 2"; break;
            case "tuic": type = "TUIC"; break;
            case "wireguard":
            case "wg": type = "WireGuard"; break;
            case "openvpn": type = "OpenVPN"; break;
            case "ikev2":
            case "ipsec": type = "IKEv2/IPsec"; break;
            case "l2tp": type = "L2TP/IPsec"; break;
            case "sstp": type = "SSTP"; break;
            case "pptp": type = "PPTP"; break;
            case "softether": type = "SoftEther"; break;
            case "openconnect": type = "OpenConnect"; break;
            case "tinc": type = "Tinc"; break;
            case "naive":
            case "naive+https":
            case "naive+quic": type = "NaiveProxy"; break;
            case "shadowtls": type = "ShadowTLS"; break;
            case "anytls": type = "AnyTLS"; break;
            case "ssh": type = "SSH Tunnel"; break;
            case "masque":
            case "connect-udp": type = "CONNECT-UDP (MASQUE)"; break;
            case "connect-ip": type = "CONNECT-IP (MASQUE)"; break;
            default: return null;
        }
        URI uri = safeUri(link);
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : defaultPort(type);
        return SeasonEntry.config(type, uri.getFragment() == null ? "" : uri.getFragment(),
                host == null || port == 0 ? "" : host, port, source, link, "", "",
                canProbeTcp(type) && !scheme.endsWith("+quic") && !queryEquals(link, "type", "quic")
                        && !queryEquals(link, "type", "kcp"));
    }

    private static SeasonEntry proxyUri(String scheme, String link, String source) {
        URI uri = safeUri(link);
        if (uri.getPort() < 1 || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
                || uri.getRawQuery() != null) return null;
        String[] auth = uri.getUserInfo() == null ? new String[0] : uri.getUserInfo().split(":", 2);
        ProxyEntry.Kind kind = scheme.equals("socks4a") ? ProxyEntry.Kind.SOCKS4A
                : scheme.equals("socks4") ? ProxyEntry.Kind.SOCKS4
                : scheme.equals("http-connect") ? ProxyEntry.Kind.CONNECT
                : scheme.equals("http") ? ProxyEntry.Kind.HTTP
                : scheme.equals("https") ? ProxyEntry.Kind.HTTPS : ProxyEntry.Kind.SOCKS5;
        return SeasonEntry.proxy(ProxyEntry.network(kind, uri.getHost() == null ? "" : uri.getHost(),
                uri.getPort(), "", auth.length > 0 ? auth[0] : "", auth.length > 1 ? auth[1] : "", source, 0));
    }

    private static SeasonEntry shadowsocks(String link, String source) {
        String main = link.substring(5);
        int fragment = main.indexOf('#');
        String name = fragment < 0 ? "" : safeUri("https://example.com/#" + main.substring(fragment + 1)).getFragment();
        String location = withoutFragment(main).split("\\?", 2)[0];
        if (!location.contains("@")) location = decode(location);
        int at = location.lastIndexOf('@');
        if (at <= 0) throw new IllegalArgumentException("Incomplete SS config");
        String cipher = location.substring(0, at);
        if (!cipher.contains(":")) cipher = decode(cipher);
        URI endpoint = URI.create("http://" + location.substring(at + 1).replaceFirst("/$", ""));
        return SeasonEntry.config(SS_2022.matcher(cipher).find() ? "Shadowsocks 2022" : "Shadowsocks",
                name, endpoint.getHost() == null ? "" : endpoint.getHost(), endpoint.getPort(), source,
                link, "", "", true);
    }

    private static URI safeUri(String link) {
        return URI.create(link.replace("|", "%7C").replace("{", "%7B").replace("}", "%7D"));
    }

    private static String withoutFragment(String value) {
        int fragment = value.indexOf('#');
        return fragment < 0 ? value : value.substring(0, fragment);
    }

    private static boolean queryEquals(String link, String key, String value) {
        int boundary = link.indexOf('?');
        if (boundary < 0) return false;
        for (String field : withoutFragment(link.substring(boundary + 1)).split("&")) {
            if (field.equalsIgnoreCase(key + "=" + value)) return true;
        }
        return false;
    }

    private static String decode(String encoded) {
        String normalized = encoded.replaceAll("\\s+", "").replace('-', '+').replace('_', '/');
        return new String(Base64.getDecoder().decode(normalized), StandardCharsets.UTF_8);
    }

    private static boolean tcpTransport(String value) {
        return !value.equalsIgnoreCase("quic") && !value.equalsIgnoreCase("kcp");
    }

    static boolean canProbeTcp(String type) {
        switch (type) {
            case "WireGuard":
            case "Hysteria":
            case "Hysteria 2":
            case "TUIC":
            case "IKEv2/IPsec":
            case "L2TP/IPsec":
            case "CONNECT-UDP (MASQUE)":
            case "CONNECT-IP (MASQUE)":
            case "OpenVPN":
                return false;
            default:
                return true;
        }
    }

    private static int defaultPort(String type) {
        switch (type) {
            case "WireGuard": return 51820;
            case "OpenVPN": return 1194;
            case "IKEv2/IPsec": return 500;
            case "L2TP/IPsec": return 1701;
            case "PPTP": return 1723;
            case "Tinc": return 655;
            case "SSH Tunnel": return 22;
            case "VLESS":
            case "VLESS + REALITY":
            case "Trojan":
            case "Trojan-Go":
            case "SSTP":
            case "SoftEther":
            case "OpenConnect":
            case "NaiveProxy":
            case "AnyTLS":
            case "ShadowTLS":
            case "TUIC":
            case "Hysteria":
            case "Hysteria 2":
            case "CONNECT-UDP (MASQUE)":
            case "CONNECT-IP (MASQUE)":
                return 443;
            default: return 0;
        }
    }

    private static void addProfile(List<SeasonEntry> rows, boolean wireguard, String name, String source, String file) {
        String host = "";
        int port = 0;
        boolean tcp = false;
        if (wireguard) {
            if (!file.contains("[Interface]") || !file.contains("[Peer]")) return;
            Matcher match = ENDPOINT.matcher(file);
            if (match.find()) {
                URI uri = URI.create("http://" + match.group(1));
                if (uri.getHost() != null && uri.getPort() > 0) {
                    host = uri.getHost();
                    port = uri.getPort();
                }
            }
        } else {
            Matcher remote = REMOTE.matcher(file);
            if (!remote.find()) return;
            host = remote.group(1);
            port = Integer.parseInt(remote.group(2));
            tcp = remote.group(3) == null ? OVPN_TCP.matcher(file).find()
                    : remote.group(3).toLowerCase(Locale.ROOT).startsWith("tcp");
        }
        rows.add(SeasonEntry.config(wireguard ? "WireGuard" : "OpenVPN", name, host, port, source,
                file, wireguard ? "conf" : "ovpn", "", tcp));
    }

    private static void vpnGate(List<SeasonEntry> rows, String body, String source) {
        for (String line : body.split("\n")) {
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("*")) continue;
            List<String> fields = csv(line.trim());
            if (fields.size() != 15 || fields.get(14).isEmpty() || fields.get(14).length() > MAX_CONFIG_BYTES) continue;
            try {
                addProfile(rows, false, fields.get(0) + " · " + fields.get(5), source, decode(fields.get(14)));
            } catch (IllegalArgumentException ignored) {
                // A bad CSV record must not hide the rest of the source.
            }
            if (rows.size() == LIMIT) break;
        }
    }

    private static List<String> csv(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char character = line.charAt(i);
            if (character == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else quoted = !quoted;
            } else if (character == ',' && !quoted) {
                fields.add(field.toString());
                field.setLength(0);
            } else field.append(character);
        }
        fields.add(field.toString());
        return fields;
    }

    private static void vpnDirectory(List<SeasonEntry> rows, String html, String source) {
        Matcher matches = VPN_ROW.matcher(html);
        while (matches.find() && rows.size() < LIMIT) {
            String row = matches.group(1);
            Matcher matchHost = VG_HOST.matcher(row);
            if (!matchHost.find()) continue;
            String host = matchHost.group();
            if (row.contains("howto_l2tp.aspx")) {
                rows.add(SeasonEntry.config("L2TP/IPsec", host, host, 1701, source,
                        "Server: " + host + "\nVPN Gate L2TP/IPsec\nhttps://www.vpngate.net/en/howto_l2tp.aspx",
                        "", "", false));
            }
            if (row.contains("howto_sstp.aspx")) {
                rows.add(SeasonEntry.config("SSTP", host, host, 443, source,
                        "Server: " + host + "\nhttps://www.vpngate.net/en/howto_sstp.aspx", "", "", true));
            }
            if (row.contains("do_connect.aspx") || row.contains("SSL-VPN<")) {
                Matcher matchPort = VG_TCP.matcher(row);
                int port = matchPort.find() ? Integer.parseInt(matchPort.group(1)) : 0;
                rows.add(SeasonEntry.config("SoftEther", host, port > 0 ? host : "", port, source,
                        "Server: " + host + "\nhttps://www.vpngate.net/en/howto_softether.aspx",
                        "", "", port > 0));
            }
        }
    }

    private static void clash(List<SeasonEntry> rows, String body, String source) {
        boolean inProxies = false;
        int nodeIndent = -1;
        StringBuilder node = new StringBuilder();
        for (String line : body.split("\\r?\\n")) {
            String clean = line.trim();
            if (!inProxies) {
                inProxies = line.equals("proxies:");
                continue;
            }
            if (clean.isEmpty() || clean.startsWith("#")) continue;
            int indent = line.indexOf(clean);
            if (indent == 0 && !clean.startsWith("- ")) break;
            if (clean.startsWith("- ") && (nodeIndent == -1 || indent == nodeIndent)) {
                if (node.length() > 0) addClashNode(rows, node.toString(), source);
                if (rows.size() == LIMIT) return;
                node.setLength(0);
                nodeIndent = indent;
            }
            if (nodeIndent >= 0 && node.length() <= MAX_CONFIG_BYTES) node.append(line).append('\n');
        }
        if (node.length() > 0 && rows.size() < LIMIT) addClashNode(rows, node.toString(), source);
    }

    private static void addClashNode(List<SeasonEntry> rows, String node, String source) {
        if (node.length() > MAX_CONFIG_BYTES) return;
        try {
            String declared = yamlValue(node, "type").toLowerCase(Locale.ROOT);
            String host = yamlValue(node, "server");
            String name = yamlValue(node, "name");
            int port = Integer.parseInt(yamlValue(node, "port"));
            String type;
            switch (declared) {
                case "socks5":
                case "http":
                    ProxyEntry.Kind kind = declared.equals("socks5") ? ProxyEntry.Kind.SOCKS5
                            : yamlValue(node, "tls").equalsIgnoreCase("true") ? ProxyEntry.Kind.HTTPS : ProxyEntry.Kind.HTTP;
                    rows.add(SeasonEntry.proxy(ProxyEntry.network(kind, host, port, "", yamlValue(node, "username"),
                            yamlValue(node, "password"), source, 0)));
                    return;
                case "ss":
                    if (yamlValue(node, "plugin").equalsIgnoreCase("shadow-tls")) type = "ShadowTLS";
                    else type = SS_2022.matcher(yamlValue(node, "cipher")).find() ? "Shadowsocks 2022" : "Shadowsocks";
                    break;
                case "ssr": type = "ShadowsocksR (SSR)"; break;
                case "vmess": type = "VMess"; break;
                case "vless":
                    type = node.contains("reality-opts:") ? "VLESS + REALITY" : "VLESS";
                    break;
                case "trojan": type = "Trojan"; break;
                case "trojan-go": type = "Trojan-Go"; break;
                case "wireguard": type = "WireGuard"; break;
                case "hysteria": type = "Hysteria"; break;
                case "hysteria2": type = "Hysteria 2"; break;
                case "tuic": type = "TUIC"; break;
                case "anytls": type = "AnyTLS"; break;
                case "ssh": type = "SSH Tunnel"; break;
                default: return;
            }
            rows.add(SeasonEntry.config(type, name, host, port, source, "proxies:\n" + node, "yaml", "",
                    canProbeTcp(type) && tcpTransport(yamlValue(node, "network"))));
        } catch (IllegalArgumentException ignored) {
            // Malformed YAML fragments do not stop reading adjacent proxies.
        }
    }

    private static String yamlValue(String node, String key) {
        Matcher match = Pattern.compile("(?m)^ *(?:- )?" + key + ": *(.*?) *$").matcher(node);
        if (!match.find()) return "";
        String value = match.group(1);
        if (value.length() >= 2) {
            char first = value.charAt(0);
            if ((first == '\'' || first == '"') && value.charAt(value.length() - 1) == first) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }

    private static void manifest(List<SeasonEntry> rows, String body, String source) throws JSONException {
        JSONArray objects = new JSONArray(body);
        for (int i = 0; i < objects.length() && rows.size() < LIMIT; i++) {
            JSONObject object = objects.optJSONObject(i);
            if (object == null) continue;
            try {
                String type = object.optString("type");
                String payload = object.optString("config");
                String url = object.optString("file");
                if (payload.isEmpty() && url.isEmpty()) continue;
                if (payload.getBytes(StandardCharsets.UTF_8).length > MAX_CONFIG_BYTES) continue;
                rows.add(SeasonEntry.config(type, object.optString("name"), object.optString("host"),
                        object.optInt("port"), source, payload, object.optString("extension"), url,
                        object.optString("transport").equals("tcp") && (canProbeTcp(type) || type.equals("OpenVPN"))));
            } catch (IllegalArgumentException ignored) {
                // Continue past invalid manifest entries.
            }
        }
    }
}
