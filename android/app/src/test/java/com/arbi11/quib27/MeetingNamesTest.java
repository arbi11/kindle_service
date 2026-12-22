package com.arbi11.quib27;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class MeetingNamesTest {
    @Test public void legacyDefaultsAndManualTitlesAreDistinct(){
        for(String name:new String[]{"Meeting","Meeting · 2026-12-21","Meeting · 12/21/2026","Meeting · 21.12.2026"}){
            JSONObject m=J.obj("mode","microphone","title",name);
            assertTrue(MeetingNames.automatic(m));
            J.put(m,"auto_title",0);
            assertFalse(MeetingNames.automatic(m));
        }
        assertFalse(MeetingNames.automatic(J.obj("mode","import","title","Meeting · 2026-12-21")));
        assertFalse(MeetingNames.automatic(J.obj("mode","microphone","title","Meeting · Sales")));
    }
    @Test public void fallbackAddsStartTimeAndWorksAfterRestore(){
        String name=MeetingNames.stamp(1797843600000L);
        assertNotEquals(name,MeetingNames.stamp(1797847200000L));
        assertTrue(MeetingNames.automatic(J.obj("mode","microphone","title",name)));
    }
    @Test public void shortAgendaWhenAvailable(){
        assertEquals("Pricing review",MeetingNames.topic("Good morning! Today’s focus is the pricing review."));
        assertEquals("Launch schedule",MeetingNames.topic("Let's review our launch schedule. Can you see this?"));
        assertEquals("Design handoff",MeetingNames.topic("The focus of this meeting is design handoff."));
        assertEquals("Q1 plans",MeetingNames.topic("We're going to discuss Q1 plans, then break."));
    }
    @Test public void preferClockOverFillerOrIdentifiers(){
        for(String input:new String[]{"Can you hear me?", "Welcome to our weekly meeting.",
                "Let's talk about this.", "Let's review our launch at the end of",
                "Let's review the password for the new account.", "Today’s focus is client 123456.",
                "Let's discuss https://example.org/.", "Let's discuss fred@example.org."})
            assertEquals(input,"",MeetingNames.topic(input));
    }
}
