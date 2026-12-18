package app.naghola.proxy;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;

final class ImportTargets {
    static final String V2RAY = "com.v2ray.ang";
    static final String HIDDIFY = "app.hiddify.com";

    static final class Target {
        final String label;
        final Intent action;
        Target(String label, Intent action) { this.label = label; this.action = action; }
    }

    static Intent telegram(ProxyEntry entry) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse("tg://" + entry.telegramPath() + entry.telegramQuery()));
    }

    static boolean apn(SeasonEntry entry) {
        return entry.proxy != null && entry.proxy.kind == ProxyEntry.Kind.HTTP
                && entry.proxy.user.isEmpty() && entry.proxy.password.isEmpty();
    }

    static List<Target> text(Context context, SeasonEntry item) {
        List<Target> choices = new ArrayList<>();
        if (!item.payload.matches("(?s)^(?:vless|vmess|ss|trojan|socks5?|wireguard|wg|hy2|hysteria2|tuic|anytls)://\\S+$")) {
            return choices;
        }
        Uri v2ray = new Uri.Builder().scheme("v2rayng").authority("install-config")
                .appendQueryParameter("url", Uri.encode(item.payload)).build();
        Intent direct = new Intent(Intent.ACTION_VIEW, v2ray).setPackage(V2RAY);
        offer(context, choices, "ورود مستقیم به v2rayNG", direct);
        Uri hiddify = new Uri.Builder().scheme("hiddify").authority("install-config")
                .appendQueryParameter("url", item.payload).build();
        offer(context, choices, "ورود مستقیم به Hiddify",
                new Intent(Intent.ACTION_VIEW, hiddify).setPackage(HIDDIFY));
        return choices;
    }

    static List<Target> file(Context context, SeasonEntry item, Uri file) {
        List<Target> choices = new ArrayList<>();
        switch (item.extension) {
            case "ovpn":
                fileTarget(context, choices, file, "OpenVPN Connect", "net.openvpn.openvpn",
                        "application/x-openvpn-profile", "application/octet-stream");
                fileTarget(context, choices, file, "OpenVPN for Android", "de.blinkt.openvpn",
                        "application/x-openvpn-profile", "application/octet-stream");
                break;
            case "conf":
                fileTarget(context, choices, file, "WireGuard", "com.wireguard.android",
                        "application/x-wireguard-profile", "application/octet-stream");
                break;
            case "yaml":
            case "yml":
                fileTarget(context, choices, file, "Hiddify", HIDDIFY, "application/yaml", "text/yaml");
                fileTarget(context, choices, file, "Clash Meta", "com.github.metacubex.clash.meta",
                        "application/yaml", "application/octet-stream");
                fileTarget(context, choices, file, "Clash", "com.github.kr328.clash",
                        "application/yaml", "application/octet-stream");
                break;
            default: break;
        }
        return choices;
    }

    private static void fileTarget(Context context, List<Target> choices, Uri file, String label,
                                   String packageName, String... mimeTypes) {
        for (String mime : mimeTypes) {
            Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(file, mime).setPackage(packageName)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("Config", file));
            if (offer(context, choices, label, intent)) return;
        }
    }

    static Intent launchClient(Context context, SeasonEntry entry) {
        String[] packages;
        if (entry.telegram()) packages = new String[]{"org.telegram.messenger", "org.telegram.messenger.web"};
        else if (entry.type.equals("WireGuard")) packages = new String[]{"com.wireguard.android", HIDDIFY};
        else if (entry.type.equals("OpenVPN")) packages = new String[]{"net.openvpn.openvpn", "de.blinkt.openvpn"};
        else if (entry.extension.equals("yaml")) packages = new String[]{"com.github.metacubex.clash.meta", "com.github.kr328.clash", HIDDIFY};
        else packages = new String[]{V2RAY, HIDDIFY};
        for (String id : packages) {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(id);
            if (launch != null) return launch;
        }
        return null;
    }

    private static boolean offer(Context context, List<Target> list, String label, Intent action) {
        if (context.getPackageManager().resolveActivity(action, PackageManager.MATCH_DEFAULT_ONLY) == null) return false;
        list.add(new Target(label, action));
        return true;
    }
}
