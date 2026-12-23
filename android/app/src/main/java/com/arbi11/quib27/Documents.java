package com.arbi11.quib27;

import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import org.json.*;
import java.io.*;
import java.nio.ByteBuffer;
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
        title=MeetingFile.title(title);
        long maximum=MeetingFile.maxBytes(kind,title,mime);
        File dir=new File(app.getFilesDir(),"attachments");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Attachment storage is unavailable.");
        String suffix=title.contains(".")?title.substring(title.lastIndexOf('.')).toLowerCase(Locale.ROOT):".bin";
        if(!suffix.matches("\\.[a-z0-9]{1,8}"))suffix=".bin";File target=new File(dir,J.id()+suffix);
        try(InputStream in=app.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(target)){
            if(in==null)throw new IOException("The selected file could not be opened.");byte[] buffer=new byte[65536];long total=0;int count;
            while((count=in.read(buffer))!=-1){total+=count;if(total>maximum)throw new IOException("Choose a file up to "+maximum/(1024*1024)+" MB.");out.write(buffer,0,count);}
            if(total==0)throw new IOException("The selected file is empty.");
        }catch(Exception e){target.delete();throw e;}
        return new LocalFile(target,title,mime);
    }
    record Parsed(String kind,JSONArray units,JSONObject detail) {}

    static String attach(Store store,String project,String meeting,LocalFile input,Progress progress)throws Exception {
        Parsed doc=readDocument(input,progress);
        return store.addAttachment(project,meeting,doc.kind,input.title,input.file.getAbsolutePath(),doc.units,doc.detail);
    }
    static Parsed readDocument(LocalFile input,Progress progress)throws Exception {
        String extension=MeetingFile.extension(input.title,input.mimeType);
        Parsed doc=switch(extension){
            case "pdf" -> readPdf(input,progress);
            case "png","jpg","webp" -> readImage(input,progress);
            case "docx","xlsx","pptx" -> {
                progress.message("Reading "+extension.toUpperCase(Locale.ROOT)+" on this phone…");
                TextRecognizer reader=extension.equals("pptx")?TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS):null;
                try {
                    OfficeFiles.Extracted extracted=OfficeFiles.extract(input.file,extension,(slide,data)->{
                        progress.message("Reading image on slide "+slide+" on this phone…");
                        return ocr(reader,ImageDecoder.createSource(ByteBuffer.wrap(data)));
                    });
                    yield new Parsed(extension,extracted.units(),extracted.detail());
                }finally{if(reader!=null)reader.close();}
            }
            case "html" -> new Parsed("html",MeetingFile.html(input.file),J.obj("method","Local HTML text"));
            case "txt","md","csv" -> {
                boolean csv="csv".equals(extension);
                yield new Parsed(csv?"csv":"text",MeetingFile.text(input.file,csv),J.obj());
            }
            default -> throw new IllegalArgumentException("Unsupported document format.");
        };
        J.put(doc.detail,"format",extension);
        J.put(doc.detail,"passages",doc.units.length());
        if(!doc.detail.has("coverage"))J.put(doc.detail,"coverage",doc.units.length()+" passages");
        return doc;
    }

    private static String ocr(TextRecognizer recognizer,ImageDecoder.Source image)throws Exception{
        Bitmap bitmap=ImageDecoder.decodeBitmap(image,(decoder,info,source)->{
            if(info.isAnimated()||!Set.of("image/jpeg","image/png","image/webp").contains(info.getMimeType()))
                throw new IllegalArgumentException("Choose a still JPEG, PNG or WebP image.");
            int width=info.getSize().getWidth(),height=info.getSize().getHeight();
            double scale=Math.min(1d,2200d/Math.max(width,height));
            decoder.setTargetSize(Math.max(1,(int)(width*scale)),Math.max(1,(int)(height*scale)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
        try{return Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap,0)),120,TimeUnit.SECONDS).getText();}
        finally{bitmap.recycle();}
    }

    private static Parsed readImage(LocalFile input,Progress progress)throws Exception {
        progress.message("Reading image text on this phone…");
        TextRecognizer recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try{
            String text=ocr(recognizer,ImageDecoder.createSource(input.file));
            if(text.isBlank())throw new IllegalArgumentException("No legible text found. Try a clearer image.");
            if(text.length()>500000)throw new IllegalArgumentException("Crop the image to the relevant text.");
            return new Parsed("image",ChatInput.chunks(text,"document","Image · OCR"),
                J.obj("method","On-device OCR","warning","Check numbers against the image. OCR can miss text or misread characters."));
        }catch(TimeoutException e){throw new IOException("Image reading took too long. Try a smaller image.",e);}
        finally{recognizer.close();}
    }

    static String pdf(Store store,String project,LocalFile input,Progress progress)throws Exception {
        Parsed doc=readPdf(input,progress);
        J.put(doc.detail,"format","pdf");
        J.put(doc.detail,"passages",doc.units.length());
        return store.addSource(project,doc.kind,input.title,"",input.file.getAbsolutePath(),doc.units,doc.detail);
    }

    private static Parsed readPdf(LocalFile input,Progress progress)throws Exception {
        byte[] signature=new byte[5];try(InputStream in=new FileInputStream(input.file)){if(in.read(signature)!=5||!"%PDF-".equals(new String(signature,StandardCharsets.US_ASCII)))throw new IllegalArgumentException("Choose a PDF document.");}
        JSONArray units=new JSONArray();int pages,total=0,nativePages=0,ocrPages=0;
        List<String> missing=new ArrayList<>();
        try(ParcelFileDescriptor descriptor=ParcelFileDescriptor.open(input.file,ParcelFileDescriptor.MODE_READ_ONLY);PdfRenderer renderer=new PdfRenderer(descriptor)){
            pages=renderer.getPageCount();if(pages<1||pages>300)throw new IllegalArgumentException("Use a PDF with 1–300 pages.");
            TextRecognizer recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            try{for(int i=0;i<pages;i++){
                progress.message("Reading PDF page "+(i+1)+" of "+pages+" on this phone…");
                try(PdfRenderer.Page page=renderer.openPage(i)){
                    String locator="Page "+(i+1);
                    StringBuilder nativeText=new StringBuilder();
                    boolean mixed=false;
                    if(Build.VERSION.SDK_INT>=35){
                        try{
                            for(var block:page.getTextContents()){
                                String words=block.getText();
                                if(words!=null&&!words.isBlank())nativeText.append(words).append('\n');
                                if(nativeText.length()>500000)break;
                            }
                            mixed=!page.getImageContents().isEmpty();
                        }catch(UnsupportedOperationException|IllegalStateException e){
                            // API 34 and pages without an accessible text layer use local OCR.
                            nativeText.setLength(0);
                        }
                    }
                    if(nativeText.length()>0){
                        total+=nativeText.length();
                        if(total>500000)throw new IllegalArgumentException("The PDF has too much text. Attach the relevant pages.");
                        for(JSONObject u:J.list(ChatInput.chunks(nativeText.toString(),"document",locator)))units.put(u);
                        nativePages++;
                        if(!mixed)continue;
                    }
                    float scale=Math.min(2.5f,1800f/Math.max(page.getWidth(),page.getHeight()));int width=Math.max(1,Math.round(page.getWidth()*scale)),height=Math.max(1,Math.round(page.getHeight()*scale));
                    Bitmap bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.WHITE);
                    try{page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        String text=Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap,0)),120,TimeUnit.SECONDS).getText();
                        text=MeetingFile.additionalText(nativeText.toString(),text);
                        if(text.isBlank()){
                            if(nativeText.length()==0)missing.add(Integer.toString(i+1));
                            continue;
                        }
                        total+=text.length();ocrPages++;
                        if(total>500000)throw new IllegalArgumentException("The PDF has too much text. Attach the relevant pages.");
                        for(JSONObject u:J.list(ChatInput.chunks(text,"document",locator+" · OCR")))units.put(u);
                    }catch(TimeoutException e){throw new IOException("PDF page "+(i+1)+" took too long to read. Retry with the relevant pages in a smaller PDF.",e);
                    }finally{bitmap.recycle();}
                }
            }}finally{recognizer.close();}
        }
        if(units.length()==0)throw new IllegalArgumentException("No readable text was found. Charts and diagrams need a text explanation.");
        return new Parsed("pdf",units,J.obj("pages",pages,
            "coverage",(pages-missing.size())+"/"+pages+" pages with text · "+ocrPages+" with OCR",
            "method",nativePages==0?"On-device OCR":ocrPages==0?"PDF text":"PDF text + on-device OCR",
            "warning","Check charts and numbers in the PDF."+(missing.isEmpty()?"":" No text on page(s) "+String.join(", ",missing)+".")));
    }
    static String shareUrl(String value) throws Exception {
        return ChatShares.sourceUrl(value);
    }
    static String saveChat(Store store,String project,LocalFile file,int index,String method)throws Exception {
        ChatInput.Parsed chat;
        try{
            chat=index>=0?ClaudeArchive.read(file.file(),index):
                ChatInput.file(Files.readAllBytes(file.file().toPath()),file.title(),file.mimeType());
        }catch(IllegalArgumentException e){
            // Android sends generic web documents and exported chat pages under the same MIME.
            if(!"android_share".equals(method)||index>=0||!file.title().toLowerCase(Locale.ROOT).matches(".*\\.x?html?"))throw e;
            return attach(store,project,"",file,ignored->{});
        }
        boolean claude=chat.format().startsWith("claude-");
        String path=claude?"":file.file().getAbsolutePath();
        String source=store.addSource(project,"chat",chat.title(),"",path,chat.units(),ChatInput.details(chat,method));
        // An export may also hold unrelated chats, account details and files.
        if(claude)file.file().delete();
        return source;
    }
    static String importLink(Store store,String project,String value,Progress progress)throws Exception {
        return importLink(store,project,"",value,progress);
    }
    static String importLink(Store store,String project,String meeting,String value,Progress progress)throws Exception {
        ChatShares.Result result=ChatShares.fetch(value,progress::message);ChatInput.Parsed chat=result.chat();
        progress.message("Saving "+chat.messages()+" messages…");
        return store.addAttachment(project,meeting,"chat",chat.title(),result.url(),"",chat.units(),ChatInput.details(chat,"share_link"));
    }
}
