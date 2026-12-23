package com.arbi11.quib27;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import javax.xml.parsers.SAXParserFactory;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** Read Office Open XML locally. Never render embedded objects, follow links or execute formulas. */
final class OfficeFiles {
    private static final int MB=1024*1024, MAX_TEXT=500_000, PASSAGE=2000;
    private final ZipFile archive;
    private final JSONArray units=new JSONArray();
    private int remaining=24*MB, characters;
    private int imagesRemaining=48*MB,visibleSlides,readSlides,pictures,readPictures,sheets;
    private final Map<String,String> ocrCache=new HashMap<>();
    private final ImageText imageText;
    private final List<String> skipped=new ArrayList<>();
    private final List<String> formats=new ArrayList<>();
    private boolean date1904;
    interface ImageText { String read(int slide,byte[] data)throws Exception; }
    record Extracted(JSONArray units,JSONObject detail){}
    private OfficeFiles(ZipFile archive,ImageText imageText){this.archive=archive;this.imageText=imageText;}

    static JSONArray extract(File file,String extension)throws Exception {
        return extract(file,extension,null).units;
    }

    static Extracted extract(File file,String extension,ImageText imageText)throws Exception {
        if(file.length()>32L*MB)throw tooLarge();
        try(ZipFile archive=new ZipFile(file)){
            if(archive.size()>4096)throw tooLarge();
            Set<String> names=new HashSet<>();
            for(Enumeration<? extends ZipEntry> entries=archive.entries();entries.hasMoreElements();){
                if(!names.add(entries.nextElement().getName()))throw invalid();
            }
            OfficeFiles reader=new OfficeFiles(archive,imageText);
            switch(extension){
                case "docx" -> reader.prose("word/document.xml",0);
                case "pptx" -> reader.orderedParts(true);
                case "xlsx" -> reader.orderedParts(false);
                default -> throw invalid();
            }
            if(reader.units.length()==0)throw new IOException("No readable Office text found. Try exporting the relevant pages as PDF.");
            return new Extracted(reader.units,reader.detail(extension));
        }catch(ZipException|SAXException|CharacterCodingException e){
            throw new IOException("Cannot read this Office file. Use an unencrypted DOCX, PPTX or XLSX file.",e);
        }
    }
    private JSONObject detail(String extension){
        JSONObject info=J.obj("method","Office text");
        if(extension.equals("pptx")){
            J.put(info,"method",pictures==0?"Slide text":"Slide text + on-device OCR");
            J.put(info,"coverage",readSlides+"/"+visibleSlides+" visible slides with text"+
                (pictures>0?" · "+readPictures+"/"+pictures+" images with text":""));
            J.put(info,"slides",visibleSlides);
            J.put(info,"ocr_images",readPictures);
            J.put(info,"unread_slides",String.join(", ",skipped));
            if(pictures>0||readSlides<visibleSlides)
                J.put(info,"warning","Check image text, charts and diagrams in the deck."+
                    (skipped.isEmpty()?"":" No text on slide(s) "+String.join(", ",skipped)+"."));
        }
        if(extension.equals("xlsx")){
            J.put(info,"coverage",sheets+" visible sheets · "+(date1904?"1904":"1900")+" date system");
            J.put(info,"warning","Values as saved. Check formulas, dates and number formats in the workbook.");
        }
        return info;
    }
    private static IllegalArgumentException invalid(){
        return new IllegalArgumentException("Invalid or unsupported Office document. Try exporting the relevant pages as PDF.");
    }
    private static IllegalArgumentException tooLarge(){
        return new IllegalArgumentException("The Office document is too large. Attach only the relevant pages, slides or rows.");
    }

    // Android and the JVM differ in optional SAX security features. Decode once,
    // reject declarations before parsing, and give SAX the same bounded character stream.
    private byte[] readPart(ZipEntry entry)throws IOException{
        byte[] bytes=new byte[(int)entry.getSize()];
        try(DataInputStream input=new DataInputStream(archive.getInputStream(entry))){
            input.readFully(bytes);
            if(input.read()!=-1)throw invalid();
        }
        CRC32 crc=new CRC32();
        crc.update(bytes);
        if(crc.getValue()!=entry.getCrc())throw invalid();
        return bytes;
    }
    private void xml(String path,Part handler)throws Exception {
        ZipEntry entry=archive.getEntry(path);
        if(entry==null||entry.isDirectory()||entry.getSize()<1)throw invalid();
        if(entry.getSize()>Math.min(8*MB,remaining))throw tooLarge();
        remaining-=(int)entry.getSize();
        String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(readPart(entry))).toString();
        if(text.indexOf('\0')>=0||text.contains("<!DOCTYPE")||text.contains("<!ENTITY"))throw invalid();
        SAXParserFactory factory=SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        StringReader input=new StringReader(text);
        if(text.startsWith("\uFEFF"))input.skip(1);
        factory.newSAXParser().parse(new InputSource(input),handler);
    }

    private abstract static class Part extends DefaultHandler {
        private final String root;
        private int depth;
        Part(String root){this.root=root;}
        @Override public InputSource resolveEntity(String publicId,String systemId)throws SAXException {
            throw new SAXException("External XML references are unsupported.");
        }
        @Override public final void startElement(String ns,String local,String q,Attributes attrs){
            if(depth==0&&!root.equals(local))throw invalid();
            if(++depth>100||attrs.getLength()>256)throw tooLarge();
            start(local,attrs);
        }
        @Override public final void endElement(String ns,String local,String q){end(local);depth--;}
        abstract void start(String tag,Attributes attrs);
        void end(String tag){}
    }

    // Presentation and workbook indexes specify the visible order, independently
    // of the numeric filenames and the ZIP's own entry order.
    private void orderedParts(boolean slides)throws Exception{
        String directory=slides?"ppt/":"xl/";
        String manifest=slides?"presentation.xml":"workbook.xml";
        Map<String,String> targets=new HashMap<>();
        xml(directory+"_rels/"+manifest+".rels",new Part("Relationships"){
            @Override void start(String tag,Attributes a){
                if(!"Relationship".equals(tag))return;
                String type=a.getValue("Type");
                if(type==null||!type.endsWith(slides?"/slide":"/worksheet"))return;
                String id=a.getValue("Id"),target=a.getValue("Target");
                if(id==null||target==null||"External".equalsIgnoreCase(a.getValue("TargetMode")))throw invalid();
                String path=target.startsWith("/")?target.substring(1):directory+target;
                if(!path.matches(slides?"ppt/slides/slide[0-9]+\\.xml":"xl/worksheets/sheet[0-9]+\\.xml"))throw invalid();
                if(targets.put(id,path)!=null)throw invalid();
                if(targets.size()>1000)throw tooLarge();
            }
        });
        Map<String,String> ordered=new LinkedHashMap<>();
        xml(directory+manifest,new Part(slides?"presentation":"workbook"){
            @Override void start(String tag,Attributes a){
                if(tag.equals("workbookPr"))date1904=yes(a.getValue("date1904"));
                if(!tag.equals(slides?"sldId":"sheet"))return;
                String state=a.getValue("state");
                if(state!=null&&!"visible".equals(state))return;
                String id=null;
                for(int i=0;i<a.getLength();i++){
                    if("id".equals(a.getLocalName(i))&&a.getURI(i).endsWith("/relationships"))id=a.getValue(i);
                }
                String path=targets.get(id),label=slides?"":a.getValue("name");
                if(path==null||label==null||label.length()>128||ordered.put(path,label)!=null)throw invalid();
            }
        });
        List<String> strings=new ArrayList<>();
        if(!slides&&archive.getEntry("xl/styles.xml")!=null)styles();
        if(!slides&&archive.getEntry("xl/sharedStrings.xml")!=null)xml("xl/sharedStrings.xml",new Cells(strings,null));
        int number=0;
        for(Map.Entry<String,String> part:ordered.entrySet()){
            if(slides)prose(part.getKey(),++number);
            else{
                sheets++;
                Passages rows=new Passages("Sheet "+part.getValue()+" · row ");
                xml(part.getKey(),new Cells(strings,rows));
                rows.flush();
            }
        }
    }

    private static boolean yes(String value){return "1".equals(value)||"true".equalsIgnoreCase(value);}

    // Only read visible pictures explicitly embedded in this slide. A deck may also contain
    // unused media, hidden slides, private speaker notes, hyperlinks and cropped-out material.
    private void slideImages(String path,int slide,Set<String> ids)throws Exception{
        pictures+=ids.size();
        if(ids.isEmpty()||imageText==null)return;
        String rel="ppt/slides/_rels/"+path.substring(path.lastIndexOf('/')+1)+".rels";
        if(archive.getEntry(rel)==null)return;
        Map<String,String> mappings=new LinkedHashMap<>();
        xml(rel,new Part("Relationships"){
            @Override void start(String tag,Attributes a){
                if(!tag.equals("Relationship")||!ids.contains(a.getValue("Id")))return;
                String type=a.getValue("Type"),target=a.getValue("Target");
                if(type==null||!type.endsWith("/image")||target==null||"External".equalsIgnoreCase(a.getValue("TargetMode")))return;
                if(!target.matches("(?i)(?:\\.\\./|/ppt/)media/[a-z0-9_-]+\\.(?:png|jpe?g|webp)"))return;
                mappings.put(a.getValue("Id"),"ppt/media/"+target.substring(target.lastIndexOf('/')+1));
            }
        });
        for(String image:mappings.values()){
            String text=ocrCache.get(image);
            if(text==null){
                ZipEntry media=archive.getEntry(image);
                if(ocrCache.size()>=128||media==null||media.isDirectory()||media.getSize()<=0||
                    media.getSize()>Math.min(6*MB,imagesRemaining))continue;
                imagesRemaining-=(int)media.getSize();
                try{
                    text=imageText.read(slide,readPart(media));
                }catch(InterruptedException e){Thread.currentThread().interrupt();throw e;}
                catch(Exception e){text="";}
                if(text==null||text.length()>64000)text="";
                ocrCache.put(image,text);
            }
            if(text.isBlank())continue;
            readPictures++;
            characters+=text.length();
            if(characters>MAX_TEXT)throw tooLarge();
            for(JSONObject u:J.list(ChatInput.chunks(text,"document","Slide "+slide+" · image OCR"))){
                if(units.length()>=ChatInput.MAX_UNITS)throw tooLarge();
                units.put(u);
            }
        }
    }

    private void prose(String path,int slide)throws Exception{
        Passages out=new Passages(slide==0?"Paragraph ":"Slide ");
        int before=units.length();
        Set<String> images=new LinkedHashSet<>();
        class SlideText extends Part {
            SlideText(){super(slide==0?"document":"sld");}
            final StringBuilder paragraph=new StringBuilder();
            boolean reading,hidden,hiddenRun,pic,excludeImage,hiddenShape;
            String prefix="",image;
            int deleted,index;
            @Override void start(String tag,Attributes a){
                switch(tag){
                    case "sld" -> hidden="0".equals(a.getValue("show"))||"false".equals(a.getValue("show"));
                    case "cNvPr" -> {
                        if(yes(a.getValue("hidden"))){hiddenShape=true;excludeImage=true;}
                    }
                    case "pic" -> {pic=true;image=null;excludeImage=false;}
                    case "blip" -> {
                        if(!hidden&&pic)for(int i=0;i<a.getLength();i++)
                            if(a.getLocalName(i).equals("embed")&&a.getURI(i).endsWith("/relationships"))image=a.getValue(i);
                    }
                    case "srcRect" -> {
                        for(int i=0;i<a.getLength();i++)if(!"0".equals(a.getValue(i)))excludeImage=true;
                    }
                    case "pStyle" -> {
                        for(int i=0;i<a.getLength();i++)if(a.getLocalName(i).equals("val")){
                            String style=a.getValue(i);
                            if(style.matches("(?i)heading ?[1-6]"))prefix="#".repeat(style.charAt(style.length()-1)-'0')+" ";
                        }
                    }
                    case "numPr","buChar" -> prefix="- ";
                    case "ph" -> {if("title".equals(a.getValue("type"))||"ctrTitle".equals(a.getValue("type")))prefix="# ";}
                    case "del","moveFrom" -> deleted++;
                    case "r" -> hiddenRun=false;
                    case "vanish" -> {
                        hiddenRun=true;
                        for(int i=0;i<a.getLength();i++)if("val".equals(a.getLocalName(i))){
                            String value=a.getValue(i);
                            hiddenRun=!("0".equals(value)||"off".equals(value)||"false".equals(value));
                        }
                    }
                    case "t" -> reading=!hidden&&!hiddenShape&&!hiddenRun&&deleted==0;
                    case "tab","br","cr" -> paragraph.append(' ');
                }
            }
            @Override public void characters(char[] data,int start,int length){
                if(reading)paragraph.append(data,start,length);
                if(paragraph.length()>MAX_TEXT)throw tooLarge();
            }
            @Override void end(String tag){
                switch(tag){
                    case "t" -> reading=false;
                    case "del","moveFrom" -> deleted--;
                    case "pic" -> {
                        if(slide>0&&image!=null&&!hiddenShape){
                            if(!excludeImage)images.add(image);
                            else pictures++;
                        }
                        pic=false;hiddenShape=false;
                    }
                    case "sp" -> hiddenShape=false;
                    case "p" -> {out.add(slide==0?++index:slide,prefix,paragraph.toString());paragraph.setLength(0);prefix="";}
                }
            }
        }
        SlideText body=new SlideText();
        xml(path,body);
        out.flush();
        if(slide>0&&!body.hidden){
            visibleSlides++;
            slideImages(path,slide,images);
            if(units.length()>before)readSlides++;else skipped.add(Integer.toString(slide));
        }
    }

    private static final Pattern REF=Pattern.compile("([A-Z]{1,3})([1-9][0-9]{0,6})");
    private static int integer(String value,int max){
        if(value==null||value.length()>9)throw invalid();
        try{
            int n=Integer.parseInt(value);
            if(n<0||n>max)throw invalid();
            return n;
        }catch(NumberFormatException e){throw invalid();}
    }
    static String column(int index){
        String letters="";
        for(;index>0;index=(index-1)/26)letters=(char)('A'+(index-1)%26)+letters;
        return letters;
    }

    private void styles()throws Exception{
        Map<Integer,String> custom=new HashMap<>();
        xml("xl/styles.xml",new Part("styleSheet"){
            boolean cells;
            @Override void start(String tag,Attributes a){
                if(tag.equals("cellXfs"))cells=true;
                if(tag.equals("numFmt")){
                    String code=a.getValue("formatCode");
                    if(code!=null&&code.length()<=160)custom.put(integer(a.getValue("numFmtId"),65535),code);
                }
                if(!cells||!tag.equals("xf"))return;
                if(formats.size()>=65536)throw tooLarge();
                String number=a.getValue("numFmtId");
                int id=number==null?0:integer(number,65535);
                formats.add(custom.getOrDefault(id,switch(id){
                    case 0 -> "";
                    case 1 -> "0";
                    case 2 -> "0.00";
                    case 3 -> "#,##0";
                    case 4 -> "#,##0.00";
                    case 5,6,7,8,42,44 -> "currency "+id;
                    case 9 -> "0%";
                    case 10 -> "0.00%";
                    case 14,15,16,17,18,19,20,21,22,45,46,47 -> "date/time "+id;
                    default -> "format "+id;
                }));
            }
            @Override void end(String tag){if(tag.equals("cellXfs"))cells=false;}
        });
    }

    private final class Cells extends Part {
        final List<String> strings;
        final Passages rows;
        final StringBuilder value=new StringBuilder();
        final BitSet hiddenColumns=new BitSet();
        final StringBuilder expression=new StringBuilder();
        final Map<Integer,String> labels=new HashMap<>();
        boolean reading,hidden,inCell,formula,inFormula,phonetic;
        String type,address,format;
        int row,col,sharedLength,firstRow;
        Cells(List<String> strings,Passages rows){
            super(rows==null?"sst":"worksheet");
            this.strings=strings;this.rows=rows;
        }
        @Override void start(String tag,Attributes a){
            boolean hide="1".equals(a.getValue("hidden"))||"true".equals(a.getValue("hidden"));
            switch(tag){
                case "col" -> {
                    if(hide){
                        int first=integer(a.getValue("min"),16384),last=integer(a.getValue("max"),16384);
                        if(first==0||last<first)throw invalid();
                        hiddenColumns.set(first,last+1);
                    }
                }
                case "row" -> {
                    row=a.getValue("r")==null?row+1:integer(a.getValue("r"),1048576);
                    if(row==0||row>1048576)throw invalid();
                    hidden=hide;col=0;
                }
                case "si" -> {
                    if(rows!=null||inCell)throw invalid();
                    value.setLength(0);inCell=true;
                }
                case "c" -> {
                    if(rows==null||inCell||row<=0)throw invalid();
                    type=a.getValue("t");address=a.getValue("r");
                    int style=a.getValue("s")==null?0:integer(a.getValue("s"),65535);
                    format=style<formats.size()?formats.get(style):"";
                    if(address==null)address=column(++col)+row;
                    else{
                        Matcher ref=REF.matcher(address);
                        if(!ref.matches()||integer(ref.group(2),1048576)!=row)throw invalid();
                        col=0;
                        for(char c:ref.group(1).toCharArray())col=col*26+c-'A'+1;
                    }
                    if(col>16384)throw invalid();
                    expression.setLength(0);value.setLength(0);formula=false;inCell=true;
                }
                case "f" -> {formula=true;inFormula=true;}
                case "rPh" -> phonetic=true;
                case "v","t" -> reading=inCell&&!phonetic;
            }
        }
        @Override public void characters(char[] data,int start,int length){
            if(reading)value.append(data,start,length);
            if(inFormula)expression.append(data,start,length);
            if(value.length()>MAX_TEXT||expression.length()>8192)throw tooLarge();
        }
        @Override void end(String tag){
            switch(tag){
                case "v","t" -> reading=false;
                case "f" -> inFormula=false;
                case "rPh" -> phonetic=false;
                case "si" -> {
                    if(rows!=null)throw invalid();
                    inCell=false;
                    sharedLength+=value.length();
                    if(sharedLength>MAX_TEXT||strings.size()>=100000)throw tooLarge();
                    // Collapse whitespace before this shared entry can be referenced repeatedly.
                    strings.add(J.normal(value.toString()));
                }
                case "c" -> {
                    inCell=false;
                    if(hidden||hiddenColumns.get(col))return;
                    String text=value.toString();
                    if(formula&&text.isBlank())text="[No cached result]";
                    else if("s".equals(type))text=strings.get(integer(text.strip(),strings.size()-1));
                    else if("b".equals(type)&&!text.isBlank())text=switch(text.strip()){
                        case "1","true" -> "TRUE";
                        case "0","false" -> "FALSE";
                        default -> throw invalid();
                    };
                    text=J.normal(text);
                    if(text.isEmpty())return;
                    String kind=switch(type==null?"n":type){
                        case "n" -> "number";
                        case "b" -> "boolean";
                        case "d" -> "date";
                        case "e" -> "error";
                        default -> "text";
                    };
                    if(firstRow==0)firstRow=row;
                    if(row==firstRow&&"text".equals(kind)&&text.length()<=96)labels.put(col,text);
                    String header=row==firstRow?"":labels.getOrDefault(col,"");
                    String expr=formula?(expression.length()==0?"[shared formula]":"="+expression):"";
                    // Raw values, formats and unexecuted formulas remain distinct. The original
                    // workbook is authoritative for recalculation, locale and custom rendering.
                    rows.cell(row,address,header,text,kind,format,expr);
                }
            }
        }
    }

    /** Group nearby paragraphs or rows to keep small related values together. */
    private final class Passages {
        final String label;
        final StringBuilder content=new StringBuilder();
        int first,last;
        Passages(String label){this.label=label;}
        void cell(int number,String address,String header,String raw,String kind,String format,String formula){
            StringBuilder line=new StringBuilder("|");
            for(String token:List.of(address,header,raw,kind,format,formula))
                line.append(' ').append(J.normal(token).replace("\\","\\\\").replace("|","\\|")).append(" |");
            if(line.length()>11500){
                flush();
                add(number,address+": ",line.toString());
                flush();
                return;
            }
            if(content.length()+line.length()>PASSAGE)flush();
            if(content.length()==0){
                first=number;
                content.append("| Cell | First row label | Saved value | Type | Format | Formula |\n| --- | --- | --- | --- | --- | --- |");
            }
            last=number;
            content.append('\n').append(line);
        }
        void add(int number,String prefix,String raw){
            String text=J.normal(raw);
            if(text.isEmpty())return;
            for(int offset=0;offset<text.length();){
                int end=Math.min(offset+PASSAGE,text.length());
                if(end<text.length()&&Character.isHighSurrogate(text.charAt(end-1)))end--;
                if(content.length()+end-offset+prefix.length()>PASSAGE)flush();
                if(content.length()==0)first=number;
                else content.append('\n');
                last=number;
                content.append(prefix).append(text,offset,end);
                offset=end;
            }
        }
        void flush(){
            if(content.length()==0)return;
            characters+=content.length();
            if(characters>MAX_TEXT||units.length()>=ChatInput.MAX_UNITS)throw tooLarge();
            String location=label+first+(last==first?"":"–"+last);
            units.put(J.obj("role","document","locator",location,"text",content.toString()));
            content.setLength(0);
        }
    }
}
