# UI review — OmniChat 1.0.0

## Status

| Check | Result | Evidence |
|---|---|---|
| Real device / emulator screenshots | 1.0.0: owner's phone screenshots (chat, voice, drawer) reviewed; 1.1.0: **NOT RUN** | The delivery environment had no Android SDK/emulator and no access to Google Maven. `design/screenshots/` is empty on purpose (no fabricated screenshots). |
| Compose compilation | 1.0.0: **PASS** on Windows (`build-release.bat`). 1.1.0: **NOT RUN** | 1.1.0 UI changes (thinking control, favorites tab, persona tags, voice transcript, custom chat top bar) are first compiled by the next Windows build. |
| TalkBack, large text, keyboard overlap on device | **NOT RUN** | — |
| Color contrast (WCAG AA) for all 5 accents × light/dark | **PASS** | Computed from the generated tokens; table in `DESIGN_RULES.md`. |
| Provider tone contrast | **PASS** | 1.1.0 muted tones (chroma ≤ 30): dot/label ≥ 4.5:1 on surface, on-container ≥ 8.1:1, light and dark. |
| String coverage EN/BG | **PASS** | 323 strings + 4 plurals in both locales; format arguments identical per key. |
| Touch targets ≥ 48 dp (static review) | **PASS (static)** | IconButtons/rows ≥ 48 dp; attachment remove badge uses a 48 dp target. |
| Content descriptions / state descriptions (static review) | **PASS (static)** | All icon-only buttons labeled; toggles expose on/off; live regions for thinking/errors/voice phase. |
| Reduced motion paths | **PASS (static)** | Orb, dots, nav transitions and AnimatedContent all branch on `OmniTheme.reducedMotion` (app setting or system animator scale 0). |
| Markdown rendering logic | **PASS** | `MarkdownTest` (blocks, tables, unclosed fences while streaming, inline edge cases). |

## Static review notes

* Insets: `enableEdgeToEdge()`; top bars handle status bars; the composer pads with
  `ime ∪ navigationBars` once; Scaffold content padding is applied to lists (no double padding).
* Long Bulgarian labels: single-line labels use ellipsis; settings rows wrap to 2 lines.
* Streaming: the newest message is anchored at the bottom (`reverseLayout`), so growing text does
  not jump; a "scroll to latest" button appears when scrolled up.
* Empty/error/loading states exist for chats, drawer search, model lists, compare, images,
  personas, memory, providers and voice.

## To do on the reference phone (Redmi Note 8 Pro) after the first build

1. Light/dark × EN/BG screenshots: welcome, chat with code/table/citations, model picker, drawer,
   voice (all phases), compare, image studio, personas, memory, settings, provider page.
2. 130 % text scale + Android "Largest" font: composer and dialogs remain usable.
3. TalkBack pass over chat and voice screens.
4. Voice: device STT/TTS in Bulgarian (Google Speech Services), Gemini TTS, OpenAI transcription.
5. Scroll a 200-message chat and a 300-model OpenRouter list in the release build; note jank.

Record results here (PASS / FAIL / NOT RUN) with screenshots in `design/screenshots/`.
