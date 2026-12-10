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
        URI uri=new URI(value.trim());if(!"https".equals(uri.getScheme())||!"chatgpt.com".equals(uri.getRawAuthority())||uri.getPath()==null||!uri.getPath().matches("/share/[0-9a-fA-F-]{36}/?"))throw new IllegalArgumentException("Use a public https://chatgpt.com/share/… link.");
        return "https://chatgpt.com"+uri.getPath().replaceFirst("/$","");
    }
    static String importLink(Store store,String project,String value,Progress progress)throws Exception {
        String url=shareUrl(value);long deadline=System.nanoTime()+60_000_000000L;
        for(int attempt=0;attempt<5;attempt++){
            progress.message("Reading the shared conversation…");HttpsURLConnection c=(HttpsURLConnection)new URL(url).openConnection();
            c.setConnectTimeout(20000);c.setReadTimeout(20000);c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36");
            c.setRequestProperty("Accept","text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8");c.setRequestProperty("Accept-Language","en-US,en;q=0.9");
            try{int status=c.getResponseCode();if(status>=300&&status<400){url=shareUrl(new URI(url).resolve(c.getHeaderField("Location")).toString());continue;}
                if((status==429||status>=500)&&attempt==0)continue;
                if(status!=200)throw new IOException(ChatInput.linkError(status));
                String html=OpenAI.read(c.getInputStream(),32*1024*1024);if(System.nanoTime()>deadline)throw new IOException("The shared page took too long to download. Retry or import a saved file.");
                ChatInput.Parsed chat=ChatInput.parse(html,false,"ChatGPT conversation");return store.addSource(project,"chat",chat.title(),url,"",chat.units(),J.obj("messages",chat.messages(),"import_method","share_link"));
            }finally{c.disconnect();}
        }
        throw new IOException("The link redirected too many times. Import a saved conversation file or paste the text.");
    }
}
