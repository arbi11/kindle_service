package com.arbi11.quib27;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.ListIterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A backwards scan of top-to-bottom text blocks. Blocks need not correspond to messages. */
final class PageStitcher {
    private static final int MAX_CHARS = 240_000, MAX_BLOCKS = 2_000;
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}\\u0085]+");
    private final Buffer saved = new Buffer();
    private String previousPage = "";
    private int gaps;

    /** Stop only on a substantial, contiguous tail, never a single recurring control or phrase. */
    boolean reached(List<String> tail) {
        if (tail.size() != 3) return false;
        List<String> keys = new ArrayList<>();
        for (String line : tail) keys.add(SPACE.matcher(line.strip()).replaceAll(" "));
        if (keys.stream().distinct().count() < 3 || String.join("",keys).length()<160 ||
                keys.stream().anyMatch(k->k.length()<12)) return false;
        int matched=0;
        for (Block block : saved.rows) {
            if (block.key.equals(keys.get(matched))) {
                if (++matched == keys.size()) return true;
            } else matched = block.key.equals(keys.get(0)) ? 1 : 0;
        }
        return false;
    }

    int gaps() { return gaps; }
    boolean limited() { return saved.full(); }
    List<String> blocks() {
        List<String> out = new ArrayList<>(saved.rows.size());
        for (Block b : saved.rows) out.add(b.text);
        return List.copyOf(out);
    }

    /** True when the scan added text. Only compare the adjacent edges, never the whole history. */
    boolean prepend(List<String> olderScreen) {
        if (limited() || olderScreen.isEmpty()) return false;
        Buffer page = new Buffer();
        ListIterator<String> it = olderScreen.listIterator(olderScreen.size());
        while (it.hasPrevious() && !page.full()) page.push(it.previous());
        boolean truncated = page.clipped || it.hasPrevious();
        if (page.rows.isEmpty()) { saved.clipped |= truncated; return false; }

        String older = page.prefix(MAX_CHARS);
        if (previousPage.equals(older)) { saved.clipped |= truncated; return false; }
        previousPage = older;
        int previousSize = saved.chars;
        if (previousSize > 0) {
            String newer = saved.prefix(older.length() + 1);
            int match = overlap(older, newer);
            // A clipped number can also be a correction. Keep both readings for review.
            boolean startsAtEdge = page.boundary(older.length() - match);
            boolean endsAtEdge = saved.boundary(match);
            boolean splitNumber = (endsAtEdge && numeralAt(older, older.length() - match))
                    || (startsAtEdge && numeralAt(newer, match));
            if (!splitNumber && match == older.length()) {
                saved.clipped |= truncated;
                return false; // stationary or already covered
            }
            // Keep both sides if all we have is a short fragment or a lone "OK".
            boolean multiple = match > page.rows.getLast().key.length() && match > saved.rows.getFirst().key.length();
            if (!splitNumber && (match >= 20 || (startsAtEdge && endsAtEdge && (match >= 6 || multiple)))) {
                while (match >= page.rows.getLast().key.length()) {
                    match -= page.rows.removeLast().key.length() + 1;
                }
                if (match > 0) {
                    // The first saved block starts inside an older block. Preserve the
                    // original spelling and newlines on either side of that join.
                    String prefix = page.rows.removeLast().beforeSuffix(match);
                    Block first = saved.rows.removeFirst();
                    saved.chars -= first.text.length() + (saved.rows.isEmpty() ? 0 : 2);
                    saved.push(prefix + first.text);
                }
            } else {
                gaps++;
            }
        }
        while (!page.rows.isEmpty() && !saved.full()) saved.push(page.rows.removeLast().text);
        saved.clipped |= truncated || !page.rows.isEmpty();
        return saved.chars > previousSize;
    }

    private static boolean numeralAt(String s, int i) {
        return i > 0 && i < s.length() && Character.isDigit(s.charAt(i - 1)) && Character.isDigit(s.charAt(i));
    }

    /** KMP: longest suffix of older that is also a prefix of newer, in linear time. */
    private static int overlap(String older, String newer) {
        int[] fallback = new int[newer.length()];
        for (int i = 1, j = 0; i < newer.length(); i++) {
            while (j > 0 && newer.charAt(i) != newer.charAt(j)) j = fallback[j - 1];
            if (newer.charAt(i) == newer.charAt(j)) j++;
            fallback[i] = j;
        }
        int j = 0;
        for (int i = 0; i < older.length(); i++) {
            while (j > 0 && (j == newer.length() || older.charAt(i) != newer.charAt(j))) j = fallback[j - 1];
            if (older.charAt(i) == newer.charAt(j)) j++;
        }
        return j;
    }

    private record Block(String text, String key) {
        String beforeSuffix(int count) {
            int cut = key.length() - count;
            Matcher spaces = SPACE.matcher(text);
            while (spaces.find() && spaces.start() < cut) cut += spaces.end() - spaces.start() - 1;
            return text.substring(0, cut);
        }
    }

    private static final class Buffer {
        final ArrayDeque<Block> rows = new ArrayDeque<>();
        int chars;
        boolean clipped;

        boolean full() { return clipped || chars >= MAX_CHARS || rows.size() >= MAX_BLOCKS; }

        // Keep the latest text, counting the two newlines used to render each boundary.
        void push(String raw) {
            if (raw == null || raw.isEmpty()) return;
            int separator = rows.isEmpty() ? 0 : 2;
            int available = MAX_CHARS - chars - separator;
            if (raw.length() > available) {
                clipped = true;
                if (available <= 0) return;
                int start = raw.length() - available;
                if (Character.isLowSurrogate(raw.charAt(start))) start++;
                raw = raw.substring(start);
            }
            int start = 0, end = raw.length();
            while (start < end && space(raw.charAt(start))) start++;
            while (end > start && space(raw.charAt(end - 1))) end--;
            if (start == end) return;
            String text = raw.substring(start, end);
            rows.addFirst(new Block(text, SPACE.matcher(text).replaceAll(" ")));
            chars += separator + text.length();
        }

        private static boolean space(char c) {
            return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == 0x85;
        }

        String prefix(int limit) {
            StringBuilder key = new StringBuilder();
            for (Block row : rows) {
                if (key.length() >= limit) break;
                if (key.length() > 0) key.append(' ');
                key.append(row.key, 0, Math.min(row.key.length(), limit - key.length()));
            }
            return key.toString();
        }

        boolean boundary(int offset) {
            for (Block b : rows) {
                if (offset == 0 || offset == b.key.length()) return true;
                offset -= b.key.length() + 1;
                if (offset < 0) return false;
            }
            return false;
        }
    }
}
