package com.arbi11.quib27;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.net.Uri;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/** One user-picked image, processed on a worker. No retained URI, file copy or automatic import. */
final class CodexScreens {
    record Result(String text, String status) {}
    private record Line(int y, int x, String text) {}
    private static final int MAX_BYTES = 16 * 1024 * 1024;

    static Result read(Context context, Uri uri, Consumer<String> progress) throws Exception {
        if (uri == null || !"content".equals(uri.getScheme()))
            throw new IllegalArgumentException("Choose an image with the Android file picker.");
        progress.accept("Opening the screenshot…");
        BitmapRegionDecoder decoder = open(context, uri);
        try {
            List<CodexScreenTiles.Tile> tiles = CodexScreenTiles.plan(decoder.getWidth(), decoder.getHeight());
            PageStitcher stitcher = new PageStitcher();
            int empty = 0, index = 0;
            TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            try {
                long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
                for (CodexScreenTiles.Tile tile : tiles) {
                    progress.accept("Reading screenshot on this phone · " + (++index) + " of " + tiles.size());
                    List<String> lines = recognize(decoder, tile, recognizer, deadline);
                    if (lines.isEmpty()) empty++;
                    else stitcher.prepend(lines);
                    if (stitcher.limited()) break;
                }
            } catch (TimeoutException e) {
                throw new IOException("Reading the screenshot timed out. Try a shorter image.", e);
            } finally {
                recognizer.close();
            }
            String text = String.join("\n", stitcher.blocks());
            if (text.isBlank()) throw new IOException("No readable text found. Try a clearer image or paste text.");
            String status = "Screenshot OCR. Check numbers, reading order and sensitive text before saving.";
            if (stitcher.limited()) status += " Capture limit reached. Earlier text may be missing.";
            if (empty > 0 || stitcher.gaps() > 0)
                status += " Some sections could not be matched. Check for missing or repeated lines.";
            return new Result(text, status);
        } finally {
            decoder.recycle();
        }
    }

    private static BitmapRegionDecoder open(Context context, Uri uri) throws IOException {
        // Use the same bounded input for both passes. A provider may omit size or serve a pipe.
        byte[] data;
        try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IOException("The selected image could not be opened.");
            data = stream.readNBytes(MAX_BYTES + 1);
        }
        if (data.length > MAX_BYTES) throw new IOException("Choose a screenshot up to 16 MB.");
        BitmapFactory.Options info = new BitmapFactory.Options();
        info.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, info);
        if (!"image/png".equals(info.outMimeType) && !"image/jpeg".equals(info.outMimeType)
                && !"image/webp".equals(info.outMimeType))
            throw new IOException("Choose a PNG, JPEG or WebP screenshot.");
        CodexScreenTiles.plan(info.outWidth, info.outHeight);
        return BitmapRegionDecoder.newInstance(data, 0, data.length);
    }

    private static List<String> recognize(BitmapRegionDecoder decoder, CodexScreenTiles.Tile tile,
            TextRecognizer recognizer, long deadline) throws Exception {
        if (System.nanoTime() >= deadline) throw new TimeoutException();
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = tile.sample();
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Rect area = new Rect(0, tile.top(), decoder.getWidth(), tile.bottom());
        Bitmap bitmap = decoder.decodeRegion(area, options);
        if (bitmap == null) throw new IOException("The screenshot could not be decoded. Try a PNG.");
        int height = bitmap.getHeight();
        Task<Text> task;
        try {
            task = recognizer.process(InputImage.fromBitmap(bitmap, 0));
        } catch (RuntimeException e) {
            bitmap.recycle();
            throw e;
        }
        // A timed-out caller may return before the recognizer has released its input.
        task.addOnCompleteListener(Runnable::run, done -> bitmap.recycle());
        Text result = Tasks.await(task, Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        List<Line> lines = new ArrayList<>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                Rect box = line.getBoundingBox();
                String value = line.getText().trim();
                if (value.isEmpty() || box != null && !tile.accepts(box.centerY(), height)) continue;
                lines.add(new Line(box == null ? height : box.centerY(), box == null ? 0 : box.left, value));
            }
        }
        lines.sort(Comparator.comparingInt(Line::y).thenComparingInt(Line::x));
        List<String> values = new ArrayList<>(lines.size());
        for (Line line : lines) values.add(line.text());
        return values;
    }
}
