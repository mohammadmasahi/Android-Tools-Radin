package app.naghola.proxy.nativecore;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import app.naghola.proxy.CoreBridge;
import go.Seq;
import io.nekohasekai.libbox.CommandServer;
import io.nekohasekai.libbox.CommandServerHandler;
import io.nekohasekai.libbox.InterfaceUpdateListener;
import io.nekohasekai.libbox.Libbox;
import io.nekohasekai.libbox.NetworkInterfaceIterator;
import io.nekohasekai.libbox.OverrideOptions;
import io.nekohasekai.libbox.PlatformInterface;
import io.nekohasekai.libbox.SetupOptions;
import io.nekohasekai.libbox.StringIterator;
import io.nekohasekai.libbox.SystemProxyStatus;
import io.nekohasekai.libbox.TunOptions;

import java.io.File;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class LibboxBridge implements CoreBridge {
    private CommandServer server;
    private ConnectivityManager manager;
    private ConnectivityManager.NetworkCallback monitor;

    @Override public void setup(Context context) throws Exception {
        Seq.setContext(context);
        SetupOptions options = new SetupOptions();
        File base = new File(context.getNoBackupFilesDir(), android.app.Application.getProcessName().endsWith(":core") ? "libbox" : "libbox-batch");
        if (!base.isDirectory() && !base.mkdirs()) throw new IllegalStateException("core-storage");
        options.setBasePath(base.getAbsolutePath());
        options.setWorkingPath(base.getAbsolutePath());
        options.setTempPath(context.getCacheDir().getAbsolutePath());
        options.setLogMaxLines(20);
        Libbox.setup(options);
    }

    @Override public String version() { return Libbox.version(); }

    @Override public void validate(String configuration) throws Exception { Libbox.checkConfig(configuration); }

    @Override public void start(String configuration, Hooks hooks) throws Exception {
        if (server != null) throw new IllegalStateException("core-running");
        manager = hooks.context().getSystemService(ConnectivityManager.class);
        ClassLoader loader = getClass().getClassLoader();
        PlatformInterface platform = (PlatformInterface) Proxy.newProxyInstance(loader, new Class[]{PlatformInterface.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "usePlatformAutoDetectInterfaceControl": return true;
                        case "autoDetectInterfaceControl": hooks.protect((Integer) args[0]); return null;
                        case "openTun": return hooks.tunnel(((TunOptions) args[0]).getMTU());
                        case "startDefaultInterfaceMonitor": startMonitor((InterfaceUpdateListener) args[0]); return null;
                        case "closeDefaultInterfaceMonitor": stopMonitor(); return null;
                        case "getInterfaces": return interfaces();
                        case "findConnectionOwner":
                            io.nekohasekai.libbox.ConnectionOwner owner = new io.nekohasekai.libbox.ConnectionOwner();
                            owner.setUserId(-1);
                            return owner;
                        case "usePlatformBridge":
                        case "usePlatformShell":
                        case "underNetworkExtension":
                        case "includeAllNetworks": return false;
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        case "toString": return "NagholaPlatform";
                        default: return null;
                    }
                });
        CommandServerHandler handler = (CommandServerHandler) Proxy.newProxyInstance(loader,
                new Class[]{CommandServerHandler.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getSystemProxyStatus": return new SystemProxyStatus();
                        case "connectSSHAgent": return -1;
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        case "toString": return "NagholaCommands";
                        default: return null;
                    }
                });
        server = Libbox.newCommandServer(handler, platform);
        try {
            server.start();
            server.startOrReloadService(configuration, new OverrideOptions());
        } catch (Exception error) {
            close();
            throw error;
        }
    }

    @Override public void close() {
        if (server != null) {
            try { server.closeService(); } catch (Exception ignored) { }
            server.close();
            server = null;
        }
        stopMonitor();
    }

    private synchronized void startMonitor(InterfaceUpdateListener listener) {
        stopMonitor();
        if (manager == null) return;
        monitor = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) { updateInterface(listener); }
            @Override public void onLost(Network network) { updateInterface(listener); }
            @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) { updateInterface(listener); }
        };
        android.net.NetworkRequest request = new android.net.NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build();
        manager.registerNetworkCallback(request, monitor);
        updateInterface(listener);
    }

    private synchronized void stopMonitor() {
        ConnectivityManager.NetworkCallback previous = monitor;
        monitor = null;
        if (manager != null && previous != null) {
            try { manager.unregisterNetworkCallback(previous); } catch (RuntimeException ignored) { }
        }
    }

    private void updateInterface(InterfaceUpdateListener listener) {
        Network active = manager.getActiveNetwork();
        ArrayList<Network> candidates = new ArrayList<>();
        if (active != null) candidates.add(active);
        Collections.addAll(candidates, manager.getAllNetworks());
        for (Network candidate : candidates) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(candidate);
            LinkProperties props = manager.getLinkProperties(candidate);
            if (caps == null || props == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
            try {
                NetworkInterface item = NetworkInterface.getByName(props.getInterfaceName());
                if (item != null) {
                    listener.updateDefaultInterface(item.getName(), item.getIndex(),
                            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED), false);
                    return;
                }
            } catch (Exception ignored) { }
        }
        listener.updateDefaultInterface("", -1, false, false);
    }

    private NetworkInterfaceIterator interfaces() throws Exception {
        List<io.nekohasekai.libbox.NetworkInterface> result = new ArrayList<>();
        for (Network network : manager.getAllNetworks()) {
            LinkProperties props = manager.getLinkProperties(network);
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (props == null || caps == null || props.getInterfaceName() == null
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            NetworkInterface item = NetworkInterface.getByName(props.getInterfaceName());
            if (item == null) continue;
            io.nekohasekai.libbox.NetworkInterface entry = new io.nekohasekai.libbox.NetworkInterface();
            entry.setName(item.getName());
            entry.setIndex(item.getIndex());
            entry.setMTU(item.getMTU());
            entry.setType(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? Libbox.InterfaceTypeWIFI
                    : caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? Libbox.InterfaceTypeCellular
                    : Libbox.InterfaceTypeOther);
            entry.setMetered(!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
            List<String> addresses = new ArrayList<>();
            for (InterfaceAddress address : item.getInterfaceAddresses()) {
                addresses.add(host(address.getAddress()) + "/" + address.getNetworkPrefixLength());
            }
            List<String> dns = new ArrayList<>();
            for (InetAddress address : props.getDnsServers()) dns.add(host(address));
            entry.setAddresses(strings(addresses));
            entry.setDNSServer(strings(dns));
            result.add(entry);
        }
        java.util.Iterator<io.nekohasekai.libbox.NetworkInterface> iterator = result.iterator();
        return new NetworkInterfaceIterator() {
            @Override public boolean hasNext() { return iterator.hasNext(); }
            @Override public io.nekohasekai.libbox.NetworkInterface next() { return iterator.next(); }
        };
    }

    private static StringIterator strings(List<String> strings) {
        java.util.Iterator<String> iterator = strings.iterator();
        return new StringIterator() {
            @Override public int len() { return strings.size(); }
            @Override public boolean hasNext() { return iterator.hasNext(); }
            @Override public String next() { return iterator.next(); }
        };
    }

    private static String host(InetAddress address) { return address.getHostAddress().split("%", 2)[0]; }
}
