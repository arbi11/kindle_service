package com.arbi11.quib27;

import java.util.*;

/** Same-thread deduplication is about evidence, not identifying speakers or deciding a claim is true. */
final class CodexPassages {
    record Plan(List<String> additions, int matched, int active, boolean replaces) {}
    static String key(String raw) {
        String id = raw.trim().toLowerCase(Locale.ROOT);
        if (!id.matches("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}"))
            throw new IllegalArgumentException("Paste the complete Codex thread ID from Copy thread ID.");
        return id;
    }
    static List<String> split(String input) {
        if (input.isBlank() || input.length() > CodexDraft.LIMIT || input.indexOf(0) >= 0)
            throw new IllegalArgumentException("Review 1 to 240,000 characters of readable text.");
        List<String> result = new ArrayList<>();
        for (String paragraph : input.replace("\r\n","\n").replace('\r','\n').split("\n[ \\t]*\n+")) {
            String s = paragraph.strip();
            int begin = 0;
            while (begin < s.length()) {
                int end = Math.min(begin + 1800, s.length());
                if (end < s.length()) {
                    int space = s.lastIndexOf(' ', end);
                    if (space > begin + 900) end = space;
                    if (Character.isLowSurrogate(s.charAt(end))) end--;
                }
                String part = s.substring(begin, end).strip();
                if (!part.isEmpty()) result.add(part);
                begin = end;
                if (result.size() > 3000) throw new IllegalArgumentException("Split this capture into smaller sections.");
            }
        }
        if (result.isEmpty()) throw new IllegalArgumentException("Select some text first.");
        return result;
    }
    private static String normalized(String s) { return s.replaceAll("[\\s\\p{Z}]+", " ").trim(); }
    static Plan plan(List<String> active, String text, boolean replace) {
        List<String> fresh = split(text);
        if (replace && !active.isEmpty()) {
            if (active.size() == fresh.size()) {
                boolean same = true;
                for (int i=0;i<active.size();i++)
                    if (!normalized(active.get(i)).equals(normalized(fresh.get(i)))) { same=false; break; }
                if (same) return new Plan(List.of(), fresh.size(), active.size(), false);
            }
            return new Plan(fresh, 0, fresh.size(), true);
        }
        // Keep repetitions within a capture, but do not count them again on the next scan.
        Map<String,Integer> seen = new HashMap<>();
        for (String old : active) seen.merge(normalized(old), 1, Integer::sum);
        List<String> additions = new ArrayList<>();
        for (String s : fresh) {
            String key = normalized(s);
            int count = seen.getOrDefault(key, 0);
            if (count > 0) seen.put(key, count - 1);
            else additions.add(s);
        }
        return new Plan(additions, fresh.size() - additions.size(), active.size() + additions.size(), false);
    }
}
