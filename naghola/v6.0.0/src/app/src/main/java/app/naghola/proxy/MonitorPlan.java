package app.naghola.proxy;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class MonitorPlan {
    static final List<Route> ROUTES = routes();
    static final String BASELINE = "monitor-input.jsonl";

    static final class Route {
        final boolean vpn;
        final int radio; // Zero represents Wi-Fi.
        final int slot;
        final NetworkRoute.Carrier carrier;

        Route(boolean vpn, int radio, int slot) {
            this(vpn, radio, slot, NetworkRoute.Carrier.ANY);
        }

        Route(boolean vpn, int radio, int slot, NetworkRoute.Carrier carrier) {
            this.vpn = vpn;
            this.radio = radio;
            this.slot = slot;
            this.carrier = carrier;
        }

        boolean mobile() { return radio != 0; }

        String key() {
            String network = mobile() ? "cell-" + radio + "g-" + slot : "wifi";
            if (mobile() && carrier != NetworkRoute.Carrier.ANY) {
                network += "-" + carrier.name().toLowerCase(java.util.Locale.ROOT);
            }
            return network + (vpn ? "-vpn" : "-direct");
        }

        String label() {
            return (mobile() ? ltr(radio + "G") + " · سلول " + slot : ltr("Wi‑Fi"))
                    + (mobile() && carrier != NetworkRoute.Carrier.ANY ? " · " + carrier.label : "")
                    + (vpn ? " · با " : " · بدون ") + ltr("VPN");
        }

        String checkpoint() { return "monitor-" + key() + ".jsonl"; }

        String mismatch(NetworkRoute actual) {
            if (actual.network == null) return "ابتدا اینترنت را وصل کنید.";
            if (actual.vpn != vpn) return vpn ? "برای این مرحله VPN را روشن کنید." : "برای این مرحله VPN را خاموش کنید.";
            if (actual.transport != (mobile() ? NetworkRoute.Transport.MOBILE : NetworkRoute.Transport.WIFI)) {
                return mobile() ? "Wi‑Fi را خاموش و نت خط را وصل کنید."
                        : "برای این مرحله Wi‑Fi را وصل کنید. اگر مسیر VPN مبهم است نت خط را خاموش کنید.";
            }
            if (mobile() && carrier != NetworkRoute.Carrier.ANY && actual.carrier != carrier) {
                return "منتظر نت " + carrier.label + " در گوشی.";
            }
            if (mobile() && actual.radio != radio) return "در تنظیمات گوشی، شبکهٔ " + radio + "G را انتخاب کنید و دوباره بررسی کنید.";
            if (mobile() && actual.cell.isEmpty()) return "شناسهٔ تازهٔ سلول در دسترس نیست. مجوزها و تنظیمات مکان را بررسی کنید.";
            return "";
        }
    }

    private static String ltr(String value) { return "\u2066" + value + "\u2069"; }

    static List<Route> selected(int vpnMode, int radioMode, NetworkRoute.Carrier carrier, boolean wifi) {
        List<Route> routes = new ArrayList<>();
        NetworkRoute.Carrier[] carriers = carrier == NetworkRoute.Carrier.ANY
                ? new NetworkRoute.Carrier[]{NetworkRoute.Carrier.IRANCELL, NetworkRoute.Carrier.MCI,
                    NetworkRoute.Carrier.RIGHTEL, NetworkRoute.Carrier.OTHER}
                : new NetworkRoute.Carrier[]{carrier};
        for (Route route : ROUTES) {
            if ((vpnMode == 1 && !route.vpn) || (vpnMode == 2 && route.vpn)) continue;
            if (!route.mobile()) {
                if (wifi) routes.add(route);
                continue;
            }
            if (radioMode == 3 || (radioMode == 1 && route.radio != 4) || (radioMode == 2 && route.radio != 3)) continue;
            for (NetworkRoute.Carrier item : carriers) routes.add(new Route(route.vpn, route.radio, route.slot, item));
        }
        return routes;
    }

    private final SharedPreferences preferences;

    MonitorPlan(Context context) {
        preferences = context.getSharedPreferences("monitor", Context.MODE_PRIVATE);
    }

    static List<Route> routes() {
        List<Route> result = new ArrayList<>();
        for (boolean vpn : new boolean[]{true, false}) {
            result.add(new Route(vpn, 0, 0));
            for (int radio : new int[]{4, 3}) for (int slot = 1; slot <= 3; slot++) {
                result.add(new Route(vpn, radio, slot));
            }
        }
        return Collections.unmodifiableList(result);
    }

    synchronized String id() { return preferences.getString("id", ""); }

    synchronized String selection() { return preferences.getString("selection", ""); }

    synchronized void start(String id, String signature) {
        preferences.edit().putString("id", id).putString("routes", "{}").putString("selection", signature).apply();
    }

    static String signature(List<ProxySources.Feed> feeds, java.util.Set<String> types) {
        java.util.SortedSet<String> sources = new java.util.TreeSet<>();
        for (ProxySources.Feed feed : feeds) sources.add(SourceBook.key(feed));
        try {
            java.security.MessageDigest hash = java.security.MessageDigest.getInstance("SHA-256");
            for (String item : sources) {
                hash.update(item.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                hash.update((byte) 0);
            }
            hash.update((byte) 0);
            for (String type : new java.util.TreeSet<>(types)) {
                hash.update(type.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                hash.update((byte) 0);
            }
            return ProxyEntry.hex(hash.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    synchronized String status(Route route) {
        JSONObject result = values().optJSONObject(route.key());
        return result == null ? "" : result.optString("state");
    }

    synchronized String checkCell(Route route, String cell) {
        if (!route.mobile()) return "";
        JSONObject actual = values();
        for (Route variant : ROUTES) {
            if (variant.radio != route.radio) continue;
            Route other = new Route(variant.vpn, variant.radio, variant.slot, route.carrier);
            JSONObject existing = actual.optJSONObject(other.key());
            if (existing == null || "skipped".equals(existing.optString("state"))) continue;
            String recorded = existing.optString("cell");
            if (recorded.isEmpty()) continue;
            if (other.slot != route.slot && recorded.equals(cell)) {
                return "این سلول قبلاً در شمارهٔ " + other.slot + " ثبت شده است. به سلول دیگری وصل شوید.";
            }
            if (other.slot == route.slot && !recorded.equals(cell)) {
                return "برای مقایسهٔ این شماره، به همان سلولی برگردید که در مسیر دیگر ثبت شد.";
            }
        }
        return "";
    }

    synchronized void mark(Route route, String state, String cell) {
        JSONObject actual = values();
        try {
            actual.put(route.key(), new JSONObject().put("state", state).put("cell", cell));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        preferences.edit().putString("routes", actual.toString()).apply();
    }

    private JSONObject values() {
        try { return new JSONObject(preferences.getString("routes", "{}")); }
        catch (JSONException invalid) { return new JSONObject(); }
    }
}
