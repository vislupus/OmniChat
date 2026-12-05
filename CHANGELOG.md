# Changelog

## 1.1.0 (versionCode 2) — 2026-12-03

Feedback from the first day on the phone.

* **Thinking level per chat** (lightbulb button in the composer): Auto, Minimal, Low, Medium, High,
  Maximum. Mapped per provider: OpenAI `reasoning.effort`; Claude adaptive thinking +
  `output_config.effort` (budget tokens on Claude 4.5 and older); Gemini `thinkingLevel`
  (Gemini 3+) or `thinkingBudget` (2.x); OpenAI-compatible `reasoning_effort`. If a model rejects
  a value, the app steps down automatically (e.g. max → xhigh → high → model default). The last
  choice becomes the default for new chats.
* Sampling: when a model rejects `temperature` (newest reasoning models do), the request is
  retried without it instead of failing.
* **Favorites, max 10**: the model picker opens on a "Favorites" tab with only your starred
  models; "All models" shows everything. Pickers that only choose a model no longer show stars.
* **Who said what**: every reply shows "In · Out · time" (input tokens, output tokens, time to the
  last token). The voice screen now shows a transcript with "You" and the model/persona on every
  line, plus the same usage line.
* **Personas are visible**: persona tag under the model name, persona avatar and name on every
  reply, persona avatar and name in the chat list (also in voice mode).
* Calmer colors: provider tones and user bubbles have much lower chroma.
* Memory icon fixed: the brain icon had compact SVG arc flags that Compose's parser misread
  (rendered as a broken glyph). The icon generator now normalizes path data.
* Chat top bar is now a custom bar whose height fits two lines (model + persona/title); the
  subtitle no longer overlaps the messages.
* Database v2 (forward migration): `conversations.thinking`, `messages.duration_ms`.

## 1.0.0 build fix 2 — 2026-12-02

* `LocalImage`: replaced `produceState` with `remember` + `LaunchedEffect` (lint ProduceStateDoesNotAssignValue was a false positive on the producer lambda).

## 1.0.0 build fix 1 — 2026-12-02

* `BackTopBar` no longer exposes an experimental Material 3 type, which made 7 screens fail to compile ("This material API is experimental").
* Navigation result helper wrapped in `remember` (lint safety).
* Build verification lists native-library ABIs instead of warning (Compose's graphics-path `.so` is expected).

## 1.0.0 (versionCode 1) — 2026-12-01

First version.

* Chat with OpenAI (Responses API), Anthropic (Messages API), Google Gemini and any
  OpenAI-compatible provider; live model lists, favorites, typed model IDs.
* Streaming Markdown replies, stop / regenerate (also with another model) / edit-and-resend.
* Photos (gallery, camera), PDF and text-file attachments.
* Web search with sources for OpenAI, Anthropic and Gemini.
* Voice: dictation, read-aloud, hands-free voice conversation; phone or cloud (OpenAI/Gemini)
  recognition and voices.
* Compare 2–3 models side by side.
* Image studio (OpenAI image models, Gemini Nano Banana) with reference images.
* Personas (4 seeded), optional local memory with automatic learning, full edit/delete.
* Local SQLite storage, search, pin, JSON export/import; Keystore-encrypted API keys.
* English/Bulgarian, light/dark, 5 accents, dynamic color, text size, reduced motion.
* Windows one-click signed release build with portable `signing/` folder.
