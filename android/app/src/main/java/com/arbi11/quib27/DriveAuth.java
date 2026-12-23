package com.arbi11.quib27;

import android.accounts.Account;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.ClearTokenRequest;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.Tasks;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.*;
import org.json.JSONObject;

/** OAuth access stays inside the native process. Google Play services manages token lifetime. */
final class DriveAuth {
    private DriveAuth(){}
    static final String SCOPE="https://www.googleapis.com/auth/drive.file";
    static final class Required extends IOException {
        Required(){super("Reconnect Google Drive in Settings.");}
        Required(String message){super(message);}
    }
    private static SharedPreferences prefs(Context c){
        return c.getSharedPreferences("quib_drive_connection",Context.MODE_PRIVATE);
    }
    static String account(Context c){return prefs(c).getString("account","");}
    static String root(Context c){return prefs(c).getString("root","");}
    static boolean connected(Context c){
        return prefs(c).getBoolean("include_assistant",false)&&!account(c).isEmpty()&&!root(c).isEmpty();
    }
    static void connect(Activity activity){
        activity.startActivity(new Intent(activity,DriveAuthActivity.class));
    }
    static synchronized void disconnect(Context c){
        prefs(c).edit().clear().apply();
    }

    private static AuthorizationRequest.Builder request(){
        return AuthorizationRequest.builder().setRequestedScopes(List.of(new Scope(SCOPE)))
            .setOptOutIncludingGrantedScopes(true);
    }
    // Picking grants this Android OAuth client access to an existing folder, even
    // if the user or another app originally created it. No full-Drive access.
    static AuthorizationRequest pickFolder(){
        return request().setPrompt(AuthorizationRequest.Prompt.CONSENT|AuthorizationRequest.Prompt.SELECT_ACCOUNT)
            .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_OAUTH_TRIGGER,"true")
            .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_ALLOW_FOLDER_SELECTION,"true")
            .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_MIMETYPES,"application/vnd.google-apps.folder")
            .build();
    }
    static String selected(String picked)throws Required{
        if(picked==null||!picked.matches("[A-Za-z0-9_-]{1,256}"))
            throw new Required("Choose only the meeting notes folder in My Drive.");
        return picked;
    }
    static String checkGrant(List<String> granted,String token)throws Required{
        if(granted==null||granted.size()!=1||!SCOPE.equals(granted.get(0))||token==null||token.isBlank())
            throw new Required();
        return token;
    }
    private static String access(AuthorizationResult result)throws Required{
        if(result==null||result.hasResolution())throw new Required();
        return checkGrant(result.getGrantedScopes(),result.getAccessToken());
    }

    // The email pins the Android account on the next authorization call. The
    // immutable permission ID from Drive itself decides if the token is usable.
    record Binding(String account,String root,String email){
        @Override public String toString(){return "Drive connection";}
    }
    static Binding verified(JSONObject user,String folder,String oldAccount,String oldRoot)throws Required{
        if(user==null||!(user.opt("permissionId") instanceof String id)||id.isBlank()
                ||!(user.opt("emailAddress") instanceof String email)||email.isBlank())throw new Required();
        if((!oldAccount.isEmpty()&&!oldAccount.equals(id))||(!oldRoot.isEmpty()&&!oldRoot.equals(folder)))
            throw new Required("Choose the original Drive account and folder, or disconnect first.");
        return new Binding(id,selected(folder),email);
    }
    static Binding inspect(Context c,AuthorizationResult result)throws IOException{
        String token=access(result);
        android.os.Bundle params=result.getTokenResponseParams();
        String root=selected(params==null?null:params.getString("picked_file_ids"));
        DriveApi api=new DriveApi(token);
        Binding binding=verified(api.account(),root,connected(c)?account(c):"",connected(c)?root(c):"");
        api.checkRoot(root);
        return binding;
    }
    static synchronized void bind(Context c,Binding binding){
        prefs(c).edit().putString("account",binding.account()).putString("root",binding.root())
            .putString("email",binding.email()).putString("scan",J.id()).putBoolean("include_assistant",true).apply();
    }
    // A process restart between sign-in and SQLite enrollment must replay the full scan,
    // including changes made while this account was disconnected.
    static String scan(Context c){return prefs(c).getString("scan","");}
    static synchronized void enrolled(Context c,String ticket){
        if(!ticket.isEmpty()&&ticket.equals(scan(c)))prefs(c).edit().remove("scan").apply();
    }

    private static String silent(Context c,String email)throws IOException{
        try{
            AuthorizationRequest grant=request().setAccount(new Account(email,"com.google")).build();
            return access(Tasks.await(Identity.getAuthorizationClient(c).authorize(grant),20,TimeUnit.SECONDS));
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            throw new IOException("Drive connection interrupted.");
        }catch(ExecutionException e){
            if(e.getCause() instanceof ApiException api&&api.getStatusCode()==CommonStatusCodes.NETWORK_ERROR)
                throw new IOException("Google Drive is temporarily unavailable.");
            throw new Required();
        }catch(TimeoutException e){throw new IOException("Drive connection timed out.");}
        catch(RuntimeException e){throw new Required();}
    }
    /** Call on a worker thread. A resolution always goes back to Settings for user consent. */
    static String token(Context c)throws IOException{
        Binding saved;
        synchronized(DriveAuth.class){
            saved=new Binding(account(c),root(c),prefs(c).getString("email",""));
        }
        if(saved.account().isEmpty()||saved.root().isEmpty()||saved.email().isEmpty())throw new Required();
        for(int attempt=0;attempt<2;attempt++){
            String token=silent(c,saved.email());
            try{
                verified(new DriveApi(token).account(),saved.root(),saved.account(),saved.root());
                if(!saved.account().equals(account(c))||!saved.root().equals(root(c)))throw new Required();
                return token;
            }catch(DriveApi.Failure e){
                if(e.status!=401)throw e;
                invalidate(c,token);
            }
        }
        throw new Required();
    }
    static void invalidate(Context c,String token){
        if(token==null||token.isBlank())return;
        try{
            Tasks.await(Identity.getAuthorizationClient(c).clearToken(
                ClearTokenRequest.builder().setToken(token).build()),10,TimeUnit.SECONDS);
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(ExecutionException|TimeoutException|RuntimeException unavailable){ /* Next sync checks the grant again. */ }
    }
}
