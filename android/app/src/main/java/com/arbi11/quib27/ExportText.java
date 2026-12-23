package com.arbi11.quib27;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** Render only the selected fields. No raw database row, receipt or chat archive leaves the app. */
final class ExportText {
    private final boolean markdown;
    private final Writer out;
    ExportText(boolean markdown,OutputStream output){
        this.markdown=markdown;
        out=new BufferedWriter(new OutputStreamWriter(output,StandardCharsets.UTF_8));
    }

    static void metadata(JSONObject m,OutputStream out)throws Exception {
        JSONObject data=J.obj("title",m.getString("title"),"created_at",Instant.ofEpochMilli(m.getLong("created_at")).toString(),
            "duration_seconds",m.getDouble("duration"),"source",m.getString("mode"),"status",m.getString("status"));
        out.write((data.toString(2)+"\n").getBytes(StandardCharsets.UTF_8));
    }

    // Opt-in only. Explicit field lists deliberately exclude transcript,
    // questions, file paths, device IDs and raw provider errors.
    static void diagnostics(Store store,String mid,OutputStream output)throws Exception {
        Writer writer=new BufferedWriter(new OutputStreamWriter(output,StandardCharsets.UTF_8));
        JSONObject meeting=store.session(mid);
        JSONObject state=TranscriptStore.state(store,mid);
        String active=state.getString("primary");
        if(!active.equals("corrected")&&!active.equals("original"))active="full_pass";
        writer.write("{\"format\":1,\"primary\":\""+active+"\",\"duration_seconds\":"+meeting.getDouble("duration"));
        writer.write(",\"original_clips\":");
        writer.write(J.array(store.rows("SELECT e.ordinal,e.start,e.end,coalesce(nullif(g.reason,''),"+
            "CASE WHEN r.next_retry_at>0 THEN 'retry_paused' WHEN o.reason='failed' AND e.transcribed=1 THEN 'exhausted' "+
            "WHEN o.reason='empty' THEN (SELECT a.outcome FROM clip_attempts a WHERE a.evidence_id=e.id ORDER BY a.id DESC LIMIT 1) END,"+
            "o.reason,CASE WHEN e.transcribed=0 THEN 'pending' WHEN length(trim(e.text))>0 THEN 'speech' ELSE 'unknown' END) AS outcome,"+
            "coalesce(g.mark,'') AS mark,f.model AS correction FROM evidence e LEFT JOIN clip_outcomes o ON o.evidence_id=e.id "+
            "LEFT JOIN clip_flags g ON g.evidence_id=e.id LEFT JOIN clip_fixes f ON f.evidence_id=e.id "+
            "LEFT JOIN clip_retries r ON r.evidence_id=e.id WHERE e.meeting_id=? ORDER BY e.ordinal",mid)).toString());
        writer.write(",\"automatic_attempts\":");
        writer.write(J.array(store.rows("SELECT e.ordinal,a.at_ms,a.outcome,a.category,a.lead_ms,"+
            "CASE WHEN a.retry_at>0 THEN a.retry_at END AS scheduled_ms FROM clip_attempts a "+
            "JOIN evidence e ON e.id=a.evidence_id WHERE e.meeting_id=? ORDER BY a.id",mid)).toString());
        writer.write(",\"answer_coverage\":[");
        boolean comma=false;
        try(android.database.Cursor rows=store.db().rawQuery("SELECT q.elapsed,c.snapshot FROM question_coverage c "+
                "JOIN questions q ON q.id=c.question_id WHERE q.meeting_id=? AND q.status='done' ORDER BY q.created_at,q.rowid",
                new String[]{mid})){
            while(rows.moveToNext()){
                JSONObject entry=new JSONObject(rows.getString(1));
                J.put(entry,"asked_at_seconds",rows.getDouble(0));
                if(comma)writer.write(",");
                writer.write(entry.toString());
                comma=true;
            }
        }
        writer.write("]}\n");
        writer.flush();
    }

    // Keep imported text and answers literal even when opened in a Markdown viewer.
    // In particular, an image tag must not cause a remote image to be fetched.
    private String literal(String value){
        if(!markdown)return value;
        return value.replace("\\","\\\\").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
            .replace("[","\\[").replace("]","\\]").replace("*","\\*").replace("_","\\_")
            .replace("`","\\`").replace("#","\\#").replace("~","\\~");
    }
    private void heading(String value)throws IOException {
        out.write((markdown?"# ":"")+literal(J.normal(value))+"\n\n");
    }
    private void block(String label,String body)throws IOException {
        if(!label.isBlank()){
            String line=literal(J.normal(label));
            out.write(markdown?"**"+line+"**  \n":line+"\n");
        }
        out.write(literal(body)+"\n\n");
    }
    void finish()throws IOException {out.flush();}

    static void brief(JSONObject p,boolean md,OutputStream output)throws Exception {
        ExportText doc=new ExportText(md,output);
        doc.heading(p.getString("title")+" · Project brief");
        doc.block("",p.getString("brief"));
        doc.finish();
    }

    static void chat(Store store,String project,String source,String label,boolean md,OutputStream output)throws Exception {
        ExportText doc=new ExportText(md,output);
        doc.heading(label);
        for(JSONObject row:store.rows("SELECT role,text FROM knowledge_current WHERE project_id=? AND context_id=? ORDER BY ordinal",project,source))
            doc.block(row.optString("role"),row.optString("text"));
        doc.finish();
    }

    // The chooser and renderer must agree about which clips are included, even
    // when a formerly empty or failed clip now has an accepted correction.
    static String transcriptRows(String kind) {
        return switch(kind){
            case "transcript" -> "SELECT e.ordinal,e.start,e.end,e.text,e.transcribed,v.model,"+ClipQueue.REASON+" AS reason "+
                "FROM current_evidence e LEFT JOIN clip_retries r ON r.evidence_id=e.id LEFT JOIN transcript_state t ON t.meeting_id=e.meeting_id "+
                "LEFT JOIN transcript_versions v ON v.id=t.active AND v.meeting_id=e.meeting_id WHERE e.meeting_id=?";
            case "original","corrected" -> {
                boolean fixes=kind.equals("corrected");
                yield "SELECT e.ordinal,e.start,e.end,CASE WHEN g.mark<>'' THEN '' ELSE "+(fixes?"coalesce(f.text,e.text)":"e.text")+" END AS text,"+
                    (fixes?"CASE WHEN f.evidence_id IS NULL THEN e.transcribed ELSE 1 END":"e.transcribed")+" AS transcribed,"+
                    "coalesce(nullif(g.mark,''),nullif(g.reason,''),CASE WHEN r.next_retry_at>0 THEN 'retrying' "+
                    "WHEN o.reason='empty' THEN (SELECT a.outcome FROM clip_attempts a WHERE a.evidence_id=e.id ORDER BY a.id DESC LIMIT 1) END,o.reason,'') AS reason "+
                    "FROM evidence e LEFT JOIN clip_flags g ON g.evidence_id=e.id LEFT JOIN clip_fixes f ON f.evidence_id=e.id "+
                    "LEFT JOIN clip_outcomes o ON o.evidence_id=e.id LEFT JOIN clip_retries r ON r.evidence_id=e.id WHERE e.meeting_id=?";
            }
            default -> throw new IllegalArgumentException("Unknown transcript.");
        };
    }

    static void document(Store store,String id,String kind,String version,String label,String title,boolean md,OutputStream output)throws Exception {
        ExportText doc=new ExportText(md,output);
        doc.heading(title+" · "+label);
        // Store's meeting UI paginates results. Export reads every selected row in
        // chronological order, including questions older than the visible window.
        switch(kind){
            case "transcript","original","corrected" -> doc.transcript(store.rows(transcriptRows(kind)+" ORDER BY ordinal",id));
            case "enhanced" -> doc.enhanced(new JSONObject(
                store.one("SELECT payload FROM transcript_versions WHERE meeting_id=? AND id=?",id,version).getString("payload")));
            case "discussion" -> doc.discussion(store.rows(
                "SELECT q.question,q.answer,q.elapsed,q.status,d.after_data AS discussion FROM questions q "+
                "LEFT JOIN events d ON d.id=q.id AND d.origin='discussion' "+
                "WHERE q.meeting_id=? ORDER BY q.created_at,q.rowid",id));
            case "insights" -> doc.insights(store.rows(
                "SELECT title,text,kind,status,stage,owner,due,human_confirmed FROM cards "+
                "WHERE meeting_id=? AND status!='dismissed' ORDER BY created_at,rowid",id));
            case "references" -> {
                String project=store.session(id).getString("project_id");
                doc.citations(store,project,"Question",store.rows(
                    "SELECT citations,web_links FROM questions WHERE meeting_id=? ORDER BY created_at,rowid",id));
                doc.citations(store,project,"Suggestion",store.rows(
                    "SELECT citations FROM cards WHERE meeting_id=? AND status!='dismissed' ORDER BY created_at,rowid",id));
            }
            default -> throw new IllegalArgumentException("Unknown document.");
        }
        doc.finish();
    }

    // An OpenAI full pass has an audio window, not a precise word timestamp.
    private static String stamp(JSONObject row,String model){
        if(row.isNull("start"))return "";
        String start=J.clock(row.optDouble("start"));
        return TranscriptStore.OPENAI.equals(model)&&!row.isNull("end")?start+"–"+J.clock(row.optDouble("end")):start;
    }

    void transcript(List<JSONObject> rows)throws IOException {
        for(JSONObject row:rows){
            String body=row.optInt("transcribed")==1?row.optString("text"):"[Not transcribed]";
            String why=row.optString("reason");
            if((body.isBlank()||row.optInt("transcribed")==0)&&!why.isEmpty()){
                String label=switch(why){
                    case "signal" -> "No signal";
                    case "quiet" -> "Likely silence";
                    case "possible_speech" -> "Possible speech, no words returned";
                    case "echo","low_input","unreliable" -> "Text held for review";
                    case "no_speech" -> "Marked as no speech";
                    case "short" -> "Clip too short";
                    case "retrying" -> "Retry pending";
                    case "exhausted" -> "Retries exhausted";
                    case "failed" -> row.optInt("transcribed")==1?"Retries exhausted":"Transcription stopped";
                    default -> "No words returned";
                };
                block(stamp(row,TranscriptStore.OPENAI),"["+label+"]");
            }else if(!body.isBlank())block(stamp(row,row.optString("model")),body);
        }
    }

    void enhanced(JSONObject payload)throws Exception {
        boolean wrote=false;
        for(JSONObject turn:J.list(payload.optJSONArray("turns"))){
            if(turn.optString("text").isBlank())continue;
            String label=stamp(turn,payload.optString("model"))+" ";
            if(!turn.isNull("speaker"))label+=turn.optString("speaker");
            block(label,turn.getString("text"));
            wrote=true;
        }
        if(!wrote)block("",payload.getString("text"));
    }

    void discussion(List<JSONObject> rows)throws IOException {
        int number=0;
        for(JSONObject row:rows){
            String label="Question "+(++number)+" · "+J.clock(row.optDouble("elapsed",0));
            JSONObject topic=MeetingNotes.discussion(row);
            if(topic!=null&&!topic.optString("title").isBlank())label+=" · "+topic.optString("title");
            block(label,row.optString("question"));
            String text=row.optString("answer");
            block("Answer",text.isBlank()?"[No saved answer]":text);
        }
    }

    void insights(List<JSONObject> rows)throws IOException {
        int number=0;
        for(JSONObject row:rows){
            String label="Suggestion "+(++number)+" · "+row.optString("kind")+" · "+row.optString("status");
            if(row.optInt("human_confirmed")==1)label+=" · confirmed";
            else if("commitment".equals(row.optString("kind")))label+=" · "+row.optString("stage");
            String body=row.optString("title");
            String detail=row.optString("text");
            if(!detail.isBlank()&&!detail.equals(body))body+="\n"+detail;
            if(!row.optString("owner").isBlank())body+="\nOwner · "+row.optString("owner");
            if(!row.optString("due").isBlank())body+="\nDue · "+row.optString("due");
            block(label,body);
        }
    }

    private void citations(Store store,String project,String group,List<JSONObject> rows)throws Exception {
        int number=0;
        for(JSONObject row:rows){
            String label=group+" "+(++number);
            Set<String> links=new HashSet<>();
            for(String key:List.of("citations","web_links")){
                for(JSONObject ref:J.list(new JSONArray(row.optString(key,"[]")))){
                    if(ref.has("url")){
                        String url=ref.optString("url");
                        if(WebResearch.allowedUrl(url)&&links.add(url))
                            block(label+" · "+ref.optString("title","Web"),url);
                    }else if(ref.has("quote")){
                        // Resolve only a label and location. Never pull in the full
                        // underlying passage or add a cited file to the selection.
                        List<JSONObject> match=store.rows("SELECT e.locator,coalesce(s.title,c.title) AS title "+
                            "FROM evidence e LEFT JOIN sessions s ON s.id=e.meeting_id AND s.project_id=e.project_id "+
                            "LEFT JOIN sources c ON c.id=e.context_id AND c.project_id=e.project_id "+
                            "WHERE e.project_id=? AND e.id=? UNION ALL "+
                            "SELECT l.locator,s.title FROM transcript_lines l JOIN sessions s ON s.id=l.meeting_id "+
                            "WHERE s.project_id=? AND l.id=?",project,ref.optString("id"),project,ref.optString("id"));
                        String source=match.isEmpty()?"Saved citation":match.get(0).optString("title")+" · "+match.get(0).optString("locator");
                        block(label+" · "+source,ref.optString("quote"));
                    }
                }
            }
        }
    }
}
