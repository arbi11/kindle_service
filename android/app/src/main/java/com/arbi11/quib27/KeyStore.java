package com.arbi11.quib27;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.security.Key;

final class KeyStore {
    private static final String ALIAS="quib27.openai.local";
    private final SharedPreferences preferences;
    KeyStore(Context context){preferences=context.getSharedPreferences("quib27_credentials",Context.MODE_PRIVATE);}
    private Key key() throws Exception {
        java.security.KeyStore store=java.security.KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(!store.containsAlias(ALIAS)) {
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());generator.generateKey();
        }
        return store.getKey(ALIAS,null);
    }
    // Called on a worker. Report success only after the encrypted key is durable.
    @android.annotation.SuppressLint("ApplySharedPref")
    synchronized void set(String value) throws Exception {
        if(value.isEmpty()){if(!preferences.edit().remove("key").remove("iv").commit())throw new IllegalStateException("The saved API key could not be removed.");return;}
        if(value.length()>6000)throw new IllegalArgumentException("The API key is too long.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());
        if(!preferences.edit().putString("key",Base64.encodeToString(cipher.doFinal(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)),Base64.NO_WRAP))
            .putString("iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)).commit())throw new IllegalStateException("The API key could not be saved.");
    }
    synchronized String get() throws Exception {
        String data=preferences.getString("key","");if(data.isEmpty())return "";
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(preferences.getString("iv",""),Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(data,Base64.NO_WRAP)),java.nio.charset.StandardCharsets.UTF_8);
    }
    boolean present(){return !preferences.getString("key","").isEmpty();}
    String redact(Throwable error){String value=J.message(error);try{String key=get();if(!key.isEmpty())value=value.replace(key,"[credential hidden]");}catch(Exception ignored){}return value;}
}
