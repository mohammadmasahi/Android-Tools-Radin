package app.naghola.proxy;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

public final class ScanService extends Service {
    static final String STOP = "app.naghola.proxy.STOP_SCAN";
    private static final int ACTIVE = 210;
    private static final int FINISHED = 211;
    private android.os.PowerManager.WakeLock wakeLock;
    private static final String WORK = "naghola.scan";
    private static final String RESULT = "naghola.result";

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(WORK, "پویش پروکسی", NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(RESULT, "نتیجهٔ پویش", NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        ScanEngine engine = ScanEngine.get(this);
        if (intent != null && STOP.equals(intent.getAction())) {
            engine.stop();
            if (!engine.running()) stopSelf();
        } else if (!engine.attach(this)) {
            // A stop requested during launch still needs to complete Android's promotion handshake.
            try {
                startForeground(ACTIVE, notification(WORK, "پویش متوقف شد.", 0, 0, true),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } catch (RuntimeException ignored) { }
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    void enterForeground(ScanEngine.State state, boolean location, boolean awake) {
        if(awake && wakeLock==null) {
            android.os.PowerManager power=getSystemService(android.os.PowerManager.class);
            if(power!=null){
                wakeLock=power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"Naghola:survey");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(4*60*60*1000L);
            }
        }
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
        if (location) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        startForeground(ACTIVE, notification(WORK, state.message, state.done, state.total, true), type);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(FINISHED);
    }

    void progress(ScanEngine.State state) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(ACTIVE,
                notification(WORK, summary(state), state.done, state.total, true));
    }

    private String summary(ScanEngine.State state){
        String eta=ScanEngine.get(this).eta();
        return eta.isEmpty()?state.message:state.message+" · "+eta;
    }

    void end(String message) {
        stopForeground(STOP_FOREGROUND_REMOVE);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null && !message.isEmpty() && (Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED)) {
            manager.notify(FINISHED, notification(RESULT, message, 0, 0, false));
        }
        stopSelf();
    }

    @Override public void onTimeout(int startId, int fgsType) {
        ScanEngine engine = ScanEngine.get(this);
        engine.interrupted(this, "زمان اجرای پس‌زمینهٔ اندروید تمام شد. بخش ذخیره‌شده قابل ادامه است.");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf(startId);
    }

    @Override public void onDestroy() {
        if(wakeLock!=null && wakeLock.isHeld())wakeLock.release();
        ScanEngine.get(this).interrupted(this, "اندروید اجرای پس‌زمینه را متوقف کرد.");
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private Notification notification(String channel, String message, int done, int total, boolean active) {
        PendingIntent open = PendingIntent.getActivity(this, 21,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder result = new Notification.Builder(this, channel)
                .setSmallIcon(R.drawable.ic_scan)
                .setContentTitle("Naghola proxy").setContentText(message).setContentIntent(open)
                .setStyle(new Notification.BigTextStyle().bigText(message)).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(active).setAutoCancel(!active);
        if (active) {
            PendingIntent stop = PendingIntent.getService(this, 22, new Intent(this, ScanService.class).setAction(STOP),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            result.addAction(new Notification.Action.Builder(null, "توقف", stop).build());
            result.setProgress(total, Math.min(done, total), total <= 0);
        }
        return result.build();
    }
}
