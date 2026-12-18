package com.arbi11.quib27;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class CodexMemoryTest {
    @Test public void sameThreadFollowUp() {
        List<String> initial = new ArrayList<>();
        for (int i=1; i<=100; ++i) initial.add("Message number "+i);
        String all = String.join("\n\n", initial);
        assertEquals(initial, CodexPassages.plan(List.of(), all, false).additions());
        assertEquals(0, CodexPassages.plan(initial, all, false).additions().size());
        var plan = CodexPassages.plan(initial, all+"\n\nA new question", false);
        assertEquals(101, plan.active());
        assertEquals(100, plan.matched());
        assertEquals(List.of("A new question"), plan.additions());
    }
    @Test public void preservesCorrectionsAndRepeats() {
        var plan = CodexPassages.plan(List.of("Shipping  50", "Done"), "Shipping\n50\n\nShipping 500\n\nDone\n\nDone", false);
        assertEquals(List.of("Shipping 500","Done"), plan.additions());
        assertFalse(plan.replaces());
        assertEquals(2,plan.matched());
    }
    @Test public void replacementIsExplicitAndIdempotent() {
        var changed=CodexPassages.plan(List.of("Old","Unchanged"), "Unchanged\n\nNew", true);
        assertTrue(changed.replaces());
        assertEquals(2,changed.active());
        var same=CodexPassages.plan(changed.additions(),"Unchanged\r\n\r\nNew",true);
        assertFalse(same.replaces());
        assertTrue(same.additions().isEmpty());
    }
    @Test public void requireCompleteIdsAndReadableText() {
        String id=UUID.randomUUID().toString();
        assertEquals(id,CodexPassages.key(" "+id.toUpperCase(Locale.ROOT)+" "));
        assertThrows(IllegalArgumentException.class,()->CodexPassages.key(id.substring(0,20)));
        assertThrows(IllegalArgumentException.class,()->CodexPassages.split("\n \r"));
        assertThrows(IllegalArgumentException.class,()->CodexPassages.split("a".repeat(240001)));
        assertThrows(IllegalArgumentException.class,()->CodexPassages.split("inside\0data"));
    }
    @Test public void keepsUnicodePairsTogether() {
        String paragraph="a".repeat(1799)+"💡"+"b".repeat(1799);
        var parts=CodexPassages.split(paragraph);
        assertEquals(paragraph,String.join("",parts));
        for(String p:parts){
            assertTrue(p.length()<=1800);
            assertFalse(Character.isLowSurrogate(p.charAt(0)));
        }
    }
    @Test public void noStaleWorkerCanStealOrReplaceDraft() {
        var first=CodexDraft.arm("A","One","thread1");
        try {
            assertThrows(IllegalStateException.class,()->CodexDraft.selected("other"));
            assertFalse(CodexDraft.started("other"));
            assertTrue(CodexDraft.started(first.token()));
            assertFalse(CodexDraft.started(first.token()));
            CodexDraft.cancel(first.token(),"locked");
            CodexDraft.finish(first.token(),"not accepted","late");
            assertEquals("",CodexDraft.get().text());
            assertEquals("",CodexDraft.token());
        } finally { CodexDraft.clear(first.token()); }
        var next=CodexDraft.selected("Second");
        try {
            CodexDraft.clear(first.token());
            CodexDraft.finish(first.token(),"stale","stale");
            assertEquals("Second",CodexDraft.get().text());
        } finally { CodexDraft.clear(next.token()); }
    }
    @Test public void screenshotDoesNotActivateScrolling() {
        var d=CodexDraft.image("A","Name","key");
        try {
            assertEquals("",CodexDraft.token());
            CodexDraft.progress(d.token(),"Reading");
            assertEquals("Reading",CodexDraft.get().status());
            CodexDraft.finish(d.token(),"Unverified numbers","OCR");
            assertEquals("review",CodexDraft.get().phase());
            assertEquals("ocr",CodexDraft.get().method());
        } finally { CodexDraft.clear(d.token()); }
    }
}
