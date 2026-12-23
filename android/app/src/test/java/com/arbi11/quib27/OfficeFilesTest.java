package com.arbi11.quib27;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class OfficeFilesTest {
    @Rule public final TemporaryFolder temp=new TemporaryFolder();
    private static final String REL="http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String WORD="word/document.xml";

    private File zip(Map<String,String> parts)throws IOException{
        File file=temp.newFile();
        try(ZipOutputStream out=new ZipOutputStream(new FileOutputStream(file))){
            for(Map.Entry<String,String> p:parts.entrySet()){
                out.putNextEntry(new ZipEntry(p.getKey()));
                out.write(p.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return file;
    }
    private static String relation(String type,String id,String part){
        return "<Relationship Type='"+REL+"/"+type+"' Id='"+id+"' Target='"+part+"'/>";
    }
    private static String doc(String body){
        return "<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body>"+
            body+"</w:body></w:document>";
    }
    private static String slide(String text){
        return "<p:sld xmlns:p='urn:p' xmlns:a='urn:a'><a:p><a:r><a:t>"+text+"</a:t></a:r></a:p></p:sld>";
    }
    private static Map<String,String> workbook(String sheet){
        return Map.of("xl/workbook.xml","<workbook xmlns:r='"+REL+"'><sheets><sheet name='Totals' r:id='x2'/>"+
            "<sheet name='Other' r:id='x1' state='hidden'/></sheets></workbook>",
            "xl/_rels/workbook.xml.rels","<Relationships>"+relation("worksheet","x1","worksheets/sheet1.xml")+
                relation("worksheet","x2","/xl/worksheets/sheet2.xml")+"</Relationships>",
            "xl/worksheets/sheet1.xml","<worksheet><sheetData><row r='1'><c r='B1'><v>444</v></c></row></sheetData></worksheet>",
            "xl/worksheets/sheet2.xml","<worksheet>"+sheet+"</worksheet>",
            "xl/sharedStrings.xml","<sst><si><r><t>Ta</t></r><r><t>sk</t></r><rPh><t>Phonetic</t></rPh></si></sst>");
    }

    @Test public void readsRunsAndTablesWithoutDeletedTextOrHeader()throws Exception{
        String content=doc("<w:p><w:r><w:t>Appro</w:t></w:r><w:r><w:t>ved &amp; shared</w:t></w:r></w:p>"+
            "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>April</w:t><w:tab/><w:t>report</w:t></w:r>"+
            "<w:r><w:rPr><w:vanish/></w:rPr><w:t>hidden</w:t></w:r>"+
            "<w:del><w:r><w:t>discard</w:t></w:r></w:del></w:p></w:tc></w:tr></w:tbl>");
        JSONArray units=OfficeFiles.extract(zip(Map.of(WORD,"\uFEFF"+content,"word/header1.xml","excluded")),"docx");
        assertEquals(1,units.length());
        assertEquals("document",units.getJSONObject(0).getString("role"));
        assertEquals("Paragraph 1–2",units.getJSONObject(0).getString("locator"));
        assertEquals("Approved & shared\nApril report",units.getJSONObject(0).getString("text"));
    }

    @Test public void usesPresentationOrderAndSkipsHiddenSlidesButPreservesNumbering()throws Exception{
        Map<String,String> parts=Map.of(
            "ppt/presentation.xml","<p:presentation xmlns:p='urn:p' xmlns:r='"+REL+"'><p:sldIdLst>"+
            "<p:sldId id='11' r:id='c'/><p:sldId id='8' r:id='a'/><p:sldId id='9' r:id='b'/></p:sldIdLst></p:presentation>",
            "ppt/_rels/presentation.xml.rels","<Relationships>"+relation("slide","a","slides/slide1.xml")+
            relation("slide","b","slides/slide2.xml")+relation("slide","c","slides/slide3.xml")+"</Relationships>",
            "ppt/slides/slide1.xml",slide("Excluded").replace("<p:sld ","<p:sld show='0' "),
            "ppt/slides/slide2.xml",slide("Decision"),"ppt/slides/slide3.xml",slide("Welcome"),
            "ppt/notesSlides/notesSlide1.xml",slide("Excluded notes"));
        JSONArray units=OfficeFiles.extract(zip(parts),"pptx");
        assertEquals(2,units.length());
        assertEquals("Welcome",units.getJSONObject(0).getString("text"));
        assertEquals("Slide 3",units.getJSONObject(1).getString("locator"));
        assertEquals("Decision",units.getJSONObject(1).getString("text"));
    }

    @Test public void readsSparseSheetWithCellReferencesAndInertFormulasAlongsideCachedValues()throws Exception{
        String rows="<cols><col min='4' max='4' hidden='true'/></cols><sheetData>"+
            "<row r='7'><c r='A7' t='s'><v>0</v></c><c t='inlineStr'><is><t>Hours</t></is></c></row>"+
            "<row r='8'><c r='B8'><v>3</v></c><c r='D8'><v>555</v></c><c r='AA8' t='b'><v>1</v></c></row>"+
            "<row r='9' hidden='1'><c r='C9'><v>666</v></c></row>"+
            "<row r='10'><c r='B10'><f>B8*2</f><v>6</v></c><c r='C10'><f>NA()</f></c></row></sheetData>";
        JSONArray units=OfficeFiles.extract(zip(workbook(rows)),"xlsx");
        assertEquals(1,units.length());
        assertEquals("Sheet Totals · row 7–10",units.getJSONObject(0).getString("locator"));
        assertEquals("| Cell | First row label | Saved value | Type | Format | Formula |\n| --- | --- | --- | --- | --- | --- |\n"+
            "| A7 |  | Task | text |  |  |\n| B7 |  | Hours | text |  |  |\n| B8 | Hours | 3 | number |  |  |\n"+
            "| AA8 |  | TRUE | boolean |  |  |\n| B10 | Hours | 6 | number |  | =B8*2 |\n"+
            "| C10 |  | [No cached result] | number |  | =NA() |",units.getJSONObject(0).getString("text"));
    }
    @Test public void workbookRetainsFormatAndHeaderWhenRowIsRetrievedSeparately()throws Exception{
        StringBuilder data=new StringBuilder("<sheetData><row r='1'><c r='A1' t='inlineStr'><is><t>Margin</t></is></c></row>");
        for(int i=2;i<=80;i++)data.append("<row r='"+i+"'><c r='A"+i+"' s='1'><v>0.231</v></c></row>");
        Map<String,String> files=new HashMap<>(workbook(data+"</sheetData>"));
        files.put("xl/styles.xml","<styleSheet><cellXfs><xf numFmtId='0'/><xf numFmtId='10'/></cellXfs></styleSheet>");
        JSONArray units=OfficeFiles.extract(zip(files),"xlsx");
        assertTrue(units.length()>1);
        assertTrue(units.getJSONObject(units.length()-1).getString("text").contains("| A80 | Margin | 0.231 | number | 0.00% |"));
    }
    @Test public void onlyReadsVisibleEmbeddedSlideImagesAndReportsCoverage()throws Exception{
        Map<String,String> files=new HashMap<>();
        files.put("ppt/presentation.xml","<presentation xmlns:r='"+REL+"'><sldId r:id='a'/><sldId r:id='b'/></presentation>");
        files.put("ppt/_rels/presentation.xml.rels","<Relationships>"+relation("slide","a","slides/slide1.xml")+relation("slide","b","slides/slide2.xml")+"</Relationships>");
        String xml="<sld xmlns:r='"+REL+"'><pic><blip r:embed='one'/></pic><pic><blip r:embed='bad'/></pic>"+
            "<pic><blip r:embed='cropped'/><srcRect t='100'/></pic><pic><cNvPr hidden='1'/><blip r:embed='hidden'/></pic></sld>";
        files.put("ppt/slides/slide1.xml",xml);
        files.put("ppt/slides/slide2.xml",xml.replace("<sld ","<sld show='0' "));
        files.put("ppt/slides/_rels/slide1.xml.rels","<Relationships>"+relation("image","one","../media/image1.png")+
            relation("image","bad","https://example.invalid/fake.png")+relation("image","cropped","../media/image2.png")+
            relation("image","hidden","../media/image2.png")+"</Relationships>");
        files.put("ppt/media/image1.png","public illustration");
        files.put("ppt/media/image2.png","excluded");
        OfficeFiles.Extracted extracted=OfficeFiles.extract(zip(files),"pptx",(n,bytes)->{
            assertEquals(1,n);assertEquals("public illustration",new String(bytes,StandardCharsets.UTF_8));
            return "Translated labels";
        });
        assertEquals(1,extracted.units().length());
        assertEquals("Slide 1 · image OCR",extracted.units().getJSONObject(0).getString("locator"));
        assertEquals(1,extracted.detail().getInt("slides"));
        assertEquals(1,extracted.detail().getInt("ocr_images"));
    }
    @Test public void preservesDocxHeadingsAndLists()throws Exception{
        String body=doc("<w:p><w:pPr><w:pStyle w:val='Heading2'/></w:pPr><w:r><w:t>Topic</w:t></w:r></w:p>"+
            "<w:p><w:pPr><w:numPr/></w:pPr><w:r><w:t>Option</w:t></w:r></w:p>");
        JSONArray units=OfficeFiles.extract(zip(Map.of(WORD,body)),"docx");
        assertEquals("## Topic\n- Option",units.getJSONObject(0).getString("text"));
    }

    @Test public void rejectsBadReferencesAndMissingContent()throws Exception{
        for(String cell:List.of("<c r='A1' t='s'><v>9</v></c>","<c r='B2'><v>4</v></c>","<c r='XFE1'><v>4</v></c>")){
            File file=zip(workbook("<sheetData><row r='1'>"+cell+"</row></sheetData>"));
            assertThrows(IllegalArgumentException.class,()->OfficeFiles.extract(file,"xlsx"));
        }
        assertThrows(IOException.class,()->OfficeFiles.extract(zip(Map.of(WORD,doc(""))),"docx"));
        assertThrows(IllegalArgumentException.class,()->OfficeFiles.extract(zip(Map.of(WORD,doc(""))),"pptx"));
    }

    @Test public void rejectsDoctypeAndNonLocalWorksheetRelationships()throws Exception{
        String xml="<!DOCTYPE document [<!ENTITY x SYSTEM 'file:///invalid'>]>"+doc("<w:p><w:t>&x;</w:t></w:p>");
        assertThrows(IllegalArgumentException.class,()->OfficeFiles.extract(zip(Map.of(WORD,xml)),"docx"));
        for(String target:List.of("../../word/document.xml","https://example.invalid/sheet1.xml")){
            Map<String,String> parts=new HashMap<>(workbook("<sheetData/>"));
            parts.put("xl/_rels/workbook.xml.rels","<Relationships>"+relation("worksheet","x2",target)+"</Relationships>");
            assertThrows(IllegalArgumentException.class,()->OfficeFiles.extract(zip(parts),"xlsx"));
        }
    }

    @Test public void boundsInflatedPartsDepthAndTextAndDoesNotSplitSurrogates()throws Exception{
        for(String body:List.of("<w:p><w:t>"+"x".repeat(500001)+"</w:t></w:p>",
            "<w:p>".repeat(103)+"</w:p>".repeat(103)," ".repeat(8*1024*1024))){
            File file=zip(Map.of(WORD,doc(body)));
            assertThrows(IllegalArgumentException.class,()->OfficeFiles.extract(file,"docx"));
        }
        String text="a".repeat(1999)+"😀"+"b".repeat(2300);
        JSONArray units=OfficeFiles.extract(zip(Map.of(WORD,doc("<w:p><w:t>"+text+"</w:t></w:p>"))),"docx");
        StringBuilder joined=new StringBuilder();
        for(JSONObject unit:J.list(units)){
            String part=unit.getString("text");
            assertTrue(part.length()<=2000);
            assertFalse(Character.isHighSurrogate(part.charAt(part.length()-1)));
            joined.append(part);
        }
        assertEquals(text,joined.toString());
    }
}
