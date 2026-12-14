# Why status bar icons can't be hidden on Android 17 (and how this module does it)

Static analysis of AOSP `android17-qpr2-release` (`frameworks/base`, sparse checkout) and the real
`SystemUIGoogle` / `SettingsGoogle` APKs from the Pixel 8 OTA `CP4A.261205.008.B2`. Nothing was run in an
emulator; the module was then tested on a real device.

## What changed

Older Android drew the status icons from the legacy `StatusBarIconController` / `icon_blacklist` secure
setting. That setting is what System UI Tuner and similar apps write.

Android 17 has a Compose implementation, `statusbar/systemstatusicons/*`:

- `StatusBarRoot.kt`: when `SystemStatusIconsInCompose` is enabled, the legacy `system_icons` view is set
  `GONE` and a `ComposeView` hosting `SystemStatusIcons(blocklist = HomeStatusBarIconBlockListInteractor)`
  is shown instead.
- `SystemStatusIconsViewModelImpl.iconViewModels` filters icons by slot name against `blockedSlots`, which
  come only from `config_collapsed_statusbar_icon_blocklist` and the vibrate/mute secure settings. It never
  reads `icon_blacklist`, so Tuner-style apps (and root edits of that key) have no effect.
- "External" icons (cast, location, nfc, rotate, ime, screen record, sensors off, ...) are not checked
  against the blocklist at all.
- The flag set (`status_bar_system_status_icons_in_compose`, `new_status_bar_icons`, `scene_container`,
  `status_icons_in_compose_refresh`) is enabled and read-only in the `cp4a` release config, so the Compose
  path is always live on this build.
- The same view model feeds the home status bar, the shade header and the lock screen.

## The hook

On the real APK, R8 removed `getIconViewModels()` and the constructor of
`SystemStatusIconsViewModelImpl`. The `derivedStateOf` body survives as
`SystemStatusIconsViewModelImpl$$ExternalSyntheticLambda0.invoke()`. The module post-filters its result
(a list of `SystemStatusIconViewModel`, each with `getSlotName()`), dropping hidden slots. A Compose
`MutableState` read inside the hooked call lets the list recompute live when the setting changes.

All hook layers are installed on every build (update-resilient by design; the filter is idempotent, so
filtering twice is harmless):

- A: the `...$$ExternalSyntheticLambda0` derivedStateOf lambda (confirmed working on device).
- C: probes `Impl$$ExternalSyntheticLambda1..63` for lambdas capturing the view model Impl, so a
  renumbered lambda is still found (this build has only `Lambda0`, so C attaches nothing here).
- B: hook the `DerivedSnapshotState` constructor and wrap the calculation (a `Function0` proxy) of any
  state whose lambda holds the view model Impl. The match looks at captured field *values*, so it survives
  R8 merging lambda classes. Logic lives in `CalcWrapper` (unit-tested on a desktop JVM).
- D: hook `getIconViewModels()` if it exists (non-minified builds).

ART may inline `derivedStateOf` (a 4-instruction wrapper) and with it the hooked constructor into its caller.
To make layer B reliable the module deoptimizes `derivedStateOf`, `SystemStatusIconsKt` (and its synthetic
lambdas) and the Impl class through Vector's `XposedBridge.deoptimizeMethod` (called by reflection, it is not in
the api-82 jar). If it is missing the module still works; only layer B loses its inlining guard.

Hooking the blocklist flow instead was rejected: it cannot hide external icons and depends on kotlinx
internals that R8 stripped.

## Settings side

`com.android.settings.notification.StatusBarSettings` (a `DashboardFragment`, not obfuscated) owns the
"Status bar" screen. The module hooks `onCreatePreferences` and adds a category with one
`SwitchPreferenceCompat` per slot plus a status line. Settings has `WRITE_SECURE_SETTINGS`, and
SettingsProvider accepts custom secure keys, so state is stored in `Settings.Secure`.

## Slot names

From `core/res/res/values/config.xml`: rotate, headset, data_saver, managed_profile, ime, cast,
connected_display, hotspot, location, bluetooth, nfc, tty, zen, mute, volume, wifi, phone_evdo_signal,
battery, alarm_clock, clock, mobile, vpn, ethernet, airplane, no_calling, call_strength, sensors_off,
screen_record.

## Residual risk

The primary hook depends on an R8-generated class name that is stable for one build, not guaranteed across
builds. The source-level names it relies on (`SystemStatusIconsViewModelImpl`, `SystemStatusIconViewModel`,
`getSlotName`) would only change in a real Google refactor. Run `tools/check_build.py` on new builds.