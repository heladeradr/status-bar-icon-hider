package com.heladeradragon.hdsstatusbariconhider;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Pure logic (no Android / Xposed imports) so it can be unit tested on a desktop JVM. */
public final class IconFilter {
    private IconFilter() {}

    public interface SlotReader<T> {
        String slotOf(T item) throws Exception;
    }

    public static Set<String> parse(String s) {
        Set<String> out = new LinkedHashSet<>();
        if (s != null) {
            for (String p : s.split(",")) {
                p = p.trim();
                if (!p.isEmpty()) out.add(p);
            }
        }
        return out;
    }

    public static String join(Set<String> set) {
        StringBuilder sb = new StringBuilder();
        for (String s : set) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        return sb.toString();
    }

    /**
     * Returns the input list untouched when nothing is hidden or nothing matches, otherwise a new
     * list without hidden slots. Records every slot name seen into {@code seen}. Never throws:
     * on any reader failure the original list is returned (fail-safe = icons stay visible).
     */
    public static <T> List<T> filter(List<T> in, Set<String> hidden, Set<String> seen, SlotReader<T> reader) {
        try {
            List<T> out = new ArrayList<>(in.size());
            boolean removed = false;
            for (T item : in) {
                String slot = reader.slotOf(item);
                if (slot != null && seen != null) seen.add(slot);
                if (slot != null && hidden != null && hidden.contains(slot)) {
                    removed = true;
                } else {
                    out.add(item);
                }
            }
            return removed ? out : in;
        } catch (Throwable t) {
            return in;
        }
    }

    /** Known slots first (in given order), then any extra slots seen at runtime, sorted. */
    public static List<String> mergeSlots(String[] known, Set<String> seen) {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        for (String k : known) all.add(k);
        if (seen != null) all.addAll(new TreeSet<>(seen));
        return new ArrayList<>(all);
    }

    public static String statusLine(String hookLayer, boolean fired, int hiddenCount) {
        return "hook=" + hookLayer + (fired ? " active" : " installed, not yet used") + "; hiding " + hiddenCount;
    }
}