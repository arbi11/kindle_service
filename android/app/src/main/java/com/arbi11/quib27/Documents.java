package com.arbi11.quib27;

import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import org.json.*;
import java.io.*;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class Documents {
    interface Progress {void message(String value);}
    record LocalFile(File file,String title,String mimeType){}
    static LocalFile copy(Context app,Uri uri,String kind)throws Exception {
        String title="Attachment";try(Cursor c=app.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())title=c.getString(0);}
        String mime=app.getContentResolver().getType(uri);
        if(title==null||title.isBlank())title="Attachment";title=title.replaceAll("[\\\\/\\p{Cntrl}]","_");if(title.length()>200)title=title.substring(0,200);
        long maximum="recording".equals(kind)?300L*1024*1024:"pdf".equals(kind)?50L*1024*1024:32L*1024*1024;
        File dir=new File(app.getFilesDir(),"attachments");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Attachment storage is unavailable.");
        String suffix=title.contains(".")?title.substring(title.lastIndexOf('.')).toLowerCase(Locale.ROOT):".bin";
        if(!suffix.matches("\\.[a-z0-9]{1,8}"))suffix=".bin";File target=new File(dir,J.id()+suffix);
        try(InputStream in=app.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(target)){
            if(in==null)throw new IOException("The selected file could not be opened.");byte[] buffer=new byte[65536];long total=0;int count;
            while((count=in.read(buffer))!=-1){total+=count;if(total>maximum)throw new IOException("Choose a "+kind+" smaller than "+maximum/(1024*1024)+" MB.");out.write(buffer,0,count);}
            if(total==0)throw new IOException("The selected file is empty.");
        }catch(Exception e){target.delete();throw e;}
        return new LocalFile(target,title,mime);
    }
    static String pdf(Store store,String project,LocalFile input,Progress progress)throws Exception {
        byte[] signature=new byte[5];try(InputStream in=new FileInputStream(input.file)){if(in.read(signature)!=5||!"%PDF-".equals(new String(signature,StandardCharsets.US_ASCII)))throw new IllegalArgumentException("Choose a PDF document.");}
        JSONArray units=new JSONArray();int pages,total=0;
        try(ParcelFileDescriptor descriptor=ParcelFileDescriptor.open(input.file,ParcelFileDescriptor.MODE_READ_ONLY);PdfRenderer renderer=new PdfRenderer(descriptor)){
            pages=renderer.getPageCount();if(pages<1||pages>300)throw new IllegalArgumentException("Use a PDF with 1–300 pages.");
            TextRecognizer recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            try{for(int i=0;i<pages;i++){
                progress.message("Reading PDF page "+(i+1)+" of "+pages+" on this phone…");
                try(PdfRenderer.Page page=renderer.openPage(i)){
                    float scale=Math.min(2.5f,1800f/Math.max(page.getWidth(),page.getHeight()));int width=Math.max(1,Math.round(page.getWidth()*scale)),height=Math.max(1,Math.round(page.getHeight()*scale));
                    Bitmap bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.WHITE);
                    try{page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);String text=Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap,0)),120,TimeUnit.SECONDS).getText();total+=text.length();
                        if(total>500000)throw new IllegalArgumentException("The PDF has too much text. Attach the relevant pages.");for(JSONObject u:J.list(ChatInput.chunks(text,"document","Page "+(i+1)+" · OCR")))units.put(u);
                    }catch(TimeoutException e){throw new IOException("PDF page "+(i+1)+" took too long to read. Retry with the relevant pages in a smaller PDF.",e);
                    }finally{bitmap.recycle();}
                }
            }}finally{recognizer.close();}
        }
        if(units.length()==0)throw new IllegalArgumentException("No readable text was found. Charts and diagrams need a text explanation.");
        return store.addSource(project,"pdf",input.title,"",input.file.getAbsolutePath(),units,J.obj("pages",pages,"method","On-device OCR","warning","OCR text can contain errors. Charts and diagrams are not interpreted; verify numbers against the PDF."));
    }
    static String shareUrl(String value) throws Exception {
        return ChatShares.sourceUrl(value);
    }
    static String saveChat(Store store,String project,LocalFile file,int index,String method)throws Exception {
        ChatInput.Parsed chat=index>=0?ClaudeArchive.read(file.file(),index):
            ChatInput.file(Files.readAllBytes(file.file().toPath()),file.title(),file.mimeType());
        boolean claude=chat.format().startsWith("claude-");
        String path=claude?"":file.file().getAbsolutePath();
        String source=store.addSource(project,"chat",chat.title(),"",path,chat.units(),
            J.obj("messages",chat.messages(),"format",chat.format(),"passages",chat.units().length(),"import_method",method));
        // An export may also hold unrelated chats, account details and files.
        if(claude)file.file().delete();
        return source;
    }
    static String importLink(Store store,String project,String value,Progress progress)throws Exception {
        ChatShares.Result result=ChatShares.fetch(value,progress::message);ChatInput.Parsed chat=result.chat();
        progress.message("Saving "+chat.messages()+" messages…");
        return store.addSource(project,"chat",chat.title(),result.url(),"",chat.units(),J.obj("messages",chat.messages(),"passages",chat.units().length(),"format",result.format(),"import_method","share_link"));
    }
}
