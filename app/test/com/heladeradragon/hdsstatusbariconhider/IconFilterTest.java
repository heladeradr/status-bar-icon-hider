package com.heladeradragon.hdsstatusbariconhider;

import java.util.*;

public class IconFilterTest {
    static int fails = 0;
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) fails++;
    }
    public static void main(String[] a) {
        IconFilter.SlotReader<String> id = s -> s;
        check(IconFilter.parse(null).isEmpty(), "parse null");
        check(IconFilter.parse(" a, b ,,c").equals(new LinkedHashSet<>(Arrays.asList("a", "b", "c"))), "parse trims/skips empty");
        check(IconFilter.join(IconFilter.parse("x,y")).equals("x,y"), "join roundtrip");
        List<String> in = Arrays.asList("wifi", "bluetooth", "vpn");
        Set<String> seen = new TreeSet<>();
        check(IconFilter.filter(in, new HashSet<>(), seen, id) == in, "nothing hidden returns same list");
        check(seen.equals(new TreeSet<>(in)), "seen recorded");
        check(IconFilter.filter(in, new HashSet<>(Arrays.asList("vpn", "bluetooth")), null, id).equals(Arrays.asList("wifi")), "hides slots");
        check(IconFilter.filter(in, new HashSet<>(Arrays.asList("nfc")), null, id) == in, "no match returns same list");
        check(IconFilter.filter(in, null, null, id) == in, "null hidden ok");
        IconFilter.SlotReader<String> boom = s -> { throw new IllegalStateException("x"); };
        check(IconFilter.filter(in, new HashSet<>(Arrays.asList("wifi")), null, boom) == in, "reader failure is fail-safe");
        IconFilter.SlotReader<String> nul = s -> null;
        check(IconFilter.filter(in, new HashSet<>(Arrays.asList("wifi")), null, nul) == in, "null slot kept");
        List<String> once = IconFilter.filter(in, new HashSet<>(Arrays.asList("vpn")), null, id);
        check(IconFilter.filter(once, new HashSet<>(Arrays.asList("vpn")), null, id) == once, "idempotent");
        check(IconFilter.mergeSlots(new String[]{"a", "b"}, new HashSet<>(Arrays.asList("z", "a", "c"))).equals(Arrays.asList("a", "b", "c", "z")), "mergeSlots");
        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}