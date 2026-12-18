package app.naghola.proxy;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.SystemClock;
import android.telephony.CellIdentity;
import android.telephony.CellIdentityCdma;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityTdscdma;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoCdma;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoTdscdma;
import android.telephony.CellInfoWcdma;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

final class NetworkRoute {
    enum Transport { WIFI, MOBILE, UNKNOWN }

    enum Carrier {
        ANY("همهٔ اپراتورها"), IRANCELL("ایرانسل"), MCI("همراه اول"),
        RIGHTEL("رایتل"), OTHER("سایر و رومینگ"), UNKNOWN("نامشخص");

        final String label;
        Carrier(String label) { this.label = label; }

        static Carrier identify(String operator, boolean roaming) {
            if (roaming) return OTHER;
            switch (operator == null ? "" : operator) {
                case "43235": return IRANCELL;
                case "43211": return MCI;
                case "43220": return RIGHTEL;
                default: return operator != null && operator.matches("[0-9]{5,6}") ? OTHER : UNKNOWN;
            }
        }
    }

    final Network network;
    final boolean vpn;
    final Transport transport;
    final int radio;
    final String cell;
    final Carrier carrier;
    private static volatile java.util.Map.Entry<Integer, List<CellInfo>> refreshed;

    private NetworkRoute(Network network, boolean vpn, Transport transport, int radio, String cell, Carrier carrier) {
        this.network = network;
        this.vpn = vpn;
        this.transport = transport;
        this.radio = radio;
        this.cell = cell;
        this.carrier = carrier;
    }

    static NetworkRoute read(Context context, boolean cellDetails) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return new NetworkRoute(null, false, Transport.UNKNOWN, 0, "", Carrier.UNKNOWN);
        try {
            Network current = manager.getActiveNetwork();
            NetworkCapabilities caps = current == null ? null : manager.getNetworkCapabilities(current);
            boolean vpn = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            boolean wifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            boolean mobile = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
            if (vpn && !wifi && !mobile) {
                for (Network candidate : manager.getAllNetworks()) {
                    NetworkCapabilities underlying = manager.getNetworkCapabilities(candidate);
                    if (underlying == null || underlying.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                            || !underlying.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                    wifi |= underlying.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
                    mobile |= underlying.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
                }
            }
            Transport transport = wifi == mobile ? Transport.UNKNOWN : wifi ? Transport.WIFI : Transport.MOBILE;
            int radio = 0;
            String cell = "";
            Carrier carrier = Carrier.UNKNOWN;
            if (transport == Transport.MOBILE && cellDetails) {
                TelephonyManager phone = context.getSystemService(TelephonyManager.class);
                if (phone != null) {
                    try {
                        int subscription = dataSubscription();
                        if (SubscriptionManager.isValidSubscriptionId(subscription)) {
                            phone = phone.createForSubscriptionId(subscription);
                        }
                        carrier = Carrier.identify(phone.getNetworkOperator(), phone.isNetworkRoaming());
                        radio = generation(phone.getDataNetworkType());
                        java.util.Map.Entry<Integer, List<CellInfo>> cached = refreshed;
                        cell = servingCell(phone.getAllCellInfo(), radio);
                        if (cell.isEmpty() && cached != null && cached.getKey() == subscription) {
                            cell = servingCell(cached.getValue(), radio);
                        }
                    } catch (RuntimeException permissionOrModem) {
                        // A phone can expose the network route without exposing radio information.
                    }
                }
            }
            return new NetworkRoute(current, vpn, transport, radio, cell, carrier);
        } catch (RuntimeException inaccessible) {
            return new NetworkRoute(null, false, Transport.UNKNOWN, 0, "", Carrier.UNKNOWN);
        }
    }

    static void refreshCells(Context context, Runnable callback) {
        TelephonyManager phone = context.getSystemService(TelephonyManager.class);
        if (phone == null) return;
        int subscription = dataSubscription();
        try {
            if (SubscriptionManager.isValidSubscriptionId(subscription)) phone = phone.createForSubscriptionId(subscription);
            phone.requestCellInfoUpdate(context.getMainExecutor(), new TelephonyManager.CellInfoCallback() {
                @Override public void onCellInfo(List<CellInfo> info) {
                    refreshed = new java.util.AbstractMap.SimpleImmutableEntry<>(subscription, info);
                    if (callback != null) callback.run();
                }
            });
        } catch (RuntimeException unavailable) {
            // The current registered cell may still be available through the platform snapshot.
        }
    }

    private static int dataSubscription() {
        return Build.VERSION.SDK_INT >= 30 ? SubscriptionManager.getActiveDataSubscriptionId()
                : SubscriptionManager.getDefaultDataSubscriptionId();
    }

    private static String servingCell(List<CellInfo> observations, int radio) {
        if (observations == null || radio == 0) return "";
        String found = "";
        for (CellInfo info : observations) {
            long age = SystemClock.elapsedRealtime() - info.getTimeStamp() / 1_000_000L;
            if (!info.isRegistered() || age < 0 || age > 120_000L) continue;
            String identity = identity(cellIdentity(info), radio);
            if (identity.isEmpty()) continue;
            if (info.getCellConnectionStatus() == CellInfo.CONNECTION_PRIMARY_SERVING) {
                return fingerprint(identity);
            }
            if (!found.isEmpty() && !found.equals(identity)) return "";
            found = identity;
        }
        return found.isEmpty() ? "" : fingerprint(found);
    }

    private static CellIdentity cellIdentity(CellInfo info) {
        if (info instanceof CellInfoLte) return ((CellInfoLte) info).getCellIdentity();
        if (info instanceof CellInfoWcdma) return ((CellInfoWcdma) info).getCellIdentity();
        if (info instanceof CellInfoTdscdma) return ((CellInfoTdscdma) info).getCellIdentity();
        if (info instanceof CellInfoCdma) return ((CellInfoCdma) info).getCellIdentity();
        return null;
    }

    private static String identity(CellIdentity cell, int radio) {
        if (radio == 4 && cell instanceof CellIdentityLte) {
            CellIdentityLte item = (CellIdentityLte) cell;
            if (!known(item.getCi())) return "";
            return "LTE|" + item.getMccString() + "|" + item.getMncString() + "|" + item.getCi();
        }
        if (radio == 3 && cell instanceof CellIdentityWcdma) {
            CellIdentityWcdma item = (CellIdentityWcdma) cell;
            if (!known(item.getCid())) return "";
            return "WCDMA|" + item.getMccString() + "|" + item.getMncString() + "|" + item.getLac() + "|" + item.getCid();
        }
        if (radio == 3 && cell instanceof CellIdentityTdscdma) {
            CellIdentityTdscdma item = (CellIdentityTdscdma) cell;
            if (!known(item.getCid())) return "";
            return "TD|" + item.getMccString() + "|" + item.getMncString() + "|" + item.getLac() + "|" + item.getCid();
        }
        if (radio == 3 && cell instanceof CellIdentityCdma) {
            CellIdentityCdma item = (CellIdentityCdma) cell;
            if (!known(item.getBasestationId())) return "";
            return "CDMA|" + item.getSystemId() + "|" + item.getNetworkId() + "|" + item.getBasestationId();
        }
        return "";
    }

    private static boolean known(int value) { return value >= 0 && value != Integer.MAX_VALUE; }

    static int generation(int type) {
        switch (type) {
            case TelephonyManager.NETWORK_TYPE_LTE: return 4;
            case TelephonyManager.NETWORK_TYPE_UMTS:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_EVDO_0:
            case TelephonyManager.NETWORK_TYPE_EVDO_A:
            case TelephonyManager.NETWORK_TYPE_EVDO_B:
            case TelephonyManager.NETWORK_TYPE_EHRPD:
            case TelephonyManager.NETWORK_TYPE_TD_SCDMA: return 3;
            default: return 0;
        }
    }

    private static String fingerprint(String value) {
        try {
            byte[] sum = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return ProxyEntry.hex(java.util.Arrays.copyOf(sum, 12));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    boolean unchanged(NetworkRoute current, boolean checkCell) {
        return network != null && network.equals(current.network) && vpn == current.vpn
                && transport == current.transport && (!checkCell || radio == current.radio && carrier == current.carrier && cell.equals(current.cell));
    }

    String label() {
        String link = transport == Transport.WIFI ? "Wi‑Fi" : transport == Transport.MOBILE
                ? (radio == 0 ? "نت خط" : radio + "G") : "مسیر نامشخص";
        return network == null ? "آفلاین" : link + (carrier == Carrier.UNKNOWN ? "" : " · " + carrier.label)
                + (vpn ? " · VPN" : "");
    }
}
