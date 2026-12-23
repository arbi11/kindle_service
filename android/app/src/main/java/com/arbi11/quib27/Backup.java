package com.arbi11.quib27;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import org.json.JSONObject;

/** The migration archive contains the project library, never Keystore or preference data. */
final class Backup {
    private Backup() {}

    static JSONObject write(Store store, File target) throws Exception {
        synchronized (store) {
            SQLiteDatabase db = store.db();
            db.beginTransaction();
            try {
                requireIdle(db);
                validateTranscriptLinks(db);
                BackupArchive archive = new BackupArchive(store.app.getFilesDir());
                JSONObject summary = archive.write(target, (table, columns, emit) -> {
                    // Explicit columns stay stable across different ALTER TABLE histories.
                    String sql = "SELECT " + String.join(",", columns) + " FROM " + table + " ORDER BY rowid";
                    try (Cursor cursor = db.rawQuery(sql, null)) {
                        while (cursor.moveToNext()) {
                            JSONObject row = new JSONObject();
                            for (int i = 0; i < columns.length; i++) {
                                Object value = switch (cursor.getType(i)) {
                                    case Cursor.FIELD_TYPE_NULL -> JSONObject.NULL;
                                    case Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i);
                                    case Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i);
                                    case Cursor.FIELD_TYPE_STRING -> cursor.getString(i);
                                    case Cursor.FIELD_TYPE_BLOB -> throw new IOException("Unexpected binary data in the meeting library.");
                                    default -> throw new IOException("Unsupported data in the meeting library.");
                                };
                                J.put(row, columns[i], value);
                            }
                            emit.accept(row);
                        }
                    }
                });
                db.setTransactionSuccessful();
                return summary;
            } finally {
                db.endTransaction();
            }
        }
    }

    static JSONObject restore(Store store, InputStream input) throws Exception {
        if (input == null) throw new IOException("The backup could not be opened.");
        requireEmpty(store.db());
        // A seekable copy lets ZipFile check the central directory before importing any data.
        File copy = File.createTempFile("restore-", ".zip", store.app.getCacheDir());
        try {
            try (OutputStream out = new FileOutputStream(copy)) {
                BackupArchive.copy(input, out, BackupArchive.MAX_ZIP);
            }
            synchronized (store) {
                SQLiteDatabase db = store.db();
                try (BackupArchive archive = new BackupArchive(store.app.getFilesDir())) {
                    JSONObject result;
                    db.beginTransaction();
                    try {
                        requireEmpty(db);
                        result = archive.read(copy, store::insert);
                        requireIdle(db);
                        validateLinks(db);
                        validateTranscriptLinks(db);
                        TranscriptStore.afterRestore(store);
                        Store.seedPriorRevisions(db);
                        MarkdownMigration.afterRestore(store);
                        db.setTransactionSuccessful();
                    } finally {
                        db.endTransaction();
                    }
                    archive.commitFiles();
                    if(store.app instanceof QuibApp app)app.drive.resume();
                    MarkdownJob.schedule(store.app);
                    return result;
                }
            }
        } finally {
            copy.delete();
        }
    }

    private static boolean any(SQLiteDatabase db, String sql) {
        try (Cursor c = db.rawQuery(sql + " LIMIT 1", null)) { return c.moveToNext(); }
    }

    private static void requireEmpty(SQLiteDatabase db) {
        if (any(db, "SELECT 1 FROM projects"))
            throw new IllegalStateException("Restore needs an empty library. Existing projects will stay unchanged.");
    }

    private static void requireIdle(SQLiteDatabase db) {
        if (any(db, "SELECT 1 FROM sessions WHERE capture_active!=0 OR status IN ('starting','processing','listening','importing')")
                || any(db, "SELECT 1 FROM questions WHERE status IN ('thinking','queued')"))
            throw new IllegalStateException("Finish recording and processing questions before backing up.");
    }

    // The active selector also accepts two symbolic names, so a plain foreign key
    // cannot rule out dangling versions or versions belonging to another meeting.
    private static void validateTranscriptLinks(SQLiteDatabase db) throws IOException {
        if (any(db, "SELECT 1 FROM transcript_state s WHERE s.active NOT IN ('original','corrected') " +
                    "AND NOT EXISTS (SELECT 1 FROM transcript_versions v WHERE v.id=s.active AND v.meeting_id=s.meeting_id)")
                || any(db, "SELECT 1 FROM transcript_state s WHERE s.active='corrected' AND NOT EXISTS " +
                        "(SELECT 1 FROM evidence e JOIN clip_fixes f ON f.evidence_id=e.id WHERE e.meeting_id=s.meeting_id)"))
            throw new IOException("The backup has inconsistent transcript versions.");
    }

    // Foreign keys alone cannot guarantee that linked documents and meetings belong to one project.
    private static void validateLinks(SQLiteDatabase db) throws IOException {
        if (any(db, "SELECT 1 FROM meeting_files f JOIN sessions s ON f.meeting_id=s.id " +
                    "JOIN sources c ON c.id=f.source_id WHERE s.project_id!=c.project_id OR c.kind='brief'")
                || any(db, "SELECT 1 FROM evidence e LEFT JOIN sessions s ON s.id=e.meeting_id " +
                        "LEFT JOIN sources c ON c.id=e.context_id WHERE e.project_id!=coalesce(s.project_id,c.project_id)")
                || any(db, "SELECT 1 FROM projects p WHERE p.brief_source_id!='' AND NOT EXISTS " +
                        "(SELECT 1 FROM sources c WHERE c.id=p.brief_source_id AND c.project_id=p.id AND c.kind='brief')")
                || any(db, "SELECT 1 FROM sessions s WHERE s.focus_card!='' AND NOT EXISTS " +
                        "(SELECT 1 FROM cards c WHERE c.id=s.focus_card AND c.meeting_id=s.id)")
                || any(db, "SELECT 1 FROM events e JOIN cards c ON c.id=e.card_id LEFT JOIN questions q ON q.id=e.id " +
                        "WHERE e.origin='discussion' AND (q.id IS NULL OR c.meeting_id!=q.meeting_id)"))
            throw new IOException("The backup has inconsistent project or meeting links.");
    }
}
