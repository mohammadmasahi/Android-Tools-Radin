package app.naghola.proxy;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class SourceBook {
    static final int GOAL = 400;
    private final Map<String, Set<String>> catalog = new HashMap<>();
    private final SharedPreferences observations;

    SourceBook(Context context) {
        observations = context.getSharedPreferences("sourceInventory", Context.MODE_PRIVATE);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open("source-types.tsv"), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                String[] parts = line.split("\t", 2);
                if (parts.length == 2) catalog.put(parts[0], new HashSet<>(Arrays.asList(parts[1].split("\\|"))));
            }
        } catch (IOException error) {
            android.util.Log.w("Naghola", "Could not read source inventory", error);
        }
    }

    static String key(ProxySources.Feed feed) { return feed.format + "\n" + feed.url; }

    Set<String> types(ProxySources.Feed feed) {
        HashSet<String> types = new HashSet<>();
        Set<String> recorded = catalog.get(feed.url);
        if (recorded != null) types.addAll(recorded);
        types.addAll(observations.getStringSet(key(feed), java.util.Collections.emptySet()));
        switch (feed.format) {
            case "CHANNEL": case "LINKS": case "MTJSON":
                if (types.isEmpty()) types.addAll(Arrays.asList("MTProto Classic", "MTProto Padded", "MTProto Fake TLS"));
                break;
            case "WGFILE": types.add("WireGuard"); break;
            case "OVPNFILE": case "VPNGATE": types.add("OpenVPN"); break;
            case "WEB": types.add("Web Proxy"); break;
            case "HTTP": types.add("HTTP Proxy"); break;
            case "HTTPS": types.add("HTTPS Proxy"); break;
            case "CONNECT": types.add("HTTP CONNECT"); break;
            default: if (SeasonEntry.knownType(feed.format)) types.add(feed.format);
        }
        return types;
    }

    void observe(ProxySources.Feed feed, List<SeasonEntry> rows) {
        if (rows.isEmpty()) return;
        String key = key(feed);
        Set<String> known = new HashSet<>(observations.getStringSet(key, java.util.Collections.emptySet()));
        boolean changed = false;
        for (SeasonEntry row : rows) changed |= known.add(row.type);
        if (changed) observations.edit().putStringSet(key, known).apply();
    }

    boolean relevant(ProxySources.Feed feed, Set<String> selected) {
        if (selected.isEmpty()) return false;
        Set<String> types = types(feed);
        if (types.isEmpty()) return true;
        for (String type : types) if (selected.contains(type)) return true;
        return false;
    }

    Map<String, Integer> counts(List<ProxySources.Feed> feeds) {
        Map<String, Set<String>> urls = new HashMap<>();
        for (ProxySources.Feed feed : feeds) {
            for (String type : types(feed)) urls.computeIfAbsent(type, key -> new HashSet<>()).add(feed.url);
        }
        Map<String, Integer> counts = new HashMap<>();
        for (Map.Entry<String, Set<String>> entry : urls.entrySet()) counts.put(entry.getKey(), entry.getValue().size());
        return counts;
    }
}
