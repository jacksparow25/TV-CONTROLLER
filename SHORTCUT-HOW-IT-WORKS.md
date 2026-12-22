# How TV shortcuts work (for a new chat)

## Goal
Phone apps sideloaded on Google TV do not show on the front page. A shortcut is a tiny TV app that does, and it opens the real app.

## The shortcut APK (same in both apps)
- Template: `stub/` project (`StubActivity.java`), with MAIN + LAUNCHER + LEANBACK_LAUNCHER, a banner and `tvs_target` meta-data.
- Package id: `com.tvshortcuts.s.a` + first 16 hex of md5(target package).
- The template has placeholders for id, label and target. `StubPatcher.java` rewrites them in the binary manifest and resources.arsc.
- The banner PNG (640x360) is swapped in, then the APK is signed with apksig using the fixed stub key.
- On tap: getLeanbackLaunchIntentForPackage, else getLaunchIntentForPackage.

## Way 1: TV Control (phone), 2.1
- Files: `Shortcuts.kt` (build and sign), `StubPatcher.java`, `MainActivity.kt` (tab, picker, install).
- `.github/workflows/build.yml` unzips `stub-project.zip`, builds the template and puts it with stub.key and stub.crt in assets.
- Flow: list TV apps over ADB (port 5555) → pick → name → build on phone → push to /data/local/tmp → `pm install -r`.
- Picker: list or grid, All/User/System, Phone/TV filters, "On TV home" tag, search.
- Icons: copied from the TV's APK and cached. Limit 60 MB.

## Way 2: TV Shortcuts 1.1.1 (runs on the TV)
- Web app in `index.html` with Capacitor; native code in `native/AppLauncherPlugin.java` (`makeStub`).
- Pick apps in the app → "Make shortcuts for my apps" → one at a time: build on TV → TV installer opens → press Install → Next.
- Skips a shortcut that already exists. Needs "install unknown apps" allowed.
- Banner uses the icon the TV already has, so no download is needed.
- Also has "Auto tap" macros (`MacroService.java`, accessibility service).
- Backup route: `apps.txt` (Name|package) + `stubs.yml` builds shortcut APKs on GitHub.

## Ideas to reuse from TV Shortcuts
- "Make all" queue for several apps.
- Its wider banner art (large faded icon with gradient).
- Skip or "replace?" when a shortcut already exists.
- Fetch icons on the TV through a small helper (faster than copying APKs).

## Limits
- The position on the TV home row cannot be set by the app; move it by long-press on the TV.
- TV Control changes after 1.4 have not been compiled by the assistant.

## 2.1
- Banner: app icon centred (Google TV shows the middle as a circle).
- "My shortcuts" list: installed stubs matched back to apps by id; open, update, remove.
