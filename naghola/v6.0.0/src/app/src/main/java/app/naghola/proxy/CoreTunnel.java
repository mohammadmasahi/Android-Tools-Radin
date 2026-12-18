package app.naghola.proxy;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class CoreTunnel extends VpnService {
    static final String STATUS = "app.naghola.proxy.CORE_STATUS";
    static final String PERMISSION = "app.naghola.proxy.CORE_EVENTS";
    private static final String STOP = "app.naghola.proxy.CORE_STOP";
    private static final String CHANNEL = "naghola.core";
    private static final int NOTICE = 226;
    private static CoreTunnel instance;
    private static CoreBridge loaded;
    private static String loadedVersion;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile NetworkScope io;
    private volatile ParcelFileDescriptor tun;
    private volatile boolean stopping;
    private volatile boolean working;
    private boolean connected;
    private boolean finished;
    private Thread worker;
    private final Runnable timeout = () -> {
        if (working) cancel();
    };

    static final class State {
        final String phase, message;
        State(String phase, String message) { this.phase = phase; this.message = message; }

        boolean active() { return "connecting".equals(phase) || "test".equals(phase) || "active".equals(phase); }
    }

    static State state(Context context) {
        try {
            JSONObject saved = new JSONObject(new String(statusFile(context).readFully(), StandardCharsets.UTF_8));
            int pid = saved.optInt("pid");
            String phase = saved.getString("phase");
            if (pid != 0 && !new File("/proc/" + pid).isDirectory()) {
                return new State("idle", "هسته آمادهٔ اتصال است.");
            }
            return new State(phase, saved.getString("message"));
        } catch (Exception absent) { return new State("idle", "هسته آمادهٔ اتصال است."); }
    }

    static void run(Context context, JSONObject outbound, boolean connect, boolean speed) {
        run(context,outbound,connect,speed,"",null);
    }

    static void run(Context context,JSONObject outbound,boolean connect,boolean speed,String entry,String testDns) {
        Intent work = new Intent(context, CoreTunnel.class).putExtra("node", outbound.toString())
                .putExtra("connect", connect).putExtra("speed", speed).putExtra("entry",entry).putExtra("dns",testDns);
        context.startForegroundService(work);
    }

    static void stop(Context context) { context.startService(new Intent(context, CoreTunnel.class).setAction(STOP)); }

    private static AtomicFile statusFile(Context context) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), "core-status"));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        if (STOP.equals(intent.getAction())) { cancel(); return START_NOT_STICKY; }
        if (working || connected || stopping) return START_NOT_STICKY;
        instance = this;
        boolean connect = intent.getBooleanExtra("connect", false);
        boolean speed = intent.getBooleanExtra("speed", false);
        String profile = intent.getStringExtra("node");
        promote("هسته در حال آماده‌سازی است.");
        if (profile == null || profile.length() > 355_000) {
            finish("error", "اندازه یا قالب پیکربندی قابل استفاده نیست.");
            return START_NOT_STICKY;
        }
        working = true;
        emit(connect ? "connecting" : "test", connect ? "در حال آزمایش مسیر پیش از اتصال…" : "در حال آزمون واقعی کانفیگ…");
        String identity=intent.getStringExtra("entry");
        String resolver=intent.getStringExtra("dns");
        worker = NetworkScope.threads("naghola-core").newThread(() -> operate(profile, connect, speed,identity,resolver));
        worker.start();
        main.postDelayed(timeout, 55_000);
        return START_NOT_STICKY;
    }

    private void operate(String profile, boolean connect, boolean speed,String identity,String override) {
        String failure = "آزمون HTTPS از داخل تونل کامل نشد. شبکه یا کانفیگ را بررسی کنید.";
        boolean keep = false;
        try (NetworkScope clients = new NetworkScope()) {
            io = clients;
            var settings=getSharedPreferences("naghola",MODE_PRIVATE);
            String connectionDns=settings.getString("dnsConnection","");
            String probeDns=override==null?settings.getString("dnsProbe",""):override;
            Relay upstream=null;
            if(settings.getBoolean("exitEnabled",false)){
                upstream=new Relay(settings.getBoolean("exitSocks",true),settings.getString("exitHost",""),
                        settings.getInt("exitPort",1080),settings.getString("exitUser",""),SecureValues.get(this,"exitPassword",""));
            }
            stopIfNeeded();
            CoreFiles files = new CoreFiles(this);
            String current = files.installed();
            failure = "بارگذاری هسته انجام نشد. نصب هسته را در تنظیمات بررسی کنید.";
            if (loaded == null) { loaded = files.openBridge(); loadedVersion = current; }
            if (!current.equals(loadedVersion)) throw new IOException("reset-service");
            JSONObject node = new JSONObject(profile);
            int port;
            try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                port = free.getLocalPort();
            }
            String user = "naghola";
            String password = UUID.randomUUID().toString();
            String test = CoreProfiles.configuration(node,port,user,password,false,connect?connectionDns:probeDns,connect?upstream:null);
            failure = "این پیکربندی یا گونهٔ انتقال در هسته قابل اجرا نیست.";
            loaded.validate(test);
            loaded.start(test, hooks(false));
            stopIfNeeded();
            Relay path = new Relay(true, "127.0.0.1", port, user, password);
            failure = "آزمون HTTPS از داخل تونل کامل نشد. شبکه یا کانفیگ را بررسی کنید.";
            long start = System.nanoTime();
            byte[] result = clients.fetch("https://www.gstatic.com/generate_204", 0, 4500, path);
            if (result.length != 0) throw new IOException("probe");
            long milliseconds = ProxyProbe.elapsed(start);
            String details = "کانفیگ پاسخ داد.\nزمان درخواست HTTPS  " + left(milliseconds + " ms");
            String country=ExitRegions.observe(clients,null,path);
            if(!country.isEmpty()){
                new ExitRegions(this).save(identity,country);
                details+="\n"+ExitRegions.flag(country)+"  "+country;
            }
            if (speed) {
                try { details += "\nسرعت دریافت  " + left(SpeedTest.download(clients, null, path).replace("\n", "   ·   ")); }
                catch (Exception sample) { details += "\nدانلود نمونه کامل نشد."; }
            }
            loaded.close();
            if (!connect) {
                String ready = details;
                main.post(() -> finish("done", ready));
                return;
            }
            stopIfNeeded();
            failure = "اندروید نتوانست اتصال VPN را راه‌اندازی کند.";
            String tunnel = CoreProfiles.configuration(node,0,"","",true,connectionDns,upstream);
            loaded.validate(tunnel);
            loaded.start(tunnel, hooks(true));
            failure = "پس از فعال‌سازی VPN، درخواست آزمایشی به مقصد نرسید. اتصال بسته شد.";
            for (int attempt = 0; attempt < 20; attempt++) {
                stopIfNeeded();
                NetworkRoute pathNow = NetworkRoute.read(this, false);
                if (pathNow.network != null && pathNow.vpn && tun != null) {
                    clients.bind(pathNow.network);
                    clients.fetch("https://www.gstatic.com/generate_204", 0, 4500, null);
                    keep = true;
                    break;
                }
                Thread.sleep(200);
            }
            if (!keep) throw new IOException("vpn-unavailable");
            String state = "VPN متصل است.\nزمان پاسخ اولیه  " + left(milliseconds + " ms");
            main.post(() -> {
                if (stopping) { cancel(); return; }
                connected = true;
                working = false;
                main.removeCallbacks(timeout);
                emit("active", state);
            });
        } catch (Exception | LinkageError failed) {
            String message = stopping ? "اتصال یا آزمون متوقف شد." : failure;
            main.post(() -> finish(stopping ? "idle" : "error", message));
        } finally {
            io = null;
            if (!keep) releaseNative();
        }
    }

    private static String left(String value) { return "\u2066" + value + "\u2069"; }

    private CoreBridge.Hooks hooks(boolean vpn) {
        return new CoreBridge.Hooks() {
            @Override public Context context() { return CoreTunnel.this; }

            @Override public void protect(int descriptor) throws Exception {
                if (vpn && !CoreTunnel.this.protect(descriptor)) throw new IOException("vpn-protect-failed");
            }

            @Override public int tunnel(int mtu) throws Exception {
                stopIfNeeded();
                if (!vpn || prepare(CoreTunnel.this) != null) throw new IOException("vpn-not-authorized");
                ParcelFileDescriptor descriptor = new Builder().setSession("Naghola proxy")
                        .setMtu(mtu).setBlocking(false)
                        .addAddress("172.29.52.1", 30).addAddress("fd73:6e61:6768::1", 126)
                        .addRoute("0.0.0.0", 0).addRoute("::", 0)
                        .addDnsServer("172.29.52.2").addDnsServer("fd73:6e61:6768::2")
                        .establish();
                if (descriptor == null) throw new IOException("vpn-establish-failed");
                tun = descriptor;
                return descriptor.getFd();
            }
        };
    }

    private void stopIfNeeded() throws IOException {
        if (stopping || Thread.currentThread().isInterrupted()) throw new IOException("core-stopped");
    }

    @Override public void onRevoke() { main.post(this::cancel); }

    private void cancel() {
        if (stopping || finished) return;
        stopping = true;
        main.postDelayed(() -> finish("idle", "اتصال یا آزمون متوقف شد."), 3200);
        NetworkScope active = io;
        if (active != null) active.close();
        releaseTun();
        if (worker != null) worker.interrupt();
        if (!working) {
            NetworkScope.threads("naghola-core-stop").newThread(() -> {
                releaseNative();
                main.post(() -> finish("idle", "اتصال یا آزمون متوقف شد."));
            }).start();
        }
    }

    private void releaseTun() {
        ParcelFileDescriptor file = tun;
        tun = null;
        if (file != null) try { file.close(); } catch (IOException ignored) { }
    }

    private void releaseNative() {
        if (loaded != null) loaded.close();
        releaseTun();
    }

    private void finish(String phase, String text) {
        if (finished) return;
        finished = true;
        main.removeCallbacks(timeout);
        working = false;
        connected = false;
        if (stopping) { phase = "idle"; text = "اتصال یا آزمون متوقف شد."; }
        emit(phase, text);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        stopping = true;
        NetworkScope active = io;
        if (active != null) active.close();
        releaseTun();
        if (worker != null) worker.interrupt();
        instance = null;
        main.postDelayed(() -> {
            if (instance == null) android.os.Process.killProcess(android.os.Process.myPid());
        }, 400);
        super.onDestroy();
    }

    private void emit(String phase, String message) {
        try {
            AtomicFile atom = statusFile(this);
            JSONObject json = new JSONObject().put("phase", phase).put("message", message)
                    .put("pid", new State(phase,message).active() ? android.os.Process.myPid() : 0);
            FileOutputStream writer = atom.startWrite();
            try {
                writer.write(json.toString().getBytes(StandardCharsets.UTF_8));
                atom.finishWrite(writer);
            } catch (IOException failed) { atom.failWrite(writer); }
        } catch (Exception ignored) { }
        sendBroadcast(new Intent(STATUS).setPackage(getPackageName()), PERMISSION);
        if ("active".equals(phase)) getSystemService(NotificationManager.class).notify(NOTICE, notification("VPN متصل است."));
    }

    private void promote(String text) {
        NotificationManager notices = getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel(CHANNEL, "اتصال هسته", NotificationManager.IMPORTANCE_LOW));
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTICE, notification(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NOTICE, notification(text));
    }

    private Notification notification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 80, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 81, new Intent(this, CoreTunnel.class).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_scan)
                .setContentTitle("Naghola proxy").setContentText(text).setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "توقف", stop).build()).build();
    }
}
