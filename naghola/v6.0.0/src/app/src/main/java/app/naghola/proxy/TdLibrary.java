package app.naghola.proxy;

import android.content.Context;
import android.os.Build;
import com.sun.jna.Library;
import com.sun.jna.Native;
import java.io.*;
import java.util.Map;
import java.util.zip.GZIPInputStream;

final class TdLibrary {
    private static final String RELEASE="https://github.com/FallenProjects/tdlib-build/releases/download/v1.8.71/";
    private static final String ARM="c952e4d2df623120b901a88b94984b7513203ef0f622432414ccccef2cf22b60";
    private static final String X86="094aeda973d1a5133d41430ce70efb218d50e092a054e5111779ffcd5fe6cdf4";
    private static API api;

    public interface API extends Library {
        int td_create_client_id();
        void td_send(int id,String json);
        String td_receive(double timeout);
        String td_execute(String request);
    }

    private static File library(Context c){return new File(c.getNoBackupFilesDir(),"tdlib-v1.8.71/libtdjson.so");}
    static boolean installed(Context c){return library(c).isFile();}

    static synchronized API load(Context c){
        if(api==null){
            System.setProperty("jna.nosys","false");
            api=Native.load(library(c).getAbsolutePath(),API.class,Map.of(Library.OPTION_STRING_ENCODING,"UTF-8"));
            api.td_execute("{\"@type\":\"setLogVerbosityLevel\",\"new_verbosity_level\":0}");
        }
        return api;
    }

    static synchronized void install(Context context) throws Exception {
        if(installed(context))return;
        String abi=Build.SUPPORTED_ABIS[0];
        boolean arm=abi.equals("arm64-v8a");
        if(!arm&&!abi.equals("x86_64"))throw new IOException("abi");
        File ready=library(context);
        File folder=ready.getParentFile();
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("storage");
        File staging=File.createTempFile("td-bundle-",".gz",folder);
        File contained=File.createTempFile("td-library-",".so",folder);
        try {
            java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
            java.net.URI url=java.net.URI.create(RELEASE+"TDLib-tdjson-android-"+(arm?"aarch64":"x86_64")+"-shared.tar.gz");
            for(int hops=0;hops<5;hops++){
                if(!"https".equals(url.getScheme())||!java.util.Set.of("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com").contains(url.getHost()))throw new IOException("host");
                java.net.HttpURLConnection response=(java.net.HttpURLConnection)url.toURL().openConnection();
                response.setInstanceFollowRedirects(false);
                response.setConnectTimeout(12000);
                response.setReadTimeout(20000);
                try{
                    int status=response.getResponseCode();
                    if(status==200){
                        try(InputStream in=new java.security.DigestInputStream(response.getInputStream(),digest);
                            FileOutputStream out=new FileOutputStream(staging)){copy(in,out,16_000_000);}
                        break;
                    }
                    String next=response.getHeaderField("Location");
                    if(status<300||status>=400||next==null)throw new IOException("release");
                    url=url.resolve(next);
                }finally{response.disconnect();}
            }
            if(!ProxyEntry.hex(digest.digest()).equals(arm?ARM:X86))throw new IOException("digest");
            try(GZIPInputStream tar=new GZIPInputStream(new FileInputStream(staging))) {
                byte[] head=new byte[512];readFully(tar,head,head.length);
                String name=new String(head,0,100,java.nio.charset.StandardCharsets.US_ASCII).split("\u0000",2)[0];
                if(!name.equals("libtdjson.so"))throw new IOException("entry");
                int size=Integer.parseInt(new String(head,124,12,java.nio.charset.StandardCharsets.US_ASCII).trim(),8);
                if(size<1||size>48_000_000)throw new IOException("length");
                try(FileOutputStream output=new FileOutputStream(contained)) {
                    if(!contained.setReadOnly())throw new IOException("read-only library");
                    byte[] data=new byte[64*1024];
                    while(size>0){int amount=Math.min(size,data.length);readFully(tar,data,amount);output.write(data,0,amount);size-=amount;}
                    output.getFD().sync();
                }
            }
            if(!contained.renameTo(ready))throw new IOException("activation");
        }finally{staging.delete();contained.delete();}
    }

    private static void readFully(InputStream input,byte[] buffer,int length) throws IOException {
        for(int p=0;p<length;){int n=input.read(buffer,p,length-p);if(n<0)throw new EOFException();p+=n;}
    }

    private static void copy(InputStream input,OutputStream output,int limit)throws IOException{
        int total=0;byte[] data=new byte[64*1024];int n;
        while((n=input.read(data))!=-1){total+=n;if(total>limit)throw new IOException("size");output.write(data,0,n);}
    }
}
