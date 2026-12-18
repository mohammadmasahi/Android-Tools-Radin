package app.naghola.proxy;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.NetworkCapabilities;
import android.widget.RemoteViews;

public final class NetworkWidget extends AppWidgetProvider {
    private static final String REFRESH="app.naghola.proxy.NETWORK_WIDGET";

    static void pin(Context c){
        AppWidgetManager manager=AppWidgetManager.getInstance(c);
        if(manager!=null&&manager.isRequestPinAppWidgetSupported()&&manager.requestPinAppWidget(new ComponentName(c,NetworkWidget.class),null,null))return;
        android.widget.Toast.makeText(c,"Naghola Network",android.widget.Toast.LENGTH_LONG).show();
    }

    @Override public void onReceive(Context context,Intent intent) {
        super.onReceive(context,intent);
        if(!REFRESH.equals(intent.getAction()))return;
        PendingResult result=goAsync();
        android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        java.util.concurrent.atomic.AtomicBoolean complete=new java.util.concurrent.atomic.AtomicBoolean();
        Runnable finish=()->{if(complete.compareAndSet(false,true))result.finish();};
        handler.postDelayed(finish,7500);
        IpStatus.refresh(context,addresses->{render(context,addresses);handler.removeCallbacks(finish);finish.run();});
    }

    @Override public void onUpdate(Context context,AppWidgetManager manager,int[] ids) {
        render(context,IpStatus.saved(context));
    }

    @Override public void onAppWidgetOptionsChanged(Context c,AppWidgetManager m,int id,android.os.Bundle options){
        render(c,IpStatus.saved(c));
    }

    static final String DETAILS="app.naghola.proxy.NETWORK_DETAILS";

    static String details(Context context,IpStatus.Snapshot ip) {
        NetworkRoute path=NetworkRoute.read(context,true);
        ConnectivityManager networking=context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps=networking==null||path.network==null?null:networking.getNetworkCapabilities(path.network);
        LinkProperties links=networking==null||path.network==null?null:networking.getLinkProperties(path.network);
        StringBuilder text=new StringBuilder(path.label()).append("\nVPN ").append(path.vpn?"ON":"OFF");
        text.append("\nIPv4 ").append(ip.ipv4.flag()).append(" ").append(ip.ipv4.ip).append(ip.ipv4.current?"":" *");
        text.append("\nIPv6 ").append(ip.ipv6.flag()).append(" ").append(ip.ipv6.ip).append(ip.ipv6.current?"":" *");
        if(links!=null){
            text.append("\n\nInterface ").append(links.getInterfaceName());
            text.append("\nDNS ");
            for(java.net.InetAddress server:links.getDnsServers())text.append("\n").append(server.getHostAddress());
            text.append("\nPrivate DNS ").append(links.isPrivateDnsActive()?"ON":"OFF");
            if(links.getPrivateDnsServerName()!=null)text.append("  ").append(links.getPrivateDnsServerName());
        }
        if(caps!=null){
            text.append("\n\nLink estimate ↓ ").append(caps.getLinkDownstreamBandwidthKbps())
                    .append(" kbps  ↑ ").append(caps.getLinkUpstreamBandwidthKbps()).append(" kbps");
            text.append("\nNetwork validated ").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
            text.append("\nMetered ").append(!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
        }
        return text.toString();
    }

    static void render(Context c,IpStatus.Snapshot ip){
        AppWidgetManager widgets=AppWidgetManager.getInstance(c);
        if(widgets==null)return;
        int[] ids=widgets.getAppWidgetIds(new ComponentName(c,NetworkWidget.class));
        if(ids.length==0)return;
        NetworkRoute route=NetworkRoute.read(c,true);
        ConnectivityManager networking=c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities capabilities=networking==null||route.network==null?null:networking.getNetworkCapabilities(route.network);
        LinkProperties properties=networking==null||route.network==null?null:networking.getLinkProperties(route.network);
        RemoteViews view=new RemoteViews(c.getPackageName(),R.layout.network_widget);
        view.setTextViewText(R.id.network_line,route.label()+"  ·  VPN "+(route.vpn?"ON":"OFF"));
        view.setTextViewText(R.id.network_ipv4,"IPv4  "+ip.ipv4.flag()+"  "+(ip.ipv4.ip.isEmpty()?"–":ip.ipv4.ip+(ip.ipv4.current?"":" *")));
        view.setTextViewText(R.id.network_ipv6,"IPv6  "+ip.ipv6.flag()+"  "+(ip.ipv6.ip.isEmpty()?"–":ip.ipv6.ip+(ip.ipv6.current?"":" *")));
        String iface=properties==null?"–":properties.getInterfaceName()+"  ·  DNS "+properties.getDnsServers().size();
        if(properties!=null&&properties.isPrivateDnsActive())iface+="  ·  Private DNS";
        if(capabilities!=null)iface+="  ·  ↓ "+capabilities.getLinkDownstreamBandwidthKbps()+" kbps";
        view.setTextViewText(R.id.network_dns,iface);
        view.setTextViewText(R.id.network_updated,java.time.ZonedDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")));
        PendingIntent refresh=PendingIntent.getBroadcast(c,194,new Intent(c,NetworkWidget.class).setAction(REFRESH),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        view.setOnClickPendingIntent(R.id.network_root,refresh);
        PendingIntent details=PendingIntent.getActivity(c,195,new Intent(c,MainActivity.class).setAction(DETAILS),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        view.setOnClickPendingIntent(R.id.network_details,details);
        widgets.updateAppWidget(ids,view);
    }
}
