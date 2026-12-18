package com.arbi11.quib27;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class PageStitcherTest {
    private final PageStitcher scan = new PageStitcher();

    @Test public void overlappingBackwardsScanReconstructs120BlocksWithoutGlobalDeduplication() {
        List<String> thread = new ArrayList<>();
        for (int i = 0; i < 120; i++) thread.add(i % 4 == 0 ? "Yes" : "Observation " + i);
        for (int i = 110; i >= 0; i -= 5) {
            List<String> page = thread.subList(i, i + 10);
            assertTrue(scan.prepend(page));
            assertFalse(scan.prepend(page));
        }
        assertEquals(thread, scan.blocks());
        assertEquals(0, scan.gaps());
        assertFalse(scan.limited());
    }

    @Test public void reflowAndEmptyFramesDoNotCountAsProgress() {
        assertFalse(scan.prepend(Arrays.asList("", null, " \t", "\u00a0")));
        assertTrue(scan.prepend(List.of("Recheck\n  the rates", "Next step")));
        assertFalse(scan.prepend(List.of("Recheck the", "rates\u00a0Next  step")));
        assertFalse(scan.prepend(List.of("Recheck the rates")));
        assertTrue(scan.prepend(List.of("Original plan", "Recheck   the rates")));
        assertEquals(List.of("Original plan", "Recheck\n  the rates", "Next step"), scan.blocks());
        assertEquals(0, scan.gaps());
    }

    @Test public void clippedParagraphJoinsAcrossWhitespaceAndChangedBlockBoundaries() {
        scan.prepend(List.of("These observations continue", "across the screen.", "Latest 💡"));
        List<String> page = List.of("Intro", "Notes   for\n  review ✍️\nThese   observations", "continue across the");
        assertTrue(scan.prepend(page));
        assertFalse(scan.prepend(page));
        assertEquals(List.of("Intro", "Notes   for\n  review ✍️\nThese observations continue",
                "across the screen.", "Latest 💡"), scan.blocks());
        assertEquals(0, scan.gaps());
    }

    @Test public void canExtendAParagraphStartingMidWord() {
        scan.prepend(List.of("figuration requires a second check before use."));
        scan.prepend(List.of("That configuration requires a second check"));
        assertEquals(List.of("That configuration requires a second check before use."), scan.blocks());
        assertEquals(0, scan.gaps());
    }

    @Test public void ambiguousShortAnswerAndDisjointPagesKeptForReview() {
        scan.prepend(List.of("OK", "After agreeing"));
        scan.prepend(List.of("Earlier question", "OK"));
        scan.prepend(List.of("Different discussion"));
        assertEquals(List.of("Different discussion", "Earlier question", "OK", "OK", "After agreeing"), scan.blocks());
        assertEquals(2, scan.gaps());
    }

    @Test public void anchoredSequenceOfShortLabelsCanOverlap() {
        scan.prepend(List.of("Q", "A", "More"));
        scan.prepend(List.of("First", "Q", "A"));
        assertEquals(List.of("First", "Q", "A", "More"), scan.blocks());
        assertEquals(0, scan.gaps());
    }

    @Test public void numericalCorrectionIsKeptWhenOneValuePrefixesAnother() {
        String earlier = "The total estimated cost is €100";
        scan.prepend(List.of(earlier + "0", "Next step"));
        scan.prepend(List.of("Initial quote", earlier));
        assertEquals(List.of("Initial quote", earlier, earlier + "0", "Next step"), scan.blocks());
        assertEquals(1, scan.gaps());
    }

    @Test public void repeatsOfClippedViewDoNotIntroduceNumericalCorrections() {
        String clipped = "Projected volume 12345 with a recommended threshold of 7";
        scan.prepend(List.of("345 with a recommended threshold of 789 units."));
        assertTrue(scan.prepend(List.of(clipped)));
        assertFalse(scan.prepend(List.of(clipped)));
        assertEquals(List.of(clipped + "89 units."), scan.blocks());
        assertEquals(0, scan.gaps());
    }

    @Test public void aggregateCapKeepsRecentBlocksAndCountsBlankLineSeparators() {
        scan.prepend(List.of("newest"));
        assertTrue(scan.prepend(List.of("x".repeat(239_999))));
        assertTrue(scan.limited());
        assertEquals(240_000, String.join("\n\n", scan.blocks()).length());
        assertEquals("newest", scan.blocks().get(1));
        assertFalse(scan.prepend(List.of("unreachable")));
    }

    @Test public void oversizedBlockIsClippedAtCodePointBoundary() {
        scan.prepend(List.of("💡" + "z".repeat(239_999)));
        assertTrue(scan.limited());
        String first = scan.blocks().get(0);
        assertEquals(239_999, first.length());
        assertFalse(Character.isLowSurrogate(first.charAt(0)));
    }

    @Test public void blockCapRetainsMostRecentText() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 2100; i++) many.add("Entry " + i);
        assertTrue(scan.prepend(many));
        assertEquals(many.subList(100, 2100), scan.blocks());
        assertTrue(scan.limited());
        assertFalse(scan.prepend(List.of("Too old")));
    }

    @Test public void checkpointRequiresThreeLongDistinctContiguousMatches() {
        List<String> anchor=List.of("First sentence about a proposal to measure the cost of carrying supplies.",
                "Second sentence explaining why some previously agreed totals have changed.",
                "Third sentence describing what was confirmed by the final review.");
        scan.prepend(List.of(anchor.get(1),anchor.get(2),"New question"));
        assertFalse(scan.reached(anchor));
        scan.prepend(List.of(anchor.get(0),anchor.get(1)));
        assertTrue(scan.reached(anchor));
        assertFalse(scan.reached(List.of(anchor.get(0),anchor.get(2),anchor.get(1))));
        assertFalse(scan.reached(List.of(anchor.get(0),anchor.get(1),anchor.get(1))));
        assertFalse(scan.reached(List.of("Okay","Thanks","Next")));
    }
}
