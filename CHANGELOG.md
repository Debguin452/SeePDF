# Changelog

## 1.3.0

- Book mode: restored the 1.2.2 fold that follows the finger; the flap is clipped at the spine so it no longer flies off the page
- Bottom bar removed; the page number sits under the title
- Page slider appears only while you scroll or turn pages, hides while zoomed, and only the handle can be dragged
- Dragging the slider scrolls smoothly in scroll mode and flips pages with the real animation in slide and book modes
- Page spacing and render quality now apply in slide and book modes

- Page turns follow tested rules: one page per drag, no extra page after a cancel, back flick or Next or Prev mid-turn
- Cancelled turns ease back over a fixed time instead of snapping
- Scroll mode no longer updates the page counter on every finger move, drops stale page renders and shows a small preview instead of blank pages
- New page slider: dark handle on the right edge with a page pill
- Toolbars hide while you scroll or zoom and return at 1x
- Settings apply live in every mode, and unrelated settings no longer reload the page
- Zoomed book and slide pages swipe on at the page edge
- Search finds pages containing text (text-based PDFs)
- Fixed the page slider: the handle and page number now follow your finger, and stale renders no longer hang book mode
- Update check against the SeePDF update API (Cloudflare Pages Functions), optional and off with one setting; privacy policy updated
- Book edges follow the page colours; turned pages show rounded edges on the left
- Removed layout shifts from hiding bars and a fade on theme change
- Real fold: the page stays attached and rolls into the left edge; live paper sound that follows fold speed and mutes in silent mode
- First-time tour in the app and on the website; website explains itself; stricter security headers
- Auto-crop rebuilt: finds the page, straightens perspective

## 1.2.2

- Book and slide modes rebuilt on one continuous page position: no flashes on cancelled turns, mid-flight catches, or fast taps
- Slide mode tracks the finger 1:1 and settles with flick speed
- Page sound volume and pitch follow flick speed

## 1.2.1

- Book mode follows the theme, background and page colours of the other modes
- Page edge stack only on the right, never on the cover, and none in slide mode
- Smoother slide and zoom: finger-anchored zoom, animated zoom, cheaper shadows
- Prev and next buttons animate the page turn
- Camera scans auto-crop to the document; crop toggle per page

## 1.2

- Book mode: the fold follows your finger from either corner, with a lifted flap, paper back and cast shadows
- Flick speed and spring-back settle the turn
- Fixed a build failure caused by a stale BookActivity.kt

## 1.1

- Native Android app with customisable settings
- Password-protected PDFs, image and camera to PDF, page editor, signature and filters
- Slide and book page turning with sound
- Book and slide modes inside the main viewer, with exact page sizes and zoom
- Fade-in page slider on the right edge
- Adjustable signature, watermark and developer intents (see API.md)
- Animated toolbars, ripples, haptics and sheets
- MIT License, third-party notices, Privacy Policy and Terms
