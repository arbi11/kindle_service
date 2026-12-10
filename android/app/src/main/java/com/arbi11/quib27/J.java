package com.arbi11.quib27;

import org.json.*;
import java.util.*;

final class J {
    static JSONObject obj(Object... pairs) {
        JSONObject out=new JSONObject();
        try { for(int i=0;i<pairs.length;i+=2) out.put(String.valueOf(pairs[i]),pairs[i+1]==null?JSONObject.NULL:pairs[i+1]); }
        catch(JSONException e){throw new IllegalArgumentException(e);}
        return out;
    }
    static void put(JSONObject o,String k,Object v) { try{o.put(k,v);}catch(JSONException e){throw new IllegalArgumentException(e);} }
    static String id(){return UUID.randomUUID().toString().replace("-","");}
    static String text(JSONObject o,String key,int max,boolean required) {
        Object value=o.opt(key);
        if(!(value instanceof String)||((String)value).length()>max||required&&((String)value).trim().isEmpty())
            throw new IllegalArgumentException("Enter a valid "+key+" (up to "+max+" characters).");
        return ((String)value).trim();
    }
    static String clock(double seconds){int n=(int)Math.max(0,seconds);return String.format(Locale.ROOT,"%d:%02d",n/60,n%60);}
    static String normal(String s){return s.replaceAll("[\\s\\p{Z}]+"," ").trim();}
    static Set<String> keys(JSONObject value){Set<String> keys=new LinkedHashSet<>();Iterator<String> iterator=value.keys();while(iterator.hasNext())keys.add(iterator.next());return keys;}
    static JSONArray array(Collection<JSONObject> values){JSONArray a=new JSONArray();for(JSONObject o:values)a.put(o);return a;}
    static List<JSONObject> list(JSONArray a){List<JSONObject> out=new ArrayList<>();if(a!=null)for(int i=0;i<a.length();i++)if(a.optJSONObject(i)!=null)out.add(a.optJSONObject(i));return out;}
    static String message(Throwable e){String s=e.getMessage();return s==null?e.getClass().getSimpleName():s.substring(0,Math.min(800,s.length()));}
}
