package com.arbi11.quib27;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** Plain text only. The revision changes on late or corrected speech, even at the same audio cutoff. */
final class DriveText {
    private DriveText() {}

    // Keep the handoff independent of names, private meeting data and future edits.
    static String chatGptPrompt(String url){
        return "Use Google Drive to read this meeting transcript.\n\n"+url+"\n\n"+
            "Reopen it for each question. Report the latest speech timestamp, cite relevant times and flag gaps. "+
            "If you can’t read it, tell me.";
    }

    record Links(String transcriptId,String assistantId){
        boolean hasAssistant(){return valid(assistantId);}
        private static boolean valid(String id){return id!=null&&id.matches("[A-Za-z0-9_-]{1,256}");}
        String url(boolean assistant){
            String id=assistant?assistantId:transcriptId;
            if(!valid(id))throw new IllegalStateException("Wait for this file to sync to Google Drive.");
            return assistant?"https://drive.google.com/file/d/"+id+"/view":"https://docs.google.com/document/d/"+id+"/edit";
        }
        String copyLinks(boolean both){
            return both?("Transcript · meeting speech\n"+url(false)+"\n\nAssistant.json · private suggestions and Q&A\n"+url(true)):url(false);
        }
        String prompt(){
            if(!hasAssistant())return chatGptPrompt(url(false));
            return "Read both Google Drive files before each answer.\n\n"+copyLinks(true)+
                "\n\nReport the latest speech timestamp. Cite times and flag gaps or missing files. Keep assistant ideas separate from what was said.";
        }
        String checkedPrompt(String preview){
            // A second file may have synced since preview. Never add a private
            // conversation link the user didn't see before tapping Copy.
            String single=chatGptPrompt(url(false));
            if(single.equals(preview))return single;
            String current=prompt();
            if(current.equals(preview))return current;
            throw new IllegalStateException("The meeting links changed. Reopen the ChatGPT prompt.");
        }
    }

    static String render(double duration,List<JSONObject> rows){
        StringBuilder body=new StringBuilder();
        int gaps=0;
        boolean untimed=false;
        String last="";
        double latest=-1;
        for(JSONObject row:rows){
            String reason=row.isNull("reason")?"":row.optString("reason");
            String text=row.isNull("text")?"":row.optString("text").strip();
            boolean speech=row.optInt("transcribed")==1&&!text.isBlank()&&
                (reason.isEmpty()||reason.equals("speech"));
            double start=row.optDouble("start",-1),end=row.optDouble("end",-1);
            // A diarized turn without an end uses the recording duration as a
            // retrieval cutoff. Never present that cutoff as a speech timestamp.
            String stamp=start<0?"Full recording":J.clock(start);
            if(start>=0&&end>start&&!TranscriptStore.SCRIBE.equals(row.optString("model")))
                stamp+="–"+J.clock(end);
            if(!speech){
                gaps++;
                text="["+missing(reason,row.optInt("transcribed")==1)+"]";
            }else if(start<0)untimed=true;
            else if(start>=latest){
                latest=start;
                last=stamp;
            }
            body.append('\n').append('[').append(stamp).append("] ").append(text);
        }
        String coverage=last.isEmpty()?(untimed?"Text without timestamps":"No text available yet"):"Latest text at "+last;
        if(gaps>0)coverage+=" · "+gaps+(gaps==1?" interval":" intervals")+" without text";
        String snapshot="Audio through "+J.clock(duration)+" · "+coverage+"\n"+body;
        return "Transcript · revision "+revision(snapshot)+"\n"+snapshot.stripTrailing();
    }

    private static String missing(String reason,boolean processed){
        return switch(reason){
            case "signal" -> "No signal";
            case "quiet" -> "Likely silence";
            case "possible_speech" -> "Possible speech, no words returned";
            case "echo","low_input","unreliable" -> "Text held for review";
            case "no_speech" -> "Marked as no speech";
            case "short" -> "Clip too short";
            case "retrying" -> "Retry pending";
            case "failed","exhausted" -> "Transcription failed";
            default -> processed?"No text available":"Transcription pending";
        };
    }

    private static String revision(String snapshot){
        try{
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(snapshot.getBytes(StandardCharsets.UTF_8));
            StringBuilder value=new StringBuilder();
            for(int i=0;i<6;i++)value.append(String.format(Locale.ROOT,"%02x",hash[i]&255));
            return value.toString();
        }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
}
