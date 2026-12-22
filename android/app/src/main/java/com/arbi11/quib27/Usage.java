package com.arbi11.quib27;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Billing counters only. Never stores prompts, responses, audio, or credentials. */
final class Usage {
    static final String PRICING_DATE="2026-12-19";
    static JSONObject unavailable(String model,String note){return J.obj("status","unreported","model",model,"usd",null,"note",note,"pricing_date",PRICING_DATE);}

    /** All rows belong to one meeting. Unknown amounts stay out of the priced subtotal. */
    static JSONObject meeting(String id,long created,long since,List<JSONObject> groups) {
        JSONObject total=new JSONObject();
        for(String field:new String[]{"requests","priced_requests","unpriced","pending","unreported",
                "input_tokens","output_tokens","cached_tokens"}){
            long count=0;
            for(JSONObject group:groups)count+=group.optLong(field);
            J.put(total,field,count);
        }
        double usd=0,seconds=0;
        for(JSONObject group:groups){
            usd+=group.optDouble("estimated_usd",0);
            seconds+=group.optDouble("audio_seconds",0);
            if(group.optLong("priced_requests")==0)J.put(group,"estimated_usd",JSONObject.NULL);
        }
        J.put(total,"audio_seconds",seconds);
        J.put(total,"estimated_usd",total.optLong("priced_requests")==0?JSONObject.NULL:usd);
        return J.obj("meeting_id",id,"tracking_since",since,"older",created<since,"total",total,
            "by_kind",J.array(groups),"pricing_date",PRICING_DATE,"updated_at",System.currentTimeMillis());
    }

    // Standard USD per million text tokens. Match only the named model or a dated snapshot.
    private record Rates(double input,double cached,double write30m,double write12h,double output) {}
    private static Rates rates(String model) {
        return switch(model.replaceFirst("-\\d{4}-\\d{2}-\\d{2}\\z","")) {
            case "gpt-6.2-sol" -> new Rates(2,.10,2.50,5.0,10);
            case "gpt-6.3-astra" -> new Rates(8,.40,10,20.0,40);
            case "gpt-6.1-terra" -> new Rates(1,.05,1.25,2.50,5);
            case "gpt-6-luna" -> new Rates(.10,.01,.125,.25,.50);
            default -> throw new IllegalArgumentException("This model has no local price estimate.");
        };
    }

    private static long count(JSONObject o,String key,long fallback) {
        if(o==null||!o.has(key))return fallback;
        Object value=o.opt(key);
        if(!(value instanceof Number))throw new IllegalArgumentException("Missing or invalid usage counters.");
        double n=((Number)value).doubleValue();long whole=((Number)value).longValue();
        if(!Double.isFinite(n)||n<0||n!=whole)throw new IllegalArgumentException("Missing or invalid usage counters.");
        return whole;
    }
    static JSONObject text(JSONObject response,String requestedModel) {
        String model=response.optString("model",requestedModel);JSONObject usage=response.optJSONObject("usage");
        if(usage==null)return unavailable(model,"OpenAI did not return billing counters.");
        long input,output;
        try {
            input=count(usage,usage.has("input_tokens")?"input_tokens":"prompt_tokens",-1);
            output=count(usage,usage.has("output_tokens")?"output_tokens":"completion_tokens",-1);
            if(input<0||output<0)throw new IllegalArgumentException();
        }catch(IllegalArgumentException e){return unavailable(model,"OpenAI did not return valid token counts.");}
        JSONObject row=J.obj("status","reported","model",model,"input_tokens",input,"output_tokens",output,"usd",null,"pricing_date",PRICING_DATE,"note","");
        try {
            JSONObject details=usage.optJSONObject(usage.has("input_tokens")?"input_tokens_details":"prompt_tokens_details");
            JSONObject lifetimes=details==null?null:details.optJSONObject("cache_write_tokens_details");
            long cached=count(details,"cached_tokens",0),writes=count(details,"cache_write_tokens",0);
            long shortWrites=count(lifetimes,"ttl_30m_tokens",0),longWrites=count(lifetimes,"ttl_12h_tokens",0);
            J.put(row,"cached_tokens",cached);J.put(row,"cache_write_tokens",writes);
            if(cached>input||writes>input-cached||shortWrites+longWrites!=writes)
                throw new IllegalArgumentException("Cache billing details are incomplete.");
            String tier=response.optString("service_tier","");
            if(!tier.isEmpty()&&!tier.equals("default")&&!tier.equals("standard"))
                throw new IllegalArgumentException("This service tier has no local price estimate.");
            Rates rates=rates(model);
            // Standard text pricing. Reasoning tokens are already part of output_tokens.
            // Cached reads and the two cache-write lifetimes are disjoint input counts.
            double inputFactor=input>272000?2:1,outputFactor=input>272000?1.5:1;
            double inputCost=(input-cached-writes)*rates.input+cached*rates.cached
                +shortWrites*rates.write30m+longWrites*rates.write12h;
            double cost=inputCost*inputFactor+output*rates.output*outputFactor;
            J.put(row,"usd",cost/1000000);
        }catch(IllegalArgumentException e){J.put(row,"note",e.getMessage());}
        return row;
    }

    static JSONObject transcription(JSONObject response,double submittedSeconds) {
        JSONObject usage=response.optJSONObject("usage");double seconds=Double.NaN;
        String basis="Submitted audio duration";
        if(usage!=null&&"duration".equals(usage.optString("type"))){seconds=usage.optDouble("seconds",Double.NaN);basis="OpenAI-reported audio duration";}
        else seconds=submittedSeconds;
        if(!Double.isFinite(seconds)||seconds<=0)return unavailable("gpt-transcribe","Audio billing duration was unavailable.");
        return J.obj("status","reported","model","gpt-transcribe","audio_seconds",seconds,"usd",seconds/60*.0045,"note",basis,"pricing_date",PRICING_DATE);
    }

    static JSONObject webSearch(JSONObject response,String model) {
        JSONObject row=text(response,model);
        JSONObject tools=response.optJSONObject("tool_usage");
        // Responses reports billable searches separately. Counting output items would
        // overcharge page reads, find-in-page calls and discounted searches.
        long searches;
        try{
            searches=count(tools==null?null:tools.optJSONObject("web_search"),"num_requests",-1);
        }catch(IllegalArgumentException e){searches=-1;}
        if(searches<0){
            J.put(row,"usd",null);
            J.put(row,"note","Web search billing counters were unavailable. Check OpenAI for the final cost.");
        }else{
            if(!row.isNull("usd"))J.put(row,"usd",row.optDouble("usd")+searches*.01);
            J.put(row,"note",("Billable web searches: "+searches+" "+row.optString("note")).trim());
        }
        return row;
    }

    /** Read a complete Responses stream, including billed incomplete/failed responses. */
    static JSONObject stream(File file,String model)throws IOException {
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(new FileInputStream(file),StandardCharsets.UTF_8))){
            StringBuilder event=new StringBuilder();JSONObject last=null;String line;
            while((line=reader.readLine())!=null){
                if(line.startsWith("data:")){if(event.length()>0)event.append('\n');event.append(line.substring(5).trim());}
                else if(line.isEmpty()&&event.length()>0){JSONObject next=eventResponse(event.toString());if(next!=null)last=next;event.setLength(0);}
                else if(event.length()==0&&line.startsWith("{")){JSONObject next=eventResponse(line);if(next!=null)last=next;}
            }
            if(event.length()>0){JSONObject next=eventResponse(event.toString());if(next!=null)last=next;}
            return last==null?unavailable(model,"The response ended without billing counters."):text(last,model);
        }
    }
    private static JSONObject eventResponse(String data){
        try{JSONObject item=new JSONObject(data),response=item.optJSONObject("response");
            if(response==null)response=item;
            return response.optJSONObject("usage")==null?null:response;
        }catch(JSONException e){return null;}
    }
}
