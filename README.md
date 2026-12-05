# OmniChat

One Android app for chatting and talking with **OpenAI, Anthropic Claude and Google Gemini**
models, plus any **OpenAI-compatible** service (OpenRouter, DeepSeek, xAI, Mistral, Groq) or a
**local server** (Ollama, LM Studio). You bring your own API keys; there is no server, account
or subscription in between.

- **Any model, per chat.** Model lists are loaded live from each provider. Star up to 10
  favorites and the picker opens on them.
- **Voice.** Dictation, read-aloud and a hands-free voice conversation, with the phone's free
  speech engine or cloud voices (OpenAI / Gemini).
- **Private.** Chats, memory and settings stay on the phone; API keys are encrypted with the
  Android Keystore. No analytics, no ads.
- **Two languages:** English and Bulgarian. **Android 8.0 or newer.**

| | |
|---|---|
| Application ID | `com.vislupus.omnichat` (debug builds: `com.vislupus.omnichat.debug`) |
| Version | 1.1.0 (versionCode 2) — see [`CHANGELOG.md`](CHANGELOG.md) |
| Android | 8.0 (API 26) and later; compileSdk / targetSdk 35 |
| UI | Kotlin, Jetpack Compose, Material 3; light/dark, 5 accents, dynamic color |
| Toolchain | Gradle 8.11.1, Android Gradle Plugin 8.7.3, Kotlin 2.1.20, JDK 21 to run Gradle, JVM 17 bytecode |

## Download and install

1. Download the APK from the [latest release](https://github.com/vislupus/OmniChat/releases/latest).
2. Open it on the phone. Android asks once to allow installs from your browser or file manager;
   allow it, then tap Install.
3. Later versions from this repository's releases install over the old one and keep your chats
   (they are all signed with the same key). The release notes list the SHA-256 of the APK and of
   its signing certificate.

## First launch

1. Open the menu → Settings → **Providers and API keys**, paste a key (OpenAI / Anthropic /
   Gemini) and tap **Save and load models**. The screen links to each provider's key page.
2. Tap the model name at the top of the chat and pick a model. The first one you pick becomes
   the default.
3. Optional: Settings → Voice (cloud recognition and voices); Memory → "Use memory".

API usage is billed by each provider to your own account.

For a local Ollama / LM Studio server: Providers → *Add OpenAI-compatible provider* → preset →
replace `192.168.1.10` with your computer's LAN IP. Plain `http://` is accepted only for private
network addresses.

## Features

- **Chat** with streaming Markdown replies (headings, lists, tables, code blocks with copy), stop,
  regenerate (also with another model), edit-and-resend, copy, delete. Under every reply:
  input tokens, output tokens and the time the answer took.
- **Thinking level** per chat: Auto, Minimal, Low, Medium, High, Maximum. Mapped to each
  provider's reasoning setting; if a model does not support a level, the app steps down
  automatically.
- **Voice conversation** screen (listen → reply → speak → listen) with a transcript that labels
  every line with "You" or the model / persona.
- **Images and files:** photos (gallery or camera), PDFs and text / code files.
- **Web search** with source links (OpenAI, Anthropic and Gemini built-in search tools).
- **Compare models:** one question to 2–3 models, answers shown together; each model keeps its
  own thread.
- **Image studio:** OpenAI image models and Gemini "Nano Banana" models, with an optional
  reference image; share or save the results.
- **Personas:** saved roles with instructions, preferred model, temperature and web search. Persona
  chats show the persona's avatar and name on every reply and in the chat list.
- **Memory ("about me")**, optional and local: facts you add, "Remember this" on any message, or
  learned automatically after replies. Every fact can be seen, edited and deleted.
- Chats are searchable and pinnable, with JSON export / import.

## Privacy

Nothing is sent anywhere except the requests you trigger to the provider you selected (chat,
transcription, speech, images, model lists). No analytics, ads or accounts. When memory is on,
the saved facts are included in the system prompt of each chat that uses memory; automatic
learning sends the last exchange to the selected model once more.

| Data | Where it lives | Backup |
|---|---|---|
| Chats, messages, personas, memory, model lists | App-private SQLite database | Settings → Export (JSON) |
| Attachments, generated images | App-private files | Share / save individually (not in the JSON export) |
| API keys | Android Keystore-encrypted preferences | Never exported; re-enter them on a new phone |
| Settings | App-private preferences | — |

Android cloud backup and device-to-device transfer are disabled on purpose. Uninstalling the app
or "Clear storage" deletes everything, so export first.

## Permissions

| Permission | Why |
|---|---|
| Internet | Requests to the AI providers you configured |
| Microphone | Dictation and voice conversation; asked for only when you first use them |

Photos from the camera are taken with the phone's camera app, so OmniChat needs no camera
permission.

## Building from source (Windows 11)

1. Install [Android Studio](https://developer.android.com/studio) once and let its setup wizard
   install the SDK (Android 15.0 / API 35 and Build-Tools). It also provides the JDK 21 the build
   uses.
2. Clone this repository (an ASCII-only path such as `C:\Projects\OmniChat` is safest) and
   double-click **`build-release.bat`**.

The first run downloads Gradle and the libraries, runs the unit tests and lint, builds the
optimized signed APK, verifies its signature and package, and publishes it to
`dist\app-release.apk` (plus `.sha256` and `app-release.json`; `dist\archive\` keeps every
version). Logs are in `.build-local\logs\`.

| Switch | Effect |
|---|---|
| `build-release.bat /install` | Also installs the APK on the connected phone (`adb install -r`, keeps data) |
| `build-release.bat /dev` | Debug build, install and launch |
| `/nopause` | Do not wait for a key press at the end |

### Signing

The release key lives in the git-ignored `signing\` folder (see [`signing/README.md`](signing/README.md)).
Only `bootstrap.ps1`, `README.md`, `signing-state.json` and the public certificate are in the
repository. `build-config.json` records the public fingerprint of the key.

- **The owner's key is not in this repository.** A fresh clone refuses to create a new release
  key while a fingerprint is recorded, so an official update can never be signed by accident
  with a different key.
- **To build your own copy:** replace `com.vislupus.omnichat` with your own application ID in
  `app/build.gradle.kts`, `build-config.json` and `signing/signing-state.json`; in `signing/signing-state.json` set
  `"release": { "state": "unused" }`; in `build-config.json` set `signingGuard.state` to
  `"uninitialized"` and `certSha256`, `alias`, `initializedUtc` to `null`. The next build creates
  your own key. Back up your `signing` folder: without it you cannot ship updates.

### Development

- Open the folder in Android Studio. Run `build-release.bat` once first: it creates the
  project-local debug key; the build deliberately refuses to use the global `~/.android` keystore.
- Unit tests: `gradlew :app:testDebugUnitTest` (SSE parser, provider codecs, thinking mapping,
  Markdown, voice activity detection, prompts). Instrumented database tests (including the
  upgrade from database v1): `gradlew :app:connectedDebugAndroidTest` on a test device.
- Settings that can be changed without rebuilding, and the build-time defaults, are listed in
  [`CONFIG.md`](CONFIG.md); design tokens and rules in [`DESIGN_RULES.md`](DESIGN_RULES.md).

### Troubleshooting

| Message | What to do |
|---|---|
| No compatible JDK found | Install Android Studio (JDK 21 is in its `jbr` folder). |
| SDK Platform 35 missing / licenses not accepted | Android Studio → SDK Manager → install Android 15.0 (API 35). |
| Signing folder missing / uninitialized but identity recorded | Copy your backed-up `signing` folder into the project root (or follow "To build your own copy"). |
| Non-ASCII project path warning | Move the project to an ASCII-only path if the build fails. |
| Gradle failed | Read the end of the log in `.build-local\logs`; `dist\` keeps the previous good APK. |

## How it talks to the providers

| Provider | API |
|---|---|
| OpenAI | Responses API (streaming, `web_search` tool, `reasoning.effort`) |
| Anthropic | Messages API (`anthropic-version: 2023-06-01`, streaming, `web_search` tool, adaptive thinking with `output_config.effort`; `budget_tokens` on Claude 4.5 and older) |
| Google Gemini | `streamGenerateContent` (Google Search grounding, `thinkingLevel` on Gemini 3+, `thinkingBudget` on 2.x); speech and image generation try the Interactions API first |
| OpenAI-compatible | `/chat/completions` (`reasoning_effort` when a thinking level is chosen) |

Chat model IDs are never hard-coded: lists come from each provider's `/models` endpoint, and a
typed model ID can be used for brand-new models. When a provider rejects an optional parameter
(temperature or thinking level), the request is retried without it instead of failing.

OpenAI has announced that its `/v1/audio/speech` models (including `gpt-4o-mini-tts`) shut down
on 2027-01-06, so the default cloud voice is Gemini.

## Project layout

| Path | Contents |
|---|---|
| `app/src/main/java/com/vislupus/omnichat/llm` | Provider codecs, thinking mapping, model classification |
| `…/net` | `HttpURLConnection` client and SSE parser |
| `…/data` | SQLite database, repositories, settings, Keystore-encrypted key vault, backup |
| `…/domain` | Chat service and the background generation manager |
| `…/voice` | Speech input / output (phone and cloud), voice activity detection |
| `…/ui` | Compose screens: chat, voice, compare, images, personas, memory, settings |
| `scripts/`, `signing/`, `build-release.bat` | Windows build, verification and signing |

## Known limitations

- Attachments and generated images are not included in the JSON export.
- Cloud voices and transcription need an OpenAI or Gemini key; the phone's own speech engine
  depends on the languages installed on the phone.
- Which thinking levels, tools and file types work depends on each model; unsupported options are
  dropped automatically or reported as an error.

## License

[MIT](LICENSE) © 2026 Nikola Bozhinov. Third-party components and icons:
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
"# OmniChat" 
