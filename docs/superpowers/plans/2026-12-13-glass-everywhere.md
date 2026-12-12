# Glass across the app, poster colours in Now Playing

**Status:** plan, 2026-12-13 (owner request).

## What it looks like

- Behind every screen: the current song's cover, very soft, under a veil. Cards, rows, the mini player, the bottom
  bar, menus and sheets are translucent so the colour shows through. Nothing playing: a soft wash of the accent.
- Now Playing: the cover's own colours stay strong (saturated blur, the cover's main colour washed over it, a light
  dark veil only), with white text and controls, in light theme too (as Apple Music and Spotify do).
- One switch, Settings › Look › **Glass** (on by default, replaces "Glass player"). Off = today's solid look.

## How

| Piece | Change |
|---|---|
| `ui/player/Glass.kt` | `AmbientBackdrop(url)`: fallback accent gradient, veil by theme, art fetched tiny and blurred (Android 12+), saturation boost. `PlayerBackdrop(url, tint)`: the vivid version for Now Playing. |
| Theme | When glass is on, `background`/`surface` become see-through and the `surfaceContainer*` roles translucent (alpha 0.66–0.86, higher for dialogs and menus so text stays readable). Full-screen overlays (lyrics, queue) draw their own backdrop so content never shows through them. |
| Root (`MeroApp`) | The backdrop is painted edge to edge under the whole app; screens sit on top. |
| Now Playing | Drawn in a dark colour scheme over the vivid backdrop; status bar icons go light while it is open. |

## Risks and checks

- Readability: check light and dark, a very bright cover and a very dark one, on dialogs, menus and sheets.
- Performance: one blurred layer, cross-faded on song change; no per-row blur. Check scrolling Home.
- Android 9–11 has no `Modifier.blur`: the stretched tiny art is already soft there.
