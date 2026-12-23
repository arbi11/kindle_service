package com.arbi11.quib27;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.Files;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;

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
        Map.entry("text/html","html"),
        Map.entry("application/xhtml+xml","html"),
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
        if(suffix.equals("htm")||suffix.equals("xhtml"))return "html";
        if(suffix.equals("jpeg"))return "jpg";
        if(TYPES.containsValue(suffix))return suffix;
        String type=mime==null?"":mime.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        if(TYPES.containsKey(type)&&(dot<0||!type.startsWith("text/")))return TYPES.get(type);
        throw new IllegalArgumentException("Choose a PDF, DOCX, PPTX, XLSX, CSV, HTML, text, Markdown, JPEG, PNG or WebP file.");
    }

    // Content providers may supply a MIME type without a filename suffix.
    // Private copies have opaque names, so restore the validated import format.
    static String savedName(JSONObject source){
        String name=title(source.optString("title"));
        String format=source.optString("kind");
        try{
            String original=new JSONObject(source.optString("detail","{}")).optString("format");
            if(TYPES.containsValue(original))format=original;
        }catch(org.json.JSONException ignored){ /* Earlier PDFs may have only their kind. */ }
        if("text".equals(format))format="txt";
        if(!TYPES.containsValue(format))return name;
        try{
            if(extension(name,null).equals(format))return name;
        }catch(IllegalArgumentException ignored){ /* Append the original format below. */ }
        return title(name+"."+format);
    }

    static long maxBytes(String kind,String title,String mime){
        boolean pdf="pdf".equals(kind)||("attachment".equals(kind)&&"pdf".equals(extension(title,mime)));
        return ("recording".equals(kind)?300L:pdf?50L:32L)*1024*1024;
    }

    static JSONArray text(File file,boolean csv)throws IOException{
        String text=decode(file);
        return csv?rows(text):ChatInput.chunks(text,"document","Text file");
    }
    private static String decode(File file)throws IOException{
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
        return text;
    }

    private static IllegalArgumentException tooLong(){
        return new IllegalArgumentException("Use up to 500,000 characters. Attach the relevant sections.");
    }
    static String additionalText(String nativeText,String ocr){
        if(nativeText.isBlank())return ocr;
        String original=J.normal(nativeText);
        StringJoiner extra=new StringJoiner("\n");
        for(String line:ocr.split("\\R")){
            String words=J.normal(line);
            if(!words.isEmpty()&&!original.contains(words))extra.add(words);
        }
        return extra.toString();
    }

    // Parse a local document only. Do not load linked resources, inject HTML into the app or
    // treat script data (e.g. hidden conversation branches) as part of a page.
    static JSONArray html(File file)throws IOException{
        String text=htmlText(decode(file));
        if(text.isBlank())throw new IllegalArgumentException("No visible text found. For a chat use Text / chat files.");
        return ChatInput.chunks(text,"document","HTML");
    }
    static String htmlText(String source){
        if(source.length()>500_000)throw tooLong();
        Document doc=Jsoup.parse(source);
        doc.select("script,style,nav,aside,footer,form,button,iframe,object,svg,template,noscript,[hidden],[aria-hidden=true],[role=navigation]").remove();
        for(Element e:doc.select("[style]")){
            String css=e.attr("style").replaceAll("\\s","").toLowerCase(Locale.ROOT);
            if(css.contains("display:none")||css.contains("visibility:hidden"))e.remove();
        }
        StringBuilder out=new StringBuilder();
        markup(doc.body(),out,0);
        if(out.length()>500_000)throw tooLong();
        return out.toString().strip();
    }
    private static void newline(StringBuilder out){
        if(out.length()>0&&out.charAt(out.length()-1)!='\n')out.append('\n');
    }
    private static void markup(Node node,StringBuilder out,int depth){
        if(depth>100||out.length()>500_000)throw tooLong();
        if(node instanceof TextNode t){
            String txt=t.text().replaceAll("\\s+"," ");
            if(!txt.isBlank()||out.length()>0&&out.charAt(out.length()-1)!='\n')out.append(txt);
            return;
        }
        if(!(node instanceof Element e))return;
        String tag=e.normalName();
        if(e.isBlock()||tag.equals("br"))newline(out);
        if(tag.matches("h[1-6]"))out.append("#".repeat(tag.charAt(1)-'0')).append(' ');
        if(tag.equals("li"))out.append("- ");
        if(tag.equals("blockquote"))out.append("> ");
        if(tag.equals("pre"))out.append("~~~\n").append(e.wholeText()).append("\n~~~\n");
        else if(tag.equals("tr")){
            int count=0;
            for(Element child:e.children()){
                if(!child.is("td,th"))continue;
                if(count++==0)out.append('|');
                out.append(' ').append(tableValue(child.text())).append(" |");
            }
            if(count>0&&e.selectFirst("th")!=null)out.append("\n|").append(" --- |".repeat(count));
        }else for(Node child:e.childNodes())markup(child,out,depth+1);
        if(e.isBlock())newline(out);
    }
    private static String tableValue(String value){
        return J.normal(value).replace("\\","\\\\").replace("|","\\|");
    }

    // Preserve CSV values as supplied, including leading zeroes, percentages and currency.
    // A row number plus column letter identifies each field without guessing its data type.
    private static char separator(String text){
        int comma=0,tab=0,semi=0;
        boolean quoted=false;
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(c=='"')quoted=!quoted;
            if(quoted)continue;
            if(c=='\n'||c=='\r')break;
            if(c==',')comma++;
            if(c=='\t')tab++;
            if(c==';')semi++;
        }
        return tab>comma&&tab>=semi?'\t':semi>comma?';':',';
    }
    private static JSONArray rows(String text){
        JSONArray units=new JSONArray();
        StringBuilder batch=new StringBuilder(),field=new StringBuilder();
        List<String> cells=new ArrayList<>();
        String header="";
        char delimiter=separator(text);
        int row=1,first=1,last=0,total=0;
        boolean quoted=false,fieldStart=true;
        for(int i=0;i<=text.length();i++){
            char c=i==text.length()?'\n':text.charAt(i);
            if(c=='"'&&(quoted||fieldStart)){
                if(quoted&&i+1<text.length()&&text.charAt(i+1)=='"'){field.append(c);i++;continue;}
                quoted=!quoted;fieldStart=false;
                continue;
            }
            if(quoted||c!=delimiter&&c!='\n'&&c!='\r'){
                field.append(c);
                if(c!=' ')fieldStart=false;
                continue;
            }
            cells.add(tableValue(field.toString()));
            if(cells.size()>16384)throw tooLong();
            field.setLength(0);fieldStart=true;
            if(c==delimiter)continue;
            if(cells.size()>1||!cells.get(0).isEmpty()){
                if(header.isEmpty()){
                    StringBuilder h=new StringBuilder("| Row |");
                    for(int j=0;j<cells.size();j++){
                        h.append(' ').append(OfficeFiles.column(j+1));
                        if(cells.get(j).length()<=64&&!cells.get(j).isBlank())h.append(" · ").append(cells.get(j));
                        h.append(" |");
                    }
                    header=h+"\n|"+" --- |".repeat(cells.size()+1);
                    if(header.length()>8000)throw tooLong();
                }
                String record="| "+row+" | "+String.join(" | ",cells)+" |";
                if(batch.length()>0&&batch.length()+1+record.length()>1800){
                    appendRows(units,batch,first,last);
                    batch.setLength(0);
                }
                if(batch.length()==0){first=row;batch.append(header);total+=header.length();}
                last=row;
                batch.append('\n').append(record);
                total+=record.length();
                if(total>2_000_000)throw tooLong();
            }
            if(c=='\r'&&i+1<text.length()&&text.charAt(i+1)=='\n')i++;
            row++;
            cells.clear();
        }
        if(quoted)throw new IllegalArgumentException("An unfinished quoted field was found. Check the CSV and try again.");
        if(batch.length()>0)appendRows(units,batch,first,last);
        return units;
    }

    private static void appendRows(JSONArray units,StringBuilder text,int first,int last){
        String locator=first==last?"CSV row "+first:"CSV rows "+first+"–"+last;
        if(text.length()<=12000)units.put(J.obj("text",text.toString(),"role","document","locator",locator));
        else for(JSONObject row:J.list(ChatInput.chunks(text.toString(),"document",locator)))units.put(row);
        if(units.length()>ChatInput.MAX_UNITS)throw tooLong();
    }
}
