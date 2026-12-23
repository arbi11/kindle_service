package com.arbi11.quib27;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.CommonStatusCodes;
import java.io.IOException;

/** Only Google Play services handles account selection. Credentials never enter the WebView. */
public final class DriveAuthActivity extends Activity {
    private static final int PICK=1;
    private boolean waiting;
    private TextView label;
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        label=new TextView(this);
        label.setText(R.string.drive_choose_folder);
        panel.addView(new ProgressBar(this));
        panel.addView(label);
        setContentView(panel);
        if(saved!=null){
            // Recreation while the system picker is open must not launch a second picker.
            waiting=saved.getBoolean("waiting");
            if(!waiting)finish();
            return;
        }
        try{
            Identity.getAuthorizationClient(this).authorize(DriveAuth.pickFolder())
                .addOnSuccessListener(this::handle)
                .addOnFailureListener(this::failed);
        }catch(RuntimeException e){failed(e);}
    }
    @Override protected void onSaveInstanceState(Bundle out){
        out.putBoolean("waiting",waiting);
        super.onSaveInstanceState(out);
    }
    private void handle(AuthorizationResult result){
        if(isFinishing()||isDestroyed())return;
        if(result.hasResolution()){
            PendingIntent prompt=result.getPendingIntent();
            if(prompt==null||waiting){failed(null);return;}
            try{
                waiting=true;
                startIntentSenderForResult(prompt.getIntentSender(),PICK,null,0,0,0);
            }catch(IntentSender.SendIntentException|RuntimeException e){failed(e);}
            return;
        }
        label.setText(R.string.drive_check_folder);
        Context app=getApplicationContext();
        new Thread(()->{
            try{
                DriveAuth.Binding binding=DriveAuth.inspect(app,result);
                runOnUiThread(()->{
                    if(isFinishing()||isDestroyed())return;
                    DriveAuth.bind(app,binding);
                    DriveSync.connected(app);
                    Toast.makeText(app,"Google Drive connected",Toast.LENGTH_SHORT).show();
                    finish();
                });
            }catch(IOException|RuntimeException e){runOnUiThread(()->failed(e));}
        },"quib-drive-connect").start();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=PICK)return;
        if(result==RESULT_CANCELED){finish();return;}
        if(result!=RESULT_OK||data==null){failed(null);return;}
        try{handle(Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data));}
        catch(ApiException|RuntimeException e){failed(e);}
        waiting=false;
    }
    private void failed(Exception e){
        if(isFinishing()||isDestroyed())return;
        String message="Check your connection and choose your own private meeting notes folder directly in My Drive.";
        if(e instanceof ApiException api){
            if(api.getStatusCode()==CommonStatusCodes.CANCELED){finish();return;}
            message=api.getStatusCode()==CommonStatusCodes.DEVELOPER_ERROR?
                "The Google OAuth client for this Android build needs configuration.":
                "Check Google Play services and your connection, then try again.";
        }else if(e instanceof DriveAuth.Required)message=e.getMessage();
        new AlertDialog.Builder(this).setTitle("Couldn’t connect Google Drive").setMessage(message)
            .setPositiveButton(android.R.string.ok,(dialog,which)->finish())
            .setOnCancelListener(dialog->finish()).show();
    }
}
