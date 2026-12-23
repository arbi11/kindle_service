package com.arbi11.quib27;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.time.Instant;

/** One cached header and one section per evidence passage. The original quote is never escaped in-place. */
final class MarkdownDocument {
    private MarkdownDocument(){}
    private static final String REVISIONS="markdown_revisions";

    static String header(JSONObject source){
        return "# "+literal(source.optString("title"))+"\n\nImported "+
                Instant.ofEpochMilli(source.optLong("created_at"))+"\n";
    }
    static String section(String locator,String role,String text){
        String by=switch(role==null?"":role){
            case "assistant" -> "*Earlier assistant answer · unverified*\n\n";
            case "user" -> "*User*\n\n";
            default -> "";
        };
        return "\n## "+literal(locator)+"\n\n"+by+literal(text)+"\n";
    }
    static String literal(String value){
        // Imported text is untrusted. Preserve headings, lists and tables without enabling raw HTML or links.
        return value==null?"":value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
            .replace("[","&#91;").replace("]","&#93;");
    }
    static JSONObject detail(JSONObject source){
        try{return new JSONObject(source.optString("detail","{}"));}
        catch(JSONException invalid){return new JSONObject();}
    }

    // Only the starts are portable. Cached Markdown and search rows are regenerated after restore.
    static JSONArray revisions(JSONObject source,int last){
        JSONArray raw=detail(source).optJSONArray(REVISIONS);
        JSONArray starts=new JSONArray().put(1);
        if(raw==null)return starts;
        for(int i=1;i<raw.length();i++){
            int n=raw.optInt(i);
            if(n<=starts.optInt(i-1)||n>last)break;
            starts.put(n);
        }
        return starts;
    }
    static JSONObject metadata(JSONObject source,JSONObject updated,int last,boolean append){
        JSONArray starts=revisions(source,last);
        if(append)starts.put(last+1);
        J.put(updated,REVISIONS,starts);
        return updated;
    }
    static void describe(JSONObject source,int ordinal,int last){
        JSONArray starts=revisions(source,last);
        int index=starts.length()-1;
        int current=starts.optInt(index);
        while(index>0&&starts.optInt(index)>ordinal)index--;
        int first=starts.optInt(index),end=starts.optInt(index+1,last+1);
        J.put(source,"first_ordinal",first);
        J.put(source,"passages",end-first);
        J.put(source,"historical",first<current?1:0);
        J.put(source,"current_id","ctx_"+source.optString("id")+"_"+current);
    }
}
