package com.arbi11.quib27;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class MeetingFileTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();

    private File file(byte[] bytes)throws IOException {
        File input=folder.newFile();
        Files.write(input.toPath(),bytes);
        return input;
    }
    private JSONArray read(String text,boolean csv)throws IOException {
        return MeetingFile.text(file(text.getBytes(StandardCharsets.UTF_8)),csv);
    }

    @Test public void renamedFilesShareAnIdentityButRevisionsDoNot()throws IOException {
        byte[] bytes=new byte[100000];
        String first=MeetingFile.fileKey(file(bytes));
        assertEquals(first,MeetingFile.fileKey(file(bytes)));
        bytes[bytes.length-1]=1;
        assertNotEquals(first,MeetingFile.fileKey(file(bytes)));
    }

    @Test public void providerTypesAndAliasesMatchPickerFormats(){
        assertEquals("docx",MeetingFile.extension("Minutes.DOCX","application/zip"));
        assertEquals("xlsx",MeetingFile.extension("Budget.XLSX","application/octet-stream"));
        assertEquals("pptx",MeetingFile.extension("Deck","application/vnd.openxmlformats-officedocument.presentationml.presentation"));
        assertEquals("csv",MeetingFile.extension("Totals.csv","application/vnd.ms-excel"));
        assertEquals("txt",MeetingFile.extension("Notes","text/plain; charset=UTF-8"));
        assertEquals("md",MeetingFile.extension("Update.markdown",null));
        assertEquals("jpg",MeetingFile.extension("Scan.JPEG",null));
        assertEquals("png",MeetingFile.extension("Scan.png",null));
        assertEquals("webp",MeetingFile.extension("Scan","image/webp"));
        assertTrue(Arrays.asList(MeetingFile.mimeTypes()).containsAll(List.of("application/pdf","image/jpeg","text/plain","text/csv")));
    }

    @Test public void refreshRecoversProviderFormatsWithoutChangingTitles(){
        JSONObject input=J.obj("title","Budget Q1.1","kind","image","detail",J.obj("format","png").toString());
        assertEquals("Budget Q1.1.png",MeetingFile.savedName(input));
        assertEquals("Budget Q1.1",input.optString("title"));
        assertEquals("Deck.pdf",MeetingFile.savedName(J.obj("title","Deck","kind","pdf")));
        assertEquals("Deck.pptx",MeetingFile.savedName(J.obj("title","Deck","kind","pptx","detail","")));
        assertEquals("Photo.JPEG",MeetingFile.savedName(J.obj("title","Photo.JPEG","kind","image","detail","{\"format\":\"jpg\"}")));
        assertEquals("Update.md",MeetingFile.savedName(J.obj("title","Update","kind","text","detail","{\"format\":\"md\"}")));
    }

    @Test public void genericTypesDoNotEnableUnrelatedFormats(){
        assertThrows(IllegalArgumentException.class,()->MeetingFile.extension("Workbook.xls","application/vnd.ms-excel"));
        assertThrows(IllegalArgumentException.class,()->MeetingFile.extension("Backup.zip","application/zip"));
        assertThrows(IllegalArgumentException.class,()->MeetingFile.extension("Chat.json","text/plain"));
        assertThrows(IllegalArgumentException.class,()->MeetingFile.extension("Unnamed",null));
    }

    @Test public void capsCoverPickerAndExistingSharedImports(){
        long mb=1024L*1024;
        assertEquals(50*mb,MeetingFile.maxBytes("attachment","Deck.PDF",null));
        assertEquals(50*mb,MeetingFile.maxBytes("attachment","Scan","application/pdf"));
        assertEquals(32*mb,MeetingFile.maxBytes("attachment","notes.txt","application/pdf"));
        assertEquals(50*mb,MeetingFile.maxBytes("pdf","Document",null));
        assertEquals(32*mb,MeetingFile.maxBytes("conversation","conversations.json","application/json"));
        assertEquals(300*mb,MeetingFile.maxBytes("recording","Call.mp4","video/mp4"));
    }

    @Test public void longNamesKeepExtensionAndValidCharacters(){
        assertEquals("Attachment",MeetingFile.title(null));
        assertEquals("a_b_c",MeetingFile.title("a/b\\c"));
        String title=MeetingFile.title("x".repeat(195)+"📎"+"y".repeat(30)+".pdf");
        assertEquals("x".repeat(195)+".pdf",title);
        assertEquals("pdf",MeetingFile.extension(title,"application/octet-stream"));
    }

    @Test public void markdownAndUnicodeAreDocumentsWithoutInventedSpeakers()throws Exception{
        String text="# Résumé\nUser: ₹1,200\nAssistant: Verify totals.";
        for(var encoding:List.of(StandardCharsets.UTF_8,StandardCharsets.UTF_16LE,StandardCharsets.UTF_16BE)){
            JSONObject unit=MeetingFile.text(file(("\uFEFF"+text).getBytes(encoding)),false).getJSONObject(0);
            assertEquals("document",unit.getString("role"));
            assertEquals(text,unit.getString("text"));
        }
    }

    @Test public void malformedBinaryEmptyOrOversizeTextIsRejected()throws Exception{
        assertThrows(IllegalArgumentException.class,()->MeetingFile.text(file(new byte[]{65,(byte)255}),false));
        for(String value:List.of("header\0payload","\n \t\u00A0", "x".repeat(500001)))
            assertThrows(IllegalArgumentException.class,()->read(value,false));
    }

    @Test public void csvUsesLogicalRowsIncludingQuotedLinesAndEscapedQuotes()throws Exception{
        String csv="Name,Value\r\n\"Held,\r\nfor \"\"review\"\"\",42\r\nDue,=1+2\r\n";
        JSONArray items=read(csv,true);
        assertEquals(1,items.length());
        JSONObject item=items.getJSONObject(0);
        assertEquals("CSV rows 1–3",item.getString("locator"));
        assertEquals("| Row | A · Name | B · Value |\n| --- | --- | --- |\n| 1 | Name | Value |\n"+
            "| 2 | Held, for \"review\" | 42 |\n| 3 | Due | =1+2 |",item.getString("text"));
        assertEquals("document",item.getString("role"));
    }

    @Test public void csvPassagesPreserveRowNumbersAndSkipBlankLines()throws Exception{
        JSONArray items=read("first,"+"x".repeat(1200)+"\n\nsecond,"+"y".repeat(1200)+"\nthird,3",true);
        assertEquals(2,items.length());
        assertEquals("CSV row 1",items.getJSONObject(0).getString("locator"));
        assertEquals("CSV rows 3–4",items.getJSONObject(1).getString("locator"));
        assertTrue(items.getJSONObject(1).getString("text").startsWith("| Row | A · first |"));
        assertTrue(items.getJSONObject(1).getString("text").endsWith("| 4 | third | 3 |"));
    }

    @Test public void truncatedCsvFailsInsteadOfLosingRows(){
        assertThrows(IllegalArgumentException.class,()->read("Name,Value\n\"unfinished,1\nnext,2",true));
    }
    @Test public void localWebDocumentsExcludeScriptsAndRetainHeadingsListsAndTables()throws Exception{
        assertEquals("html",MeetingFile.extension("agenda.htm","text/plain"));
        assertEquals("html",MeetingFile.extension("agenda","application/xhtml+xml"));
        String html="<nav>secret</nav><h2>Review</h2><p style='display: none'>secret</p>"+
            "<p>Annual <b>report</b></p><script>secret</script><div hidden>secret</div>"+
            "<ul><li>Step one</li></ul><table><tr><th>Name</th><th>Cost</th></tr>"+
            "<tr><td>A</td><td>₹42</td></tr></table><img src='https://example.invalid/secret'>";
        String body=MeetingFile.html(file(html.getBytes(StandardCharsets.UTF_8))).getJSONObject(0).getString("text");
        assertFalse(body.contains("secret"));
        assertTrue(body.contains("## Review"));
        assertTrue(body.contains("Annual report"));
        assertTrue(body.contains("- Step one"));
        assertTrue(body.contains("| Name | Cost |\n| --- | --- |\n| A | ₹42 |"));
    }
    @Test public void additionalPdfImageTextExcludesDuplicateLines(){
        assertEquals("Hold for review",MeetingFile.additionalText("Report 1\nA2","Report 1\nA2\nHold for review"));
        assertEquals("Report 1",MeetingFile.additionalText("","Report 1"));
    }
    @Test public void csvPreservesNumberSpellingAndLiteralPipes()throws Exception{
        String value=read("ID;Rate;Note\n0003;18.0%;a|b",true).getJSONObject(0).getString("text");
        assertTrue(value.contains("| 2 | 0003 | 18.0% | a\\|b |"));
    }

    @Test public void csvHandlesLiteralInchMarksAndFitsRowLabelInPassage()throws Exception{
        JSONArray items=read("Screen,24\" monitor\n"+"X".repeat(1775),true);
        assertEquals(2,items.length());
        assertEquals("CSV row 1",items.getJSONObject(0).getString("locator"));
        assertEquals("CSV row 2",items.getJSONObject(1).getString("locator"));
    }
}
