package com.heladeradragon.hdsstatusbariconhider;

import android.app.Application;
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * HD's Status Bar Icon Hider for LSPosed (Android 17 Compose status bar).
 *
 * SystemUI: filters the final icon list of SystemStatusIconsViewModelImpl by slot name.
 *   All layers are ALWAYS installed (update-resilient by design; filtering twice is harmless):
 *   A: the R8 synthetic derivedStateOf lambda "...$$ExternalSyntheticLambda0" (proven on device).
 *   C: Impl$$ExternalSyntheticLambda1..63 that capture the Impl (covers R8 renumbering).
 *   B: DerivedSnapshotState constructor, structural match by captured VALUE (CalcWrapper).
 *   D: getIconViewModels() if R8 kept it.
 *   Callers that could have inlined the hooked constructor are deoptimized (Vector API, reflection).
 * Settings: adds "Other status bar icons" to Settings > Status bar, with a hook status line.
 * Storage (Settings.Secure): xposed_hidden_status_icons, xposed_hidden_status_icons_status,
 *   xposed_seen_status_icon_slots.
 * Every path is fail-safe: on any error the original icon list is used (icons stay visible).
 */
public class MainHook implements IXposedHookLoadPackage {

    static final String VERSION = "2.4";
    static final String TAG = "StatusIconHider: ";
    static final String KEY = "xposed_hidden_status_icons";
    static final String STATUS_KEY = "xposed_hidden_status_icons_status";
    static final String SEEN_KEY = "xposed_seen_status_icon_slots";
    static final String CAT_KEY = "other_status_icons_category";
    static final String STATUS_PREF_KEY = "other_status_icons_status";

    static final String VM_PKG = "com.android.systemui.statusbar.systemstatusicons.ui.viewmodel.";
    static final String IMPL = VM_PKG + "SystemStatusIconsViewModelImpl";
    static final String VM_IFACE = VM_PKG + "SystemStatusIconViewModel";

    // slot name (framework core/res config.xml status_bar_* strings), label
    static final String[][] SLOTS = {
        {"bluetooth", "Bluetooth"},
        {"vpn", "VPN"},
        {"wifi", "Wi-Fi"},
        {"mobile", "Mobile signal / data"},
        {"airplane", "Airplane mode"},
        {"alarm_clock", "Alarm"},
        {"hotspot", "Hotspot"},
        {"ethernet", "Ethernet"},
        {"data_saver", "Data Saver"},
        {"headset", "Headset"},
        {"managed_profile", "Work profile"},
        {"zen", "Do Not Disturb"},
        {"volume", "Ringer / vibrate"},
        {"tty", "TTY"},
        {"connected_display", "Connected display"},
        {"cast", "Cast"},
        {"location", "Location"},
        {"nfc", "NFC"},
        {"call_strength", "Call strength"},
        {"no_calling", "No calling"},
        {"sensors_off", "Sensors off"},
        {"screen_record", "Screen recording"},
        {"rotate", "Auto-rotate"},
        {"ime", "Keyboard"},
    };

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        try {
            if ("com.android.systemui".equals(lp.packageName)) {
                hookSystemUi(lp.classLoader);
            } else if ("com.android.settings".equals(lp.packageName)) {
                hookSettings(lp.classLoader);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "load failed in " + lp.packageName + ": " + t);
        }
    }

    // ------------------------------------------------------------------ helpers

    static Context appContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            return (Application) at.getMethod("currentApplication").invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ SystemUI

    static volatile Set<String> hidden = new java.util.HashSet<>();
    static final Set<String> seen = java.util.Collections.synchronizedSet(new TreeSet<String>());
    static volatile Object refreshState;   // Compose MutableState<Int>, read inside the derived state
    static int refreshCounter = 0;
    static final AtomicBoolean observing = new AtomicBoolean(false);
    static final AtomicBoolean publishScheduled = new AtomicBoolean(false);
    static volatile String installed = "none";
    static volatile int deopted = 0;
    static volatile int skippedLoads = 0;   // extra SystemUI loads whose classloader lacks the view model
    static volatile String fired = "";
    static volatile String lastSeenPublished = "";
    static Method getSlotM;
    static Class<?> vmClass;

    static final IconFilter.SlotReader<Object> READER = new IconFilter.SlotReader<Object>() {
        @Override
        public String slotOf(Object vm) throws Exception {
            return (String) getSlotM.invoke(vm);
        }
    };

    /** Filters a list result; returns the replacement or null to keep the original. */
    @SuppressWarnings("unchecked")
    static Object filterResult(Object res, String layer) {
        try {
            if (!(res instanceof List) || getSlotM == null) return null;
            List<Object> in = (List<Object>) res;
            // Only treat this as our list if it really holds icon view models.
            if (in.isEmpty() || !vmClass.isInstance(in.get(0))) return null;
            int before = seen.size();
            List<Object> out = IconFilter.filter(in, hidden, seen, READER);
            if (!fired.contains(layer)) { fired = fired + layer; schedulePublish(); }
            else if (seen.size() != before) schedulePublish();
            return out == in ? null : out;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "filter failed (" + layer + "): " + t);
            return null;
        }
    }

    static void readRefresh() {
        Object st = refreshState;
        if (st != null) {
            try { XposedHelpers.callMethod(st, "getValue"); } catch (Throwable ignored) { }
        }
    }

    static void schedulePublish() {
        if (!publishScheduled.compareAndSet(false, true)) return;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                publishScheduled.set(false);
                publishStatus();
            }
        }, 1500);
    }

    static void publishStatus() {
        try {
            Context ctx = appContext();
            if (ctx == null) return;
            ContentResolver cr = ctx.getContentResolver();
            String status = "v" + VERSION + " layers=" + installed + "; deopt=" + deopted
                + (skippedLoads > 0 ? "; extra loads skipped=" + skippedLoads : "")
                + "; used=" + (fired.isEmpty() ? "not yet" : fired)
                + "; hiding " + hidden.size() + "; slots seen " + seen.size();
            Settings.Secure.putString(cr, STATUS_KEY, status);
            String s;
            synchronized (seen) { s = IconFilter.join(new java.util.LinkedHashSet<>(seen)); }
            if (!s.equals(lastSeenPublished)) {
                Settings.Secure.putString(cr, SEEN_KEY, s);
                lastSeenPublished = s;
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "publish failed: " + t);
        }
    }

    static void ensureObserver() {
        if (observing.get()) return;
        final Context ctx = appContext();
        if (ctx == null) return;
        if (!observing.compareAndSet(false, true)) return;
        try {
            final ContentResolver cr = ctx.getContentResolver();
            hidden = IconFilter.parse(Settings.Secure.getString(cr, KEY));
            cr.registerContentObserver(Settings.Secure.getUriFor(KEY), false,
                new ContentObserver(new Handler(Looper.getMainLooper())) {
                    @Override
                    public void onChange(boolean selfChange) {
                        hidden = IconFilter.parse(Settings.Secure.getString(cr, KEY));
                        XposedBridge.log(TAG + "hidden slots now: " + hidden);
                        Object st = refreshState;
                        if (st != null) {
                            try {
                                XposedHelpers.callMethod(st, "setValue", Integer.valueOf(++refreshCounter));
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + "state bump failed: " + t);
                            }
                        }
                        schedulePublish();
                    }
                });
            XposedBridge.log(TAG + "observer registered, hidden=" + hidden);
            schedulePublish();
        } catch (Throwable t) {
            observing.set(false);
            XposedBridge.log(TAG + "observer failed: " + t);
        }
    }

    /** Hooks a no-arg Object-returning invoke() of a derivedStateOf lambda class. */
    static boolean hookLambda(Class<?> lambda, final String layer) {
        try {
            Method m = lambda.getDeclaredMethod("invoke");
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    ensureObserver();
                    readRefresh();
                }

                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = filterResult(p.getResult(), layer);
                    if (r != null) p.setResult(r);
                }
            });
            return true;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hook " + layer + " failed on " + lambda.getName() + ": " + t);
            return false;
        }
    }

    private void hookSystemUi(final ClassLoader cl) {
        try {
            vmClass = XposedHelpers.findClass(VM_IFACE, cl);
            getSlotM = vmClass.getMethod("getSlotName");
        } catch (Throwable t) {
            // SystemUI can be handed to us more than once (other classloaders). Never let a
            // failing extra load overwrite the status of a load that did install hooks.
            if (installed.startsWith("none")) {
                installed = "none(vm-missing)";
                XposedBridge.log(TAG + "SystemStatusIconViewModel/getSlotName missing - Android build changed, nothing hooked: " + t);
            } else {
                skippedLoads++;
                XposedBridge.log(TAG + "extra SystemUI load skipped (classloader " + cl + " lacks the view model; hooks already installed): " + t);
            }
            return;
        }

        // Compose state that we read inside the derivedStateOf so it recomputes when settings change.
        try {
            Class<?> kt = XposedHelpers.findClass("androidx.compose.runtime.SnapshotStateKt", cl);
            Class<?> policy = XposedHelpers.findClass("androidx.compose.runtime.SnapshotMutationPolicy", cl);
            refreshState = XposedHelpers.callStaticMethod(kt, "mutableStateOf$default",
                new Class<?>[]{Object.class, policy, int.class, Object.class},
                Integer.valueOf(0), null, Integer.valueOf(2), null);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "no live-refresh state (icons update on next recompute): " + t);
        }

        StringBuilder layers = new StringBuilder();

        // Layer A: proven hook of the derivedStateOf lambda.
        try {
            Class<?> l0 = cl.loadClass(IMPL + "$$ExternalSyntheticLambda0");
            if (hookLambda(l0, "A")) layers.append("A");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "layer A class not found (new build?): " + t);
        }
        // All other layers are installed on EVERY build, not only as fallbacks.
        if (probeLambdas(cl)) layers.append("C");
        if (hookDerivedStateCtor(cl)) layers.append("B");
        if (hookGetter(cl)) layers.append("D");
        deoptimizeCallers(cl);
        installed = layers.length() == 0 ? "none" : layers.toString();
        XposedBridge.log(TAG + "SystemUI hooks installed, layers=" + installed);
        if (layers.length() == 0) {
            XposedBridge.log(TAG + "WARNING: no layer could be installed on this build; icons are NOT hidden");
        }
    }

    static boolean captures(Class<?> lambda, Class<?> impl) {
        for (Field f : lambda.getDeclaredFields()) if (f.getType() == impl) return true;
        return false;
    }

    /** Layer B: wrap the calculation of any DerivedSnapshotState whose lambda holds the view model Impl. */
    private boolean hookDerivedStateCtor(ClassLoader cl) {
        try {
            final Class<?> impl = cl.loadClass(IMPL);
            Class<?> dss = cl.loadClass("androidx.compose.runtime.DerivedSnapshotState");
            final CalcWrapper.Tap tap = new CalcWrapper.Tap() {
                @Override public void before() { ensureObserver(); readRefresh(); }
                @Override public Object after(Object result) { return filterResult(result, "B"); }
            };
            boolean any = false;
            for (Constructor<?> c : dss.getDeclaredConstructors()) {
                Class<?>[] pt = c.getParameterTypes();
                if (pt.length != 2 || !pt[0].isInterface()) continue;
                final Class<?> fn = pt[0];
                XposedBridge.hookMethod(c, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        try {
                            Object calc = p.args[0];
                            if (calc == null || Proxy.isProxyClass(calc.getClass())) return;
                            if (!CalcWrapper.holds(calc, impl)) return;
                            p.args[0] = CalcWrapper.wrap(calc, fn, tap);
                            XposedBridge.log(TAG + "layer B wrapped " + calc.getClass().getName());
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "layer B wrap failed: " + t);
                        }
                    }
                });
                any = true;
            }
            return any;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "layer B unavailable: " + t);
            return false;
        }
    }

    /** XposedBridge.deoptimizeMethod(Member) exists in Vector but not in the api-82 jar: call by reflection. */
    static boolean deopt(java.lang.reflect.Member m) {
        try {
            Object r = XposedBridge.class.getMethod("deoptimizeMethod", java.lang.reflect.Member.class).invoke(null, m);
            return !(r instanceof Boolean) || (Boolean) r;
        } catch (Throwable t) {
            return false;
        }
    }

    static int deoptClass(Class<?> k) {
        int n = 0;
        try {
            for (Method m : k.getDeclaredMethods()) if (deopt(m)) n++;
            for (Constructor<?> c : k.getDeclaredConstructors()) if (deopt(c)) n++;
        } catch (Throwable ignored) { }
        return n;
    }

    /**
     * ART may inline derivedStateOf (a 4-instruction wrapper) and so the hooked DerivedSnapshotState
     * constructor into its caller. Force the possible callers back to the interpreter so layer B is hit.
     */
    private void deoptimizeCallers(ClassLoader cl) {
        int n = 0;
        try {
            Class<?> k = cl.loadClass("androidx.compose.runtime.SnapshotStateKt__DerivedStateKt");
            for (Method m : k.getDeclaredMethods()) if (m.getName().equals("derivedStateOf") && deopt(m)) n++;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "deopt derivedStateOf skipped: " + t);
        }
        String kt = "com.android.systemui.statusbar.systemstatusicons.ui.compose.SystemStatusIconsKt";
        try { n += deoptClass(cl.loadClass(kt)); } catch (Throwable t) {
            XposedBridge.log(TAG + "deopt SystemStatusIconsKt skipped: " + t);
        }
        for (int i = 0; i < 64; i++) {
            try { n += deoptClass(cl.loadClass(kt + "$$ExternalSyntheticLambda" + i)); }
            catch (Throwable ignored) { }
        }
        try { n += deoptClass(cl.loadClass(IMPL)); } catch (Throwable ignored) { }
        deopted = n;
        XposedBridge.log(TAG + "deoptimized " + n + " methods");
    }

    /** Layer C: probe Impl$$ExternalSyntheticLambda1..63 for a lambda capturing Impl. */
    private boolean probeLambdas(ClassLoader cl) {
        boolean any = false;
        try {
            Class<?> impl = cl.loadClass(IMPL);
            for (int i = 1; i < 64; i++) {
                Class<?> k;
                try { k = cl.loadClass(IMPL + "$$ExternalSyntheticLambda" + i); }
                catch (ClassNotFoundException e) { continue; }
                if (captures(k, impl) && hookLambda(k, "C")) any = true;
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "layer C unavailable: " + t);
        }
        return any;
    }

    /** Layer D: getIconViewModels() if R8 left it in (non-minified builds). */
    private boolean hookGetter(ClassLoader cl) {
        try {
            Class<?> impl = cl.loadClass(IMPL);
            Method m = impl.getDeclaredMethod("getIconViewModels");
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    ensureObserver();
                    readRefresh();
                }

                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = filterResult(p.getResult(), "D");
                    if (r != null) p.setResult(r);
                }
            });
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------------ Settings

    private void hookSettings(final ClassLoader cl) {
        final Class<?> dash = XposedHelpers.findClass("com.android.settings.dashboard.DashboardFragment", cl);
        XposedHelpers.findAndHookMethod(dash, "onCreatePreferences", Bundle.class, String.class,
            new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (!"com.android.settings.notification.StatusBarSettings"
                            .equals(p.thisObject.getClass().getName())) return;
                    try {
                        addMenu(p.thisObject, cl);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "addMenu failed: " + t);
                    }
                }
            });
        XposedBridge.log(TAG + "Settings hook installed");
    }

    static String labelFor(String slot) {
        for (String[] s : SLOTS) if (s[0].equals(slot)) return s[1];
        return slot;
    }

    private void addMenu(Object fragment, final ClassLoader cl) throws Throwable {
        final Context ctx = (Context) XposedHelpers.callMethod(fragment, "getContext");
        final Object screen = XposedHelpers.callMethod(fragment, "getPreferenceScreen");
        if (ctx == null || screen == null) return;
        if (XposedHelpers.callMethod(screen, "findPreference", CAT_KEY) != null) return;

        Class<?> catC = cl.loadClass("androidx.preference.PreferenceCategory");
        Class<?> swC = cl.loadClass("androidx.preference.SwitchPreferenceCompat");
        Class<?> prefC = cl.loadClass("androidx.preference.Preference");
        final Class<?> listenerC = cl.loadClass("androidx.preference.Preference$OnPreferenceChangeListener");

        Object cat = catC.getConstructor(Context.class).newInstance(ctx);
        XposedHelpers.callMethod(cat, "setKey", CAT_KEY);
        XposedHelpers.callMethod(cat, "setTitle", (CharSequence) "Other status bar icons");
        XposedHelpers.callMethod(screen, "addPreference", cat);   // add parent first, then children

        final ContentResolver cr = ctx.getContentResolver();
        Set<String> hiddenNow = IconFilter.parse(Settings.Secure.getString(cr, KEY));

        // Hook status line (self-diagnosis): shows which layer is active in SystemUI.
        try {
            String st = Settings.Secure.getString(cr, STATUS_KEY);
            Object info = prefC.getConstructor(Context.class).newInstance(ctx);
            XposedHelpers.callMethod(info, "setKey", STATUS_PREF_KEY);
            XposedHelpers.callMethod(info, "setTitle", (CharSequence) "Module status");
            XposedHelpers.callMethod(info, "setSummary", (CharSequence) (st == null || st.isEmpty()
                ? "No report from System UI yet. Enable the module for System UI in Vector, then reboot."
                : st));
            XposedHelpers.callMethod(info, "setPersistent", false);
            XposedHelpers.callMethod(info, "setSelectable", false);
            XposedHelpers.callMethod(cat, "addPreference", info);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "status line failed: " + t);
        }

        String[] known = new String[SLOTS.length];
        for (int i = 0; i < SLOTS.length; i++) known[i] = SLOTS[i][0];
        List<String> all = IconFilter.mergeSlots(known,
            IconFilter.parse(Settings.Secure.getString(cr, SEEN_KEY)));

        for (final String slot : all) {
            Object sw = swC.getConstructor(Context.class).newInstance(ctx);
            XposedHelpers.callMethod(sw, "setKey", "show_icon_" + slot);
            XposedHelpers.callMethod(sw, "setTitle", (CharSequence) labelFor(slot));
            XposedHelpers.callMethod(sw, "setSummary", (CharSequence) ("Slot: " + slot));
            XposedHelpers.callMethod(sw, "setPersistent", false);
            XposedHelpers.callMethod(sw, "setChecked", !hiddenNow.contains(slot));
            Object listener = Proxy.newProxyInstance(cl, new Class<?>[]{listenerC}, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method m, Object[] a) {
                    if (m.getName().equals("onPreferenceChange")) {
                        boolean show = (Boolean) a[1];
                        Set<String> cur = IconFilter.parse(Settings.Secure.getString(cr, KEY));
                        if (show) cur.remove(slot); else cur.add(slot);
                        Settings.Secure.putString(cr, KEY, IconFilter.join(cur));
                        return Boolean.TRUE;
                    }
                    if (m.getName().equals("hashCode")) return System.identityHashCode(proxy);
                    if (m.getName().equals("equals")) return proxy == a[0];
                    if (m.getName().equals("toString")) return "StatusIconHiderListener";
                    return null;
                }
            });
            XposedHelpers.callMethod(sw, "setOnPreferenceChangeListener", listener);
            XposedHelpers.callMethod(cat, "addPreference", sw);
        }
        XposedBridge.log(TAG + "menu added (" + all.size() + " switches)");
    }
}