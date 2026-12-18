package app.naghola.proxy;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ProxySources {
    private static final Pattern POST = Pattern.compile("data-post=\"[^\"/]+/(\\d+)\"");
    private static final Pattern POST_TIME = Pattern.compile("<time\\s+datetime=\"([^\"]+)\"");
    private static final Pattern TG_LINK = Pattern.compile(
            "(?:https?://(?:www\\.)?(?:t\\.me|telegram\\.me)/(?:proxy|socks)|tg://(?:proxy|socks))\\?[^\\s\"<>']+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ADDRESS = Pattern.compile(
            "^(?:(http|https|socks4a?|socks5h?)://)?(\\[[0-9a-f:.]+]|[a-z0-9.-]+):(\\d{1,5})$",
            Pattern.CASE_INSENSITIVE);

    static final class Feed {
        final boolean fallback;
        final String format;
        final String name;
        final String url;

        Feed(boolean fallback, String format, String name, String url) {
            this.fallback = fallback;
            this.format = format;
            this.name = name;
            this.url = url;
        }
    }

    static final class Page {
        final List<ProxyEntry> entries;
        final long before;

        Page(List<ProxyEntry> entries, long before) {
            this.entries = entries;
            this.before = before;
        }
    }

    static List<Feed> readCatalog(Reader catalog) throws IOException {
        List<Feed> feeds = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(catalog)) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] fields = line.split("\\|", 4);
                if (fields.length != 4 || (!fields[0].equals("primary") && !fields[0].equals("fallback"))
                        || !fields[3].startsWith("https://")) {
                    throw new IOException("Bad sources.tsv row: " + line);
                }
                feeds.add(new Feed(fields[0].equals("fallback"), fields[1], fields[2], fields[3]));
            }
        }
        return feeds;
    }

    static Page channel(String body, String source) {
        Matcher post = POST.matcher(body);
        int previousStart = -1;
        long earliest = Long.MAX_VALUE;
        List<ProxyEntry> entries = new ArrayList<>();
        while (post.find()) {
            if (previousStart >= 0) readPost(body.substring(previousStart, post.start()), source, entries);
            previousStart = post.start();
            earliest = Math.min(earliest, Long.parseLong(post.group(1)));
        }
        if (previousStart >= 0) readPost(body.substring(previousStart), source, entries);
        return new Page(entries, earliest == Long.MAX_VALUE ? 0 : earliest);
    }

    private static void readPost(String post, String source, List<ProxyEntry> entries) {
        Matcher time = POST_TIME.matcher(post);
        long timestamp = 0;
        if (time.find()) {
            try {
                timestamp = OffsetDateTime.parse(time.group(1)).toInstant().toEpochMilli();
            } catch (RuntimeException ignored) {
                // A malformed timestamp sorts after dated posts.
            }
        }
        entries.addAll(links(post, source, timestamp));
    }

    static List<ProxyEntry> links(String text, String source, long timestamp) {
        ArrayList<ProxyEntry> result = new ArrayList<>();
        // Some channels put already-escaped URLs inside HTML attributes or nested redirects.
        String decoded = text;
        for (int i = 0; i < 3; i++) {
            String pass = decoded.replace("&amp;", "&").replace("&#38;", "&").replace("&#x26;", "&");
            if (pass.equals(decoded)) break;
            decoded = pass;
        }
        Matcher matcher = TG_LINK.matcher(decoded);
        while (matcher.find()) {
            try {
                String link = matcher.group();
                int boundary = link.indexOf('?');
                Map<String, String> query = query(link.substring(boundary + 1));
                boolean mtproto = link.substring(0, boundary).toLowerCase(Locale.ROOT).endsWith("proxy");
                ProxyEntry.Kind kind = mtproto ? ProxyEntry.Kind.MTPROTO : ProxyEntry.Kind.SOCKS5;
                result.add(ProxyEntry.network(kind, query.getOrDefault("server", ""),
                        Integer.parseInt(query.getOrDefault("port", "")), query.getOrDefault("secret", ""),
                        query.getOrDefault("user", ""), query.getOrDefault("pass", ""), source, timestamp));
            } catch (IllegalArgumentException ignored) {
                // Public feeds can contain incomplete, malformed or application-specific links.
            }
        }
        return result;
    }

    private static Map<String, String> query(String encoded) {
        Map<String, String> values = new HashMap<>();
        for (String field : encoded.split("&")) {
            int equals = field.indexOf('=');
            if (equals > 0) {
                String value = field.substring(equals + 1).replace("+", "%2B");
                values.putIfAbsent(field.substring(0, equals), decode(value));
            }
        }
        return values;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static List<ProxyEntry> mtJson(String text, String source) throws JSONException {
        List<ProxyEntry> candidates = new ArrayList<>();
        JSONArray list = new JSONArray(text);
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null) continue;
            try {
                candidates.add(ProxyEntry.network(ProxyEntry.Kind.MTPROTO,
                        entry.optString("host", entry.optString("server")), entry.optInt("port"),
                        entry.optString("secret"), "", "", source, 0));
            } catch (IllegalArgumentException ignored) {
                // Continue reading the feed.
            }
        }
        return candidates;
    }

    static List<ProxyEntry> addresses(String body, String format, String source) {
        Map<String, ProxyEntry> candidates = new LinkedHashMap<>();
        for (String line : body.split("\\R")) {
            Matcher matcher = ADDRESS.matcher(line.trim());
            if (!matcher.matches()) continue;
            String scheme = matcher.group(1);
            if (scheme == null && format.equals("LIST")) continue;
            String name = scheme == null || format.equals("CONNECT") ? format : scheme.toUpperCase(Locale.ROOT);
            if (name.equals("SOCKS5H")) name = "SOCKS5";
            try {
                ProxyEntry entry = ProxyEntry.network(ProxyEntry.Kind.valueOf(name), matcher.group(2),
                        Integer.parseInt(matcher.group(3)), "", "", "", source, 0);
                candidates.putIfAbsent(entry.key(), entry);
            } catch (IllegalArgumentException ignored) {
                // Continue reading the feed.
            }
            if (candidates.size() == SeasonSources.LIMIT) break;
        }
        return new ArrayList<>(candidates.values());
    }

    static List<ProxyEntry> newest(List<ProxyEntry> entries, int limit) {
        List<ProxyEntry> ordered = new ArrayList<>(entries);
        // Telegram's public HTML lists posts oldest to newest. Within a tied timestamp, read bottom-up.
        java.util.Collections.reverse(ordered);
        ordered.sort(Comparator.comparingLong((ProxyEntry p) -> p.timestamp).reversed());
        Map<String, ProxyEntry> unique = new LinkedHashMap<>();
        for (ProxyEntry entry : ordered) {
            unique.putIfAbsent(entry.key(), entry);
            if (unique.size() == limit) break;
        }
        return new ArrayList<>(unique.values());
    }

    static boolean secureFeed(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                && uri.getRawUserInfo() == null && uri.getRawFragment() == null;
    }
}
