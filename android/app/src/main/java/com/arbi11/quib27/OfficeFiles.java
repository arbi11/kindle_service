package com.arbi11.quib27;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import javax.xml.parsers.SAXParserFactory;
import org.json.JSONArray;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** Read Office Open XML locally. Never render embedded objects, follow links or execute formulas. */
final class OfficeFiles {
    private static final int MB=1024*1024, MAX_TEXT=500_000, PASSAGE=2000;
    private final ZipFile archive;
    private final JSONArray units=new JSONArray();
    private int remaining=24*MB, characters;

    private OfficeFiles(ZipFile archive){this.archive=archive;}

    static JSONArray extract(File file,String extension)throws Exception {
        if(file.length()>32L*MB)throw tooLarge();
        try(ZipFile archive=new ZipFile(file)){
            if(archive.size()>4096)throw tooLarge();
            Set<String> names=new HashSet<>();
            for(Enumeration<? extends ZipEntry> entries=archive.entries();entries.hasMoreElements();){
                if(!names.add(entries.nextElement().getName()))throw invalid();
            }
            OfficeFiles reader=new OfficeFiles(archive);
            switch(extension){
                case "docx" -> reader.prose("word/document.xml",0);
                case "pptx" -> reader.orderedParts(true);
                case "xlsx" -> reader.orderedParts(false);
                default -> throw invalid();
            }
            if(reader.units.length()==0)throw new IOException("No readable Office text found. Try exporting the relevant pages as PDF.");
            return reader.units;
        }catch(ZipException|SAXException|CharacterCodingException e){
            throw new IOException("Cannot read this Office file. Use an unencrypted DOCX, PPTX or XLSX file.",e);
        }
    }
    private static IllegalArgumentException invalid(){
        return new IllegalArgumentException("Invalid or unsupported Office document. Try exporting the relevant pages as PDF.");
    }
    private static IllegalArgumentException tooLarge(){
        return new IllegalArgumentException("The Office document is too large. Attach only the relevant pages, slides or rows.");
    }

    // Android and the JVM differ in optional SAX security features. Decode once,
    // reject declarations before parsing, and give SAX the same bounded character stream.
    private void xml(String path,Part handler)throws Exception {
        ZipEntry entry=archive.getEntry(path);
        if(entry==null||entry.isDirectory()||entry.getSize()<1)throw invalid();
        if(entry.getSize()>Math.min(8*MB,remaining))throw tooLarge();
        byte[] bytes=new byte[(int)entry.getSize()];
        remaining-=bytes.length;
        try(DataInputStream input=new DataInputStream(archive.getInputStream(entry))){
            input.readFully(bytes);
            if(input.read()!=-1)throw invalid();
        }
        CRC32 crc=new CRC32();
        crc.update(bytes);
        if(crc.getValue()!=entry.getCrc())throw invalid();
        String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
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
        if(!slides&&archive.getEntry("xl/sharedStrings.xml")!=null)xml("xl/sharedStrings.xml",new Cells(strings,null));
        int number=0;
        for(Map.Entry<String,String> part:ordered.entrySet()){
            if(slides)prose(part.getKey(),++number);
            else{
                Passages rows=new Passages("Sheet "+part.getValue()+" · row ");
                xml(part.getKey(),new Cells(strings,rows));
                rows.flush();
            }
        }
    }

    private void prose(String path,int slide)throws Exception{
        Passages out=new Passages(slide==0?"Paragraph ":"Slide ");
        xml(path,new Part(slide==0?"document":"sld"){
            final StringBuilder paragraph=new StringBuilder();
            boolean reading,hidden,hiddenRun;
            int deleted,index;
            @Override void start(String tag,Attributes a){
                switch(tag){
                    case "sld" -> hidden="0".equals(a.getValue("show"))||"false".equals(a.getValue("show"));
                    case "del","moveFrom" -> deleted++;
                    case "r" -> hiddenRun=false;
                    case "vanish" -> {
                        hiddenRun=true;
                        for(int i=0;i<a.getLength();i++)if("val".equals(a.getLocalName(i))){
                            String value=a.getValue(i);
                            hiddenRun=!("0".equals(value)||"off".equals(value)||"false".equals(value));
                        }
                    }
                    case "t" -> reading=!hidden&&!hiddenRun&&deleted==0;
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
                    case "p" -> {out.add(slide==0?++index:slide,"",paragraph.toString());paragraph.setLength(0);}
                }
            }
        });
        out.flush();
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
    private static String column(int index){
        String letters="";
        for(;index>0;index=(index-1)/26)letters=(char)('A'+(index-1)%26)+letters;
        return letters;
    }

    private static final class Cells extends Part {
        final List<String> strings;
        final Passages rows;
        final StringBuilder value=new StringBuilder();
        final BitSet hiddenColumns=new BitSet();
        boolean reading,hidden,inCell,formula,phonetic;
        String type,address;
        int row,col,sharedLength;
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
                    if(address==null)address=column(++col)+row;
                    else{
                        Matcher ref=REF.matcher(address);
                        if(!ref.matches()||integer(ref.group(2),1048576)!=row)throw invalid();
                        col=0;
                        for(char c:ref.group(1).toCharArray())col=col*26+c-'A'+1;
                    }
                    if(col>16384)throw invalid();
                    value.setLength(0);formula=false;inCell=true;
                }
                case "f" -> formula=true;
                case "rPh" -> phonetic=true;
                case "v","t" -> reading=inCell&&!phonetic;
            }
        }
        @Override public void characters(char[] data,int start,int length){
            if(reading)value.append(data,start,length);
            if(value.length()>MAX_TEXT)throw tooLarge();
        }
        @Override void end(String tag){
            switch(tag){
                case "v","t" -> reading=false;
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
                    rows.add(row,address+": ",text);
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
            if(characters>MAX_TEXT||units.length()>=1000)throw tooLarge();
            String location=label+first+(last==first?"":"–"+last);
            units.put(J.obj("role","document","locator",location,"text",content.toString()));
            content.setLength(0);
        }
    }
}
