package com.arbi11.quib27;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;
import java.security.Key;

final class KeyStore {
    // Keep the existing OpenAI alias and preference names intact across upgrades.
    private enum Provider {
        OPENAI("quib27.openai.local","key","iv"),
        ELEVEN("quib27.elevenlabs.local","eleven_key","eleven_iv");
        final String alias, data, iv;
        Provider(String alias,String data,String iv){this.alias=alias;this.data=data;this.iv=iv;}
    }

    private final SharedPreferences preferences;
    KeyStore(Context context){preferences=context.getSharedPreferences("quib27_credentials",Context.MODE_PRIVATE);}

    private Key key(Provider provider) throws Exception {
        java.security.KeyStore store=java.security.KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(!store.containsAlias(provider.alias)) {
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(provider.alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());generator.generateKey();
        }
        return store.getKey(provider.alias,null);
    }
    void set(String value) throws Exception {save(Provider.OPENAI,value);}
    String get() throws Exception {return read(Provider.OPENAI);}
    boolean present(){return !preferences.getString(Provider.OPENAI.data,"").isEmpty();}

    void setEleven(String value) throws Exception {
        if(!value.isEmpty())validateEleven(value);
        save(Provider.ELEVEN,value);
    }
    boolean elevenPresent(){return !preferences.getString(Provider.ELEVEN.data,"").isEmpty();}
    String eleven() throws Exception {return read(Provider.ELEVEN);}

    static void validateEleven(String value){
        if(value.isEmpty())throw new IllegalArgumentException("Save an ElevenLabs API key in Settings to enhance a meeting.");
        if(value.length()>6000||!value.chars().allMatch(c -> c>=33&&c<=126))
            throw new IllegalArgumentException("Check your ElevenLabs API key for spaces or invalid characters.");
    }

    // Called on a worker. Report success only after the encrypted key is durable.
    @android.annotation.SuppressLint("ApplySharedPref")
    private synchronized void save(Provider provider,String value) throws Exception {
        if(value.isEmpty()){
            if(!preferences.edit().remove(provider.data).remove(provider.iv).commit())
                throw new IllegalStateException("The saved API key could not be removed.");
            return;
        }
        if(value.length()>6000)throw new IllegalArgumentException("The API key is too long.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key(provider));
        if(!preferences.edit().putString(provider.data,Base64.encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP))
            .putString(provider.iv,Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)).commit())throw new IllegalStateException("The API key could not be saved.");
    }
    private synchronized String read(Provider provider) throws Exception {
        String data=preferences.getString(provider.data,"");if(data.isEmpty())return "";
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(provider),
            new GCMParameterSpec(128,Base64.decode(preferences.getString(provider.iv,""),Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(data,Base64.NO_WRAP)),StandardCharsets.UTF_8);
    }

    String redact(Throwable error){
        String value=error.getMessage();
        if(value==null)return error.getClass().getSimpleName();
        for(Provider provider:Provider.values()){
            try{
                String secret=read(provider);
                if(!secret.isEmpty())value=value.replace(secret,"[credential hidden]");
            }catch(Exception ignored){}
        }
        // Redact before truncation so an error cannot reveal the start of a key.
        return value.substring(0,Math.min(800,value.length()));
    }
}
