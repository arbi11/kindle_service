package com.arbi11.quib27;

import java.util.function.Consumer;

/** A switch belongs to the meeting, independent of Drive and of audio processing.
 * The epoch is local to this installation and invalidates work across an off/on cycle. */
final class MeetingAssistant {
    private MeetingAssistant(){}
    static final String OFF="The assistant is off for this meeting.";
    static void create(Consumer<String> sql){
        sql.accept("ALTER TABLE sessions ADD COLUMN assistant_enabled INTEGER NOT NULL DEFAULT 1 CHECK(assistant_enabled IN (0,1))");
        sql.accept("ALTER TABLE sessions ADD COLUMN assistant_epoch INTEGER NOT NULL DEFAULT 0");
        sql.accept("CREATE TRIGGER assistant_switch AFTER UPDATE OF assistant_enabled ON sessions "+
            "WHEN new.assistant_enabled<>old.assistant_enabled BEGIN "+
            "UPDATE sessions SET assistant_epoch=assistant_epoch+1 WHERE id=new.id; "+
            // The review cursor can advance past skipped clips. Audio still waits for transcription.
            "UPDATE evidence SET reviewed=1 WHERE new.assistant_enabled=0 AND meeting_id=new.id AND reviewed=0; "+
            // Leave completed exchanges alone. A search always needs fresh approval after interruption.
            "UPDATE questions SET status=CASE WHEN web_approved=1 THEN 'awaiting_web' ELSE 'error' END,"+
            "web_approved=0,error='Stopped when the assistant was turned off.' "+
            "WHERE new.assistant_enabled=0 AND meeting_id=new.id AND status IN ('queued','thinking'); END");
        sql.accept("CREATE TRIGGER assistant_skip_clip AFTER INSERT ON evidence "+
            "WHEN new.meeting_id IS NOT NULL AND new.reviewed=0 AND "+
            "EXISTS(SELECT 1 FROM sessions WHERE id=new.meeting_id AND assistant_enabled=0) "+
            "BEGIN UPDATE evidence SET reviewed=1 WHERE id=new.id; END");
    }
}
