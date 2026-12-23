package com.arbi11.quib27;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;
import org.json.JSONObject;

/**
 * Quib library. The first ZIP member is a bounded typed stream of rows, followed by
 * consecutively numbered media and a SHA-256 checksum over the ordered member digests.
 * No SQLite file, executable SQL, arbitrary object graph or destination paths are imported.
 */
final class BackupArchive implements AutoCloseable {
    interface Row { void accept(JSONObject row) throws Exception; }
    interface Source { void read(String table, String[] columns, Row emit) throws Exception; }
    interface Sink { void insert(String table, JSONObject row) throws Exception; }

    private static final String V1 = "the-quib-library-v1.bin", V2 = "the-quib-library-v2.bin",
        V3 = "the-quib-library-v3.bin", V4 = "the-quib-library-v4.bin";
    private static final long MIB = 1024L * 1024, MAX_DATA = 32 * 1024 * MIB;
    static final long MAX_ZIP = MAX_DATA + 256 * MIB;
    private static final int MAX_FILES = 100_000, MAX_ROWS = 1_000_000, MAX_ROW = 2 * 1024 * 1024;
    private static final Pattern ID = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern CLIP = Pattern.compile("seg_[a-f0-9]{32}_[1-9][0-9]{0,6}");
    private static final Set<String> MODELS = Set.of("scribe_v3", "gpt-transcribe");
    private static final Set<String> OUTCOMES = Set.of("speech", "signal", "short", "empty", "failed");
    private static final Pattern ATTACHMENT = Pattern.compile("[a-f0-9]{32}\\.[a-z0-9]{1,8}");

    // Frozen v1 order, independent of SQLite column order. Only library tables belong here.
    private static final List<String> V1_TABLES = List.of(
        "projects id title brief brief_source_id created_at web_mode",
        "sources id project_id kind title url file digest detail created_at",
        "sessions id project_id title mode status capture_active prepared duration processed error capture_error capture_note original_file created_at focus_card meeting_context project_context",
        "meeting_files meeting_id source_id added_at",
        "evidence id project_id context_id meeting_id ordinal locator role text start end file captured_at transcribed reviewed",
        "cards id meeting_id subject_key kind title text status stage owner due citations human_confirmed created_at updated_at file_scope",
        "questions id meeting_id question status answer citations error elapsed audio_until created_at web_search web_allowed web_query web_approved web_links file_scope",
        "events id card_id origin before_data after_data elapsed created_at",
        "runs id meeting_id evidence_id model receipt created_at",
        "enhanced meeting_id payload created_at"
    );
    // Restore derived lines from the validated version payloads, never from the archive.
    private static final List<String> V4_TABLES;
    private static final Map<String,List<String>> FORMATS;
    static {
        List<String> tables = new ArrayList<>(V1_TABLES);
        tables.add("transcript_versions id meeting_id model payload created_at");
        tables.add("clip_fixes evidence_id text model created_at");
        tables.add("clip_outcomes evidence_id reason");
        tables.add("transcript_state meeting_id active revision");
        List<String> v2 = List.copyOf(tables);
        tables.add("meeting_guidance meeting_id user_role user_goal reset_at");
        tables.add("clip_flags evidence_id reason raw_text mark");
        List<String> v3 = List.copyOf(tables);
        // Carry both choices per meeting. Accounts, remote IDs and queues stay local.
        tables.replaceAll(spec -> spec.startsWith("sessions ") ? spec + " drive_sync assistant_enabled" : spec);
        V4_TABLES = List.copyOf(tables);
        FORMATS = Map.of(V1,V1_TABLES, V2,v2, V3,v3, V4,V4_TABLES);
    }
    private static final Set<String> INTEGER = Set.of("created_at","added_at","updated_at","captured_at","capture_active",
        "prepared","meeting_context","project_context","ordinal","transcribed","reviewed","human_confirmed","audio_until",
        "web_search","web_allowed","web_approved","revision","reset_at","drive_sync","assistant_enabled");
    private static final Set<String> REAL = Set.of("duration","processed","start","end","elapsed");
    private static final Set<String> OPTIONAL = Set.of("context_id","meeting_id","start","end","elapsed","evidence_id");

    private record Media(String name, File local) {}
    private final List<Media> files = new ArrayList<>();
    private final List<File> created = new ArrayList<>(), directories = new ArrayList<>();
    private final File home;
    private long available = MAX_DATA;
    private int meetings, projects, rows;

    BackupArchive(File home) throws IOException { this.home = home.getCanonicalFile(); }

    JSONObject write(File target, Source source) throws Exception {
        MessageDigest checks = MessageDigest.getInstance("SHA-256");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(target)))) {
            zip.setLevel(Deflater.BEST_SPEED);
            zip.putNextEntry(new ZipEntry(V4));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DigestOutputStream(zip, digest)));
            for (String spec : V4_TABLES) {
                String[] names = spec.split(" ");
                String table = names[0];
                String[] columns = Arrays.copyOfRange(names, 1, names.length);
                source.read(table, columns, row -> {
                    prepare(table, row, false);
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    DataOutputStream values = new DataOutputStream(buffer);
                    for (String key : columns) {
                        if (row.isNull(key)) {
                            require(OPTIONAL.contains(key));
                            values.writeBoolean(false);
                            continue;
                        }
                        values.writeBoolean(true);
                        if (INTEGER.contains(key)) values.writeLong(row.getLong(key));
                        else if (REAL.contains(key)) values.writeDouble(row.getDouble(key));
                        else {
                            byte[] bytes = row.getString(key).getBytes(StandardCharsets.UTF_8);
                            values.writeInt(bytes.length);
                            values.write(bytes);
                        }
                    }
                    require(buffer.size() <= MAX_ROW);
                    count(4L + buffer.size());
                    out.writeInt(buffer.size());
                    buffer.writeTo(out);
                });
                out.writeInt(0);
                count(4);
            }
            out.flush();
            zip.closeEntry();
            checks.update(digest.digest());
            for (Media file : files) {
                zip.putNextEntry(new ZipEntry(file.name));
                try (InputStream in = new FileInputStream(file.local)) {
                    long size = copy(in, new DigestOutputStream(zip,digest), Math.min(available, 300 * MIB));
                    require(size > 0 && size == file.local.length());
                    count(size);
                }
                zip.closeEntry();
                checks.update(digest.digest());
            }
            zip.putNextEntry(new ZipEntry("checksum.sha256"));
            zip.write(checks.digest());
            zip.closeEntry();
        }
        return summary();
    }

    JSONObject read(File copy, Sink sink) throws Exception {
        MessageDigest checks = MessageDigest.getInstance("SHA-256");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (ZipFile zip = new ZipFile(copy)) {
            require(zip.size() >= 2 && zip.size() <= MAX_FILES + 2);
            Enumeration<? extends ZipEntry> entries = zip.entries();
            ZipEntry database = entries.nextElement();
            List<String> tables = FORMATS.get(database.getName());
            require(tables != null);
            count(database.getSize());
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                    new DigestInputStream(zip.getInputStream(database),digest)))) {
                long remaining = database.getSize();
                for (String spec : tables) {
                    String[] columns = spec.split(" ");
                    while (true) {
                        int size = in.readInt();
                        remaining -= 4;
                        require(size >= 0 && size <= MAX_ROW && size <= remaining);
                        if (size == 0) break;
                        remaining -= size;
                        byte[] bytes = new byte[size];
                        in.readFully(bytes);
                        DataInputStream values = new DataInputStream(new ByteArrayInputStream(bytes));
                        JSONObject row = new JSONObject();
                        for (int i = 1; i < columns.length; i++) {
                            String key = columns[i];
                            int present = values.readUnsignedByte();
                            require(present == 1 || present == 0 && OPTIONAL.contains(key));
                            if (present == 0) J.put(row,key,JSONObject.NULL);
                            else if (INTEGER.contains(key)) J.put(row,key,values.readLong());
                            else if (REAL.contains(key)) {
                                double n = values.readDouble();
                                require(Double.isFinite(n) && n >= 0);
                                J.put(row,key,n);
                            } else {
                                int length = values.readInt();
                                require(length >= 0 && length <= values.available());
                                byte[] text = new byte[length];
                                values.readFully(text);
                                J.put(row,key,StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(text)).toString());
                            }
                        }
                        require(values.available() == 0);
                        prepare(columns[0], row, true);
                        sink.insert(columns[0], row);
                    }
                }
                require(remaining == 0 && in.read() == -1);
            }
            checks.update(digest.digest());
            require(zip.size() == files.size() + 2);
            for (Media file : files) {
                ZipEntry entry = next(entries,file.name);
                require(entry.getSize() <= 300 * MIB);
                count(entry.getSize());
                ensureDir(file.local.getParentFile());
                try (InputStream in = new DigestInputStream(zip.getInputStream(entry), digest);
                     OutputStream out = Files.newOutputStream(file.local.toPath(),StandardOpenOption.CREATE_NEW)) {
                    created.add(file.local);
                    require(copy(in, out, entry.getSize()) == entry.getSize());
                }
                checks.update(digest.digest());
            }
            ZipEntry checksum = next(entries,"checksum.sha256");
            require(!entries.hasMoreElements() && checksum.getSize() == 32);
            try (DataInputStream in = new DataInputStream(zip.getInputStream(checksum))) {
                byte[] expected = new byte[32];
                in.readFully(expected);
                require(in.read() == -1 && MessageDigest.isEqual(expected, checks.digest()));
            }
        }
        return summary();
    }

    private static ZipEntry next(Enumeration<? extends ZipEntry> entries, String name) throws IOException {
        require(entries.hasMoreElements());
        ZipEntry entry = entries.nextElement();
        require(entry.getName().equals(name) && entry.getSize() > 0);
        return entry;
    }

    // These columns are parsed by the meeting UI after restore. Bound nested JSON here so
    // an unreadable record cannot strand the restored library after the transaction commits.
    private static void checkJson(String text, JsonToken type) throws IOException {
        try (JsonReader parser = new JsonReader(new StringReader(text))) {
            parser.setStrictness(Strictness.STRICT);
            parser.setNestingLimit(32);
            require(parser.peek() == type);
            parser.skipValue();
            require(parser.peek() == JsonToken.END_DOCUMENT);
        }
    }

    private void prepare(String table, JSONObject row, boolean restoring) throws Exception {
        require(++rows <= MAX_ROWS);
        for (String key : List.of("project_id","source_id","card_id","meeting_id","context_id"))
            if (!row.isNull(key)) require(ID.matcher(row.getString(key)).matches());
        if (row.has("id") && !"evidence".equals(table)) require(ID.matcher(row.getString("id")).matches());
        if (row.has("meeting_id") && !"evidence".equals(table)) require(!row.isNull("meeting_id"));
        if (row.has("citations")) checkJson(row.getString("citations"),JsonToken.BEGIN_ARRAY);
        switch (table) {
            case "events" -> {
                checkJson(row.getString("before_data"),JsonToken.BEGIN_OBJECT);
                checkJson(row.getString("after_data"),JsonToken.BEGIN_OBJECT);
            }
            case "clip_fixes" -> {
                require(CLIP.matcher(row.optString("evidence_id")).matches());
                require(MODELS.contains(row.getString("model")) && row.getLong("created_at") > 0);
                String text = row.getString("text");
                require(!text.isBlank() && text.length() <= 12000);
            }
            case "meeting_guidance" -> {
                require(row.getString("user_role").length()<=80 && row.getString("user_goal").length()<=240);
                require(row.getLong("reset_at")>=0);
            }
            case "clip_flags" -> {
                require(CLIP.matcher(row.optString("evidence_id")).matches());
                require(Set.of("","low_input","echo").contains(row.getString("reason")));
                require(Set.of("","unreliable","no_speech").contains(row.getString("mark")));
                require(row.getString("raw_text").length()<=12000);
            }
            case "clip_outcomes" -> {
                require(CLIP.matcher(row.optString("evidence_id")).matches());
                require(OUTCOMES.contains(row.getString("reason")));
            }
            case "transcript_state" -> {
                String active = row.getString("active");
                require(row.getLong("revision") >= 0 && ("original".equals(active) ||
                        "corrected".equals(active) || ID.matcher(active).matches()));
            }
            case "enhanced", "transcript_versions" -> {
                String payload=row.getString("payload");
                require(payload.getBytes(StandardCharsets.UTF_8).length<=1500000 && row.getLong("created_at")>0);
                checkJson(payload,JsonToken.BEGIN_OBJECT);
                JSONObject copy=new JSONObject(payload);
                String model = "enhanced".equals(table) ? "scribe_v3" : row.getString("model");
                require(MODELS.contains(model) && model.equals(copy.optString("model")) &&
                        (!copy.has("diarize") || copy.opt("diarize") instanceof Boolean) &&
                        copy.opt("text") instanceof String &&
                        !copy.getString("text").isBlank() && copy.optJSONArray("turns")!=null);
                Set<String> speakers=new HashSet<>();
                org.json.JSONArray turns=copy.getJSONArray("turns");
                for(int i=0;i<turns.length();i++){
                    JSONObject turn=turns.optJSONObject(i);
                    require(turn!=null && turn.opt("text") instanceof String && turn.opt("speaker") instanceof String);
                    String speaker=turn.getString("speaker");
                    if(!speaker.isEmpty()) speakers.add(speaker);
                    require(speaker.length()<=60 && speakers.size()<=32);
                    for(String key:List.of("start","end"))if(!turn.isNull(key))
                        require(turn.opt(key) instanceof Number && Double.isFinite(turn.optDouble(key)) && turn.optDouble(key)>=0);
                }
            }
            case "projects" -> projects++;
            case "sessions" -> {
                meetings++;
                for (String flag : List.of("drive_sync","assistant_enabled")) {
                    if (restoring && !row.has(flag)) J.put(row,flag,1); // v1–v3
                    long value = row.getLong(flag);
                    require(value == 0 || value == 1);
                }
                require(Set.of("microphone","import").contains(row.getString("mode")));
                require(row.getInt("capture_active") == 0 &&
                        Set.of("draft","interrupted","paused","ready","error","done").contains(row.getString("status")));
                attachment(row, "original_file", restoring);
            }
            case "sources" -> attachment(row, "file", restoring);
            case "questions" -> {
                require(Set.of("done","awaiting_web","error").contains(row.getString("status")));
                checkJson(row.getString("web_links"),JsonToken.BEGIN_ARRAY);
                // A web lookup always needs fresh approval after migration.
                if (restoring) J.put(row,"web_approved",0);
            }
            case "evidence" -> {
                boolean audio = !row.isNull("meeting_id");
                require(audio == row.isNull("context_id"));
                long ordinal = row.getLong("ordinal");
                require(ordinal > 0 && ordinal <= MAX_ROWS);
                String parent = row.getString(audio ? "meeting_id" : "context_id");
                require(row.getString("id").equals((audio ? "seg_" : "ctx_") + parent + "_" + ordinal));
                if (!audio) { require(row.getString("file").isEmpty()); break; }
                String name = String.format(Locale.ROOT,"clip-%06d.wav",ordinal);
                File path = new File(home,"recordings/" + parent + "/" + name);
                if (!restoring) require(path.equals(new File(row.getString("file")).getCanonicalFile()));
                addFile(row,"file",path,".wav",restoring);
            }
        }
    }

    private void attachment(JSONObject row, String key, boolean restoring) throws Exception {
        String path = row.getString(key);
        if (path.isEmpty()) return;
        String ext = path.substring(Math.max(0, path.lastIndexOf('.')));
        require(ext.matches("\\.[a-z0-9]{1,8}"));
        File local = restoring ? new File(home,"attachments/" + J.id() + ext) : new File(path).getCanonicalFile();
        require(new File(home,"attachments").equals(local.getParentFile()) &&
                ATTACHMENT.matcher(local.getName()).matches());
        addFile(row,key,local,ext,restoring);
    }

    private void addFile(JSONObject row, String key, File path, String ext, boolean restoring) throws Exception {
        require(files.size() < MAX_FILES && path.equals(path.getCanonicalFile()));
        String name = "media/" + (files.size()+1) + ext;
        if (restoring) require(name.equals(row.getString(key)));
        else if (!path.isFile()) throw new IOException("A recording or document is missing. Backup stopped.");
        J.put(row,key,restoring ? path.getAbsolutePath() : name);
        files.add(new Media(name,path));
    }

    private void count(long size) throws IOException {
        require(size > 0 && size <= available);
        available -= size;
    }

    private JSONObject summary() {
        return J.obj("projects",projects,"meetings",meetings,"files",files.size());
    }

    static long copy(InputStream in, OutputStream out, long limit) throws IOException {
        long total = 0;
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) != -1) {
            total += n;
            if (total > limit) throw new IOException("The backup exceeds its size limit.");
            out.write(buffer,0,n);
        }
        return total;
    }

    private static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("Invalid, damaged or unsupported Quib backup.");
    }

    private void ensureDir(File dir) throws IOException {
        if (dir.isDirectory()) return;
        if (!dir.getParentFile().isDirectory()) ensureDir(dir.getParentFile());
        if (dir.mkdir()) directories.add(dir);
        else if (!dir.isDirectory()) throw new IOException("Could not create the restored meeting folder.");
    }

    void commitFiles() { created.clear(); directories.clear(); }

    @Override public void close() {
        // Delete only items we created, including on a late checksum or database failure.
        for (File item : created) item.delete();
        for (int i = directories.size()-1; i >= 0; i--) directories.get(i).delete();
    }
}
