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
        IpStatus.refresh(context, result -> pending.finish());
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
        view.setTextViewText(R.id.widget_flag, data.flag() + "  " + (data.ip.isEmpty() ? "Naghola IP"
                : data.version + (data.country.isEmpty() ? "" : "  ·  " + data.country)));
        view.setTextViewText(R.id.widget_ip, data.ip.isEmpty() ? "IP در دسترس نیست" : data.ip);
        view.setTextViewText(R.id.widget_route, data.actual ? data.route : "برای تازه‌سازی لمس کنید");
        PendingIntent refresh = PendingIntent.getBroadcast(context, 42,
                new Intent(context, IpWidget.class).setAction(REFRESH),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        view.setOnClickPendingIntent(R.id.widget_root, refresh);
        host.updateAppWidget(targets, view);
    }
}
