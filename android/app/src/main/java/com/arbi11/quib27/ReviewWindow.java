package com.arbi11.quib27;

import java.util.List;
import org.json.JSONObject;

/** Compare actual recorded time, not a fixed number of audio files. */
record ReviewWindow(JSONObject last, boolean silent) {
    // Store.context includes the six most recent segments. Never acknowledge
    // speech older than the context passed to this review.
    static final int LIMIT=6;

    static ReviewWindow next(List<JSONObject> pending, boolean recording){
        boolean silent=false;
        double start=0;
        JSONObject last=null;
        for(int i=0;i<Math.min(LIMIT,pending.size());i++){
            JSONObject clip=pending.get(i);
            // Never cross a hole, even if the final recording is still uploading.
            if(clip.optInt("transcribed")!=1)break;
            String text=clip.optString("text").strip();
            if(i==0){
                start=clip.optDouble("start");
                silent=text.isEmpty();
            }else if(silent!=text.isEmpty()){
                // Keep the final spoken clip as the review's anchor. The silence
                // that follows is acknowledged separately without calling a model.
                return new ReviewWindow(last,silent);
            }
            last=clip;
            double seconds=clip.optDouble("end")-start;
            boolean question=text.endsWith("?")||text.endsWith("？")||text.endsWith("؟");
            // A backlog can already contain the response. Include it rather
            // than paying for a review of an isolated, now-answered question.
            boolean answerReady=question&&i+1<Math.min(LIMIT,pending.size())&&
                pending.get(i+1).optInt("transcribed")==1&&!pending.get(i+1).optString("text").isBlank();
            if(!silent&&(seconds>=28||question&&seconds>=15||i+1==LIMIT))
                return new ReviewWindow(answerReady?pending.get(i+1):clip,false);
        }
        if(last==null||recording&&!silent)return null;
        return new ReviewWindow(last,silent);
    }
}
