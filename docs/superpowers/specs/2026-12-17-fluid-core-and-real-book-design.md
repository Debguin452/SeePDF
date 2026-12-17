# SeePDF: fluid reading core and real-book mode

Date: 2026-12-17. Scope: Android app, projects 1 and 2. Project 3 (first-time tour, website) is designed separately afterwards.

## Intent and why

The reader should feel as fluid as the best document viewers and the book mode should feel like holding a real book. A reader who flips pages, zooms and scrolls should never see a snap, a flash, a blank page or an extra page turn. Every setting should do something in every mode.

## Goals

1. Scroll mode follows the finger one to one. The page counter and slider cost nothing per frame. Pages never show blank while scrolling.
2. Zoom in all three modes follows the fingers, keeps the touched point still, and sharpens quickly after the gesture.
3. Book mode shows a single page. Turning it bends the page around a fold that follows the finger while its left edge stays attached. The turned page ends as a rounded fold on the left edge and stays visible there for every turned page.
4. One drag turns at most one page. Releasing, cancelling, flicking back, catching a moving page and pressing Next or Prev mid-turn never turn an extra page.
5. A cancelled turn eases back smoothly. It never snaps.
6. Zoomed book and slide pages can be swiped to the next page once the pan reaches the page edge.
7. Paper sound is generated live from fold speed, smooth and never chunky.
8. All settings apply in all modes, live, without reloading unrelated things.

## Non-goals

Two pages side by side in portrait. Text search. Web parity. Editor and legal changes.

## Anti-goals

No invented decoration: no drawn spine, cover art or hardcover. The only things drawn at the left are the real rounded folds of turned pages. Do not add libraries.

## Constraints

minSdk 29, no new dependencies, one PdfRenderer per file used from one worker thread, builds run only on GitHub Actions. Compile checks run here against the Android API jar, and there is no emulator. Pure logic must therefore sit in plain functions that can be tested here.

## Approaches

Fold look. (a) Flat reflection fold, as built now: reads as a loose sheet and detaches from the left. (b) Full 3D leaf rotation about the spine: very real, but it needs a landing page on the left, which portrait does not have. (c) Cylinder roll with the left edge pinned and the roll axis following the finger, ending as a rounded fold at the left. Chosen: (c). It keeps the page attached and puts the turned page's round part on the left, as requested.

Layout. A single page with the real fold on the left, chosen over two pages in portrait because Bengali text would shrink to half width.

## Decisions

Position model. One continuous page position drives every mode and the page counter. Keep it. Add a drag range: a drag starts from the page interval it begins in, and the position is clamped to that interval until release. Release resolves only to the interval's two ends.

Pure functions, tested here: clampDrag, resolveRelease (flick direction relative to the interval, not to the rounded page), nextTarget and prevTarget for buttons and volume keys, rubber-band at the ends.

Cancel and settle. Duration comes from remaining distance (320 to 460 ms), never from the last finger speed alone. Ease in and out with at most 1.5 percent overshoot, clamped inside the interval so the under page cannot flash.

Real fold geometry. A cylinder roll mesh in a frame rotated to the fold line. The roll radius shrinks as the page turns, until the page is a narrow rolled strip at the left edge. Shading comes from the surface angle. Turned pages at rest show as up to five rounded strips on the left, none on the cover. The remaining pages show as a thin stack on the right, none on the last page. The left margin grows with the number of strips.

Scroll mode. Page counter and slider update only when the page changes. Rendering uses a cancellable, prioritised queue: visible pages first, then neighbours, with stale requests dropped. A tiny preview of every page is kept so a page is never blank. A floating page pill shows while scrolling, like the reference viewer.

Zoom. The gesture changes only a matrix. Sharp rendering follows after 90 ms at 1.25 times headroom. Pan and fling are clamped with edge resistance. Double tap animates. When a zoomed pan reaches the left or right page edge, further horizontal drag turns the page.

Settings. Each setting is one of three kinds: paint-only (page colours, background), layout (zoom fit, spacing, maximum and double-tap zoom, quality) or none (screen awake, orientation, page number). Paint-only changes only repaint. Layout changes relayout in place and keep position. The book view is updated in place and rebuilt only when the file changes. Volume keys turn the page with the normal animation in book and slide modes.

Sound. A streaming synthesiser on its own thread. Noise is band-limited and its level follows fold speed with a fast rise and slow fall. Crackle density follows speed. Completing a turn adds a soft low thud and a short swish. Cancelling plays a quiet return. Fade in and out avoid clicks. Silent ringer mode mutes it.

Performance. No allocation in drawing. The page counter text changes once per page. Target 60 frames per second on a mid-range phone.

## Left to the builder

Mesh resolution, exact easing constants, strip widths, queue sizes and the synthesiser filter constants, within the decisions above.

## My calls, for checking

1. Zoom resets to fit when the page changes.
2. Strips are at most five, shaded cylinders, no texture.
3. A silent ringer mutes paper sound.
4. The scroll page pill replaces nothing; the right slider stays.
5. The floating up and down page buttons in the reference are not added.
