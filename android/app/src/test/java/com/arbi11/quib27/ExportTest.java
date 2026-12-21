package com.arbi11.quib27;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipFile;
import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ExportTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();
    private static ExportFiles.Entry entry(String folder,String title,String text){
        return new ExportFiles.Entry(folder,title,".txt",title,out->out.write(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test public void deduplicatedScopeControlsFileCountAndRejectsForeignIds()throws Exception {
        Set<String> allowed=Set.of("transcript:1","attachment:2");
        assertEquals(allowed,ExportPlan.selection(new JSONArray(List.of("attachment:2","transcript:1","attachment:2")),allowed));
        for(JSONArray bad:List.of(new JSONArray(),new JSONArray().put(123),
                new JSONArray().put("transcript:1").put("brief:other"),new JSONArray().put("../recordings/secret")))
            assertThrows(IllegalArgumentException.class,()->ExportPlan.selection(bad,allowed));
    }

    @Test public void oneAndTwoStaySeparateIncludingCollisions()throws Exception {
        var a=entry("A","Review","A");
        var b=entry("B","review","B");
        var one=ExportFiles.write(tmp.newFolder(),"Scope",List.of(a));
        assertEquals("Review.txt",one.get(0).getName());
        var two=ExportFiles.write(tmp.newFolder(),"Scope",List.of(a,b));
        assertEquals(2,two.size());
        assertEquals("Review.txt",two.get(0).getName());
        assertEquals("review (2).txt",two.get(1).getName());
        assertEquals("A",new String(Files.readAllBytes(two.get(0).toPath()),StandardCharsets.UTF_8));
        assertEquals("B",new String(Files.readAllBytes(two.get(1).toPath()),StandardCharsets.UTF_8));
    }

    @Test public void threeArchiveStreamingOutputsWithoutScratchFiles()throws Exception {
        File dir=tmp.newFolder();
        byte[] audio=new byte[170000];
        new Random(42).nextBytes(audio);
        var media=new ExportFiles.Entry("A","Recording",".m4a","Audio",ExportFiles.media(dir,
            target->Files.write(target.toPath(),audio)));
        var files=ExportFiles.write(dir,"Atlas",List.of(entry("A","File","1"),entry("A","file","2"),media));
        assertEquals(1,files.size());
        assertArrayEquals(new String[]{"Atlas.zip"},dir.list());
        try(ZipFile zip=new ZipFile(files.get(0))){
            assertEquals(3,zip.size());
            assertNotNull(zip.getEntry("A/File.txt"));
            assertNotNull(zip.getEntry("A/file (2).txt"));
            assertArrayEquals(audio,zip.getInputStream(zip.getEntry("A/Recording.m4a")).readAllBytes());
        }
    }

    @Test public void rejectsTraversalControlNamesAndLongUnicode()throws Exception {
        for(String folder:List.of("../a","/bad","A//o","a/..","c:\\foo"))
            assertThrows(IllegalArgumentException.class,()->entry(folder,"x","x"));
        var names=new ExportFiles.Names();
        assertEquals("Untitled",names.next("..",""));
        assertEquals("_CON",names.next("CON",""));
        String generated=names.next("../\\\u202E:/.\n"+"💬".repeat(100),".md");
        assertFalse(generated.contains("/"));
        assertFalse(generated.contains("\\"));
        assertFalse(generated.contains("\u202E"));
        assertFalse(generated.contains("\n"));
        assertTrue(generated.getBytes(StandardCharsets.UTF_8).length<256);
        assertTrue(generated.endsWith(".md"));
    }

    @Test public void originalMustBeInsideAttachmentsAndNotASymlink()throws Exception {
        File attachments=tmp.newFolder("attachments");
        File secret=tmp.newFile("private-data"),saved=new File(attachments,J.id()+".pdf");
        Files.write(secret.toPath(),"private".getBytes(StandardCharsets.UTF_8));
        Files.write(saved.toPath(),"saved".getBytes(StandardCharsets.UTF_8));
        File link=new File(attachments,J.id()+".pdf");
        Files.createSymbolicLink(link.toPath(),secret.toPath());
        assertEquals(saved,ExportPlan.original(attachments,saved.getPath()));
        for(String bad:List.of(link.getPath(),secret.getPath(),new File(attachments,"../private-data").getPath(),"/unknown",""))
            assertNull(ExportPlan.original(attachments,bad));
    }

    @Test public void androidPrivateRootAliasesResolveToTheSameOriginal()throws Exception {
        File real=tmp.newFolder("device"),alias=new File(tmp.getRoot(),"other-root");
        Files.createSymbolicLink(alias.toPath(),real.toPath());
        File originals=new File(real,"attachments"),other=new File(alias,"attachments");
        assertTrue(originals.mkdir());
        File file=new File(originals,J.id()+".pdf");
        Files.write(file.toPath(),"retained".getBytes(StandardCharsets.UTF_8));
        assertEquals(file.getCanonicalFile(),ExportPlan.original(originals,new File(other,file.getName()).getPath()));
        assertEquals(file.getCanonicalFile(),ExportPlan.original(other,file.getPath()));
    }

    @Test public void brokenMediaAbortsAndCleansUpBothPackagingModes()throws Exception {
        for(int count:List.of(2,3)){
            File dir=tmp.newFolder();
            var failing=new ExportFiles.Entry("A","Bad",".wav","Bad",ExportFiles.media(dir,target->{
                Files.write(target.toPath(),"incomplete".getBytes(StandardCharsets.UTF_8));
                throw new IOException("Missing segment");
            }));
            var entries=new ArrayList<>(Collections.nCopies(count-1,entry("A","ok","private")));
            entries.add(failing);
            assertThrows(IOException.class,()->ExportFiles.write(dir,"name",entries));
            assertArrayEquals(new String[0],dir.list());
        }
    }

    @Test public void meetingJsonContainsOnlySelectedInformation()throws Exception {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        ExportText.metadata(J.obj("title","Review","created_at",1000L,"duration",123.4,"mode","microphone",
            "status","done","original_file","private","web_query","private","error","private","focus_card","private"),buffer);
        JSONObject data=new JSONObject(buffer.toString(StandardCharsets.UTF_8));
        assertEquals(Set.of("title","created_at","duration_seconds","source","status"),J.keys(data));
        assertEquals("1970-01-01T00:00:01Z",data.getString("created_at"));
    }

    @Test public void transcriptDistinguishesSilenceIncompleteAndEnhancedSpeech()throws Exception {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        ExportText text=new ExportText(false,buffer);
        text.transcript(List.of(J.obj("transcribed",1,"text","","start",0),
            J.obj("transcribed",0,"text","unprocessed","start",15),
            J.obj("transcribed",1,"text","$12.04M","start",30)));
        text.enhanced(J.obj("text","No label available","turns",new JSONArray()));
        text.enhanced(J.obj("text","Already rendered","turns",new JSONArray()
            .put(J.obj("speaker","Agam","start",62.3,"text","SFTP"))
            .put(J.obj("speaker",null,"start",null,"text","Friday"))));
        text.finish();
        assertEquals("0:15\n[Not transcribed]\n\n0:30\n$12.04M\n\nNo label available\n\n"+
            "1:02 Agam\nSFTP\n\nFriday\n\n",buffer.toString(StandardCharsets.UTF_8));
    }

    @Test public void wholePassKeepsAudioIntervalsAndDoesNotInventTimes()throws Exception {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        ExportText text=new ExportText(false,buffer);
        JSONObject timed=J.obj("transcribed",1,"text","Recovered","start",120.0,"end",210.0,"model","gpt-transcribe");
        JSONObject untimed=J.obj("transcribed",1,"text","Unaligned","start",null,"end",260.0,"model","scribe_v3");
        text.transcript(List.of(timed,untimed));
        text.enhanced(J.obj("model","gpt-transcribe","turns",new JSONArray().put(timed)));
        text.enhanced(J.obj("model","scribe_v3","turns",new JSONArray().put(untimed)));
        text.finish();
        assertEquals("2:00–3:30\nRecovered\n\nUnaligned\n\n".repeat(2),buffer.toString(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class,()->ExportText.transcriptRows("transcript; SELECT * FROM settings"));
    }

    @Test public void discussionPreservesTopicAndAnswersWithoutRawMetadata()throws Exception {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        ExportText text=new ExportText(true,buffer);
        text.discussion(List.of(J.obj("elapsed",60,"question","How?","answer","<img src=x> ![remote](https://example.com)",
            "web_query","secret","error","secret","discussion",J.obj("title","Atlas","text","secret").toString()),
            J.obj("elapsed",70,"question","When?","answer","","status","error")));
        text.finish();
        String result=buffer.toString(StandardCharsets.UTF_8);
        assertTrue(result.contains("**Question 1 · 1:00 · Atlas**"));
        assertTrue(result.contains("**Question 2 · 1:10**"));
        assertTrue(result.contains("No saved answer"));
        assertFalse(result.contains("secret"));
        assertFalse(result.contains("!["));
        assertFalse(result.contains("<img"));
    }
}
