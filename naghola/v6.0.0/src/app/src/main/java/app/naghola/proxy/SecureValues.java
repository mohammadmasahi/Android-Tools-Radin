package app.naghola.proxy;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyStore;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SecureValues {
    private static final String KEY="naghola-private-v6";
    private static synchronized SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if(store.containsAlias(KEY))return (SecretKey)store.getKey(KEY,null);
        KeyGenerator creator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        creator.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return creator.generateKey();
    }
    static void set(Context context,String name,String value) throws Exception {
        var prefs=context.getSharedPreferences("private-values",Context.MODE_PRIVATE);
        if(value.isEmpty()){prefs.edit().remove(name).commit();return;}
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        cipher.updateAAD(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] sealed=cipher.doFinal(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        prefs.edit().putString(name,Base64.getEncoder().encodeToString(cipher.getIV())+"."+Base64.getEncoder().encodeToString(sealed)).commit();
    }
    static String get(Context context,String name,String fallback){
        try{
            String loaded=context.getSharedPreferences("private-values",Context.MODE_PRIVATE).getString(name,"");
            if(loaded.isEmpty())return fallback;
            String[] parts=loaded.split("\\.",2);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.getDecoder().decode(parts[0])));
            cipher.updateAAD(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return new String(cipher.doFinal(Base64.getDecoder().decode(parts[1])),java.nio.charset.StandardCharsets.UTF_8);
        }catch(Exception e){return fallback;}
    }
}
