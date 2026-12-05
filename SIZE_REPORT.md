# Size report — OmniChat

## 1.0.0 (versionCode 1)

| Item | Value |
|---|---|
| APK bytes | **NOT MEASURED** — no Android build could run in the delivery environment. `build-release.bat` prints the exact bytes and MiB and writes them to `dist/app-release.json`. |
| Build | release, R8 full mode (`proguard-android-optimize.txt`), resource shrinking, `resourceConfigurations = en, bg` |
| ABI | universal. App code is pure Kotlin; the only native code is AndroidX `libandroidx.graphics.path.so` (pulled in by Compose 1.7), shipped for every ABI. The build lists the ABIs and warns if `arm64-v8a` is missing. 16 KB page-size alignment of that library: NOT VERIFIED (not needed on the reference phone). |

### Expected contributors (to confirm with APK Analyzer)

| Contributor | Why it is there |
|---|---|
| Compose UI / foundation / material3 / animation | The UI toolkit (largest share of DEX). |
| navigation-compose, lifecycle, activity, core | Screen navigation, state, permissions, FileProvider. |
| kotlinx-coroutines | Streaming and background work. |
| App code | Providers, SQLite layer, voice, Markdown renderer, screens. |
| Resources | Two locales, vector icons/launcher icon, Lucide license text (~1 KB). |

Deliberately **not** included: Room/KSP, OkHttp/Retrofit, kotlinx.serialization, Coil, Markwon,
material-icons-extended, Firebase, any WebView engine (platform `HttpURLConnection` and `org.json`,
own Markdown renderer, 55 converted Lucide vectors).

### Budget

Set after the first measured build: record the baseline bytes here and treat > 10 % growth
without a new feature as a regression to investigate. Compare the same build type, ABI and locales.

| Version | Bytes | MiB | Δ | Notes |
|---|---|---|---|---|
| 1.0.0 (1) | — | — | — | baseline to be filled from `dist/app-release.json` |
