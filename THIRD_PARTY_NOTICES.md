# Third-party notices

OmniChat's own code is MIT-licensed (see `LICENSE`). The app ships the following third-party
components.

## Libraries (Apache License 2.0)

Resolved by Gradle at build time; versions are pinned in `gradle/libs.versions.toml`.

| Component | Version |
|---|---|
| Jetpack Compose (ui, foundation, animation, material3) via `androidx.compose:compose-bom` | BOM 2025.02.00 (Compose 1.7.8, Material 3 1.3.1) |
| AndroidX Core KTX, Activity Compose, Lifecycle, Navigation Compose | 1.15.0, 1.10.1, 2.8.7, 2.8.9 |
| Kotlin standard library | 2.1.20 |
| kotlinx.coroutines | 1.9.0 |

License text: https://www.apache.org/licenses/LICENSE-2.0

`org.json` is used only by the JVM unit tests (Android provides its own copy at runtime) and is
not packaged in the app.

The color schemes in `ui/theme/Color.kt` were generated once with Material Color Utilities
(Apache License 2.0); only the resulting color values are in the source, no library code.

## Lucide icons (ISC License; some icons MIT via Feather)

`app/src/main/java/com/vislupus/omnichat/ui/icons/Lucide.kt` contains vector paths converted
from Lucide (https://lucide.dev, package `lucide-static`). Icons used (56):

arrow-left, arrow-up, audio-lines, bot, brain, camera, check, chevron-down, chevron-right,
circle-x, columns-2, copy, download, drama, ellipsis-vertical, external-link, eye, eye-off,
file-text, globe, image, image-plus, info, key-round, languages, lightbulb, menu,
message-square-plus, mic, mic-off, octagon-x, palette, paperclip, pencil, phone-off, pin, pin-off,
plus, refresh-cw, rotate-ccw, search, server, settings, share-2, sparkles, square, star,
thermometer-sun, trash, triangle, type, upload, user-round, volume-2, wand-sparkles, x

Of these, the following are derived from the Feather project (MIT License, Copyright (c)
2013-present Cole Bemis): arrow-left, arrow-up, check, chevron-down, chevron-right, download,
external-link, info, plus, search, server, square, trash, triangle, type, upload, x.

The full Lucide and Feather license texts are packaged in the app as
`app/src/main/res/raw/lucide_license.txt` and shown in the app under Settings → About →
Open-source licenses.
