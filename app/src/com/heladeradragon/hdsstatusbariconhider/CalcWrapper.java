package com.heladeradragon.hdsstatusbariconhider;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

/**
 * Pure-Java half of hook layer B (no Android/Xposed imports, unit-tested on a desktop JVM):
 * recognises a derivedStateOf calculation that holds the icon view model, and wraps it.
 */
final class CalcWrapper {

    interface Tap {
        /** Runs inside the calculation, before the original, so Compose state reads are tracked. */
        void before();
        /** Returns a replacement result, or null to keep the original. */
        Object after(Object result);
    }

    private CalcWrapper() { }

    /**
     * True if an instance field of calc holds an impl instance. Looks at values, not declared
     * types, so it still works if R8 merges lambda classes and types the field as Object.
     */
    static boolean holds(Object calc, Class<?> impl) {
        for (Field f : calc.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
            try {
                f.setAccessible(true);
                if (impl.isInstance(f.get(calc))) return true;
            } catch (Throwable ignored) {
                // unreadable field: not a match
            }
        }
        return false;
    }

    /** Returns a proxy of the fn interface that runs calc and lets tap replace the result. */
    static Object wrap(final Object calc, Class<?> fn, final Tap tap) {
        return Proxy.newProxyInstance(fn.getClassLoader(), new Class<?>[]{fn}, new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method m, Object[] a) throws Throwable {
                String name = m.getName();
                if (a == null) {
                    if (name.equals("invoke")) {
                        try { tap.before(); } catch (Throwable ignored) { }
                        Object res = call(calc, m, null);
                        try {
                            Object replacement = tap.after(res);
                            return replacement != null ? replacement : res;
                        } catch (Throwable ignored) {
                            return res;
                        }
                    }
                    if (name.equals("hashCode")) return System.identityHashCode(proxy);
                    if (name.equals("toString")) return "StatusIconHiderCalc";
                } else if (name.equals("equals") && a.length == 1) {
                    return proxy == a[0];
                }
                return call(calc, m, a);
            }
        });
    }

    private static Object call(Object target, Method m, Object[] a) throws Throwable {
        try {
            return m.invoke(target, a);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
