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
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Consumer<Snapshot>> callbacks = new ArrayList<>();
    private static Observation active;

    static final class Address {
        final String ip, country;
        final boolean current;

        Address(String ip, String country, boolean current) {
            this.ip = ip;
            this.country = country;
            this.current = current;
        }

        String flag() {
            if (!country.matches("[A-Z]{2}")) return "🌐";
            return new String(Character.toChars(0x1F1E6 + country.charAt(0) - 'A'))
                    + new String(Character.toChars(0x1F1E6 + country.charAt(1) - 'A'));
        }
    }

    static final class Snapshot {
        final Address ipv4, ipv6;
        final boolean checked;

        Snapshot(Address ipv4, Address ipv6, boolean checked) {
            this.ipv4 = ipv4;
            this.ipv6 = ipv6;
            this.checked = checked;
        }
    }

    private static final class Observation {
        final NetworkRoute route;
        final NetworkScope io = new NetworkScope();
        final Address[] values = new Address[2];
        int remaining = 2;

        Observation(NetworkRoute route) { this.route = route; }
    }

    static String validate(String address, boolean v6) throws Exception {
        if (!address.matches("[0-9a-fA-F:.]{3,45}") || (v6 ? !address.contains(":") : !address.contains("."))) {
            throw new IllegalArgumentException("Invalid address");
        }
        InetAddress ip = InetAddress.getByName(address);
        if (!NetworkScope.publicAddress(ip) || (ip.getAddress().length == 16) != v6) {
            throw new IllegalArgumentException("Wrong address family");
        }
        return address.toLowerCase(Locale.ROOT);
    }

    static Snapshot saved(Context c) {
        SharedPreferences data = c.getSharedPreferences("ipStatus", Context.MODE_PRIVATE);
        return new Snapshot(saved(data, "IPv4"), saved(data, "IPv6"), false);
    }

    private static Address saved(SharedPreferences data, String version) {
        boolean legacy = version.equals(data.getString("version", ""));
        return new Address(data.getString(version, legacy ? data.getString("ip", "") : ""),
                data.getString(version + "country", legacy ? data.getString("country", "") : ""), false);
    }

    // Called on the main thread by the activity and widget.
    static void refresh(Context context, Consumer<Snapshot> callback) {
        Context app = context.getApplicationContext();
        NetworkRoute current = NetworkRoute.read(app, false);
        if (callback != null) callbacks.add(callback);
        if (active != null && active.route.unchanged(current, false)) return;
        if (active != null) active.io.close();
        Observation job = new Observation(current);
        active = job;
        if (current.network == null) {
            finish(app, job);
            return;
        }
        job.io.bind(current.network);
        MAIN.postDelayed(() -> finish(app, job), 6000);
        for (int i = 0; i < 2; i++) {
            int family = i;
            NetworkScope.threads("naghola-ip").newThread(() -> observe(app, job, family)).start();
        }
    }

    private static void observe(Context context, Observation job, int family) {
        Address result = null;
        try {
            String host = family == 0 ? "api.ipify.org" : "api6.ipify.org";
            String ip = validate(new JSONObject(job.io.text("https://" + host + "/?format=json",
                    4096, 1250, null)).optString("ip"), family == 1);
            result = new Address(ip, "", true);
            Address detected = result;
            MAIN.post(() -> job.values[family] = detected);
            String country = new JSONObject(job.io.text("https://api.country.is/" + ip, 4096, 1100, null))
                    .optString("country").toUpperCase(Locale.ROOT);
            if (country.matches("[A-Z]{2}")) result = new Address(ip, country, true);
        } catch (Exception unavailable) {
            // A country lookup failure leaves the measured address usable.
        }
        Address completed = result;
        MAIN.post(() -> {
            job.values[family] = completed;
            if (--job.remaining == 0) finish(context, job);
        });
    }

    private static void finish(Context context, Observation job) {
        if (active != job) return;
        job.io.close();
        active = null;
        Snapshot current;
        if (job.route.unchanged(NetworkRoute.read(context, false), false)) {
            SharedPreferences.Editor edit = context.getSharedPreferences("ipStatus", Context.MODE_PRIVATE).edit();
            for (int i = 0; i < 2; i++) {
                String family = i == 0 ? "IPv4" : "IPv6";
                Address address = job.values[i];
                if (address != null) {
                    edit.putString(family, address.ip);
                    edit.putString(family + "country", address.country);
                }
            }
            edit.apply();
            Address unavailable = new Address("", "", false);
            current = new Snapshot(job.values[0] == null ? unavailable : job.values[0],
                    job.values[1] == null ? unavailable : job.values[1], true);
        } else current = saved(context);
        IpWidget.render(context, current);
        List<Consumer<Snapshot>> done = new ArrayList<>(callbacks);
        callbacks.clear();
        for (Consumer<Snapshot> callback : done) callback.accept(current);
    }
}
