# Fluid Core Implementation Plan (release 1.3.0)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Scroll, zoom and page turning that follow the finger, never turn an extra page, never snap, with working settings in every mode and a page slider like the reference viewer.

**Architecture:** BookView keeps its single continuous page position. A new pure PagerMath object decides drag limits, release targets, button targets and settle time, so it is tested without a device. Scroll mode stops per-frame UI work and drops stale render requests. Settings are classified as paint-only, layout or none and applied live.

**Tech Stack:** Kotlin, Android framework views, PdfRenderer, no new libraries. Compile checks run with kotlinc against the Android API jar.

**Spec:** `docs/superpowers/specs/2026-12-17-fluid-core-and-real-book-design.md` (release 1 covers goals 1, 2, 4, 5, 6 and 8. Goals 3 and 7, the tour and the website are release 2.)

## Global Constraints

- minSdk 29, no new dependencies, one PdfRenderer per file used from one worker thread.
- A drag turns at most one page. A cancelled turn eases back over 320 to 460 ms, never faster, with no overshoot past its interval.
- Zoom resets to fit when the page changes.
- No inline comments in code. Full files in the delivered zip.

## Review Focus

- Catch a half-turned page and flick the opposite way: it returns, no extra page opens (Task 1 test).
- Next or Prev pressed mid-turn finishes or reverses the turn, never skips (Task 1 test).
- Drag backward on the first page or forward on the last: nothing moves, no crash (Task 1 test).
- A one-page file and a zero-size view: no crash, no division by zero (Task 2 step 5).
- Rotation mid-drag: position and zoom kept, nothing reloaded (Task 5 step 4).

---

### Task 1: PagerMath

**Files:**
- Create: `android/app/src/main/java/io/github/debguin452/seepdf/PagerMath.kt`
- Test: `android/checks/PagerMathCheck.kt` (plain `main`, run with kotlinc and java)

**Interfaces:**
- Produces: `object PagerMath { fun limits(pos: Float, last: Int): Pair<Float, Float>; fun release(pos: Float, start: Float, velocity: Float, cancelled: Boolean, last: Int): Int; fun step(pos: Float, direction: Int, last: Int): Int; fun settleMs(distance: Float): Long }`. Velocity is pages per second, positive forward.

- [ ] **Step 1:** Write the check with these assertions: `limits(3f, 9) == 2f to 4f`; `limits(3.4f, 9) == 3f to 4f`; `limits(0f, 9) == 0f to 1f`; `limits(9f, 9) == 8f to 9f`; `release(3.4f, 3f, 0f, false, 9) == 4`; `release(3.2f, 3f, 0f, false, 9) == 3`; `release(3.4f, 3f, -1.2f, false, 9) == 3`; `release(3.2f, 3f, 1.2f, false, 9) == 4`; `release(3.6f, 3.6f, -1.2f, false, 9) == 3` (caught mid-flight, flick back returns the page); `release(2.8f, 3f, 0f, true, 9) == 3`; `release(0f, 0f, -2f, false, 9) == 0`; `release(9f, 9f, 2f, false, 9) == 9`; `step(3.4f, 1, 9) == 4`; `step(3.4f, -1, 9) == 3`; `step(3f, 1, 9) == 4`; `step(3f, -1, 9) == 2`; `step(0f, -1, 9) == 0`; `step(9f, 1, 9) == 9`; `release(0f, 0f, 2f, false, 0) == 0`; `settleMs(0.1f) == 320L` and `settleMs(1f) == 460L`.
- [ ] **Step 2:** Run it: `kotlinc PagerMath.kt PagerMathCheck.kt -include-runtime -d /tmp/check.jar && java -jar /tmp/check.jar`. Expected: fails to compile before PagerMath exists.
- [ ] **Step 3:** Implement the four functions. The home page of a drag is `round(start)`. The target is home unless the pull toward the other end passes 0.35 of a page or a flick toward it exceeds 0.9 pages per second. A flick toward home always returns home. Targets stay within 0..last.
- [ ] **Step 4:** Run the check again. Expected: prints `ok` and exits 0.
- [ ] **Step 5:** Commit.

### Task 2: BookView uses PagerMath

**Files:**
- Modify: `BookView.kt`

**Interfaces:**
- Consumes: Task 1 functions.
- Produces: `BookView.flip(direction: Int)` finishes or reverses a moving turn, `BookView.restyle(backdrop: Int, filter: ColorFilter?)`, `var maxZoom: Float`, `var doubleTapZoom: Float` (both consumed by Task 5).

- [ ] **Step 1:** On drag start store the limits from `PagerMath.limits` and clamp every drag position to them.
- [ ] **Step 2:** On release call `PagerMath.release` and `glide` to its target. `flip` calls `PagerMath.step`.
- [ ] **Step 3:** `glide` duration is `PagerMath.settleMs(distance)`, eased with an ease-out path interpolator, without velocity-derived shortening.
- [ ] **Step 4:** Replace the fixed zoom limits with `maxZoom` and the double-tap target with `doubleTapZoom`. Add `restyle`.
- [ ] **Step 5:** Guard count 1 and zero-size views. Run the kotlinc compile. Expected: no errors.
- [ ] **Step 6:** Commit.

### Task 3: Scroll responsiveness

**Files:**
- Modify: `PdfView.kt`, `MainActivity.kt`

- [ ] **Step 1:** `PdfView.changed` reports a page only when it differs from the last reported page. `MainActivity.pageChanged` changes the indicator text and slider only when the page differs.
- [ ] **Step 2:** `PdfView.request` skips work for pages no longer within one page of the visible range when the worker reaches them, and releases their pending mark.
- [ ] **Step 3:** Keep a small preview bitmap for each rendered page (one eighth width) and draw it, stretched, while the full bitmap is missing.
- [ ] **Step 4:** In `PdfView`, change the sharp-detail debounce to 90 ms and render the detail at 1.25 times the current zoom. Pinch and double tap change only the view matrix until then.
- [ ] **Step 5:** Compile. Expected: no errors. Commit.

### Task 4: Page slider like the reference

**Files:**
- Modify: `Scrubber.kt`

- [ ] **Step 1:** Draw the handle as a dark rounded pill attached to the right edge with up and down chevrons and no track line. Fade it to 30 percent when idle.
- [ ] **Step 2:** While dragging, and for 900 ms after the page changes, draw a dark pill with white `page / total` text just left of the handle at the same height.
- [ ] **Step 3:** Compile. Expected: no errors. Commit.

### Task 5: Settings applied live

**Files:**
- Modify: `MainActivity.kt`, `PdfView.kt`

- [ ] **Step 1:** Add `PdfView.restyle()` that only recolours and repaints.
- [ ] **Step 2:** In the settings handler: theme recreates; mode and sound rebuild the book view; page colours and background call both `restyle` methods; zoom, spacing, quality, maximum and double-tap zoom apply to the scroll view (`refresh`) and set `maxZoom` and `doubleTapZoom` on the book; everything else only reapplies window settings and the page indicator.
- [ ] **Step 3:** Volume keys call `BookView.flip` when a book view is showing.
- [ ] **Step 4:** Rotating the device keeps position and zoom. Compile. Expected: no errors. Commit.

### Task 6: Swipe to the next page while zoomed

**Files:**
- Modify: `BookView.kt`

- [ ] **Step 1:** When panning is at the left or right page edge and the finger keeps moving outward past a slop of 24 dp, reset zoom to fit and continue the drag as a page drag from the current page.
- [ ] **Step 2:** Compile. Expected: no errors. Commit.

### Task 7: Version and release notes

**Files:**
- Modify: `android/app/build.gradle.kts`, `package.json`, `CHANGELOG.md`

- [ ] **Step 1:** Set the version to 1.3.0 and add the changelog entry. Build the full zip. Expected: compiles with no errors.

---

Release 2 (separate plan): real fold geometry with rounded strips on the left, live paper sound, first-time tour, website.
