package app.naghola.proxy;

import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class CoreProfiles {
    private static final Set<String> TYPES = Set.of("HTTP Proxy", "HTTPS Proxy", "HTTP CONNECT",
            "SOCKS4", "SOCKS4a", "SOCKS5", "VLESS", "VLESS + REALITY", "VMess", "Trojan",
            "Shadowsocks", "Shadowsocks 2022", "Hysteria", "Hysteria 2", "TUIC", "AnyTLS",
            "NaiveProxy", "WireGuard", "SSH Tunnel", "OpenVPN", "OpenConnect");
    private static final String TAG = "naghola-out";

    static boolean supports(SeasonEntry entry) { return entry != null && TYPES.contains(entry.type); }
    static Set<String> types() { return TYPES; }

    static JSONObject outbound(SeasonEntry entry, String payload) throws Exception {
        if (!supports(entry)) throw new IllegalArgumentException("unsupported-type");
        if (entry.proxy != null) return proxy(entry.proxy);
        String profile = payload.trim();
        if (entry.type.equals("VMess") && profile.startsWith("vmess://")) return vmess(profile);
        if (entry.type.startsWith("Shadowsocks") && profile.startsWith("ss://")) return shadowsocks(entry);
        if (entry.type.equals("WireGuard") && profile.startsWith("[Interface]")) return wireguard(profile);
        if (entry.type.equals("OpenVPN") && !profile.startsWith("openvpn://") && !profile.startsWith("{")) {
            return openVpn(profile);
        }
        Uri link = Uri.parse(profile);
        if (!link.isHierarchical() || link.getScheme() == null) throw new IllegalArgumentException("unsupported-format");
        String host = required(link.getHost(), "server");
        int port = link.getPort() > 0 ? link.getPort() : entry.port;
        String auth = link.getUserInfo() == null ? "" : link.getUserInfo();
        switch (entry.type) {
            case "VLESS":
            case "VLESS + REALITY": {
                JSONObject node = server("vless", host, port).put("uuid", required(auth, "uuid"));
                optional(node, "flow", param(link, "flow"));
                String secure = param(link, "security").toLowerCase(Locale.ROOT);
                if (secure.equals("tls") || secure.equals("reality")) {
                    JSONObject tls = tls(link, host);
                    if (secure.equals("reality")) tls.put("reality", new JSONObject().put("enabled", true)
                            .put("public_key", required(param(link, "pbk", "publicKey"), "public-key"))
                            .put("short_id", param(link, "sid", "shortId")));
                    node.put("tls", tls);
                } else if (!secure.isEmpty() && !secure.equals("none")) throw new IllegalArgumentException("unsupported-security");
                if (!param(link, "encryption").matches("|none")) throw new IllegalArgumentException("unsupported-encryption");
                optionalTransport(node, param(link, "type"), param(link, "path"), param(link, "host"),
                        param(link, "serviceName"), param(link, "headerType"));
                return node;
            }
            case "Trojan": {
                JSONObject node = server("trojan", host, port).put("password", required(auth, "password"))
                        .put("tls", tls(link, host));
                optionalTransport(node, param(link, "type"), param(link, "path"), param(link, "host"),
                        param(link, "serviceName"), param(link, "headerType"));
                return node;
            }
            case "Hysteria 2": {
                JSONObject node = server("hysteria2", host, port).put("password", required(auth, "password"))
                        .put("tls", tls(link, host));
                String obfs = param(link, "obfs");
                if (!obfs.isEmpty()) node.put("obfs", new JSONObject().put("type", obfs)
                        .put("password", required(param(link,"obfs-password","obfsPassword"),"obfs-password")));
                return node;
            }
            case "Hysteria": {
                JSONObject node = server("hysteria", host, port).put("tls", tls(link, host))
                        .put("auth_str", required(first(auth, param(link,"auth","auth_str")), "password"))
                        .put("up_mbps", positive(first(param(link,"upmbps","up_mbps"), "10"), 10_000))
                        .put("down_mbps", positive(first(param(link,"downmbps","down_mbps"), "25"), 10_000));
                optional(node, "obfs", param(link, "obfsParam", "obfs"));
                return node;
            }
            case "TUIC": {
                String[] credentials = auth.split(":", 2);
                if (credentials.length != 2) throw new IllegalArgumentException("credentials");
                JSONObject node = server("tuic", host, port).put("uuid", credentials[0]).put("password", credentials[1])
                        .put("tls", tls(link, host));
                optional(node, "congestion_control", param(link, "congestion_control","congestionControl"));
                optional(node, "udp_relay_mode", param(link, "udp_relay_mode", "udpRelayMode"));
                return node;
            }
            case "AnyTLS": return server("anytls", host, port).put("password", required(auth, "password"))
                    .put("tls", tls(link, host));
            case "NaiveProxy": {
                String[] values = auth.split(":", 2);
                if (values.length != 2) throw new IllegalArgumentException("credentials");
                return server("naive", host, port).put("username", values[0]).put("password", values[1])
                        .put("quic", "naive+quic".equals(link.getScheme())).put("tls", tls(link, host));
            }
            case "SSH Tunnel": {
                String[] values = auth.split(":", 2);
                if (values.length != 2) throw new IllegalArgumentException("credentials");
                return server("ssh", host, port).put("user", values[0]).put("password", values[1])
                        .put("host_key", new JSONArray().put(required(param(link,"host_key","hostKey"),"ssh-host-key")));
            }
            case "OpenConnect": {
                String[] values = auth.split(":", 2);
                if (values.length != 2) throw new IllegalArgumentException("credentials");
                String endpoint = "https://" + (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
                String path = link.getEncodedPath();
                if (path != null && !path.isEmpty()) endpoint += path;
                JSONObject node = new JSONObject().put("type","openconnect").put("tag",TAG)
                        .put("server",endpoint).put("username",values[0]).put("password",values[1])
                        .put("external_auth_disabled",true);
                optional(node,"flavor",param(link,"flavor","protocol"));
                optional(node,"auth_group",param(link,"group","authgroup"));
                String pin = param(link,"peer_fingerprint","pin");
                if (!pin.isEmpty()) node.put("tls",new JSONObject().put("peer_fingerprint",new JSONArray().put(pin)));
                return node;
            }
            case "WireGuard":
                Map<String,String> spec = new HashMap<>();
                spec.put("privatekey", first(auth, param(link, "privatekey", "private_key")));
                spec.put("address", param(link, "address", "local_address"));
                spec.put("publickey", param(link, "publickey", "public_key", "publicKey"));
                spec.put("presharedkey", param(link, "presharedkey", "pre_shared_key"));
                spec.put("allowedips", first(param(link, "allowedips", "allowed_ips"), "0.0.0.0/0,::/0"));
                return wireguard(spec, host, port);
            default: throw new IllegalArgumentException("unsupported-format");
        }
    }

    private static JSONObject proxy(ProxyEntry entry) throws Exception {
        switch (entry.kind) {
            case SOCKS4:
            case SOCKS4A:
            case SOCKS5:
                return server("socks", entry.host, entry.port)
                        .put("version", entry.kind == ProxyEntry.Kind.SOCKS4 ? "4"
                                : entry.kind == ProxyEntry.Kind.SOCKS4A ? "4a" : "5")
                        .put("username", entry.user).put("password", entry.password);
            case HTTPS: return server("http", entry.host, entry.port).put("username", entry.user).put("password", entry.password)
                    .put("tls", new JSONObject().put("enabled", true).put("server_name", entry.host));
            case HTTP:
            case CONNECT: return server("http", entry.host, entry.port).put("username", entry.user).put("password", entry.password);
            default: throw new IllegalArgumentException("unsupported-type");
        }
    }

    private static JSONObject vmess(String profile) throws Exception {
        JSONObject source = new JSONObject(decoded(profile.substring(8).split("#", 2)[0]));
        String host = source.getString("add");
        JSONObject node = server("vmess", host, source.getInt("port")).put("uuid", source.getString("id"))
                .put("security", first(source.optString("scy"), "auto")).put("alter_id", source.optInt("aid"));
        if ("tls".equalsIgnoreCase(source.optString("tls"))) {
            node.put("tls", new JSONObject().put("enabled", true).put("server_name", first(source.optString("sni"), host)));
        }
        String transport = source.optString("net");
        String path = source.optString("path");
        optionalTransport(node, transport, path, source.optString("host"), path, source.optString("type"));
        return node;
    }

    private static JSONObject shadowsocks(SeasonEntry entry) throws Exception {
        String value = entry.payload.substring(5).split("#",2)[0];
        String[] parts = value.split("\\?", 2);
        String encoded = parts[0].endsWith("/") ? parts[0].substring(0, parts[0].length() - 1) : parts[0];
        if (!encoded.contains("@")) encoded = decoded(encoded);
        String credentials = Uri.decode(encoded.substring(0, encoded.lastIndexOf('@')));
        if (!credentials.contains(":")) credentials = decoded(credentials);
        String[] auth = credentials.split(":",2);
        if (auth.length != 2) throw new IllegalArgumentException("cipher");
        JSONObject node = server("shadowsocks", entry.host, entry.port).put("method",auth[0]).put("password",auth[1]);
        if (parts.length == 2) {
            String plugin = param(Uri.parse("https://config.invalid/?" + parts[1]), "plugin");
            if (!plugin.isEmpty()) {
                String[] options = plugin.split(";",2);
                if (!Set.of("obfs-local","v2ray-plugin").contains(options[0])) throw new IllegalArgumentException("plugin");
                node.put("plugin",options[0]);
                if (options.length == 2) node.put("plugin_opts",options[1]);
            }
        }
        return node;
    }

    private static JSONObject wireguard(String profile) throws Exception {
        Map<String,String> spec = new HashMap<>();
        boolean peer = false;
        for (String line : profile.split("\\R")) {
            String field = line.trim();
            if (field.equalsIgnoreCase("[Peer]")) {
                if (peer) throw new IllegalArgumentException("multiple-peers");
                peer = true;
            }
            int boundary = field.indexOf('=');
            if (boundary > 0) spec.put(field.substring(0,boundary).trim().toLowerCase(Locale.ROOT), field.substring(boundary+1).trim());
        }
        URI endpoint = URI.create("https://" + required(spec.get("endpoint"), "endpoint"));
        return wireguard(spec, endpoint.getHost(), endpoint.getPort());
    }

    private static JSONObject wireguard(Map<String,String> spec, String host, int port) throws Exception {
        JSONObject peer = new JSONObject().put("address", required(host,"server")).put("port",positive(Integer.toString(port),65535))
                .put("public_key", required(spec.get("publickey"),"public-key"))
                .put("allowed_ips", array(required(spec.get("allowedips"),"allowed-ips")));
        optional(peer,"pre_shared_key",spec.get("presharedkey"));
        optional(peer,"persistent_keepalive_interval",spec.get("persistentkeepalive")==null ? "" : spec.get("persistentkeepalive")+"s");
        return new JSONObject().put("type","wireguard").put("tag",TAG)
                .put("address",array(required(spec.get("address"),"local-address")))
                .put("private_key",required(spec.get("privatekey"),"private-key"))
                .put("peers",new JSONArray().put(peer));
    }

    private static JSONObject openVpn(String profile) throws Exception {
        if (profile.length() > SeasonSources.MAX_CONFIG_BYTES) throw new IllegalArgumentException("profile-size");
        JSONObject node = new JSONObject().put("type","openvpn-client").put("tag",TAG).put("mode","tls");
        JSONObject tls = new JSONObject().put("remote_certificate_tls","server");
        JSONArray remotes = new JSONArray();
        Map<String,String> inline = new HashMap<>();
        String block = "";
        StringBuilder text = new StringBuilder();
        boolean needsCredentials = false;
        for (String line : profile.split("\\R")) {
            String trimmed = line.trim();
            if (!block.isEmpty()) {
                if (trimmed.equals("</" + block + ">")) {
                    inline.put(block,text.toString().trim());
                    block = "";
                    text.setLength(0);
                } else text.append(line).append('\n');
                continue;
            }
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) continue;
            if (trimmed.matches("<(ca|cert|key|auth-user-pass|tls-auth|tls-crypt|tls-crypt-v2)>")) {
                block = trimmed.substring(1,trimmed.length()-1);
                continue;
            }
            String[] fields = trimmed.split("\\s+",4);
            String key = fields[0];
            String value = fields.length > 1 ? fields[1] : "";
            switch (key) {
                case "remote":
                    JSONObject remote = new JSONObject().put("server",ProxyEntry.hostName(value))
                            .put("server_port",fields.length > 2 ? positive(fields[2],65535) : 1194);
                    if (fields.length == 4) remote.put("network",openVpnNetwork(fields[3]));
                    remotes.put(remote);
                    break;
                case "proto": node.put("network",openVpnNetwork(value)); break;
                case "remote-random": node.put("remote_random",true); break;
                case "cipher": node.put("cipher",value); break;
                case "auth": node.put("auth",value); break;
                case "data-ciphers": case "ncp-ciphers": node.put("data_ciphers",array(value.replace(':',','))); break;
                case "data-ciphers-fallback": node.put("data_ciphers_fallback",value); break;
                case "remote-cert-tls":
                    if (!value.equals("server")) throw new IllegalArgumentException("server-certificate");
                    break;
                case "verify-x509-name":
                    tls.put("server_name",value.replace("\"",""));
                    if (fields.length > 2) tls.put("server_name_type",fields[2]);
                    break;
                case "peer-fingerprint": tls.put("peer_fingerprint",new JSONArray().put(value)); break;
                case "tls-version-min": tls.put("version_min",value); break;
                case "auth-user-pass":
                    if (!value.isEmpty() && !value.equals("[inline]")) throw new IllegalArgumentException("external-credentials");
                    needsCredentials = true;
                    break;
                case "comp-lzo": node.put("compression_lzo", first(value,"adaptive")); break;
                case "compress": node.put("compression",first(value,"stub")); break;
                case "mssfix":
                    if (!value.isEmpty()) node.put("mss_fix",positive(value,65535));
                    break;
                case "reneg-sec":
                    if (value.equals("0")) node.put("renegotiate_disabled",true);
                    else node.put("renegotiate_interval",positive(value,604800)+"s");
                    break;
                case "ca": case "cert": case "key": case "tls-auth": case "tls-crypt": case "tls-crypt-v2":
                    if (!value.equals("[inline]")) throw new IllegalArgumentException("external-file");
                    break;
                case "dev":
                    if (!value.startsWith("tun")) throw new IllegalArgumentException("unsupported-device");
                    break;
                case "up": case "down": case "route-up": case "route-pre-down": case "ipchange": case "plugin":
                case "script-security": case "management": case "config": case "askpass": case "secret":
                case "pkcs12": case "http-proxy": case "socks-proxy": case "setenv":
                    throw new IllegalArgumentException("unsupported-directive");
                default:
                    if (key.startsWith("<")) throw new IllegalArgumentException("unsupported-block");
            }
        }
        if (!block.isEmpty() || remotes.length()==0) throw new IllegalArgumentException("profile-format");
        if (!inline.containsKey("ca") && !tls.has("peer_fingerprint")) throw new IllegalArgumentException("missing-ca");
        optional(tls,"certificate",inline.get("ca"));
        optional(tls,"client_certificate",inline.get("cert"));
        optional(tls,"client_key",inline.get("key"));
        for (String wrapper : new String[]{"tls-auth","tls-crypt","tls-crypt-v2"}) {
            if (!inline.containsKey(wrapper)) continue;
            JSONObject control = new JSONObject().put("type",wrapper.replace('-','_')).put("key",inline.get(wrapper));
            if (wrapper.equals("tls-auth")) control.put("direction","client");
            tls.put("control_wrap",control);
            break;
        }
        if (needsCredentials || inline.containsKey("auth-user-pass")) {
            String[] identity = required(inline.get("auth-user-pass"),"auth-user-pass").split("\\R",2);
            if (identity.length != 2) throw new IllegalArgumentException("missing-credentials");
            node.put("username",identity[0]).put("password",identity[1]);
        }
        return node.put("servers",remotes).put("tls",tls);
    }

    private static String openVpnNetwork(String transport) {
        String mode = transport.replace("-client","");
        if (!mode.matches("(tcp|udp)[46]?")) throw new IllegalArgumentException("transport");
        return mode;
    }

    static String configuration(JSONObject outbound, int mixedPort, String user, String password, boolean vpn) throws Exception {
        return configuration(outbound,mixedPort,user,password,vpn,"",null);
    }

    static String configuration(JSONObject outbound,int mixedPort,String user,String password,boolean vpn,String resolver,Relay relay) throws Exception {
        outbound=new JSONObject(outbound.toString());
        JSONObject config = new JSONObject().put("log",new JSONObject().put("disabled",true));
        JSONArray inbounds = new JSONArray();
        if (vpn) {
            inbounds.put(new JSONObject().put("type","tun").put("tag","naghola-tun")
                    .put("address", new JSONArray().put("172.29.52.1/30").put("fd73:6e61:6768::1/126"))
                    .put("mtu", 1280).put("auto_route", false).put("stack","gvisor"));
        } else {
            inbounds.put(new JSONObject().put("type","mixed").put("listen","127.0.0.1").put("listen_port", mixedPort)
                    .put("users",new JSONArray().put(new JSONObject().put("username",user).put("password",password))));
        }
        config.put("inbounds",inbounds);
        String kind = outbound.getString("type");
        JSONArray outbounds=new JSONArray();
        boolean endpoint=Set.of("wireguard","openvpn-client","openconnect").contains(kind);
        if(relay!=null) {
            JSONObject hop=server(relay.socks?"socks":"http",relay.host,relay.port).put("tag","naghola-egress")
                    .put("username",relay.username).put("password",relay.password);
            if(relay.socks)hop.put("version","5");
            outbounds.put(hop);
            outbound.put("detour","naghola-egress");
        }
        if(endpoint) config.put("endpoints",new JSONArray().put(outbound));
        else outbounds.put(outbound);
        if(outbounds.length()>0)config.put("outbounds",outbounds);
        JSONObject bootstrap = new JSONObject().put("type","local").put("tag","bootstrap");
        JSONObject remote = new JSONObject().put("type","https").put("tag","tunnel-dns").put("server","1.1.1.1").put("detour",TAG);
        if(resolver!=null&&!resolver.isEmpty()){
            URI url=DnsProfiles.endpoint(resolver);
            remote.put("server",url.getHost()).put("server_port",url.getPort()>0?url.getPort():443)
                    .put("path",url.getPath().isEmpty()?"/dns-query":url.getPath())
                    .put("tls",new JSONObject().put("server_name",url.getHost()));
        }
        config.put("dns",new JSONObject().put("servers",new JSONArray().put(bootstrap).put(remote)).put("final","tunnel-dns"));
        JSONArray rules = new JSONArray().put(new JSONObject().put("action","sniff"))
                .put(new JSONObject().put("protocol","dns").put("action","hijack-dns"));
        config.put("route",new JSONObject().put("rules",rules).put("final",TAG).put("auto_detect_interface",vpn).put("default_domain_resolver","bootstrap"));
        return config.toString();
    }

    private static JSONObject server(String kind,String host,int port) throws Exception {
        return new JSONObject().put("type",kind).put("tag",TAG).put("server",ProxyEntry.hostName(host))
                .put("server_port",positive(Integer.toString(port),65535));
    }

    private static JSONObject tls(Uri link, String host) throws Exception {
        JSONObject tls = new JSONObject().put("enabled",true).put("server_name",first(param(link,"sni","peer","serverName"),host));
        String alpn = param(link,"alpn");
        if (!alpn.isEmpty()) tls.put("alpn",array(alpn));
        String fingerprint = param(link,"fp","fingerprint");
        if (!fingerprint.isEmpty()) tls.put("utls",new JSONObject().put("enabled",true).put("fingerprint",fingerprint));
        return tls;
    }

    private static void optionalTransport(JSONObject outbound,String type,String path,String host,String service,String header) throws Exception {
        if (type.isEmpty() || type.equals("tcp") || type.equals("raw") || type.equals("none")) {
            if (!header.matches("|none")) throw new IllegalArgumentException("unsupported-tcp-header");
            return;
        }
        JSONObject options;
        switch (type.toLowerCase(Locale.ROOT)) {
            case "ws":
            case "httpupgrade":
                options = new JSONObject().put("type",type).put("path",first(path,"/"));
                if (!host.isEmpty()) {
                    if (type.equals("httpupgrade")) options.put("host",host);
                    else options.put("headers",new JSONObject().put("Host",host));
                }
                break;
            case "grpc":
                options = new JSONObject().put("type","grpc").put("service_name",service);
                break;
            case "http":
            case "h2":
                options = new JSONObject().put("type","http").put("path",first(path,"/"));
                if (!host.isEmpty()) options.put("host",array(host));
                break;
            case "quic": options = new JSONObject().put("type","quic"); break;
            default: throw new IllegalArgumentException("unsupported-transport");
        }
        outbound.put("transport",options);
    }

    private static JSONArray array(String input) {
        JSONArray array=new JSONArray();
        for (String field : input.split(",")) if (!field.trim().isEmpty()) array.put(field.trim());
        return array;
    }

    private static String decoded(String base64) {
        String content = Uri.decode(base64).replace('-', '+').replace('_', '/');
        return new String(Base64.getDecoder().decode(content), StandardCharsets.UTF_8);
    }

    private static String param(Uri query,String... names) {
        for (String name : names) {
            String value=query.getQueryParameter(name);
            if (value!=null&&!value.isEmpty()) return value;
        }
        return "";
    }

    private static void optional(JSONObject object,String key,String value) throws Exception {
        if (value!=null&&!value.isEmpty()) object.put(key,value);
    }

    private static String first(String value,String fallback) { return value==null||value.isEmpty()?fallback:value; }

    private static String required(String value,String field) {
        if (value==null||value.isEmpty()) throw new IllegalArgumentException("missing-"+field);
        return value;
    }

    private static int positive(String value,int max) {
        int result = Integer.parseInt(value);
        if (result<1||result>max) throw new IllegalArgumentException("range");
        return result;
    }
}
