package com.arbi11.quib27;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class CodexScreenTilesTest {
    @Test public void boundedTilesCoverLongAndWideImages() {
        for (int w : new int[]{720, 1080, 1440, 1600, 1601, 2048, 3200, 4096}) {
            for (int h : new int[]{32, 1000, 2499, 2500, 2501, 3487, 5401, 12222, 24000, 65535}) {
                if ((long) w * h > 100_000_000) continue;
                List<CodexScreenTiles.Tile> tiles = CodexScreenTiles.plan(w, h);
                assertEquals(h, tiles.get(0).bottom());
                assertEquals(0, tiles.get(tiles.size() - 1).top());
                int previous = h;
                for (CodexScreenTiles.Tile t : tiles) {
                    int s = t.sample(), rows = (t.bottom() - t.top() + s - 1) / s;
                    assertTrue(t.top() < previous && previous <= t.bottom());
                    assertTrue(rows * ((w + s - 1) / s) <= 4_000_000);
                    assertEquals(0, t.top() % s);
                    assertEquals(t.top() == 0, t.accepts(0, rows));
                    assertEquals(t.bottom() == h, t.accepts(rows - 1, rows));
                    if (!t.last()) assertTrue(t.bottom() - previous >= 640 * s);
                    previous = t.top();
                }
            }
        }
    }

    @Test public void tiledScrollCaptureRestoresReadingOrderAcrossSeams() {
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 750; i++) expected.add("Synthetic project item " + i + " — remain pending.");
        PageStitcher stitcher = new PageStitcher();
        for (CodexScreenTiles.Tile t : CodexScreenTiles.plan(1440, 60_000)) {
            List<String> lines = new ArrayList<>();
            for (int i = 0; i < expected.size(); i++) {
                int y = 40 + i * 80;
                if (y >= t.top() && y < t.bottom() && t.accepts(y - t.top(), t.bottom() - t.top()))
                    lines.add(expected.get(i));
            }
            stitcher.prepend(lines);
        }
        assertEquals(expected, stitcher.blocks());
        assertEquals(0, stitcher.gaps());
        assertFalse(stitcher.limited());
    }

    @Test public void invalidDimensionsRejectedBeforeAllocatingTiles() {
        for (int[] size : new int[][]{{0, 0}, {-1, 120}, {300, 31}, {4097, 100}, {720, 65536},
                {4096, 25000}, {Integer.MAX_VALUE, Integer.MAX_VALUE}}) {
            assertThrows(IllegalArgumentException.class, () -> CodexScreenTiles.plan(size[0], size[1]));
        }
    }
}
