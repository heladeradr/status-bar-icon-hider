# HD's Status Bar Icon Hider for LSPosed

Hide the status bar icons you don't want (Bluetooth, VPN, NFC, Cast, Location, ...) on **Android 17**,
where the old tricks (System UI Tuner and friends, `icon_blacklist`) no longer do anything.

It is a tiny LSPosed-style module (works with [Vector](https://github.com/JingMatrix/Vector), the
modern LSPosed fork). No app icon, no UI of its own: it adds an **"Other status bar icons"** section to
the existing **Settings > Status bar** screen, with one switch per icon.

## Install

1. Install a Vector/LSPosed-compatible framework on your device.
2. Install `releases/HDs-Status-Bar-Icon-Hider-2.3.apk`.
3. In the Vector manager, enable the module and tick its scope: **System UI** and **Settings**.
4. Reboot (or restart System UI and Settings).
5. Open the **Status bar** screen in Settings (the one with the built-in "System icons" switches).
   Scroll to **Other status bar icons**. Turn a switch **off** to hide that icon, **on** to show it.
   Changes apply live to the status bar, the quick settings header and the lock screen.

The first entry in that section, **Module status**, tells you which hook layer is active in System UI.
If it says `layers=none`, the module could not attach on your build (see below).

## Compatibility

| | |
|---|---|
| Developed against, primary hook confirmed on | Pixel 8 (shiba), Android 17, build `CP4A.261205.008.B2` (Dec 2026 patch) |
| Needs | Vector / LSPosed with legacy Xposed API 82 support, min SDK 33 |
| Other Pixels / Android 17 builds | Probably, if they use the new Compose status bar icons. Not tested. |

Version 2.2 was confirmed hiding icons on that device, with layers A and B both filtering. 2.3 only fixes the **Module status** line (2.2 could show `layers=none(vm-missing)` while hiding worked) and has not been run on a device yet.

`tools/check_build.py` checks whether a given SystemUI/Settings APK still contains everything the module
hooks (see "Checking a new build").

## Honest limitations

- Only verified on the build above. A future update that renames or refactors Google's System UI
  classes can break the primary hook. The module is fail-safe: if anything goes wrong, icons simply stay
  visible and nothing crashes. Extra hook layers (B, C, D) are always installed so that renamed or renumbered builds keep
  working after an update. A and B have been seen working on the device; C and D have only been checked statically.
- Icons are hidden by their *slot name* (e.g. `bluetooth`, `vpn`). Icons from unknown slots show up in the
  menu automatically after System UI has displayed them once.
- Hiding is purely visual. The feature behind the icon (VPN, Bluetooth, ...) keeps working.
- Don't hide icons you rely on for safety (e.g. screen recording, sensors off, location).

## How it works (short)

Android 17 draws status icons with Jetpack Compose from `SystemStatusIconsViewModelImpl`, filtered only
by a framework config list, not by the legacy `icon_blacklist` setting that Tuner apps write. The module
filters that final icon list by slot name. The hidden slots are stored in
`Settings.Secure` (`xposed_hidden_status_icons`). Full write-up: [docs/ANALYSIS.md](docs/ANALYSIS.md).

## Build from source

Requirements: JDK 17+, Android SDK (`ANDROID_HOME`) with build-tools 36.0.0 and platform `android-36`,
Python on PATH, PowerShell.

```powershell
.\build.ps1
```

This runs the unit tests, builds, signs, and writes `out\HDs-Status-Bar-Icon-Hider.apk`. No Gradle needed.

**Signing key:** on first run `build.ps1` creates `keystore\release.keystore` (git-ignored, never commit it).
Android only installs updates signed with the same key, so back it up. APKs signed with a different key
must be uninstalled first.

## Checking a new build

```
python tools\check_build.py SystemUIGoogle.apk SettingsGoogle.apk
```

Prints which required classes/methods are present and whether the module is expected to work.

## Layout

```
app/            module sources (MainHook = Xposed glue, IconFilter + CalcWrapper = pure logic + tests)
tools/          check_build.py
docs/           ANALYSIS.md
releases/       prebuilt APK (latest only; older ones are in git history)
build.ps1       Gradle-free build
```

## License

MIT. See [LICENSE](LICENSE). The bundled Xposed API jar is Apache-2.0 (see `libs/NOTICE.md`).