package app.naghola.proxy;

import android.content.Context;
import java.net.ServerSocket;
import java.net.InetAddress;
import java.util.UUID;
import org.json.JSONObject;

final class CoreProbe {
    static final class Result {
        final long time;
        final String country;
        Result(long time,String country){this.time=time;this.country=country;}
    }

    private static CoreBridge bridge;
    private static String version;

    static synchronized Result check(Context context,SeasonEntry entry,NetworkScope io,Relay before,boolean locate,String dns) {
        try {
            io.requireActive();
            if(entry.proxy!=null||!CoreProfiles.supports(entry)||!entry.fileUrl.isEmpty())return new Result(SeasonEntry.UNSUPPORTED,"");
            CoreFiles installed=new CoreFiles(context);
            String current=installed.installed();
            if(current.isEmpty() || (bridge!=null&&!current.equals(version)))return new Result(SeasonEntry.UNSUPPORTED,"");
            if(bridge==null){bridge=installed.openBridge();version=current;}
            int port;
            try(ServerSocket reserve=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=reserve.getLocalPort();}
            String password=UUID.randomUUID().toString();
            JSONObject outbound=CoreProfiles.outbound(entry,entry.payload);
            bridge.start(CoreProfiles.configuration(outbound,port,"scan",password,false,dns,before),
                    new CoreBridge.Hooks(){
                        @Override public Context context(){return context;}
                        @Override public void protect(int fd){}
                        @Override public int tunnel(int mtu){throw new IllegalStateException("vpn disabled in probe");}
                    });
            try {
                Relay path=new Relay(true,"127.0.0.1",port,"scan",password);
                long start=System.nanoTime();
                io.fetch("https://www.gstatic.com/generate_204",0,3000,path);
                return new Result(ProxyProbe.elapsed(start),locate?ExitRegions.observe(io,null,path):"");
            }finally{bridge.close();}
        }catch(Exception|LinkageError failure){return new Result(SeasonEntry.FAILED,"");}
    }
}
