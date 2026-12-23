package com.arbi11.quib27;

import android.database.Cursor;
import java.lang.reflect.Proxy;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class KnowledgeFilesTest {
    // Only the three cursor operations used for the streaming comparison.
    private static Cursor saved(JSONObject... rows) {
        int[] at={-1};
        return (Cursor)Proxy.newProxyInstance(Cursor.class.getClassLoader(),new Class<?>[]{Cursor.class},
            (proxy,method,args)->switch(method.getName()){
                case "moveToNext" -> ++at[0]<rows.length;
                case "getInt" -> at[0]+1;
                case "getString" -> rows[at[0]].optString(switch((int)args[0]){
                    case 1 -> "locator";
                    case 2 -> "role";
                    case 3 -> "text";
                    default -> throw new AssertionError();
                });
                default -> throw new AssertionError(method);
            });
    }

    @Test public void sameExtractionKeepsCitationIdentityAcrossImports(){
        JSONObject original=J.obj("text","Budget","locator","Page 1","role","document");
        JSONArray parsed=new JSONArray().put(J.obj("locator","Page 1","role","document","text","Budget"));
        assertTrue(KnowledgeFiles.samePassages(saved(original),parsed));
        assertFalse(KnowledgeFiles.samePassages(saved(original,original),parsed));
        assertFalse(KnowledgeFiles.samePassages(saved(),parsed));
        for(String field:new String[]{"text","locator","role"}){
            JSONObject changed=J.obj("text","Budget","locator","Page 1","role","document");
            J.put(changed,field,"edited");
            assertFalse(KnowledgeFiles.samePassages(saved(changed),parsed));
        }
    }

    @Test public void sharedChatComparesBothTurnsInOrder(){
        JSONObject user=J.obj("role","user","locator","Message 1","text","How much?");
        JSONObject assistant=J.obj("role","assistant","locator","Message 2","text","Twenty.");
        JSONArray parsed=new JSONArray().put(user).put(assistant);
        assertTrue(KnowledgeFiles.samePassages(saved(user,assistant),parsed));
        assertFalse(KnowledgeFiles.samePassages(saved(assistant,user),parsed));
        assertFalse(KnowledgeFiles.samePassages(saved(user),parsed));
    }
}
