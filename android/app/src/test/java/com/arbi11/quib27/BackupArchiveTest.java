package com.arbi11.quib27;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class BackupArchiveTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File home, document, recording, archive;
    private final String project = J.id(), meeting = J.id(), source = J.id();
    private final String clip = "recordings/" + meeting + "/clip-000001.wav";
    private final String payload = "{\"model\":\"scribe_v3\",\"text\":\"Corrected\",\"turns\":[]}";
    private final Map<String,JSONObject> data = new LinkedHashMap<>();

    @Before public void makeLibrary() throws Exception {
        home = tmp.newFolder();
        document = new File(home, "attachments/" + J.id() + ".pdf");
        recording = new File(home,clip);
        assertTrue(document.getParentFile().mkdirs());
        assertTrue(recording.getParentFile().mkdirs());
        Files.write(document.toPath(),"private attachment".getBytes(StandardCharsets.UTF_8));
        Files.write(recording.toPath(),"recording bytes".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(home,"unrelated").toPath(),"Never include this".getBytes(StandardCharsets.UTF_8));
        data.put("projects",J.obj("id",project,"title","Quarterly 東京","brief","Finance","brief_source_id","","web_mode","ask","created_at",1));
        data.put("sources",J.obj("id",source,"project_id",project,"kind","pdf","title","Report.pdf","url","",
            "file",document.getPath(),"digest","example","detail","{}","created_at",2));
        data.put("sessions",J.obj("id",meeting,"project_id",project,"title","My call","mode","microphone","status","done",
            "capture_active",0,"prepared",0,"duration",12.75,"processed",12.75,"error","","capture_error","","capture_note","",
            "original_file","","created_at",3,"focus_card","","project_context",0,"meeting_context",1,"drive_sync",1,"assistant_enabled",1));
        data.put("meeting_files",J.obj("meeting_id",meeting,"source_id",source,"added_at",4));
        data.put("evidence",J.obj("id","seg_"+meeting+"_1","project_id",project,"meeting_id",meeting,"context_id",null,
            "ordinal",1,"locator","Recording","role","meeting","text","Original","start",0.0,"end",12.75,
            "file",recording.getPath(),"captured_at",5,"transcribed",1,"reviewed",1));
        data.put("questions",J.obj("id",J.id(),"meeting_id",meeting,"question","What changed?","status","done",
            "answer","The balance.","citations","[]","error","","elapsed",8.375,"audio_until",0,"created_at",6,
            "web_search",0,"web_allowed",1,"web_query","","web_approved",0,"web_links","[]","file_scope",source));
        data.put("enhanced",J.obj("meeting_id",meeting,"payload",payload,"created_at",7));
        archive = tmp.newFile();
    }

    private void save() throws Exception {
        try (BackupArchive writer = new BackupArchive(home)) {
            writer.write(archive,(table,columns,emit) -> {
                assertFalse(Set.of("settings","api_usage").contains(table));
                if (data.containsKey(table)) emit.accept(new JSONObject(data.get(table).toString()));
            });
        }
    }

    @Test public void roundTripsHtmlOriginalAndReprocessedPassageWithoutAnIndex() throws Exception {
        for (String ext : List.of(".html", ".bin")) {
            File original = new File(document.getParentFile(), J.id() + ext);
            Files.write(original.toPath(), "<h1>Quarterly report</h1>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String digest = MeetingFile.fileKey(original) + ":" + "f".repeat(64);
            data.put("sources", J.obj("id",source,"project_id",project,"kind","html","title","Report",
                "url","","file",original.getPath(),"digest",digest,"created_at",2,"detail",
                J.obj("format","html","reprocessed",true).toString()));
            data.put("evidence", J.obj("id","ctx_"+source+"_10000","project_id",project,
                "meeting_id",null,"context_id",source,"ordinal",10000,"locator","Section 10000",
                "role","document","text","月".repeat(12000),"start",null,"end",null,
                "file","","captured_at",0,"transcribed",1,"reviewed",1));
            save();
            Map<String,JSONObject> restored = new LinkedHashMap<>();
            try (BackupArchive reader = new BackupArchive(tmp.newFolder())) {
                reader.read(archive, restored::put);
                reader.commitFiles();
            }
            JSONObject imported = restored.get("sources"), passage = restored.get("evidence");
            assertEquals(digest, imported.getString("digest"));
            assertEquals("Report.html", MeetingFile.savedName(imported));
            assertEquals("ctx_"+source+"_10000", passage.getString("id"));
            assertEquals("月".repeat(12000), passage.getString("text"));
            File copy = new File(imported.getString("file"));
            assertArrayEquals(Files.readAllBytes(original.toPath()), Files.readAllBytes(copy.toPath()));
            assertEquals("# Quarterly report", MeetingFile.html(copy).getJSONObject(0).getString("text"));
        }
    }

    @Test public void restoredMarkdownSourceKeepsItsBytesMeetingGrantAndBothCitationTargets() throws Exception {
        String first="ctx_"+source+"_1",current="ctx_"+source+"_2";
        data.get("sources").put("detail",MarkdownDocument.metadata(data.get("sources"),J.obj("format","pdf"),1,true).toString());
        data.get("questions").put("citations",new org.json.JSONArray().put(J.obj("id",first,"quote","Old wording")).toString());
        try(BackupArchive writer=new BackupArchive(home)){
            writer.write(archive,(table,columns,emit)->{
                if(data.containsKey(table))emit.accept(new JSONObject(data.get(table).toString()));
                if("evidence".equals(table))for(int i=1;i<=2;i++)emit.accept(J.obj("id",i==1?first:current,"project_id",project,
                    "meeting_id",null,"context_id",source,"ordinal",i,"locator","Page 1","role","document",
                    "text",i==1?"Old wording":"New wording","start",null,"end",null,"file","","captured_at",0,
                    "transcribed",1,"reviewed",1));
            });
        }
        Map<String,JSONObject> restored=new HashMap<>();
        try(BackupArchive reader=new BackupArchive(tmp.newFolder())){
            reader.read(archive,(table,row)->restored.put("evidence".equals(table)?row.getString("id"):table,row));
            reader.commitFiles();
        }
        JSONObject item=restored.get("sources");
        assertArrayEquals(Files.readAllBytes(document.toPath()),Files.readAllBytes(new File(item.getString("file")).toPath()));
        assertEquals(source,restored.get("meeting_files").getString("source_id"));
        assertEquals(0,restored.get("sessions").getInt("project_context"));
        assertEquals(source,restored.get("questions").getString("file_scope"));
        assertTrue(restored.get("questions").getString("citations").contains(first));
        assertEquals("Old wording",restored.get(first).getString("text"));
        assertEquals("New wording",restored.get(current).getString("text"));
        MarkdownDocument.describe(item,1,2);
        assertEquals(1,item.getInt("historical"));
        assertEquals(current,item.getString("current_id"));
    }

    private void addRevisions(String model) throws Exception {
        String id = J.id(), evidence = data.get("evidence").getString("id");
        JSONObject copy = J.obj("model", model, "text", "Meeting retranscribed",
                "diarize", false, "turns", new org.json.JSONArray());
        data.put("transcript_versions", J.obj("id", id, "meeting_id", meeting,
                "model", model, "payload", copy.toString(), "created_at", 8));
        data.put("clip_fixes", J.obj("evidence_id", evidence, "text", "Clip corrected",
                "model", "scribe_v3", "created_at", 9));
        data.put("clip_outcomes", J.obj("evidence_id", evidence, "reason", "speech"));
        data.put("meeting_guidance",J.obj("meeting_id",meeting,"user_role","Speaker","user_goal","Agree dates","reset_at",1234567891234L));
        data.put("clip_flags",J.obj("evidence_id",evidence,"reason","","raw_text","","mark","unreliable"));
        data.put("transcript_state", J.obj("meeting_id", meeting, "active", id, "revision", 5000000000L));
    }

    @Test public void roundTripsCorrectionsAndWholeMeetingVersionsAlongsideLegacyCopy() throws Exception {
        for (String model : List.of("gpt-transcribe","scribe_v3")) {
            addRevisions(model);
            save();
            try (ZipFile zip = new ZipFile(archive)) {
                assertEquals("the-quib-library-v4.bin",zip.entries().nextElement().getName());
            }
            Map<String,JSONObject> restored = new LinkedHashMap<>();
            try (BackupArchive reader = new BackupArchive(tmp.newFolder())) {
                reader.read(archive,restored::put);
            }
            assertEquals(data.keySet(),restored.keySet());
            for (String table : List.of("enhanced","transcript_versions","clip_fixes","clip_outcomes","transcript_state","clip_flags","meeting_guidance")) {
                JSONObject expected = data.get(table), actual = restored.get(table);
                assertEquals(table, J.keys(expected), J.keys(actual));
                for (String key : J.keys(expected))
                    assertEquals(table + "." + key, expected.get(key).toString(), actual.get(key).toString());
            }
            assertEquals("Original",restored.get("evidence").getString("text"));
        }
    }

    @Test public void rejectsInvalidRecoveryRows() throws Exception {
        addRevisions("gpt-transcribe");
        data.get("transcript_versions").put("model","scribe_v3");
        assertThrows(IOException.class,this::save);
        addRevisions("unrecognised-model");
        assertThrows(IOException.class,this::save);
        addRevisions("scribe_v3");
        data.get("clip_fixes").put("text","   ");
        assertThrows(IOException.class,this::save);
        addRevisions("scribe_v3");
        data.get("clip_fixes").put("text","a".repeat(12001));
        assertThrows(IOException.class,this::save);
        addRevisions("scribe_v3");
        data.get("clip_outcomes").put("evidence_id","ctx_"+source+"_1");
        assertThrows(IOException.class,this::save);
        addRevisions("scribe_v3");
        data.get("clip_outcomes").put("reason","invalid");
        assertThrows(IOException.class,this::save);
        addRevisions("scribe_v3");
        data.get("transcript_state").put("active","arbitrary");
        assertThrows(IOException.class,this::save);
    }

    @Test public void independentDriveAndAssistantChoicesSurviveWithoutAccountOrQueueState() throws Exception {
        Map<String,List<Integer>> choices = Map.of(meeting,List.of(1,1), J.id(),List.of(1,0),
                                                   J.id(),List.of(0,1), J.id(),List.of(0,0));
        try (BackupArchive writer = new BackupArchive(home)) {
            writer.write(archive,(table,columns,emit) -> {
                assertFalse(table.startsWith("drive_"));
                if ("projects".equals(table)) emit.accept(data.get("projects"));
                if ("sessions".equals(table)) {
                    for (var entry : choices.entrySet()) {
                        emit.accept(new JSONObject(data.get(table).toString()).put("id",entry.getKey())
                            .put("drive_sync",entry.getValue().get(0)).put("assistant_enabled",entry.getValue().get(1))
                            .put("remote","private ID").put("token","private token"));
                    }
                }
            });
        }
        Map<String,List<Integer>> restored = new HashMap<>();
        try (BackupArchive reader = new BackupArchive(tmp.newFolder())) {
            reader.read(archive,(table,row) -> {
                if ("sessions".equals(table)) {
                    assertEquals(J.keys(data.get(table)),J.keys(row));
                    restored.put(row.getString("id"),List.of(row.getInt("drive_sync"),row.getInt("assistant_enabled")));
                }
            });
        }
        assertEquals(choices,restored);
    }

    @Test public void rejectsNonBinaryMeetingChoices() throws Exception {
        data.get("sessions").put("drive_sync",2);
        assertThrows(IOException.class,this::save);
        data.get("sessions").put("drive_sync",1).put("assistant_enabled",-1);
        assertThrows(IOException.class,this::save);
    }

    // This fixture has one project, source and meeting. Remove both v4-only
    // flags (presence byte and 64-bit integer) from its length-prefixed meeting row.
    private static byte[] legacySession(byte[] bytes) {
        ByteBuffer rows = ByteBuffer.wrap(bytes);
        for (int i=0; i<2; i++) {
            int length = rows.getInt();
            rows.position(rows.position()+length);
            assertEquals(0,rows.getInt());
        }
        int start = rows.position(), length = rows.getInt(), end = rows.position()+length;
        int flagsSize = 2 * (1 + Long.BYTES);
        rows.putInt(start,length-flagsSize);
        System.arraycopy(bytes,end,bytes,end-flagsSize,bytes.length-end);
        return Arrays.copyOf(bytes,bytes.length-flagsSize);
    }

    @Test public void readsPreviousFormatWithAudioAndEnhancedTranscript() throws Exception {
        save();
        File legacy=tmp.newFile();
        // v1 ended after enhanced. v2 ended after transcript_state.
        for (int version : List.of(1,2,3)) {
            int skip=version==1?24:version==2?8:0;
            MessageDigest checks=MessageDigest.getInstance("SHA-256");
            try (ZipFile zip=new ZipFile(archive); ZipOutputStream out=new ZipOutputStream(new FileOutputStream(legacy))) {
                for (ZipEntry entry : Collections.list(zip.entries())) {
                    if ("checksum.sha256".equals(entry.getName())) break;
                    byte[] bytes=zip.getInputStream(entry).readAllBytes();
                    String name=entry.getName();
                    if ("the-quib-library-v4.bin".equals(name)) {
                        bytes=legacySession(bytes);
                        name="the-quib-library-v"+version+".bin";
                        assertArrayEquals(new byte[skip], Arrays.copyOfRange(bytes,bytes.length-skip,bytes.length));
                        bytes=Arrays.copyOf(bytes,bytes.length-skip);
                    }
                    out.putNextEntry(new ZipEntry(name));
                    out.write(bytes);
                    out.closeEntry();
                    checks.update(MessageDigest.getInstance("SHA-256").digest(bytes));
                }
                out.putNextEntry(new ZipEntry("checksum.sha256"));
                out.write(checks.digest());
            }
            Map<String,JSONObject> restored=new LinkedHashMap<>();
            try (BackupArchive reader=new BackupArchive(tmp.newFolder())) {
                assertEquals(2,reader.read(legacy,restored::put).getInt("files"));
                assertEquals(data.keySet(),restored.keySet());
                assertEquals(payload,restored.get("enhanced").getString("payload"));
                assertEquals("Original",restored.get("evidence").getString("text"));
                assertEquals(1,restored.get("sessions").getInt("drive_sync"));
                assertEquals(1,restored.get("sessions").getInt("assistant_enabled"));
            }
        }
    }

    @Test public void rejectsInvalidGuidanceAndMarks() throws Exception {
        addRevisions("gpt-transcribe");
        data.get("meeting_guidance").put("user_role","x".repeat(81));
        assertThrows(IOException.class,this::save);
        addRevisions("gpt-transcribe");
        data.get("clip_flags").put("mark","bogus");
        assertThrows(IOException.class,this::save);
    }

    @Test public void rejectUnreadableEnhancementData() throws Exception {
        JSONObject bad=J.obj("model","scribe_v3","text","Hello","turns",new org.json.JSONArray().put("invalid"));
        data.get("enhanced").put("payload",bad.toString());
        assertThrows(IOException.class,this::save);
    }

    @Test public void restoresLibraryAndMediaWithNewPrivatePaths() throws Exception {
        save();
        try (ZipFile zip = new ZipFile(archive)) {
            assertEquals(4,zip.size());
            assertNull(zip.getEntry("unrelated"));
            byte[] bytes = zip.getInputStream(zip.entries().nextElement()).readAllBytes();
            assertFalse(new String(bytes,StandardCharsets.UTF_8).contains(home.getPath()));
        }
        File phone = tmp.newFolder();
        Map<String,JSONObject> rows = new LinkedHashMap<>();
        try (BackupArchive reader = new BackupArchive(phone)) {
            JSONObject result = reader.read(archive,rows::put);
            assertEquals(1,result.getInt("projects"));
            assertEquals(1,result.getInt("meetings"));
            assertEquals(2,result.getInt("files"));
            reader.commitFiles();
        }
        assertEquals(data.keySet(),rows.keySet());
        assertEquals("Quarterly 東京",rows.get("projects").getString("title"));
        assertEquals(source,rows.get("meeting_files").getString("source_id"));
        assertEquals("The balance.",rows.get("questions").getString("answer"));
        assertEquals(source,rows.get("questions").getString("file_scope"));
        assertEquals("Original",rows.get("evidence").getString("text"));
        assertEquals(payload,rows.get("enhanced").getString("payload"));
        assertEquals(12.75,rows.get("evidence").getDouble("end"),0.0);
        assertTrue(rows.get("evidence").isNull("context_id"));
        assertEquals(new File(phone,clip).getPath(),rows.get("evidence").getString("file"));
        assertEquals("recording bytes",new String(Files.readAllBytes(new File(phone,clip).toPath()),StandardCharsets.UTF_8));
        File restored = new File(rows.get("sources").getString("file"));
        assertEquals(new File(phone,"attachments"),restored.getParentFile());
        assertEquals("private attachment",new String(Files.readAllBytes(restored.toPath()),StandardCharsets.UTF_8));
        assertNotEquals(document.getName(),restored.getName());
    }

    @Test public void failedCommitRollsBackOnlyNewFiles() throws Exception {
        save();
        File phone = tmp.newFolder();
        File local = new File(phone,clip);
        assertTrue(local.getParentFile().mkdirs());
        Files.write(local.toPath(),"keep".getBytes(StandardCharsets.UTF_8));
        try (BackupArchive reader = new BackupArchive(phone)) {
            assertThrows(IOException.class, () -> reader.read(archive,(t,r)->{}));
        }
        assertEquals("keep",new String(Files.readAllBytes(local.toPath()),StandardCharsets.UTF_8));
        assertFalse(new File(phone,"attachments").exists());
        File empty = tmp.newFolder();
        try (BackupArchive reader = new BackupArchive(empty)) {
            reader.read(archive,(t,r)->{});
            // Simulate a transaction failure after validation.
        }
        assertArrayEquals(new String[0],empty.list());
    }

    private File rewritten(boolean escape) throws Exception {
        File bad = tmp.newFile();
        try (ZipFile zip = new ZipFile(archive); ZipOutputStream out = new ZipOutputStream(new FileOutputStream(bad))) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                boolean attachment = entry.getName().endsWith(".pdf");
                out.putNextEntry(new ZipEntry(attachment && escape ? "../outside.pdf" : entry.getName()));
                if (attachment && !escape) out.write(1);
                else zip.getInputStream(entry).transferTo(out);
                out.closeEntry();
            }
        }
        return bad;
    }

    @Test public void rejectsChangedMediaEvenWhenZipCrcIsValidAndRejectsTraversal() throws Exception {
        save();
        for (boolean escape : new boolean[]{false,true}) {
            File phone = tmp.newFolder(), bad = rewritten(escape);
            try (BackupArchive reader = new BackupArchive(phone)) {
                assertThrows(IOException.class, () -> reader.read(bad,(t,r)->{}));
            }
            assertArrayEquals(new String[0],phone.list());
            assertFalse(new File(phone,"../outside.pdf").exists());
        }
    }

    @Test public void refusesMalformedNestedContentAndActiveWork() throws Exception {
        data.get("enhanced").put("payload","[]");
        assertThrows(IOException.class,this::save);
        data.get("enhanced").put("payload",payload);
        data.get("questions").put("status","thinking");
        assertThrows(IOException.class,this::save);
        data.get("questions").put("status","done");
        data.get("questions").put("citations","[".repeat(90)+"]".repeat(90));
        assertThrows(IOException.class,this::save);
    }

    @Test public void rejectsPartialZipUnexpectedFilesAndOversizedInput() throws Exception {
        save();
        File phone = tmp.newFolder();
        try (RandomAccessFile cut = new RandomAccessFile(archive,"rw")) { cut.setLength(cut.length()-35); }
        try (BackupArchive reader = new BackupArchive(phone)) {
            assertThrows(IOException.class, () -> reader.read(archive,(t,r)->{}));
        }
        data.get("sources").put("file",new File(home,"unrelated").getPath());
        assertThrows(IOException.class,this::save);
        assertThrows(IOException.class,()->BackupArchive.copy(new ByteArrayInputStream(new byte[32]),new ByteArrayOutputStream(),16));
    }
}
