package app.naghola.proxy;

import java.nio.charset.StandardCharsets;

final class EntryIdentity {
    static String key(SeasonEntry entry){
        if(entry.proxy!=null)return entry.key();
        try{return entry.type+"|"+CoreProfiles.outbound(entry,entry.payload).toString();}
        catch(Exception unsupported){return entry.key();}
    }

    static String hash(SeasonEntry entry){
        try{
            return ProxyEntry.hex(java.security.MessageDigest.getInstance("SHA-256").digest(key(entry).getBytes(StandardCharsets.UTF_8)));
        }catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
}
