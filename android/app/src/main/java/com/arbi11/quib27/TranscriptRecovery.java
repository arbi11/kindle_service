package com.arbi11.quib27;

import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/** A single explicit, foreground-initiated second opinion, outside the live queues. */
final class TranscriptRecovery {
    private TranscriptRecovery() {}

    record Selection(String model, boolean full, boolean speakers, List<JSONObject> clips) {}
    static Selection select(JSONObject args,List<JSONObject> saved) throws JSONException {
        if(!Boolean.TRUE.equals(args.opt("confirmed"))||!(args.opt("diarize") instanceof Boolean speakers))
            throw new IllegalArgumentException("Confirm the recording, model and speaker setting first.");
        String model=TranscriptStore.model(args),scope=args.getString("scope");
        boolean full=scope.equals("full"),gaps=scope.equals("gaps");
        if(!full&&!gaps&&!scope.equals("clips"))throw new IllegalArgumentException("Choose audio to transcribe.");
        if(speakers&&(!full||!model.equals(TranscriptStore.SCRIBE)))
            throw new IllegalArgumentException("Speaker identification requires a full Scribe pass.");
        JSONArray ids=args.getJSONArray("clips");
        // Lead-in consent lists the exact PREVIOUS clip IDs, scoped to the
        // same frozen revision. Nothing is read from an unselected neighbour
        // unless explicitly shown and confirmed in the chooser.
        Set<String> leads=new HashSet<>();
        if(args.has("lead_ids")){
            JSONArray requested=args.getJSONArray("lead_ids");
            if(full||!model.equals(TranscriptStore.OPENAI)||requested.length()==0)
                throw new IllegalArgumentException("Use preceding audio with selected OpenAI clips only.");
            for(int i=0;i<requested.length();i++)
                if(!(requested.opt(i) instanceof String id)||!leads.add(id))
                    throw new IllegalArgumentException("Invalid preceding audio.");
        }
        if(full){
            if(ids.length()!=0)throw new IllegalArgumentException("Choose either the full meeting or selected clips.");
            return new Selection(model,true,speakers,List.of());
        }
        Set<String> keys=new HashSet<>();
        for(int i=0;i<ids.length();i++){
            if(!(ids.opt(i) instanceof String id)||!keys.add(id))throw new IllegalArgumentException("Invalid or duplicate clip.");
        }
        List<JSONObject> selected=new ArrayList<>();
        // Validate the entire selection before any upload. Missing sections
        // must still match the IDs the person saw when confirming the price.
        JSONObject previous=null;
        for(JSONObject clip:saved){
            boolean included=keys.remove(clip.getString("id"));
            boolean longEnough=clip.getDouble("end")-clip.getDouble("start")>=.09999999;
            // A confirmed silence is excluded from bulk recovery but can
            // always be selected explicitly. Unreliable text remains a gap.
            String mark=clip.optString("mark","");
            boolean missing=longEnough&&(mark.equals("unreliable")||
                mark.isEmpty()&&clip.optString("text","").isBlank()&&clip.isNull("fix"));
            if((included&&!longEnough)||(gaps&&included!=missing))
                throw new IllegalStateException("The selection changed. Review the clips and cost again.");
            if(included&&previous!=null&&leads.remove(previous.getString("id"))){
                if(previous.optInt("ordinal")+1!=clip.optInt("ordinal")||
                    Math.abs(previous.getDouble("end")-clip.getDouble("start"))>.001||
                    previous.optInt("transcribed")!=1||previous.optString("text").isBlank()||
                    !previous.optString("mark","").isEmpty()||!previous.isNull("fix")||
                    clip.getDouble("end")-clip.getDouble("start")<.19999999)
                    throw new IllegalArgumentException("Preceding clip is unavailable.");
                selected.add(new JSONObject(clip.toString()).put("lead",previous));
            }else if(included)selected.add(clip);
            previous=clip;
        }
        if(selected.isEmpty()||!keys.isEmpty()||!leads.isEmpty())throw new IllegalArgumentException("Select saved clips from this meeting.");
        return new Selection(model,false,false,selected);
    }

    static JSONObject run(QuibApp app,JSONObject args,Consumer<String> progress)throws Exception {
        Store store=app.store;
        String mid=args.getString("id");
        long revision=args.getLong("revision");
        Selection selection;
        synchronized(store){
            TranscriptStore.check(store,mid,revision);
            selection=select(args,"full".equals(args.optString("scope"))?List.of():TranscriptStore.clips(store,mid,true));
        }
        if(selection.model().equals(TranscriptStore.SCRIBE)){
            if(!app.keys.elevenPresent())throw new IllegalArgumentException("Save an ElevenLabs API key first.");
        }else if(!app.keys.present())throw new IllegalArgumentException("Save an OpenAI API key in Settings first.");
        if(selection.full()){
            JSONObject data=TranscriptionPass.full(app,mid,selection.model(),selection.speakers());
            return TranscriptStore.save(store,mid,revision,data);
        }
        JSONArray results=batch(selection.clips(),clip->{
            progress.accept("Transcribing clip "+clip.getInt("ordinal")+" · "+J.clock(clip.getDouble("start")));
            return TranscriptionPass.clip(app,mid,clip,selection.model());
        },app.keys::redact);
        return J.obj("revision",revision,"results",results);
    }

    interface Request { String send(JSONObject clip)throws Exception; }
    interface Explain { String describe(Exception e); }

    static JSONArray batch(List<JSONObject> clips,Request request,Explain explain)throws JSONException {
        JSONArray results=new JSONArray();
        boolean stopped=false;
        for(JSONObject clip:clips){
            JSONObject row=J.obj("id",clip.getString("id"),"text","");
            if(stopped)J.put(row,"error","Not sent because the previous request failed.");
            else try{
                String text=request.send(clip).strip();
                if(text.length()>12000)throw new IllegalArgumentException("This result is too long for a single clip.");
                J.put(row,"text",text);
            }catch(Exception error){
                // Preserve successes for review; never automatically repeat a
                // paid request or upload the rest after a transport failure.
                J.put(row,"error",explain.describe(error));
                stopped=true;
            }
            results.put(row);
        }
        return results;
    }
}
