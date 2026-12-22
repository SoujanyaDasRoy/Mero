# Windows polish: motion, resizing, search and voice

> Written from the owner's notes after the parity work. Spec for behaviour is the phone where it has one.

**Goal:** the Windows window feels fluid at any size, searching and discovery are as good as the phone's, and voice search
understands what is said.

## 1. Motion (CSS first, no new dependency)

One vocabulary, so nothing feels bolted on: **enter** (rise 14 px and fade, 360 ms, `--ease`), **press** (scale to 0.9, 140 ms
spring back), **hover** (lift 3 px / slide 2 px, 200 ms), **change** (cross-fade 200 ms). Everything is switched off by
`prefers-reduced-motion`.

- [x] Press feedback on every icon button, chip and tab; hover lift on cards; slide on list rows.
- [x] Lists and shelves rise in, staggered by `sibling-index()` (capped at 12 so a long list does not wait).
- [x] Now Playing rises from the player bar instead of fading in.
- [x] Liking pops the heart.
- [ ] Cover cross-fades when the song changes (Cover key + overlap).
- [ ] Play button morphs play/pause (icon swap with a 120 ms scale).
- [ ] Queue reorder: rows slide into place (`layout` animation from motion).
- [ ] Shared-element move of the cover from the bar to Now Playing (`layoutId`), if it can be done without a re-mount flicker.

## 2. Resizing (minimum window 760 × 560)

- [x] The Now panel floats over the page below 1200 px, so it starts folded there and returns to the saved choice when the
  window widens; it never sits above Now Playing.
- [x] The rail sidebar loses its scrollbars and the empty-playlist note.
- [x] Settings tabs stay on one row (icons only except the open tab) below 640 px of content.
- [x] Player bar gives up its extras in order (volume slider, output, expand, then shuffle/repeat) and keeps transport + display.
- [ ] Screenshot every page at 760, 1000, 1280 and 1920 and fix what breaks (Library, Friends, Equalizer, Settings, Artist).
- [ ] 125% and 150% Windows scaling (the effective width is 608 and 506 CSS px at the minimum window): raise the minimum
  window to 900 × 600 or add a one-column Now Playing under 700 px. Decide by looking at both.

## 3. Search and discovery

Today: search-as-you-type, infinite results, start page (recent, your artists, browse), podcasts.

- [ ] Come back to where you were: keep the scroll position of a results page in the history entry (the phone keeps the
  whole screen). The results themselves are already kept.
- [ ] Typo tolerance: ask again with the search engine's own "did you mean", show it as "Showing results for …".
- [ ] Top result: the best match (song, artist or album) as one large card above the lists, with Play.
- [ ] Discovery on Home: "Because you played X" shelves from the recommender, new releases from the artists played most,
  and a daily mix per mood, each hidden until there is enough history.
- [ ] Playlists to find: search "playlist" kind shows the owner and the song count; open without saving.

## 4. Voice search (needs the owner's decision)

Now: Windows' online speech recognizer with the web-search topic. It is fast and needs nothing downloaded, but it is built for
sentences, mishears song and artist names, and does poorly on Hindi and mixed-language titles.

Options, best first:
1. **Whisper on this PC** (whisper.cpp, `base` multilingual about 140 MB or `small` about 460 MB). Understands names and Hindi
   far better and works offline. Costs a one-time model download, so it needs the owner's yes, and about 1 s to transcribe
   a 5 s phrase on a normal CPU. Names are then matched against the search results ("did you mean the artist …").
2. Keep Windows' recognizer and add a **phrase list** of the person's own artists and songs so it prefers them.
3. Both: Windows' words appear live, Whisper replaces them when the person stops.

Decision wanted: option 1 or 3, and which model size.
