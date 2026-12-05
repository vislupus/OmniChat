# OmniChat — Design rules

## Direction: "quiet studio"

OmniChat is a tool for long, focused conversations with several AI models. The design keeps the
conversation in front and the machinery quiet:

* **Editorial reading surface.** Assistant replies are not boxed in bubbles; they read like a
  well-set document (platform font, 16 sp / 25 sp body, real headings, lists, code and tables).
  Only the user's own messages sit in a tinted bubble with a tight "sender" corner.
* **Provider identity, not decoration.** Each provider has one muted identity tone (OpenAI green,
  Anthropic clay, Gemini blue, custom slate). It appears as a small dot/label next to model names
  so you always know who is answering — nowhere else.
* **One accent for action.** The user-selected accent (Lagoon by default) marks primary actions,
  selection and links. Surfaces are tonal neutrals derived from the same seed.
* **The voice orb is the single expressive element.** It reacts to the real microphone or playback
  level and changes hue with the state (listening / thinking / speaking / error).

Avoided on purpose: gradients on chrome, glass/blur, nested cards, decorative icon circles in
lists, fake metrics, promotional filler.

## Tokens (single source of truth)

| Token | File | Notes |
|---|---|---|
| Color schemes (5 accents × light/dark) | `ui/theme/Color.kt` | Generated with Material Color Utilities (tonal spot, 2021 spec) from seeds; do not hand-edit single values. |
| Provider tones | `ui/theme/Color.kt` → `ExtraColors` in `Theme.kt` | Exposed via `OmniTheme.extra.forProvider(id)`. |
| Typography | `ui/theme/Theme.kt` → `omniTypography(scale)` | Platform font; app text-size setting multiplies on top of Android font scale. |
| Shapes | `Theme.kt` → `OmniShapes`, `OmniShape` | 6/10/16/24/32 dp; user bubble, composer (28 dp), code block (14 dp). |
| Spacing | `Theme.kt` → `Spacing` | 2/4/8/12/16/24/32 dp, `screenH` = 16 dp, `readingMax` = 720 dp. |
| Motion | `Theme.kt` → `Motion` | 120 ms feedback, 240–320 ms transitions, emphasized easing; all respect reduced motion. |
| Icons | `ui/icons/Lucide.kt` | 55 Lucide icons converted from official SVGs (ISC). 24 dp grid, 2 px stroke. |

`Theme.kt` intentionally combines typography, shapes, spacing and motion (each is small);
`Color.kt` stays separate because it is generated.

Seeds: Lagoon `#0E7C7B`, Ember `#C0562F`, Iris `#5B5FD6`, Moss `#55803A`, Graphite `#5E6670`
(neutral variant). Dynamic wallpaper color is optional on Android 12+; the brand palette is the
default.

## Contrast (validated for all 10 schemes)

| Pair | Required | Lowest across 10 schemes |
|---|---|---|
| onSurface on surface | 4.5:1 | 14.33:1 (Iris dark) |
| onSurfaceVariant on surface | 4.5:1 | 8.85:1 (Graphite light) |
| onPrimary on primary | 4.5:1 | 6.43:1 (Lagoon light) |
| onPrimaryContainer on primaryContainer | 4.5:1 | 7.19:1 (Moss light) |
| onSecondaryContainer on secondaryContainer | 4.5:1 | 7.23:1 (Ember light) |
| onErrorContainer on errorContainer | 4.5:1 | 7.24:1 (Ember light) |
| primary on surface (links, icons) | 3:1 | 6.13:1 (Lagoon light) |
| outline on surface (control boundaries) | 3:1 | 4.24:1 (Moss light) |

Provider chips (muted, chroma ≤ 30): dot/label tone on surface ≥ 4.5:1; on-container text ≥ 8.1:1 in both themes.
User bubbles use `secondaryContainer` (calm, low chroma), not `primaryContainer`.

## Screen hierarchy

| Screen | Primary task | Focal point |
|---|---|---|
| Chat (home) | Read and continue a conversation | Message column (max 720 dp) + floating composer |
| Drawer | Find a conversation | Search + list (pinned first), shortcuts to tools |
| Voice | Talk hands-free | Orb, phase label, last utterance and reply |
| Compare | Read 2–3 answers to one question | Stacked reply cards with provider labels |
| Image studio | Describe → generate → keep | Prompt panel; square gallery grid |
| Personas / Memory | Curate reusable context | Simple lists with explicit edit/delete buttons |
| Settings | Configure keys, voice, look, data | Sectioned rows, one decision per row |

## Components and states

* Material 3 components first (Scaffold, top app bars, drawer, ModalBottomSheet, chips, dialogs,
  snackbars). Customization happens through tokens and slots.
* Model picker: bottom sheet grouped by provider, favorites first, search, per-provider refresh,
  "use typed ID" escape hatch for brand-new models.
* Every list has an empty state; every network action has a loading state that reflects real work
  (thinking dots only until the first token, spinner only while a request runs); errors show a
  localized headline plus the provider's own message and a retry.
* Destructive actions (delete chat, delete all, clear memory, delete provider) ask for confirmation.
  Nothing relies on long-press: message actions are reachable by a tap (user bubble) or are always
  visible (assistant actions row).

## Accessibility

* Touch targets ≥ 48 dp (attachment remove badge is visually 22 dp inside a 48 dp target).
* Icon-only buttons have localized content descriptions; toggles expose state descriptions;
  streaming/thinking and errors use polite live regions; headings are marked.
* Android font scaling is preserved; the in-app text size multiplies on top of it.
* Reduced motion (app setting or system "remove animations") turns off orb wobble, dots and
  transitions.

## Visual acceptance checks (before each release)

1. Chat with long Bulgarian text, a code block, a table and citations in light and dark.
2. Composer with keyboard open, 6 attachments and 130% text scale — send button reachable.
3. Model picker with 200+ models (OpenRouter) scrolls smoothly; search works.
4. Voice screen in all phases; reduced-motion version is static.
5. Empty states: no keys, no chats, no images, no personas, empty memory.
6. Record results in `UI_REVIEW.md` with screenshots in `design/screenshots/`.
