package com.arbi11.quib27;

import android.content.*;
import android.net.Uri;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Application-owned share inbox; activity changes never own a download or its result. */
final class SharedImports {
    private final QuibApp app;
    private final File folder;
    SharedImports(QuibApp app){
        this.app=app;folder=new File(app.getFilesDir(),"shared-inbox");
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IllegalStateException("Shared import storage is unavailable.");
        for(File file:records())try{
            JSONObject row=read(file.getName().replace(".json",""));
            if(List.of("importing","preparing").contains(row.optString("status"))){
                if("preparing".equals(row.optString("status"))){
                    JSONArray items=row.optJSONArray("items");
                    if(items==null||items.length()==0)J.put(row,"invalid",true);
                    else {JSONArray errors=row.optJSONArray("errors");if(errors==null)errors=new JSONArray();errors.put(J.obj("name","Remaining shared files","message","File copying was interrupted. Share any missing files again."));J.put(row,"errors",errors);}
                }
                boolean needsFiles="preparing".equals(row.optString("status"))&&row.optBoolean("invalid");
                J.put(row,"status","error");J.put(row,"progress","");J.put(row,"error",needsFiles?"File copying was interrupted. Share the files again from the original app.":"The import was interrupted. Retry to finish.");write(row);
            }
        }catch(Exception ignored){}
    }
    static boolean accepts(Intent intent){return Intent.ACTION_SEND.equals(intent.getAction())||Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction());}
    String receive(Intent intent)throws Exception {
        if(!accepts(intent))throw new IllegalArgumentException("Choose an item to share.");
        JSONObject row=J.obj("id",J.id(),"title","Shared item","status","ready","kind","text","created_at",System.currentTimeMillis(),"progress","","error","","project_id","");
        try {
            if(pending().length()>=10)throw new IllegalArgumentException("Finish or remove a pending shared import first.");
            CharSequence value=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);String text=value==null?"":value.toString();
            if(text.isBlank()&&intent.getStringExtra(Intent.EXTRA_HTML_TEXT)!=null)text=MeetingFile.htmlText(intent.getStringExtra(Intent.EXTRA_HTML_TEXT));
            String subject=intent.getStringExtra(Intent.EXTRA_SUBJECT);if(subject!=null&&!subject.isBlank())J.put(row,"title",subject.substring(0,Math.min(200,subject.length())));
            String url=ChatShares.sharedUrlInText(text);
            LinkedHashSet<Uri> uris=new LinkedHashSet<>();
            if(Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())){ArrayList<Uri> list=intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM,Uri.class);if(list!=null)uris.addAll(list);}
            else {Uri uri=intent.getParcelableExtra(Intent.EXTRA_STREAM,Uri.class);if(uri!=null)uris.add(uri);}
            ClipData clips=intent.getClipData();if(clips!=null)for(int i=0;i<clips.getItemCount();i++){Uri uri=clips.getItemAt(i).getUri();if(uri!=null)uris.add(uri);}
            if(!url.isEmpty()){
                J.put(row,"kind","link");J.put(row,"url",url);J.put(row,"title",ChatShares.claude(url)?"Claude conversation":"ChatGPT conversation");
            }else if(!uris.isEmpty()){
                if(uris.size()>20)throw new IllegalArgumentException("Share up to 20 files at a time.");
                JSONArray list=new JSONArray();for(Uri uri:uris){if(!"content".equals(uri.getScheme()))throw new IllegalArgumentException("Share files using Android’s file sharing option.");list.put(uri.toString());}
                J.put(row,"kind","files");J.put(row,"uris",list);J.put(row,"status","preparing");J.put(row,"title",uris.size()==1?"Shared file":uris.size()+" shared files");
            }else {
                ChatInput.pasted("Shared text",text);J.put(row,"text",text);if(subject==null||subject.isBlank())J.put(row,"title","Shared text");
            }
        }catch(Exception e){J.put(row,"status","error");J.put(row,"error",app.keys.redact(e));J.put(row,"invalid",true);}
        write(row);String id=row.optString("id");if("preparing".equals(row.optString("status")))app.files.submit(()->prepare(id));return id;
    }
    private static JSONObject fileItem(Documents.LocalFile file,String kind,JSONArray options) {
        JSONObject item=J.obj("path",file.file().getAbsolutePath(),"name",file.title(),"mime",file.mimeType(),"kind",kind,"retained",false);
        if(options!=null){
            if(options.length()==1)J.put(item,"index",0);
            else J.put(item,"options",options);
        }
        return item;
    }
    synchronized String queueArchive(String project,Documents.LocalFile file,JSONArray choices)throws Exception {
        if(pending().length()>=10)throw new IllegalArgumentException("Finish or remove a pending shared import first.");
        String id=J.id();
        write(J.obj("id",id,"title","Claude export","status","ready","kind","files","created_at",System.currentTimeMillis(),
            "progress","","error","","project_id",project,"items",new JSONArray().put(fileItem(file,"conversation",choices))));
        return id;
    }
    private void prepare(String id){
        try {
            JSONObject row=read(id);JSONArray items=new JSONArray(),errors=new JSONArray(),uris=row.getJSONArray("uris");
            for(int i=0;i<uris.length();i++){
                if("cancelled".equals(read(id).optString("status")))break;
                progress(id,"Saving shared file "+(i+1)+" of "+uris.length()+"…");
                try {
                    Uri uri=Uri.parse(uris.getString(i));String mime=app.getContentResolver().getType(uri);
                    String kind="application/pdf".equals(mime)?"pdf":mime!=null&&(mime.startsWith("audio/")||mime.startsWith("video/"))?"recording":"conversation";
                    Documents.LocalFile file=Documents.copy(app,uri,kind);
                    try{
                        if("conversation".equals(kind)){
                            try{
                                String ext=MeetingFile.extension(file.title(),mime);
                                if(!"html".equals(ext))kind="attachment";
                            }catch(IllegalArgumentException ignored){ /* JSON, ZIP or chat export. */ }
                        }
                        JSONArray options="conversation".equals(kind)?ClaudeArchive.choices(file.file(),file.title(),file.mimeType()):null;
                        items.put(fileItem(file,kind,options));
                    }catch(Exception e){file.file().delete();throw e;}
                }catch(Exception e){errors.put(J.obj("name","Shared file "+(i+1),"message",app.keys.redact(e)));}
                synchronized(this){
                    if("cancelled".equals(read(id).optString("status"))){
                        deleteUnretained(J.obj("items",items));return;
                    }
                    update(id,J.obj("items",items,"errors",errors));
                }
            }
            synchronized(this){
                if("cancelled".equals(read(id).optString("status"))){deleteUnretained(J.obj("items",items));return;}
                String reason=errors.length()>0?errors.getJSONObject(0).optString("message"):"The shared files could not be read. Share them again from the original app.";
                update(id,J.obj("status",items.length()>0?"ready":"error","invalid",items.length()==0,"progress","","error",items.length()==0?reason:""));
            }
        }catch(Exception e){fail(id,e);}
    }
    JSONObject start(String id,String project,JSONObject choices,Store.MeetingOptions settings)throws Exception {
        app.store.project(project);
        synchronized(this){JSONObject row=read(id);String status=row.optString("status");
            if(List.of("importing","done").contains(status))return view(id);
            if(row.optBoolean("invalid")||List.of("cancelled","preparing").contains(status))throw new IllegalArgumentException("This shared item is not ready to import.");
            JSONArray items=row.optJSONArray("items");
            if(items!=null)for(int i=0;i<items.length();i++){
                JSONObject item=items.getJSONObject(i);
                JSONArray options=item.optJSONArray("options");
                if(options==null||item.optBoolean("retained"))continue;
                int index=choices==null?-1:choices.optInt(String.valueOf(i),-1);
                if(index<0||index>=options.length())throw new IllegalArgumentException("Choose one Claude conversation from each export.");
                J.put(item,"index",index);
            }
            J.put(row,"drive_sync",settings.drive());J.put(row,"assistant_enabled",settings.assistant());
            J.put(row,"project_id",project);J.put(row,"status","importing");J.put(row,"error","");J.put(row,"progress","Starting import…");write(row);
        }
        app.files.submit(()->run(id));return view(id);
    }
    private void run(String id){
        try {
            JSONObject row=read(id);String project=row.getString("project_id"),kind=row.getString("kind");JSONArray added=new JSONArray(),errors=row.optJSONArray("errors");if(errors==null)errors=new JSONArray();
            if("link".equals(kind)){
                String source=Documents.importLink(app.store,project,row.getString("url"),value->progress(id,value));added.put(sourceResult(source));
            }else if("text".equals(kind)){
                ChatInput.Parsed parsed=ChatInput.pasted(row.getString("title"),row.getString("text"));
                String source=app.store.addSource(project,"chat",parsed.title(),"","",parsed.units(),J.obj("format","text","passages",parsed.units().length(),"import_method","android_share"));added.put(sourceResult(source));
            }else {
                JSONArray items=row.getJSONArray("items");
                for(int i=0;i<items.length();i++){
                    JSONObject item=items.getJSONObject(i);
                    if(item.optBoolean("retained")){added.put(item.getJSONObject("result"));continue;}
                    try {
                        File file=new File(item.getString("path"));if(!file.isFile())throw new IOException("Share this file again from the original app.");String source;
                        if("attachment".equals(item.optString("kind"))){
                            source=Documents.attach(app.store,project,"",new Documents.LocalFile(file,item.getString("name"),item.optString("mime")),value->progress(id,value));
                        }else if("pdf".equals(item.optString("kind"))){
                            source=Documents.pdf(app.store,project,new Documents.LocalFile(file,item.getString("name"),item.optString("mime")),value->progress(id,value));
                        }else if("recording".equals(item.optString("kind"))){
                            source=app.store.newSession(project,item.getString("name"),"import",Store.MeetingOptions.read(row));app.store.update("sessions",J.obj("original_file",file.getAbsolutePath()),"id=?",source);
                            JSONObject result=J.obj("meeting_id",source,"title",item.getString("name"));J.put(item,"retained",true);J.put(item,"result",result);added.put(result);update(id,J.obj("items",items));continue;
                        }else {
                            source=Documents.saveChat(app.store,project,new Documents.LocalFile(file,item.getString("name"),item.optString("mime")),
                                item.optInt("index",-1),"android_share");
                            item.remove("options");
                        }
                        JSONObject result=sourceResult(source);J.put(item,"retained",true);J.put(item,"result",result);added.put(result);update(id,J.obj("items",items));
                    }catch(Exception e){errors.put(J.obj("name",item.optString("name"),"message",app.keys.redact(e)));}
                }
            }
            if(added.length()==0)throw new IOException(errors.length()>0?errors.getJSONObject(0).optString("message"):"No content was imported.");
            deleteUnretained(row);
            update(id,J.obj("status","done","progress","","added",added,"errors",errors,"text","","uris",new JSONArray(),"items",new JSONArray()));
        }catch(Exception e){fail(id,e);}
    }
    private JSONObject sourceResult(String id){JSONObject source=app.store.one("SELECT id,title,detail FROM sources WHERE id=?",id);JSONObject detail;try{detail=new JSONObject(source.optString("detail"));}catch(Exception e){detail=J.obj();}return J.obj("source_id",id,"title",source.optString("title"),"messages",detail.optInt("messages"),"passages",detail.optInt("passages"));}
    private void fail(String id,Exception e){try{update(id,J.obj("status","error","progress","","error",app.keys.redact(e)));}catch(Exception ignored){}}
    private void progress(String id,String text){try{update(id,J.obj("progress",text));}catch(Exception ignored){}}
    synchronized JSONObject view(String id)throws Exception {
        JSONObject row=read(id);row.remove("text");row.remove("uris");
        JSONArray items=row.optJSONArray("items");if(items!=null)for(JSONObject item:J.list(items))item.remove("path");return row;
    }
    synchronized JSONArray pending(){JSONArray result=new JSONArray();for(File file:records())try{
        JSONObject row=view(file.getName().replace(".json",""));row.remove("items");if(!List.of("done","cancelled").contains(row.optString("status")))result.put(row);
    }catch(Exception ignored){}return result;}
    synchronized void discard(String id)throws Exception {
        JSONObject row=read(id);if("importing".equals(row.optString("status")))throw new IllegalArgumentException("Wait for this import to finish before removing it.");
        update(id,J.obj("status","cancelled","items",new JSONArray(),"text","","uris",new JSONArray()));
        deleteUnretained(row);
    }
    private void deleteUnretained(JSONObject row){for(JSONObject item:J.list(row.optJSONArray("items")))if(!item.optBoolean("retained"))new File(item.optString("path")).delete();}
    private File[] records(){File[] files=folder.listFiles((dir,name)->name.matches("[0-9a-f]{32}\\.json"));return files==null?new File[0]:files;}
    private AtomicFile file(String id){if(!id.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Invalid shared item.");return new AtomicFile(new File(folder,id+".json"));}
    private synchronized JSONObject read(String id)throws Exception {return new JSONObject(new String(file(id).readFully(),StandardCharsets.UTF_8));}
    private synchronized void write(JSONObject row)throws Exception {
        AtomicFile target=file(row.getString("id"));FileOutputStream out=target.startWrite();
        try{out.write(row.toString().getBytes(StandardCharsets.UTF_8));target.finishWrite(out);}catch(Exception e){target.failWrite(out);throw e;}
    }
    private synchronized void update(String id,JSONObject patch)throws Exception {JSONObject row=read(id);for(String key:J.keys(patch))J.put(row,key,patch.opt(key));write(row);}
}
