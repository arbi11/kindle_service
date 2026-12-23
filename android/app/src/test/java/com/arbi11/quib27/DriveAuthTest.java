package com.arbi11.quib27;

import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class DriveAuthTest {
    @Test public void oneSelectedFolderIsMandatory()throws Exception{
        assertEquals("folder_42-id",DriveAuth.selected("folder_42-id"));
        for(String input:new String[]{null,""," ","a,b","a b","../root","a?fields=all","folder#foo","a".repeat(257)})
            assertThrows(DriveAuth.Required.class,()->DriveAuth.selected(input));
    }
    @Test public void onlyFileScopeAccepted()throws Exception{
        String only="https://www.googleapis.com/auth/drive.file";
        assertEquals("opaque",DriveAuth.checkGrant(List.of(only),"opaque"));
        for(String bad:List.of("","https://www.googleapis.com/auth/drive","https://www.googleapis.com/auth/drive.readonly")){
            assertThrows(DriveAuth.Required.class,()->DriveAuth.checkGrant(List.of(bad),"opaque"));
            assertThrows(DriveAuth.Required.class,()->DriveAuth.checkGrant(List.of(only,bad),"opaque"));
        }
        assertThrows(DriveAuth.Required.class,()->DriveAuth.checkGrant(List.of(only),""));
        assertThrows(DriveAuth.Required.class,()->DriveAuth.checkGrant(null,"opaque"));
    }
    @Test public void accountIdentityIsPinnedAcrossSilentAuthorization()throws Exception{
        String mail="example@example.invalid";
        JSONObject user=J.obj("permissionId","drive-user-1","emailAddress",mail);
        DriveAuth.Binding old=DriveAuth.verified(user,"folder_a","","");
        assertEquals("drive-user-1",old.account());
        assertFalse(old.toString().contains(old.account()));
        assertFalse(old.toString().contains(mail));
        JSONObject mismatch=J.obj("permissionId","drive-user-2","emailAddress",mail);
        DriveAuth.Required failure=assertThrows(DriveAuth.Required.class,
            ()->DriveAuth.verified(mismatch,"folder_a",old.account(),old.root()));
        assertFalse(failure.getMessage().contains(mail));
        assertThrows(DriveAuth.Required.class,()->DriveAuth.verified(user,"folder_b",old.account(),old.root()));
        assertThrows(DriveAuth.Required.class,()->DriveAuth.verified(J.obj("emailAddress",mail),"folder_a","",""));
        assertThrows(DriveAuth.Required.class,()->DriveAuth.verified(J.obj("permissionId","drive-user-1"),"folder_a","",""));
        assertThrows(DriveAuth.Required.class,()->DriveAuth.verified(
            J.obj("permissionId",JSONObject.NULL,"emailAddress",mail),"folder_a","",""));
        assertThrows(DriveAuth.Required.class,()->DriveAuth.verified(
            J.obj("permissionId","drive-user-1","emailAddress",true),"folder_a","",""));
        JSONObject renamed=J.obj("permissionId","drive-user-1","emailAddress","other@example.invalid");
        assertEquals(old.account(),DriveAuth.verified(renamed,"folder_a",old.account(),old.root()).account());
    }
}
