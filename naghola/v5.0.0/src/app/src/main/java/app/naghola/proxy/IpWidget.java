package app.naghola.proxy;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

public final class IpWidget extends AppWidgetProvider {
    private static final String REFRESH = "app.naghola.proxy.REFRESH_WIDGET";

    @Override public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (!REFRESH.equals(intent.getAction())
                && !AppWidgetManager.ACTION_APPWIDGET_UPDATE.equals(intent.getAction())) return;
        PendingResult pending = goAsync();
        android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
        java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable finish = () -> { if (finished.compareAndSet(false, true)) pending.finish(); };
        ui.postDelayed(finish, 7500);
        IpStatus.refresh(context, result -> { ui.removeCallbacks(finish); finish.run(); });
    }

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        render(context, IpStatus.saved(context));
    }

    static void render(Context context, IpStatus.Snapshot data) {
        AppWidgetManager host = AppWidgetManager.getInstance(context);
        if (host == null) return;
        ComponentName widget = new ComponentName(context, IpWidget.class);
        int[] targets = host.getAppWidgetIds(widget);
        if (targets.length == 0) return;
        RemoteViews view = new RemoteViews(context.getPackageName(), R.layout.ip_widget);
        line(view, R.id.widget_v4_flag, R.id.widget_v4_value, "IPv4", data.ipv4, data.checked);
        line(view, R.id.widget_v6_flag, R.id.widget_v6_value, "IPv6", data.ipv6, data.checked);
        PendingIntent refresh = PendingIntent.getBroadcast(context, 42,
                new Intent(context, IpWidget.class).setAction(REFRESH),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        view.setOnClickPendingIntent(R.id.widget_root, refresh);
        host.updateAppWidget(targets, view);
    }
    private static void line(RemoteViews view, int flag, int value, String family,
                             IpStatus.Address address, boolean checked) {
        view.setTextViewText(flag, address.flag() + "  " + family);
        view.setTextViewText(value, address.ip.isEmpty() ? (checked ? "دریافت نشد" : "لمس برای بررسی")
                : address.ip + (address.current ? "" : " *"));
        view.setContentDescription(value, family + " " + (address.ip.isEmpty() ? "دریافت نشد"
                : address.ip + (address.current ? "" : " · آخرین مقدار ذخیره‌شده")));
    }
}
