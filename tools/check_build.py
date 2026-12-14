#!/usr/bin/env python3
"""Check that a SystemUI / Settings APK still contains every class and method name the module hooks.

Usage: python check_build.py SystemUIGoogle.apk [SettingsGoogle.apk ...]
Searches the DEX string pools (all classes*.dex) for the required identifiers.
Exit code 0 = all REQUIRED names present. This is a string-pool check, not a full proof,
but a missing name here means the module will not work on that build.
"""
import sys, zipfile

SYSUI_REQUIRED = [
    "com/android/systemui/statusbar/systemstatusicons/ui/viewmodel/SystemStatusIconsViewModelImpl;",
    "com/android/systemui/statusbar/systemstatusicons/ui/viewmodel/SystemStatusIconViewModel;",
    "getSlotName",
]
SYSUI_LAYER_A = ["SystemStatusIconsViewModelImpl$$ExternalSyntheticLambda0;"]
SYSUI_FALLBACK = [
    "androidx/compose/runtime/DerivedSnapshotState;",
    "androidx/compose/runtime/SnapshotStateKt;",
    "mutableStateOf$default",
]
SETTINGS_REQUIRED = [
    "com/android/settings/dashboard/DashboardFragment;",
    "com/android/settings/notification/StatusBarSettings;",
    "onCreatePreferences",
    "androidx/preference/PreferenceCategory;",
    "androidx/preference/SwitchPreferenceCompat;",
]

def dex_blobs(apk):
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if n.startswith("classes") and n.endswith(".dex"):
                yield z.read(n)

def has(blobs, s):
    b = s.encode()
    return any(b in blob for blob in blobs)

def check(apk):
    blobs = list(dex_blobs(apk))
    ok = True
    if any(has(blobs, "SystemStatusIconsViewModelImpl") for _ in [0]):
        print(f"[{apk}] looks like SystemUI")
        for name in SYSUI_REQUIRED:
            r = has(blobs, name); ok &= r
            print(("  OK      " if r else "  MISSING ") + name)
        a = all(has(blobs, n) for n in SYSUI_LAYER_A)
        print(("  OK      " if a else "  MISSING ") + "layer A: " + SYSUI_LAYER_A[0])
        fb = all(has(blobs, n) for n in SYSUI_FALLBACK)
        for n in SYSUI_FALLBACK:
            print(("  OK      " if has(blobs, n) else "  MISSING ") + "fallback: " + n)
        if not a and not fb:
            ok = False
            print("  -> neither layer A nor the fallbacks are available: module will NOT hide icons")
        elif not a:
            print("  -> layer A missing, fallbacks B/C/D will be used (less tested)")
    elif has(blobs, "StatusBarSettings"):
        print(f"[{apk}] looks like Settings")
        for name in SETTINGS_REQUIRED:
            r = has(blobs, name); ok &= r
            print(("  OK      " if r else "  MISSING ") + name)
    else:
        print(f"[{apk}] neither SystemUI nor Settings markers found")
        ok = False
    return ok

if __name__ == "__main__":
    if len(sys.argv) < 2:
        print(__doc__); sys.exit(2)
    res = [check(a) for a in sys.argv[1:]]
    print("RESULT:", "COMPATIBLE" if all(res) else "NOT COMPATIBLE / CHECK ABOVE")
    sys.exit(0 if all(res) else 1)