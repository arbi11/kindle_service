package com.arbi11.quib27;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.Files;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Picker formats and offline text extraction shared by meeting and project uploads. */
final class MeetingFile {
    private MeetingFile() {}

    // Separate revisions even when OCR or text extraction misses a visual change.
    static String fileKey(File file){
        try(var stream=Files.newInputStream(file.toPath())){
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer=new byte[65536];
            int n;
            while((n=stream.read(buffer))!=-1)digest.update(buffer,0,n);
            return "file:"+Base64.getEncoder().encodeToString(digest.digest());
        }catch(IOException e){throw new IllegalArgumentException("The document could not be read.",e);}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }

    private static final Map<String,String> TYPES=Map.ofEntries(
        Map.entry("application/pdf","pdf"),
        Map.entry("text/plain","txt"),
        Map.entry("text/markdown","md"),
        Map.entry("text/x-markdown","md"),
        Map.entry("text/csv","csv"),
        Map.entry("text/comma-separated-values","csv"),
        Map.entry("application/csv","csv"),
        Map.entry("image/jpeg","jpg"),
        Map.entry("image/png","png"),
        Map.entry("image/webp","webp"),
        Map.entry("application/vnd.openxmlformats-officedocument.wordprocessingml.document","docx"),
        Map.entry("application/vnd.openxmlformats-officedocument.presentationml.presentation","pptx"),
        Map.entry("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet","xlsx")
    );

    static String[] mimeTypes(){
        // Some storage providers label CSV files as Excel and Office documents as generic ZIPs.
        List<String> types=new ArrayList<>(TYPES.keySet());
        types.addAll(List.of("application/octet-stream","application/zip","application/vnd.ms-excel"));
        return types.toArray(new String[0]);
    }

    static String title(String name){
        if(name==null||name.isBlank())return "Attachment";
        String title=name.trim().replaceAll("[\\\\/\\p{Cntrl}]","_");
        if(title.length()<=200)return title;
        int dot=title.lastIndexOf('.');
        String extension=dot>=0&&title.length()-dot<=10?title.substring(dot):"";
        int end=200-extension.length();
        if(Character.isHighSurrogate(title.charAt(end-1)))end--;
        return title.substring(0,end)+extension;
    }

    static String extension(String title,String mime){
        String name=title.trim().toLowerCase(Locale.ROOT);
        int dot=name.lastIndexOf('.');
        String suffix=dot<0?"":name.substring(dot+1);
        if(suffix.equals("markdown"))return "md";
        if(suffix.equals("jpeg"))return "jpg";
        if(TYPES.containsValue(suffix))return suffix;
        String type=mime==null?"":mime.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        if(TYPES.containsKey(type)&&(dot<0||!type.startsWith("text/")))return TYPES.get(type);
        throw new IllegalArgumentException("Choose a PDF, DOCX, PPTX, XLSX, CSV, text, Markdown, JPEG, PNG or WebP file.");
    }

    static long maxBytes(String kind,String title,String mime){
        boolean pdf="pdf".equals(kind)||("attachment".equals(kind)&&"pdf".equals(extension(title,mime)));
        return ("recording".equals(kind)?300L:pdf?50L:32L)*1024*1024;
    }

    static JSONArray text(File file,boolean csv)throws IOException{
        if(file.length()>2_000_003)throw tooLong();
        byte[] data=Files.readAllBytes(file.toPath());
        Charset charset=StandardCharsets.UTF_8;
        if(data.length>=2&&((data[0]==-1&&data[1]==-2)||(data[0]==-2&&data[1]==-1)))charset=StandardCharsets.UTF_16;
        String text;
        try{text=charset.newDecoder().decode(ByteBuffer.wrap(data)).toString();}
        catch(CharacterCodingException e){throw new IllegalArgumentException("Save the text as UTF-8 or UTF-16 with a byte order mark.",e);}
        if(text.startsWith("\uFEFF"))text=text.substring(1);
        if(text.length()>500_000)throw tooLong();
        if(J.normal(text).isEmpty()||text.indexOf('\0')>=0)throw new IllegalArgumentException("Choose a readable text file.");
        return csv?rows(text):ChatInput.chunks(text,"document","Text file");
    }

    private static IllegalArgumentException tooLong(){
        return new IllegalArgumentException("Use up to 500,000 characters. Attach the relevant sections.");
    }

    // Keep each logical CSV record together, including line breaks inside a quoted field.
    // Values are text only. No formulas, links or macros are evaluated.
    private static JSONArray rows(String text){
        JSONArray units=new JSONArray();
        StringBuilder batch=new StringBuilder();
        int start=0,row=1,first=1,last=0;
        boolean quoted=false,fieldStart=true;
        for(int i=0;i<=text.length();i++){
            char c=i==text.length()?'\n':text.charAt(i);
            if(c=='"'&&(quoted||fieldStart)){
                if(quoted&&i+1<text.length()&&text.charAt(i+1)=='"'){i++;continue;}
                quoted=!quoted;
            }
            if(quoted)continue;
            if(c!='\n'&&c!='\r'){
                if(c!=' ')fieldStart=c==','||c==';'||c=='\t';
                continue;
            }
            String record=text.substring(start,i).strip();
            if(!record.isEmpty()){
                String label=row+" | ";
                if(batch.length()>0&&batch.length()+1+label.length()+record.length()>1800){
                    appendRows(units,batch,first,last);
                    batch.setLength(0);
                }
                if(batch.length()==0)first=row;
                else batch.append('\n');
                last=row;
                batch.append(label).append(record);
            }
            if(c=='\r'&&i+1<text.length()&&text.charAt(i+1)=='\n')i++;
            row++;
            fieldStart=true;
            start=i+1;
        }
        if(quoted)throw new IllegalArgumentException("An unfinished quoted field was found. Check the CSV and try again.");
        if(batch.length()>0)appendRows(units,batch,first,last);
        return units;
    }

    private static void appendRows(JSONArray units,StringBuilder text,int first,int last){
        String locator=first==last?"CSV row "+first:"CSV rows "+first+"–"+last;
        for(JSONObject row:J.list(ChatInput.chunks(text.toString(),"document",locator)))units.put(row);
        if(units.length()>1000)throw tooLong();
    }
}
