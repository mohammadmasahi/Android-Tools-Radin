package app.naghola.proxy;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

final class IpStatus {
    private static final String API = "https://ipwho.is/?fields=success,ip,type,country_code";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Consumer<Snapshot>> callbacks = new ArrayList<>();
    private static NetworkRoute requested;
    private static int generation;

    static final class Snapshot {
        final String ip, country, version, route;
        final boolean actual;

        Snapshot(String ip, String country, String version, String route, boolean actual) {
            this.ip = ip;
            this.country = country;
            this.version = version;
            this.route = route;
            this.actual = actual;
        }

        String flag() {
            if (!country.matches("[A-Z]{2}")) return "🌐";
            return new String(Character.toChars(0x1F1E6 + country.charAt(0) - 'A'))
                    + new String(Character.toChars(0x1F1E6 + country.charAt(1) - 'A'));
        }

        String line() {
            if (ip.isEmpty()) return "🌐  IP در دسترس نیست";
            return flag() + "  " + version + "  " + ip + "  ·  " + (actual ? route : "آخرین IP ثبت‌شده");
        }
    }

    static Snapshot parse(String json, String route) throws Exception {
        JSONObject data = new JSONObject(json);
        String address = data.optString("ip");
        if (!data.optBoolean("success") || !address.matches("[0-9a-fA-F:.]{3,45}") ||
                (!address.contains(".") && !address.contains(":"))) throw new IllegalArgumentException("Invalid address");
        InetAddress ip = InetAddress.getByName(address);
        if (!NetworkScope.publicAddress(ip)) throw new IllegalArgumentException("Non-public address");
        String code = data.optString("country_code").toUpperCase(Locale.ROOT);
        return new Snapshot(address, code.matches("[A-Z]{2}") ? code : "",
                ip.getAddress().length == 16 ? "IPv6" : "IPv4", route, true);
    }

    static Snapshot saved(Context c) {
        SharedPreferences data = c.getSharedPreferences("ipStatus", Context.MODE_PRIVATE);
        return new Snapshot(data.getString("ip", ""), data.getString("country", ""),
                data.getString("version", ""), data.getString("route", ""), false);
    }

    // Called on the main thread by the activity and widget receiver.
    static void refresh(Context context, Consumer<Snapshot> callback) {
        Context app = context.getApplicationContext();
        NetworkRoute current = NetworkRoute.read(app, false);
        if (callback != null) callbacks.add(callback);
        if (requested != null && requested.unchanged(current, false)) return;
        int token = ++generation;
        requested = current;
        if (current.network == null) {
            finish(app, token, null);
            return;
        }
        NetworkScope net = new NetworkScope();
        MAIN.postDelayed(() -> {
            if (token == generation && requested != null) {
                net.close();
                finish(app, token, null);
            }
        }, 7_500);
        NetworkScope.threads("naghola-ip").newThread(() -> {
            Snapshot result = null;
            try (NetworkScope io = net) {
                io.bind(current.network);
                result = parse(io.text(API, 4096, 1900, null), current.label());
                if (!current.unchanged(NetworkRoute.read(app, false), false)) result = null;
            } catch (Exception unavailable) {
                // The cached value remains labeled as the last observation.
            }
            Snapshot completed = result;
            MAIN.post(() -> finish(app, token, completed));
        }).start();
    }

    private static void finish(Context context, int token, Snapshot value) {
        if (token != generation || requested == null) return;
        requested = null;
        Snapshot current;
        if (value != null) {
            context.getSharedPreferences("ipStatus", Context.MODE_PRIVATE).edit()
                    .putString("ip", value.ip).putString("country", value.country)
                    .putString("version", value.version).putString("route", value.route).apply();
            current = value;
        } else current = saved(context);
        IpWidget.render(context, current);
        List<Consumer<Snapshot>> done = new ArrayList<>(callbacks);
        callbacks.clear();
        for (Consumer<Snapshot> callback : done) callback.accept(current);
    }
}
