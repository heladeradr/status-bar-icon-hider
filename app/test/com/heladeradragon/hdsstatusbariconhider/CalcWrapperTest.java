package com.heladeradragon.hdsstatusbariconhider;

public class CalcWrapperTest {
    public interface Function0 { Object invoke(); }
    static class Impl { }
    static final class Typed implements Function0 {
        final Impl f0; Typed(Impl i) { f0 = i; }
        public Object invoke() { return "typed"; }
    }
    /** Shape of an R8 class-merged lambda: the capture is declared as Object. */
    static final class Merged implements Function0 {
        final int classId = 1; final Object f0; Merged(Object o) { f0 = o; }
        public Object invoke() { return "merged"; }
    }
    static final class Throwing implements Function0 {
        public Object invoke() { throw new IllegalStateException("original"); }
    }

    static int fails = 0;
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) fails++;
    }

    static CalcWrapper.Tap tap(final Object replacement, final StringBuilder trace) {
        return new CalcWrapper.Tap() {
            public void before() { trace.append('b'); }
            public Object after(Object r) { trace.append('a'); return replacement; }
        };
    }

    public static void main(String[] args) {
        check(CalcWrapper.holds(new Typed(new Impl()), Impl.class), "match typed capture");
        check(CalcWrapper.holds(new Merged(new Impl()), Impl.class), "match capture declared as Object");
        check(!CalcWrapper.holds(new Merged("x"), Impl.class), "other value does not match");
        check(!CalcWrapper.holds(new Typed(null), Impl.class), "null capture does not match");
        check(!CalcWrapper.holds(new Throwing(), Impl.class), "no fields does not match");

        StringBuilder t = new StringBuilder();
        Function0 w = (Function0) CalcWrapper.wrap(new Typed(new Impl()), Function0.class, tap("new", t));
        check("new".equals(w.invoke()) && t.toString().equals("ba"), "replaces result, before then after");
        w = (Function0) CalcWrapper.wrap(new Typed(new Impl()), Function0.class, tap(null, new StringBuilder()));
        check("typed".equals(w.invoke()), "null replacement keeps original");
        check(w.equals(w) && !w.equals(new Object()) && w.hashCode() == w.hashCode() && w.toString() != null, "Object methods");

        CalcWrapper.Tap broken = new CalcWrapper.Tap() {
            public void before() { throw new RuntimeException("x"); }
            public Object after(Object r) { throw new RuntimeException("y"); }
        };
        w = (Function0) CalcWrapper.wrap(new Typed(new Impl()), Function0.class, broken);
        check("typed".equals(w.invoke()), "failing tap is fail-safe");
        w = (Function0) CalcWrapper.wrap(new Throwing(), Function0.class, tap("new", new StringBuilder()));
        try { w.invoke(); check(false, "original exception propagates"); }
        catch (IllegalStateException e) { check("original".equals(e.getMessage()), "original exception propagates"); }

        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
