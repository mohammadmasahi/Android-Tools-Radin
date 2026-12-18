package app.naghola.proxy;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

public final class RecentExpiry extends BroadcastReceiver {
    private static final long DELAY = 10 * 60_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Runnable pending;

    static void cancel(Context context) {
        if (pending != null) MAIN.removeCallbacks(pending);
        pending = null;
        prefs(context).edit().remove("deadline").remove("task").apply();
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        if (alarms != null) alarms.cancel(intent(context));
    }

    static void schedule(Context context, int task) {
        Context app = context.getApplicationContext();
        cancel(app);
        long deadline = SystemClock.elapsedRealtime() + DELAY;
        prefs(app).edit().putInt("task", task).putLong("deadline", deadline).apply();
        pending = () -> removeExpired(app);
        MAIN.postDelayed(pending, DELAY);
        AlarmManager alarms = app.getSystemService(AlarmManager.class);
        if (alarms != null) alarms.set(AlarmManager.ELAPSED_REALTIME, deadline, intent(app));
    }

    @Override public void onReceive(Context context, Intent intent) { removeExpired(context); }

    private static void removeExpired(Context context) {
        SharedPreferences data = prefs(context);
        long deadline = data.getLong("deadline", -1);
        if (deadline < 0 || SystemClock.elapsedRealtime() < deadline) return;
        int target = data.getInt("task", -1);
        cancel(context);
        ActivityManager app = context.getSystemService(ActivityManager.class);
        if (app == null) return;
        try {
            for (ActivityManager.AppTask task : app.getAppTasks()) {
                if (task.getTaskInfo().taskId == target) task.finishAndRemoveTask();
            }
        } catch (RuntimeException unavailable) {
            android.util.Log.w("Naghola", "Recent task no longer available", unavailable);
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("recent", Context.MODE_PRIVATE);
    }

    private static PendingIntent intent(Context context) {
        return PendingIntent.getBroadcast(context, 41, new Intent(context, RecentExpiry.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
