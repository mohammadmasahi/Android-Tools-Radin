package app.naghola.proxy;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class EndpointFilter {
    private static final Object LOCK = new Object();
    private final SharedPreferences preferences;
    private volatile Set<String> blockedCache;

    EndpointFilter(Context context) {
        preferences = context.getSharedPreferences("endpoints", Context.MODE_PRIVATE);
    }

    static String key(SeasonEntry row) {
        if (row.host.isEmpty()) return "";
        if (row.proxy != null && row.proxy.kind == ProxyEntry.Kind.WEB) return "WEB|" + row.payload;
        String transport = row.proxy == null ? row.type + (row.tcp ? "/TCP" : "/UDP") : row.proxy.kind.name();
        return transport + "  " + row.endpoint();
    }

    Set<String> blocked() {
        Set<String> known = blockedCache;
        if (known != null) return known;
        synchronized (LOCK) {
            if (blockedCache != null) return blockedCache;
            JSONObject saved = read();
            Set<String> result = new HashSet<>();
            for (java.util.Iterator<String> it = saved.keys(); it.hasNext();) {
                String id = it.next();
                JSONObject value = saved.optJSONObject(id);
                if (value != null && value.optInt("count") >= 2) result.add(id);
            }
            blockedCache = Collections.unmodifiableSet(result);
            return blockedCache;
        }
    }

    void apply(Season season) {
        if (!season.complete) return;
        Map<String, Boolean> outcomes = new HashMap<>();
        for (SeasonEntry row : season.rows) {
            String id = key(row);
            if (id.isEmpty()) continue;
            if (row.reachable()) outcomes.put(id, true);
            else if (row.direct == SeasonEntry.FAILED &&
                    (!season.withRelay || row.via == SeasonEntry.FAILED || row.via == SeasonEntry.UNSUPPORTED)) {
                outcomes.putIfAbsent(id, false);
            }
        }
        synchronized (LOCK) {
            JSONObject saved = read();
            for (Map.Entry<String, Boolean> result : outcomes.entrySet()) {
                String id = result.getKey();
                if (result.getValue()) {
                    saved.remove(id);
                    continue;
                }
                JSONObject old = saved.optJSONObject(id);
                if (old != null && season.id.equals(old.optString("run"))) continue;
                int count = Math.min(2, 1 + (old == null ? 0 : old.optInt("count")));
                try {
                    saved.put(id, new JSONObject().put("count", count).put("run", season.id));
                } catch (JSONException impossible) {
                    throw new IllegalStateException(impossible);
                }
            }
            persist(saved);
        }
    }

    void compare(Season direct,Season viaVpn) {
        Set<String> passed=new HashSet<>();
        for(SeasonEntry row:viaVpn.rows)if(row.reachable()&&row.protocolChecked())passed.add(row.key());
        Set<String> filtered=new HashSet<>();
        Set<String> sound=new HashSet<>();
        for(SeasonEntry row:direct.rows) {
            if(row.direct==SeasonEntry.FAILED&&passed.contains(row.key()))filtered.add(key(row));
            if(row.direct>0&&row.protocolChecked())sound.add(key(row));
        }
        synchronized(LOCK) {
            preferences.edit().putStringSet("routeFiltered",filtered).putStringSet("routeSound",sound).apply();
        }
    }

    List<String> compared(boolean passed){
        List<String> result=new ArrayList<>(preferences.getStringSet(passed?"routeSound":"routeFiltered",Collections.emptySet()));
        Collections.sort(result);
        return result;
    }

    void restore(String key) {
        synchronized (LOCK) {
            JSONObject saved = read();
            saved.remove(key);
            persist(saved);
        }
    }

    List<String> list() {
        List<String> entries = new ArrayList<>(blocked());
        Collections.sort(entries);
        return entries;
    }

    private JSONObject read() {
        try { return new JSONObject(preferences.getString("observations", "{}")); }
        catch (JSONException invalid) { return new JSONObject(); }
    }

    private void persist(JSONObject value) {
        preferences.edit().putString("observations", value.toString()).apply();
        blockedCache = null;
    }
}
