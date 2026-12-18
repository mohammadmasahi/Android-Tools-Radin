package app.naghola.proxy;

import android.content.Context;
import org.json.JSONObject;
import java.util.Locale;

final class ExitRegions {
    static final String LOOKUP="https://api.country.is/";
    private final java.io.File folder;

    ExitRegions(Context context) { folder=new java.io.File(context.getNoBackupFilesDir(),"exit-regions"); }

    private java.io.File file(String key) {
        try {
            byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return new java.io.File(folder,ProxyEntry.hex(digest));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    String stored(SeasonEntry entry) {
        if (!entry.region.isEmpty()) return entry.region;
        try {
            java.io.File source=file(entry.key());
            if (!source.isFile() || System.currentTimeMillis()-source.lastModified()>7*86400000L) return "";
            return valid(new String(java.nio.file.Files.readAllBytes(source.toPath()),java.nio.charset.StandardCharsets.US_ASCII));
        } catch (Exception ignore) { return ""; }
    }

    void save(String key,String country) {
        if(key==null||key.isEmpty()||valid(country).isEmpty())return;
        try {
            if(!folder.isDirectory()&&!folder.mkdirs())return;
            android.util.AtomicFile out=new android.util.AtomicFile(file(key));
            java.io.FileOutputStream stream=out.startWrite();
            try {stream.write(country.getBytes(java.nio.charset.StandardCharsets.US_ASCII));out.finishWrite(stream);}
            catch(java.io.IOException e){out.failWrite(stream);}
        }catch(Exception ignored){}
    }

    static String observe(NetworkScope io,ProxyEntry proxy,Relay relay) {
        try {
            if (proxy!=null&&!ProxyProbe.supportsSpeed(proxy))return "";
            byte[] bytes=io.fetch(LOOKUP,2048,2200,relay,proxy);
            return valid(new JSONObject(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)).optString("country"));
        } catch(Exception failure) {return "";}
    }

    static String valid(String code){return code!=null&&code.matches("[A-Z]{2}")?code:"";}
    static String flag(String code){
        if(valid(code).isEmpty())return "";
        return new String(new int[]{0x1f1e6+code.charAt(0)-'A',0x1f1e6+code.charAt(1)-'A'},0,2);
    }
    static String name(String code,Locale locale) {
        return valid(code).isEmpty()?"":new Locale("",code).getDisplayCountry(locale);
    }
}
