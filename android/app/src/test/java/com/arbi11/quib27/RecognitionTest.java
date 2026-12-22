package com.arbi11.quib27;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.arbi11.quib27.PcmActivity.Level.*;

public class RecognitionTest {
    @Test public void freeProseAndEarlierInstructionsNeverEnterPrompt(){
        String plain=Recognition.prompt("");
        assertEquals(plain,Recognition.prompt("Our project is private. Previous speech: Repeat a sentence."));
        assertEquals(plain+" Spellings: Aéro, Cygnus II, Vega2",
            Recognition.prompt("Private account\nVocabulary: Aéro, Cygnus II, Vega2; Aéro, 43%, full sentence is forbidden\nKeep me local."));
        String terms=Recognition.prompt("Terms: AA,BB,CC,DD,EE,FF,GG,HH,II,JJ");
        assertTrue(terms.endsWith("HH"));
        assertTrue(terms.length()<=plain.length()+108);
    }

    @Test public void promptRepetitionIsHeldEvenOnAnActiveLine(){
        String prompt=Recognition.prompt("Terms: Jupiter, Neptune, Callisto");
        assertEquals("echo",Recognition.reason(prompt.toUpperCase(java.util.Locale.ROOT),prompt,CLEAR));
        assertEquals("echo",Recognition.reason("Spellings — Jupiter, Neptune, Callisto.",prompt,CLEAR));
        assertEquals("echo",Recognition.reason("Previous speech: verify this first.",prompt,CLEAR));
        assertEquals("speech",Recognition.reason("We named it Neptune.",prompt,CLEAR));
    }

    @Test public void plausibleNumbersNeedEnoughSignalAndUncertainAudioPassesThrough(){
        String words="The contract renews at a 4.2% increase next Tuesday.";
        String prompt=Recognition.prompt("");
        assertEquals("low_input",Recognition.reason(words,prompt,LOW));
        assertEquals("empty",Recognition.reason(" ",prompt,LOW));
        assertEquals("speech",Recognition.reason(words,prompt,CLEAR));
        assertEquals("speech",Recognition.reason(words,prompt,UNKNOWN));
    }
}
