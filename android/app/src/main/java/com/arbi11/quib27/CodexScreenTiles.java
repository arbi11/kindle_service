package com.arbi11.quib27;

import java.util.ArrayList;
import java.util.List;

/** Region coordinates are in original pixels. ML Kit sees the sampled tile. */
final class CodexScreenTiles {
    private static final int MAX_WIDTH = 1600;
    private static final int MAX_HEIGHT = 2500;
    private static final int MARGIN = 384;

    record Tile(int top, int bottom, int sample, boolean last) {
        // Ignore cut-off lines at internal edges. Adjacent tiles cover this margin.
        boolean accepts(int center, int decodedHeight) {
            return (top == 0 || center >= 64) && (last || center < decodedHeight - 64);
        }
    }

    static List<Tile> plan(int width, int height) {
        if (width < 32 || width > 4096 || height < 32 || height > 65535 ||
                (long) width * height > 100_000_000L) {
            throw new IllegalArgumentException("Choose a screenshot up to 4,096 × 65,535 pixels and 100 megapixels.");
        }
        int sample = 1;
        while (width > MAX_WIDTH * sample) sample *= 2;
        if (height <= MAX_HEIGHT * sample) return List.of(new Tile(0, height, sample, true));

        // Split the height evenly so the final strip isn't just a few cropped lines.
        // Tile starts stay on the same sampling grid to reduce OCR changes at joins.
        int rows = (height + sample - 1) / sample;
        int stride = MAX_HEIGHT - 2 * MARGIN;
        int count = (rows + stride - 1) / stride;
        List<Tile> result = new ArrayList<>(count);
        for (int i = count - 1; i >= 0; i--) {
            int top = Math.max(0, (i * rows / count - MARGIN) * sample);
            int bottom = Math.min(height, ((i + 1) * rows / count + MARGIN) * sample);
            result.add(new Tile(top, bottom, sample, bottom == height));
        }
        return result;
    }
}
