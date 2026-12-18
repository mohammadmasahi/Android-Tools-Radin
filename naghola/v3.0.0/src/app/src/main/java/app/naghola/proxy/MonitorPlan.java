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

        Route(boolean vpn, int radio, int slot) {
            this.vpn = vpn;
            this.radio = radio;
            this.slot = slot;
        }

        boolean mobile() { return radio != 0; }

        String key() {
            return (mobile() ? ("cell-" + radio + "g-" + slot) : "wifi") + (vpn ? "-vpn" : "-direct");
        }

        String label() {
            return (mobile() ? radio + "G · سلول " + slot : "Wi‑Fi") + (vpn ? " · با VPN" : " · بدون VPN");
        }

        String checkpoint() { return "monitor-" + key() + ".jsonl"; }

        String mismatch(NetworkRoute actual) {
            if (actual.network == null) return "ابتدا اینترنت را وصل کنید.";
            if (actual.vpn != vpn) return vpn ? "برای این مرحله VPN را روشن کنید." : "برای این مرحله VPN را خاموش کنید.";
            if (actual.transport != (mobile() ? NetworkRoute.Transport.MOBILE : NetworkRoute.Transport.WIFI)) {
                return mobile() ? "Wi‑Fi را خاموش و نت خط را وصل کنید."
                        : "برای این مرحله Wi‑Fi را وصل کنید. اگر مسیر VPN مبهم است نت خط را خاموش کنید.";
            }
            if (mobile() && actual.radio != radio) return "در تنظیمات گوشی، شبکهٔ " + radio + "G را انتخاب کنید و دوباره بررسی کنید.";
            if (mobile() && actual.cell.isEmpty()) return "شناسهٔ تازهٔ سلول در دسترس نیست. مجوزها و تنظیمات مکان را بررسی کنید.";
            return "";
        }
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

    synchronized void start(String id) {
        preferences.edit().putString("id", id).putString("routes", "{}").apply();
    }

    synchronized String status(Route route) {
        JSONObject result = values().optJSONObject(route.key());
        return result == null ? "" : result.optString("state");
    }

    synchronized String checkCell(Route route, String cell) {
        if (!route.mobile()) return "";
        JSONObject actual = values();
        for (Route other : ROUTES) {
            if (other.radio != route.radio) continue;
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
