# HD's Status Bar Icon Hider for LSPosed

Hide the status bar icons you don't want (Bluetooth, VPN, NFC, Cast, Location, ...) on **Android 17**, where the old tricks (System UI Tuner, `icon_blacklist`) no longer do anything.

It is a tiny LSPosed module. It's so tiny it doesn't even have an app icon. How do you use it then? Check the existing **Settings > System > Status bar** screen. The module adds some cool stuff there.

## Install

1. Install a Vector/LSPosed-compatible framework on your device. (I like [Vector](https://github.com/JingMatrix/Vector))
2. Download and install the [latest release](https://github.com/heladeradr/status-bar-icon-hider/releases/tag/release)
3. In your LSPosed manager, enable the module and tick its scope: **System UI** and **Settings**.
4. Reboot (or restart System UI and Settings).
5. Open **Settings**, then go to **System** and then **Status bar**. You will find a new **Other status bar icons** section. Turn a switch **off** to hide that icon, **on** to show it. Changes should apply live to the status bar.

The stuff about **Module status** is for troubleshooting and stuff

## Compatibility

This was developed against my Pixel 8 (shiba) running Android 17, build `CP4A.261205.008.B2` (Dec 2026 patch). I asked Claude to make sure this won't break on future Android verisons. Supposedly, that's done. But Claudel likes to lie like that so ¯\_(ツ)_/¯. It does work on my device tho. 

Claude did leave a useful artifact for checking compatibility. `tools/check_build.py` checks whether a given SystemUI/Settings APK still contains everything the module hooks:

```
python tools\check_build.py SystemUIGoogle.apk SettingsGoogle.apk
```

Prints which required classes/methods are present and whether the module is expected to work.

The module is also supposed to not crash your system if something does go wrong (so, icons simply stay visible). So it SHOULD be pretty reliable.

## Can I use LSPatch?

If you're rooted, maybe¿¿ (why tho). If you're not rooted, **no**.

## How it works

Android 17 draws status icons with Jetpack Compose from `SystemStatusIconsViewModelImpl`, filtered only by a framework config list, not by the legacy `icon_blacklist` setting that Tuner apps write. The module filters that final icon list by slot name. The hidden slots are stored in `Settings.Secure` (`xposed_hidden_status_icons`). Full write-up: [docs/ANALYSIS.md](docs/ANALYSIS.md).

## Build from source

Requirements: JDK 17+, Android SDK (`ANDROID_HOME`) with build-tools 36.0.0 and platform `android-36`, Python on PATH, PowerShell.

```powershell
.\build.ps1
```

This runs the unit tests, builds, signs, and writes `out\HDs-Status-Bar-Icon-Hider.apk`. No Gradle needed.

**Signing key:** on first run `build.ps1` creates `keystore\release.keystore` (git-ignored, never commit it). Android only installs updates signed with the same key, so back it up. APKs signed with a different key must be uninstalled first.

## Layout

```
app/            module sources (MainHook = Xposed glue, IconFilter + CalcWrapper = pure logic + tests)
tools/          check_build.py
docs/           ANALYSIS.md
releases/       prebuilt APK (latest only; older ones are in git history)
build.ps1       Gradle-free build
```

## Did you use AI to make this? Can I use AI to contribute?

I used AI to make this. I will accept AI contributions as long as I like what you did.

## License

MIT. See [LICENSE](LICENSE). The bundled Xposed API jar is Apache-2.0 (see `libs/NOTICE.md`).
