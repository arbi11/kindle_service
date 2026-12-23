package com.arbi11.quib27;

import org.json.*;
import java.io.*;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Each catalog item is exactly one selectable output. File paths stay in native code. */
final class ExportPlan {
    private final Store store;
    private final String scope,id;
    private String title="The Quib";
    private final JSONArray projects=new JSONArray(),meetings=new JSONArray(),items=new JSONArray();
    private final Map<String,Factory> entries=new LinkedHashMap<>();
    private final ExportFiles.Names projectNames=new ExportFiles.Names();
    private int skipped,missing;

    @FunctionalInterface private interface Factory {
        ExportFiles.Entry create(File dir,String audio,String text);
    }

    private ExportPlan(Store store,String scope,String id)throws Exception {
        this.store=store; this.scope=scope; this.id=id;
        List<JSONObject> selected=switch(scope){
            case "all" -> {
                if(!id.isEmpty())throw new IllegalArgumentException("Choose a valid export scope.");
                yield store.rows("SELECT id,title,brief,created_at FROM projects ORDER BY created_at DESC,id");
            }
            case "project" -> List.of(store.project(id));
            case "meeting" -> List.of(store.project(store.session(id).getString("project_id")));
            default -> throw new IllegalArgumentException("Choose a meeting, project or library.");
        };
        for(JSONObject project:selected)project(project);
    }

    static JSONObject catalog(Store store,String scope,String id)throws Exception {
        ExportPlan plan=new ExportPlan(store,scope,id);
        return J.obj("title",plan.title,"projects",plan.projects,"meetings",plan.meetings,
            "items",plan.items,"skipped",plan.skipped,"missing",plan.missing);
    }

    static List<File> write(Store store,JSONObject args,File directory)throws Exception {
        String audio=args.optString("audio","m4a"),text=args.optString("text","txt");
        if(!Set.of("m4a","wav").contains(audio)||!Set.of("txt","md").contains(text))
            throw new IllegalArgumentException("Choose a valid audio and text format.");
        // Rebuild from authorized rows, never interpret paths, SQL or raw database
        // fields from a selection. Reject a stale selection instead of omitting it.
        ExportPlan plan=new ExportPlan(store,args.getString("scope"),args.getString("id"));
        Set<String> checked=selection(args.getJSONArray("items"),plan.entries.keySet());
        List<ExportFiles.Entry> out=new ArrayList<>();
        for(String key:checked)out.add(plan.entries.get(key).create(directory,audio,text));
        return ExportFiles.write(directory,plan.title,out);
    }

    static Set<String> selection(JSONArray items,Set<String> available){
        Set<String> checked=new LinkedHashSet<>();
        for(int i=0;i<items.length();i++){
            if(!(items.opt(i) instanceof String key)||!available.contains(key))
                throw new IllegalArgumentException("An export item is unavailable. Reopen Export and try again.");
            checked.add(key);
        }
        if(checked.isEmpty())throw new IllegalArgumentException("Select at least one item to export.");
        return checked;
    }

    private JSONObject add(String key,String kind,String label,String project,JSONArray links,
                           long bytes,boolean formatted,Factory factory){
        if(entries.put(key,factory)!=null)throw new IllegalStateException("Duplicate export item.");
        JSONObject item=J.obj("id",key,"kind",kind,"title",label,"project_id",project,"meeting_ids",links,
            "bytes",bytes,"applies_text_format",formatted);
        items.put(item);
        return item;
    }

    private void project(JSONObject p)throws Exception {
        String project=p.getString("id"),name=p.getString("title");
        if("project".equals(scope))title=name;
        projects.put(J.obj("id",project,"title",name,"created_at",p.optLong("created_at")));
        String root="all".equals(scope)?projectNames.next(name,"")+"/":"";
        ExportFiles.Names names=new ExportFiles.Names();
        String context=names.next("Project context","");
        String attachments=names.next("Attachments","");
        Map<String,String> meetingFolders=new HashMap<>();
        boolean single="meeting".equals(scope);
        List<JSONObject> sessions=single?List.of(store.session(id)):
            store.rows("SELECT id,title,project_id,status,capture_active,duration,mode,created_at FROM sessions "+
                "WHERE project_id=? ORDER BY created_at DESC,id",project);
        for(JSONObject m:sessions){
            if(m.optInt("capture_active")!=0||Set.of("starting","listening","processing","importing").contains(m.optString("status"))){
                if(single)throw new IllegalStateException("Finish or pause the meeting before exporting.");
                skipped++;
                continue;
            }
            String mid=m.getString("id"),label=m.getString("title");
            if(single)title=label;
            String meetingFolder=single?"":root+names.next(label,"");
            meetingFolders.put(mid,meetingFolder);
            meetings.put(J.obj("id",mid,"title",label,"project_id",project,"created_at",m.optLong("created_at")));
            meeting(m,meetingFolder);
        }
        String folder=root+context;
        if(!single&&!p.optString("brief").isBlank()){
            add("brief:"+project,"context","Project brief",project,new JSONArray(),p.optString("brief").length(),true,
                (dir,a,t)->new ExportFiles.Entry(folder,"Project brief","."+t,name+" - Project brief",
                    out->ExportText.brief(p,"md".equals(t),out)));
        }
        Map<String,JSONArray> links=new HashMap<>();
        for(JSONObject link:store.rows("SELECT f.source_id,f.meeting_id FROM meeting_files f "+
                "JOIN sessions m ON f.meeting_id=m.id WHERE m.project_id=? ORDER BY f.added_at,f.rowid",project)){
            JSONArray group=links.computeIfAbsent(link.getString("source_id"),k->new JSONArray());
            if(meetingFolders.containsKey(link.getString("meeting_id")))group.put(link.getString("meeting_id"));
        }
        for(JSONObject source:store.rows("SELECT id,title,kind,file,detail FROM sources "+
                "WHERE project_id=? AND kind!='brief' ORDER BY created_at,rowid",project)){
            String sourceId=source.getString("id"),label=source.getString("title");
            JSONArray owners=links.getOrDefault(sourceId,new JSONArray());
            boolean linked=owners.length()!=0;
            if(!linked&&(single||links.containsKey(sourceId)))continue;
            if("chat".equals(source.getString("kind"))){
                if(single||linked)continue;
                // A retained chat file can contain unrelated conversations.
                long bytes=store.one("SELECT sum(length(CAST(text AS BLOB))) AS n FROM knowledge_current "+
                    "WHERE project_id=? AND context_id=?",project,sourceId).optLong("n");
                if(bytes==0){missing++;continue;}
                add("chat:"+sourceId,"context",label,project,owners,bytes,true,
                    (dir,a,t)->new ExportFiles.Entry(folder+"/Chats",label,"."+t,label,
                        out->ExportText.chat(store,project,sourceId,label,"md".equals(t),out)));
            }else{
                File file=original(new File(store.app.getFilesDir(),"attachments"),source.optString("file"));
                if(file==null){missing++;continue;}
                String ext=extension(source);
                String stem=label.toLowerCase(Locale.ROOT).endsWith(ext)?label.substring(0,label.length()-ext.length()):label;
                // Nest unique documents under their meeting. Shared originals are
                // written once at project level regardless of how many meetings link them.
                String path=!linked?folder+"/Files":!single&&owners.length()==1?
                    meetingFolders.get(owners.getString(0))+"/"+attachments:root+attachments;
                add("attachment:"+sourceId,linked?"attachment":"context",label,project,owners,file.length(),false,
                    (dir,a,t)->new ExportFiles.Entry(path,stem,ext,stem,out->Files.copy(file.toPath(),out)));
            }
        }
    }

    static File original(File directory,String path)throws IOException {
        File file=new File(path);
        // Android can expose a single private root through /data/data and /data/user/0.
        // Accept that alias but never follow links at the attachment or file itself.
        if(!file.isAbsolute()||!file.isFile()||file.length()==0||
            Files.isSymbolicLink(directory.toPath())||Files.isSymbolicLink(file.toPath()))return null;
        File expected=new File(directory.getCanonicalFile(),file.getName());
        return expected.equals(file.getCanonicalFile())?expected:null;
    }

    private static String extension(JSONObject source){
        String detail=source.optString("detail");
        String kind=source.optString("kind");
        String fallback=switch(kind){case "text"->"txt";case "image"->"jpg";default->kind;};
        String format=fallback;
        if(!detail.isEmpty())try{format=new JSONObject(detail).optString("format",fallback);}
        catch(JSONException ignored){/* Older document imports did not store the format. */}
        if(!Set.of("pdf","docx","pptx","xlsx","csv","txt","md","png","jpg","webp").contains(format))
            return ".bin";
        String name=source.optString("title").toLowerCase(Locale.ROOT);
        if(format.equals("jpg")&&name.endsWith(".jpeg"))return ".jpeg";
        if(format.equals("md")&&name.endsWith(".markdown"))return ".markdown";
        return "."+format;
    }

    private void meeting(JSONObject m,String folder)throws Exception {
        String mid=m.getString("id"),project=m.getString("project_id"),name=m.getString("title");
        JSONArray link=new JSONArray().put(mid);
        if(m.optDouble("duration",0)>0){
            long size=MeetingAudio.estimate(store,mid,"m4a");
            if(size>0){
                JSONObject audio=add("audio:"+mid,"audio","Audio recording",project,link,size,false,
                    (dir,a,t)->new ExportFiles.Entry(folder,"Recording","."+a,name+" - Recording",
                        ExportFiles.media(dir,file->MeetingAudio.write(store,mid,file,a))));
                J.put(audio,"wav_bytes",MeetingAudio.estimate(store,mid,"wav"));
            }else missing++;
        }else if("import".equals(m.optString("mode")))missing++;

        transcripts(m,folder);
        JSONObject questions=store.one("SELECT sum(length(CAST(question AS BLOB))+length(CAST(answer AS BLOB))+20) AS bytes,"+
            "sum(CASE WHEN citations!='[]' OR web_links!='[]' THEN length(citations)+length(web_links) ELSE 0 END) AS refs "+
            "FROM questions WHERE meeting_id=?",mid);
        JSONObject cards=store.one("SELECT sum(length(CAST(title AS BLOB))+length(CAST(text AS BLOB))+16) AS bytes,"+
            "sum(CASE WHEN citations!='[]' THEN length(citations) ELSE 0 END) AS refs "+
            "FROM cards WHERE meeting_id=? AND status!='dismissed'",mid);
        if(questions.optLong("bytes")>0)document(m,folder,"discussion","Assistant discussion",questions.optLong("bytes"));
        if(cards.optLong("bytes")>0)document(m,folder,"insights","Suggestions & insights",cards.optLong("bytes"));
        long refs=cards.optLong("refs")+questions.optLong("refs");
        if(refs>0)document(m,folder,"references","References & citations",refs);
        add("metadata:"+mid,"metadata","Meeting information",project,link,180+name.length(),false,
            (dir,a,t)->new ExportFiles.Entry(folder,"Meeting information",".json",name+" - Meeting information",
                out->ExportText.metadata(store.session(mid),out)));
        long diagnosticBytes=store.one("SELECT count(*)*144+(SELECT count(*)*104 FROM clip_attempts a "+
            "JOIN evidence x ON x.id=a.evidence_id WHERE x.meeting_id=?)+coalesce((SELECT sum(length(c.snapshot)+48) "+
            "FROM question_coverage c JOIN questions q ON q.id=c.question_id WHERE q.meeting_id=?),0) AS bytes "+
            "FROM evidence WHERE meeting_id=?",mid,mid,mid).optLong("bytes");
        if(diagnosticBytes>0)add("diagnostics:"+mid,"diagnostics","Transcript diagnostics",project,link,diagnosticBytes,false,
            (dir,a,t)->new ExportFiles.Entry(folder,"Transcript diagnostics",".json",name+" - Transcript diagnostics",
                out->ExportText.diagnostics(store,mid,out)));
    }

    /** Publish each copy once. The Transcript group always follows the chosen primary. */
    private void transcripts(JSONObject m,String folder)throws Exception {
        String mid=m.getString("id");
        JSONObject state=TranscriptStore.state(store,mid);
        String active=state.getString("primary");
        long revision=state.getLong("revision");
        boolean fixes=TranscriptStore.hasFixes(store,mid);
        List<JSONObject> versions=store.rows("SELECT id,model,created_at,length(CAST(payload AS BLOB)) AS bytes "+
            "FROM transcript_versions WHERE meeting_id=? ORDER BY created_at DESC,id",mid);
        Map<String,String> labels=new HashMap<>();
        DateTimeFormatter date=DateTimeFormatter.ofPattern("MMM d yyyy, HH:mm:ss",Locale.getDefault())
            .withZone(ZoneId.systemDefault());
        Map<String,Integer> counts=new HashMap<>();
        for(JSONObject v:versions){
            String model=TranscriptStore.SCRIBE.equals(v.getString("model"))?"Scribe v3":"GPT-Transcribe";
            String label=model+" · "+date.format(Instant.ofEpochMilli(v.getLong("created_at")));
            int n=counts.merge(label,1,Integer::sum);
            labels.put(v.getString("id"),n==1?label:label+" ("+n+")");
        }
        String name=switch(active){
            case "original" -> "Original";
            case "corrected" -> "Corrected";
            default -> labels.get(active);
        };
        String title=fixes||!versions.isEmpty()?"Primary transcript · "+name:"Transcript";
        transcript(m,folder,"transcript",title,revision);
        if(!"original".equals(active))transcript(m,folder,"original","Original transcript",revision);
        if(fixes&&!"corrected".equals(active))transcript(m,folder,"corrected","Corrected transcript",revision);
        for(JSONObject v:versions){
            String version=v.getString("id");
            if(!active.equals(version))
                document(m,folder,"enhanced",version,labels.get(version),v.getLong("bytes")/2,revision);
        }
    }

    private void transcript(JSONObject m,String folder,String kind,String label,long revision){
        JSONObject speech=store.one("SELECT sum(CASE WHEN transcribed=1 AND length(trim(text))>0 "+
            "THEN length(CAST(text AS BLOB))+10 ELSE 0 END) AS bytes,max(transcribed=0 OR length(trim(text))=0 AND reason NOT IN ('signal','quiet','no_speech')) AS pending "+
            "FROM ("+ExportText.transcriptRows(kind)+")",m.optString("id"));
        if(speech.optLong("bytes")>0){
            JSONObject item=document(m,folder,kind,"",label,speech.optLong("bytes"),revision);
            J.put(item,"partial",speech.optInt("pending")!=0);
        }
    }

    private void document(JSONObject m,String folder,String kind,String label,long bytes){
        document(m,folder,kind,"",label,bytes,-1);
    }

    private JSONObject document(JSONObject m,String folder,String kind,String version,String label,long bytes,long revision){
        String mid=m.optString("id"),title=m.optString("title");
        // If a correction or the primary changes, an old selection cannot silently
        // export different words when the native catalog is rebuilt.
        String key=kind+":"+mid+(version.isEmpty()?"":":"+version)+(revision<=0?"":":"+revision);
        return add(key,kind,label,m.optString("project_id"),new JSONArray().put(mid),bytes,true,
            (dir,a,t)->new ExportFiles.Entry(folder,label,"."+t,title+" - "+label,
                out->{
                    ExportText.document(store,mid,kind,version,label,title,"md".equals(t),out);
                    // Long audio exports can leave time to switch versions after
                    // selection. Discard the staged output if it changed mid-write.
                    if(revision>=0&&TranscriptStore.state(store,mid).getLong("revision")!=revision)
                        throw new IOException("The transcript changed. Reopen Export and select the version again.");
                }));
    }
}
