package com.arbi11.quib27;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.webkit.MimeTypeMap;
import androidx.core.content.FileProvider;
import java.io.*;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import org.json.JSONObject;

/** Single picker flight. All staging and copying runs on the app file executor. */
final class Transfers {
    private static final int PICK=42;
    private static final String SAVES="pending-exports", SHARES="shared-exports";
    private final MainActivity screen;
    private final QuibApp app;
    private String request,operation;
    private File directory;
    private List<File> outputs=List.of();
    private boolean picking;
    Transfers(MainActivity activity,QuibApp application,Bundle state){
        screen=activity;app=application;
        if(state==null||!state.containsKey("transfer_op"))return;
        operation=state.getString("transfer_op","");
        request="restored-transfer-"+operation;
        picking=true;
        String token=state.getString("transfer_dir","");
        String[] names=state.getStringArray("transfer_names");
        if(token.matches("[a-f0-9]{32}")&&names!=null){
            directory=new File(new File(app.getCacheDir(),SAVES),token);
            ArrayList<File> files=new ArrayList<>();
            for(String name:names)if(name.equals(new File(name).getName())&&!name.equals(".")&&!name.equals(".."))
                files.add(new File(directory,name));
            if(files.size()==names.length)outputs=files;
        }
    }
    boolean busy(){return request!=null;}
    void save(Bundle out){
        if(!picking)return;
        out.putString("transfer_op",operation);
        if(directory!=null){
            out.putString("transfer_dir",directory.getName());
            out.putStringArray("transfer_names",outputs.stream().map(File::getName).toArray(String[]::new));
        }
    }
    // A process exit can interrupt temporary Scribe uploads and restore attempts.
    static void cleanup(Context app){
        long before=System.currentTimeMillis()-24*60*60*1000L;
        File[] stale=app.getCacheDir().listFiles(file->file.isFile()&&file.lastModified()<before&&
            file.getName().matches("(?:restore-[0-9]+[.]zip|scribe-[0-9]+[.]m4a|transcribe-[0-9]+[.]wav)"));
        if(stale!=null)for(File file:stale)clear(file);
        for(String location:List.of(SAVES,SHARES)){
            File[] folders=new File(app.getCacheDir(),location).listFiles();
            if(folders!=null)for(File dir:folders)if(dir.lastModified()<before&&dir.getName().matches("[a-f0-9]{32}"))clear(dir);
        }
    }
    private static void clear(File file){
        if(file.isDirectory()&&!Files.isSymbolicLink(file.toPath())){
            File[] list=file.listFiles();
            if(list!=null)for(File f:list)clear(f);
        }
        try{Files.deleteIfExists(file.toPath());}catch(IOException ignored){}
    }

    void begin(String id,String op,JSONObject args){
        if(busy()){screen.reply(id,null,new IllegalStateException("Finish the current file operation first."));return;}
        operation=op;request=id;
        try{
            if(!screen.inForeground())throw new IllegalStateException("Open The Quib to choose a destination.");
            if(!op.equals("export_files")&&!op.equals("export_knowledge")&&(!args.optBoolean("confirmed")||ListeningService.busy()||!app.enhancing.get().isEmpty()))
                throw new IllegalStateException("Finish recording and processing before transferring the library.");
            if(op.equals("restore_library")){
                picker(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/zip","application/x-zip-compressed","application/octet-stream"}));
                return;
            }
            boolean backup=op.equals("backup_library");
            boolean share=!backup&&"share".equals(args.optString("action"));
            if(!share&&!backup&&!"save".equals(args.optString("action")))throw new IllegalArgumentException("Choose Save or Share.");
            directory=new File(new File(app.getCacheDir(),share?SHARES:SAVES),J.id());
            File stage=directory;
            app.files.execute(()->{
                try{
                    cleanup(app);
                    if(!stage.mkdirs())throw new IOException("Could not prepare temporary storage.");
                    List<File> files;
                    if(backup){
                        File archive=new File(stage,"The Quib backup "+LocalDate.now()+".zip");
                        Backup.write(app.store,archive);
                        files=List.of(archive);
                    }else if(op.equals("export_knowledge")){
                        files=List.of(KnowledgeFiles.write(app.store,args,stage));
                    }else files=ExportPlan.write(app.store,args,stage);
                    if(files.isEmpty()||files.size()>2)throw new IOException("Choose files to export.");
                    for(File file:files)if(!file.isFile()||!stage.getCanonicalFile().equals(file.getCanonicalFile().getParentFile()))
                        throw new IOException("A selected file could not be prepared.");
                    screen.runOnUiThread(()->deliver(files,share));
                }catch(Exception e){screen.runOnUiThread(()->finish(null,e));}
            });
        }catch(Exception e){finish(null,e);}
    }
    private void picker(Intent intent){
        picking=true;
        screen.startActivityForResult(intent,PICK);
    }
    private static String mime(File file){
        String name=file.getName(),ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        return switch(ext){
            case "md"->"text/markdown";
            case "m4a"->"audio/mp4";
            case "wav"->"audio/wav";
            case "zip"->"application/zip";
            default->Objects.requireNonNullElse(MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext),"application/octet-stream");
        };
    }
    private void deliver(List<File> files,boolean share){
        try{
            if(!screen.inForeground())throw new IllegalStateException("Keep The Quib open while preparing the export.");
            outputs=files;
            boolean pair=files.size()==2;
            File first=files.get(0);
            if(!share){
                picker(pair?new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE):
                    new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(mime(first)).putExtra(Intent.EXTRA_TITLE,first.getName()));
                return;
            }
            ArrayList<Uri> uris=new ArrayList<>();
            for(File file:files)uris.add(FileProvider.getUriForFile(app,app.getPackageName()+".exports",file));
            String type=mime(first);
            if(pair&&!type.equals(mime(files.get(1))))type="*/*";
            Intent send=new Intent(pair?Intent.ACTION_SEND_MULTIPLE:Intent.ACTION_SEND)
                .setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if(pair)send.putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris);
            else send.putExtra(Intent.EXTRA_STREAM,uris.get(0));
            ClipData clip=ClipData.newUri(app.getContentResolver(),"The Quib",uris.get(0));
            if(pair)clip.addItem(new ClipData.Item(uris.get(1)));
            send.setClipData(clip);
            screen.startActivity(Intent.createChooser(send,"Share from The Quib"));
            directory=null; // The receiving app needs these after the chooser opens.
            finish(J.obj("message","Share sheet opened."),null);
        }catch(Exception e){finish(null,e);}
    }
    boolean result(int code,int resultCode,Intent data){
        if(code!=PICK)return false;
        if(!picking||request==null)return true;
        picking=false;
        if(resultCode!=Activity.RESULT_OK||data==null){
            finish(J.obj("cancelled",true),null);
            return true;
        }
        Uri destination=data.getData();
        if(destination==null||!"content".equals(destination.getScheme())||
           (app.getPackageName()+".exports").equals(destination.getAuthority())){
            finish(null,new IOException("Choose a file or folder in Android’s document picker."));
            return true;
        }
        app.files.execute(()->{
            try{
                JSONObject response;
                if(operation.equals("restore_library")){
                    if(ListeningService.busy()||!app.enhancing.get().isEmpty())
                        throw new IllegalStateException("Finish the active meeting first.");
                    try(InputStream input=app.getContentResolver().openInputStream(destination)){
                        if(input==null)throw new IOException("Could not open this backup.");
                        response=Backup.restore(app.store,input);
                        J.put(response,"message","Library restored.");
                    }
                }else{
                    saveFiles(destination);
                    response=J.obj("message",operation.equals("backup_library")?"Backup saved.":outputs.size()==2?"Both files saved.":"File saved.");
                }
                screen.runOnUiThread(()->finish(response,null));
            }catch(Exception e){screen.runOnUiThread(()->finish(null,e));}
        });
        return true;
    }
    private void saveFiles(Uri dest)throws IOException{
        if(outputs.isEmpty()||outputs.size()>2)throw new IOException("This export expired. Please select the files again.");
        boolean pair=outputs.size()==2;
        if(pair!=DocumentsContract.isTreeUri(dest))throw new IOException("Select a valid destination.");
        ContentResolver resolver=app.getContentResolver();
        List<Uri> created=new ArrayList<>();
        try{
            for(File file:outputs){
                if(!file.isFile())throw new IOException("The temporary export expired. Please try again.");
                Uri uri=dest;
                if(pair){
                    Uri parent=DocumentsContract.buildDocumentUriUsingTree(dest,DocumentsContract.getTreeDocumentId(dest));
                    uri=DocumentsContract.createDocument(resolver,parent,mime(file),file.getName());
                    if(uri==null)throw new IOException("The folder could not create both files.");
                    created.add(uri);
                }
                try(OutputStream out=resolver.openOutputStream(uri,"w")){
                    if(out==null)throw new IOException("The destination did not accept the file.");
                    Files.copy(file.toPath(),out);
                }
            }
        }catch(IOException|RuntimeException e){
            // Roll back only the documents this request created, never a user-selected URI.
            for(Uri uri:created)try{DocumentsContract.deleteDocument(resolver,uri);}catch(Exception ignored){}
            throw new IOException("Could not finish saving. Check free space and the destination for partial files.",e);
        }
    }
    private void finish(JSONObject result,Exception error){
        String id=request;
        File toClear=directory;
        request=null;directory=null;operation=null;picking=false;outputs=List.of();
        if(toClear!=null)app.files.execute(()->clear(toClear));
        screen.reply(id,result,error);
    }
}
