# PinRange — Android

**Pin it. Know it.** A free, sunlight-readable **Masters Emerald & Gold HUD** flagstick photo distance estimator: take or upload a photo of the flagstick, mark its top and base, and get an honest yardage range (e.g. `118–132 yds`), a plays-like slope estimate from the phone's tilt at capture, and a club suggestion from your editable golf bag — all on the phone.

**Package:** `com.hosungna.pinrange` · **Version:** 1.0.0 (versionCode 1) · **minSdk 24 / targetSdk 36 / compileSdk 36**

Build stack: Android Gradle Plugin 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01 (material3, material-icons-core 1.7.6), activity-compose 1.10.0, lifecycle-runtime-ktx 2.8.7, core-ktx 1.15.0, play-services-ads 23.6.0, CameraX 1.4.1 (core/camera2/lifecycle/view), ExifInterface 1.3.7, Guava 31.1-android (for CameraX's `ListenableFuture`), Gradle 8.10.2. **No paid API keys, no server — $0/month.**

## The 6 approved upgrades (all implemented)

1. **Design — Sunlight-Readable Masters Emerald & Gold HUD** (`Theme.kt`, `MainActivity.kt`)
   - Deep emerald `#0D3326` background / `#134A38` cards, brushed gold `#D8B86A` (`#EBD7A2` highlight), chalk-white `#F8F7F2` huge yardage readout in `MarkerScreen.kt` (42 sp Black) plus the static hero range tag; flag red `#E23B33`.
   - Big thumb-friendly bottom buttons in the home `Scaffold.bottomBar`: **Take Photo** (56 dp gold, full width) over **Upload Photo** / **Calibrate** (50 dp each), above the AdMob banner (with `navigationBarsPadding()`).
   - Crisp vector hero drawn in a Compose `Canvas` (`drawHero`): striped putting green, dark hole, chalk pole + red pennant + gold finial, gold HUD corner brackets and a dashed measuring line (no flat pale cartoon).
2. **Core math engine** (`Logic.kt`, mirrored in `tools/logic_test.py` and iOS `Logic.swift`)
   - Pinhole distance: `d = H · f_px / p` with `f_px = (imageH / 2) / tan(vFOV / 2)`; flagstick height default **7.0 ft / 2.1336 m** (editable 1.5–3.7 m).
   - **Honest uncertainty range**: ±1 px per marker end (span ±2 px), ±3% FOV uncertainty (3% uncalibrated → **1.5%** calibrated), and an extra **4% per further 120 yd past 120 yd**.
   - **Slope “Plays Like”**: `d_h = d·cos θ`, `Δh = d·sin θ`, plays-like = `d_h + Δh·1.0` uphill / `d_h + Δh·0.7` downhill (labelled “estimate”); pitch from the accelerometer at capture `pitch = atan2(−az, ay)` (+ = uphill, clamped ±20°); live slope readout in the camera HUD; slider ±15° in 0.5° steps + on/off switch for uploaded photos.
3. **Auto camera focal length / FOV**
   - Android: `Camera2CameraInfo` → `SENSOR_INFO_PHYSICAL_SIZE` + `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` → `vfovFromFocal(max(w,h), focal)` in `CameraScreen.kt`; uploads: `ExifInterface` → `FocalLengthIn35mmFilm` (preferred) or `FocalLength` → `ExifFov.kt`.
   - Manual lens override chips `0.5× / 1× / 2× / 3× / 5×` (zoom scales the 1× FOV via `vfovForZoom`) + **custom 35mm-equivalent focal length** (8–300 mm → `vfovFromFocal35`). Landscape photos use the 4:3 short-axis FOV (`verticalVfovForImage`).
4. **Precision marker placement** (`MarkerScreen.kt`)
   - Pinch-to-zoom (1–10×) + pan image viewer with draggable `TOP` (gold) and `BASE` (red) pins; tap to place TOP then BASE.
   - **Floating zoom loupe** (2.5× extra magnification, 62 dp radius, clipped circle) anchored above the active pin — never under the thumb — with crosshair on the exact pin pixel; shown while dragging and for 1.6 s after a nudge.
   - **1-pixel D-pad** (`↑ ← → ↓` with a `TOP`/`BASE` toggle in the center) nudging the active pin by 1 pixel of the stored photo.
5. **1-tap calibration wizard + editable golf bag + club suggestion**
   - `CalibrationDialog`: known distance (default 100 yd / 91 m, 10–400), lens chips → take/upload a shot → `Save Calibration` stores `known / raw` per lens in `SharedPreferences` (`settings_v1` → `calibration`).
   - `BagDialog`: 13 clubs Driver → LW (230 → 60 yd, stored in yards, edited in yds or m), reset to defaults; `Logic.suggestClubs` shows the nearest two clubs (e.g. `PW / 9i`) for the plays-like distance (or straight when slope is off).
6. **Estimate log + units + bilingual + honest disclaimer**
   - Log with photo thumbnail, date/time, range, straight, plays-like, lens + FOV, club; delete with a 6-second Undo bar; persisted as `log_v1` JSON; photos in `filesDir/photos`.
   - Instant `yds ↔ m` and `EN | KO` pills in the home top bar (every label through `LocalStrings`, `key(lang)`, `LocaleList(locale)` — **zero `stringResource()`**; `enableSplit = false` keeps both languages in the base module).
   - Disclaimer: *“Photo estimates are approximate and not tournament-legal — a laser rangefinder measures straight-line distance directly. Slope (“Plays Like”) is a rough estimate only.”*

## Project layout

```
pinrange-repo/
  settings.gradle.kts, build.gradle.kts, gradle.properties, gradlew, gradlew.bat, gradle/wrapper/* (Gradle 8.10.2)
  .github/workflows/build.yml          → debug APK + release AAB artifacts on push
  keystore.properties.example, .gitignore, LICENSE (proprietary © 2026 Hosung Na)
  privacy_policy.html                  → planned URL https://hosungna.github.io/app-policies/pinrange/privacy_policy.html
  play_store_listing.md                → EN + KO listing, release notes, assets, Play Console answers
  tools/logic_test.py                  → unit suite: math, uncertainty, slope, calibration, clubs, units, strings, hygiene, iOS checks
  tools/make_icons.py                  → Pillow generator: 512 icon, 1024 iOS icon, 1024×500 feature graphic, adaptive mipmaps
  app/build.gradle.kts                 → versionCode 1, versionName "1.0.0", enableSplit = false, abiFilters arm64-v8a + armeabi-v7a, R8 minify + resource shrink
  app/src/main/AndroidManifest.xml     → CAMERA (camera feature not required), INTERNET, ACCESS_NETWORK_STATE, AdMob APPLICATION_ID placeholder
  app/src/main/java/com/hosungna/pinrange/
      MainActivity.kt                  → root state + persistence, LocalizedContent, HomeScreen (top bar, hero, how-it-works, settings, log, undo), BagDialog, CalibrationDialog, BannerAdView
      MarkerScreen.kt                  → marker placement (zoom/pan/pinch, pins, loupe, 1 px D-pad, lens chips, result card, slope slider, flag height), FlagHeightDialog, CustomFocalDialog
      CameraScreen.kt                  → CameraX preview + gold HUD reticle, live accelerometer pitch, Camera2 FOV auto-detect, shutter → (bitmap, baseVfov, pitch)
      ExifFov.kt                       → EXIF focal length / orientation → FOV (uploads)
      Logic.kt                         → all math + formatting + org.json settings/log persistence
      Models.kt                        → Lang, Units, BagClub, LensChoice, AppSettings, Shot, CalibRequest, LogEntry, MarkerOutcome, Notice
      PhotoStore.kt                    → private photo storage (filesDir/photos, 1600 px JPEG), thumbnails, rotation
      Theme.kt                         → Masters Emerald & Gold palette + PinRangeTheme
  app/src/main/res/values/strings.xml      (English default)
  app/src/main/res/values-ko/strings.xml   (Korean, same keys)
  app/src/main/res/values/ic_launcher_background.xml  (#FF0D3326)
  app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml, ic_launcher_round.xml
  app/src/main/res/mipmap-{mdpi..xxxhdpi}/ic_launcher.png, ic_launcher_round.png, ic_launcher_foreground.png
```

## AdMob — live IDs (`hosungna.cpa@gmail.com` / publisher `pub-2947983745736162`)

- Android app **PinRange** — App ID `ca-app-pub-2947983745736162~1326217891` in `app/src/main/AndroidManifest.xml` (`com.google.android.gms.ads.APPLICATION_ID`).
- Banner **PinRange Banner** — `ca-app-pub-2947983745736162/3284710554` in `MainActivity.kt` (`ADMOB_BANNER_UNIT_ID`).
- iOS equivalents live in `pinrange-ios-repo/PinRange/Ads.swift` + `Info.plist`: app `ca-app-pub-2947983745736162~8345465549`, banner `ca-app-pub-2947983745736162/6093184213`.

## Tests & local build verification (2026-12-30)

- `python3 tools/logic_test.py` → **297 passed, 0 failed** — FOV/focal math, pinhole distance, honest uncertainty range (tap px, FOV %, past-120-yd widening, calibration tightening), slope/plays-like + accelerometer & gravity pitch, calibration factor, club suggestion, unit conversions & formatting, settings/log JSON shape, EN↔KO string parity (95+ keys), Android hygiene, iOS hygiene (Info.plist, 50 SKAdNetworkItems, codemagic, project.yml, valid `project.pbxproj` — 45 object IDs all defined, scheme target match, `Strings.swift` parity, **tree-sitter Swift: 0 syntax errors** across all 12 files), and deliverable assets.
- The compiled Kotlin `Logic` class from the debug build was exercised on the JVM with a small Java harness: **39 passed, 0 failed** — identical results to the Python mirror (e.g. `rawDistanceM(53px, 4000, 70°, 2.13 m) = 125.53 yd`; range ≈ −6.8% / +8.2% uncalibrated, tighter when calibrated; `playsLikeM(100 m, +10°) = 115.84 m`; `suggestClubs(118 yd)` = `[PW, 9i]`; `flagHeightText(2.1336 m, YD)` = `7.0 ft`).
- Local build environment: **Temurin JDK 17.0.21.1+2** (`/workspace/.toolchain/jdk-17.0.21.1+2`) and **Android SDK 36** (`/workspace/.android-sdk`, build-tools 36.0.0).
- `./gradlew --no-daemon -Dorg.gradle.jvmargs="-Xmx1024m -XX:MaxMetaspaceSize=384m -Dfile.encoding=UTF-8" -Dorg.gradle.workers.max=1 assembleDebug` → **BUILD SUCCESSFUL** (no Kotlin errors, no warnings); APK copied to `downloads/PinRange-v1.0.0-debug-local.apk` (package `com.hosungna.pinrange.debug`, versionName 1.0.0, targetSdk 36, 16.1 MB debug; `aapt2 badging` confirmed versionName/versionCode 1, targetSdk 36, CAMERA/INTERNET permissions).
- `bundleRelease` (R8 minify + resource shrink) was not run locally (the caloriecalc experience was that R8 exceeds this container's memory); the GitHub Actions workflow builds `bundleRelease` on every push — check that run before uploading.
- No Swift compiler is available in this Linux workspace, so iOS compilation is first exercised by Codemagic `ios-simulator-build`.

## Release signing

- Upload keystore: `downloads/pinrange-upload.p12` (PKCS#12, alias **`pinrange`**, RSA 2048, SHA256withRSA, valid ~27 years), password generated randomly and stored only in the vault as **`PINRANGE_KEYSTORE_PASSWORD`**; a base64 backup of the file is stored as **`PINRANGE_KEYSTORE_BASE64`**.
- For a signed local build, copy `keystore.properties.example` → `keystore.properties` (git-ignored) and fill in storeFile / storePassword / keyAlias=pinrange / keyPassword.

## Next steps once the browser is free

1. AdMob: create Android app `com.hosungna.pinrange` + banner unit (and the iOS app + banner unit) under `hosungna.cpa@gmail.com`; replace the 5 placeholder locations in the table above.
2. Push `pinrange-repo/` → GitHub `hosungna/PinRange` (new public repo, proprietary LICENSE) and `pinrange-ios-repo/` → `hosungna/PinRange-iOS`; confirm the GitHub Actions `Build Android App` run produces `PinRange-debug-apk` + `PinRange-release-aab`.
3. Copy `privacy_policy.html` to `hosungna/app-policies` at `pinrange/privacy_policy.html`.
4. Play Console: create app (name from `play_store_listing.md`, en-US + ko-KR), upload icon/feature graphic + phone screenshots (to capture from the debug APK), Data safety, then Internal testing → Closed testing → Production.
5. iOS: create the App Store Connect record (`com.hosungna.pinrange`), put its Apple ID into `codemagic.yaml` (`APP_STORE_APPLE_ID`), connect the repo to Codemagic and run `ios-simulator-build` first, then `ios-release` → TestFlight.
