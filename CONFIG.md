# OmniChat — Configuration map

Runtime precedence: **valid user preference → project default → safe fallback.**
User preferences are stored app-privately (excluded from cloud backup) and survive updates.

## Changeable in the app (no rebuild)

| Setting | Where in the app | Stored in | Default (source) |
|---|---|---|---|
| API keys (OpenAI, Anthropic, Gemini, custom) | Settings → Providers and API keys | `KeyVault` (Android Keystore, AES-256-GCM) | none |
| OpenAI-compatible providers (name, base URL) | Settings → Providers → Add | SQLite `custom_providers` | presets in `ui/settings/SettingsViewModels.kt` |
| Favorite / manual model IDs (max 10 favorites) | Model picker (star), provider page | SQLite `model_cache` | fetched lists; limit `AppConfig.MAX_FAVORITE_MODELS` |
| Default model | Settings → Default model (or first pick) | `settings` prefs | first available model |
| Model per chat, system prompt, temperature, web search, memory on/off | Chat top bar ▸ menu, composer globe | SQLite `conversations` | from persona / provider default |
| Thinking level per chat (Auto…Maximum) | Composer lightbulb | SQLite `conversations.thinking`; last choice in prefs `defaultThinking` | Auto (model default) |
| Anthropic max reply tokens | Settings | prefs | 8192 (`AppConfig.DEFAULT_ANTHROPIC_MAX_TOKENS`) |
| Show token usage | Settings | prefs | on |
| Memory: use / learn automatically / learning model | Memory screen | prefs + SQLite `memories` | off / on / same as chat |
| Speech recognition engine + model | Settings → Voice | prefs | phone; `gpt-transcribe`, `gemini-flash-latest` |
| Read-aloud engine, model, voice | Settings → Voice | prefs | phone; Gemini `gemini-3.8-flash-tts` / `Kore`; OpenAI `gpt-4o-mini-tts` / `marin` |
| Speech language, speaking rate, end-of-turn pause, hands-free | Settings → Voice | prefs | app language, ×1.0, 1.5 s, on |
| Image models | Image studio → model chip | prefs | `gpt-image-2`, `gemini-nano-banana-2.1` |
| Theme, accent, wallpaper colors, text size, reduce motion | Settings → Appearance | prefs | system, Lagoon, off, 100 %, off |
| Language (English / Български / system) | Settings → Language | Android 13+: system per-app language; older: prefs | system |
| Personas | Personas screen | SQLite `personas` | 4 seeded on first run (in the UI language) |

"Reset settings" restores appearance/voice/chat options only; chats, keys, personas and memory stay.

## Build-time defaults and limits (rebuild required)

| What | File |
|---|---|
| Endpoints, API version, timeouts, history window, attachment limits, voice/image defaults, memory limits, text-scale range | `app/src/main/java/com/vislupus/omnichat/config/AppConfig.kt` |
| Colors (regenerate from seeds), typography, shapes, spacing, motion | `ui/theme/Color.kt`, `ui/theme/Theme.kt` (see `DESIGN_RULES.md`) |
| UI text (English / Bulgarian) | `app/src/main/res/values/strings.xml`, `values-bg/strings.xml` |
| App version | `app/version.properties` (`versionCode` must increase for every distributed build) |
| App ID, SDK levels, dependencies | `app/build.gradle.kts`, `gradle/libs.versions.toml` (pinned) |
| Build policy, expected toolchain, verification tasks | `build-config.json` (non-secret; `signingGuard` is written automatically) |
| Launcher icon | `res/drawable/ic_launcher_foreground.xml`, `res/values/colors.xml` |

## Never put in tracked config

API keys, keystore passwords, absolute machine paths. Machine paths are generated into
`local.properties` and `.build-local/machine.json` (both git-ignored); signing secrets live only in
`signing/` (see `signing/README.md`).
