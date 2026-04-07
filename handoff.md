# SmartBookOCR Handoff

## Working Rule

- From this point on, every meaningful code change should be recorded in this file.
- Each update should include:
  - what changed
  - why it changed
  - how it works
  - how it was verified

## Backfilled Project State From Existing Code

This section was reconstructed after a Codex CLI restart.

Important constraint:

- The exact previous conversation log is not available in this session.
- The notes below are based on the current repository state.
- Where motivation is described, it is inferred from the implementation unless explicitly verified by code or tests.

## Existing App Structure Observed On 2026-04-06

### Summary

The project is currently an Android app built with:

- Jetpack Compose for the UI
- CameraX for in-app camera capture
- ML Kit Text Recognition for OCR

The app allows the user to:

- open the camera
- capture an image
- select an image from the gallery
- run OCR on the selected image
- compare original orientation against a 180-degree rotated version
- display the chosen image preview and OCR text result

### Verified Files

- `app/build.gradle.kts`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/com/example/smartbookocr/MainActivity.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/main/java/com/example/smartbookocr/ui/camera/CameraCaptureScreen.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/ImageBitmapHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextOrientationHelper.kt`
- `app/src/main/res/values/strings.xml`

## Existing Implementation Details

### 1. Main Compose Entry

#### What Exists

`MainActivity` renders `OcrAppScreen()` inside `SmartBookOCRTheme`.

#### How It Works

- The app entry is minimal.
- Main screen ownership is delegated to the Compose screen layer.

### 2. OCR Main Screen

#### What Exists

`OcrAppScreen` currently manages:

- preview bitmap state
- OCR text state
- status message state
- orientation message state
- processing state
- camera screen visibility state

#### How It Works

- The screen shows:
  - app title
  - guide text
  - camera button
  - gallery button
  - status card
  - optional orientation card
  - preview card
  - OCR result card
- Choosing a gallery image runs OCR immediately.
- Capturing a photo also runs OCR immediately.
- While processing, the preview and text are cleared and a progress-style message is shown.

#### Inferred Intent

The flow appears intentionally simplified so the app behaves as a single-screen OCR utility rather than a multi-step workflow.

### 3. Camera Permission And Capture Flow

#### What Exists

The app requests `android.permission.CAMERA` and opens a dedicated Compose camera screen when permission is granted.

#### How It Works

- Permission is checked before launching camera capture.
- If permission is denied, a localized status message is shown.
- `CameraCaptureScreen` uses:
  - `ProcessCameraProvider`
  - `Preview`
  - `ImageCapture`
  - `PreviewView`
- The capture mode is set to `CAPTURE_MODE_MINIMIZE_LATENCY`.
- The screen provides:
  - a close button
  - a capture button
  - a top instruction banner

#### Storage Behavior

- Captured images are currently saved under app cache:
  - `context.cacheDir/captured_images/ocr_<timestamp>.jpg`
- After capture, the file URI is passed directly into OCR.

#### Important Note

Because capture output is saved to app cache, it is usable by the app immediately but is not automatically visible as a gallery photo in the emulator gallery app.

### 4. Gallery Selection Flow

#### What Exists

Gallery image selection is implemented with `ActivityResultContracts.GetContent()`.

#### How It Works

- The app requests `image/*`
- The selected URI is passed into the OCR pipeline

#### Inferred Intent

This is the simplest Android-native way to support test images without managing storage permissions.

### 5. Bitmap Loading And Rotation

#### What Exists

`ImageBitmapHelper` provides:

- bitmap loading from a URI
- bitmap rotation by angle

#### How It Works

- Uses `ImageDecoder` on Android P and above
- Falls back to `MediaStore.Images.Media.getBitmap` on older devices
- Converts the loaded bitmap to `ARGB_8888`
- Rotates using `Matrix.postRotate()`

### 6. OCR Pipeline

#### What Exists

`TextRecognitionHelper` owns the OCR execution pipeline.

#### How It Works

- Uses ML Kit `TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)`
- Loads the original bitmap from the selected URI
- Creates a 180-degree rotated bitmap
- Runs OCR on:
  - original bitmap
  - rotated bitmap
- Scores both OCR texts with `TextOrientationHelper`
- Chooses the rotated result only when its score exceeds the original by more than `6.0`

#### Returned Result Model

`OcrComparisonResult` includes:

- `displayBitmap`
- `finalText`
- `isRotatedRecommended`
- `statusMessage`

#### User-Facing Messages

- Rotated chosen:
  - book appears upside down, rotated OCR result used
- Original chosen:
  - normal orientation judged

### 7. Orientation Scoring Baseline

#### What Existed Before The Most Recent Refinement

The scoring helper already included a non-trivial heuristic model before the latest added rules.

Verified scoring inputs:

- non-whitespace character count
- Hangul count
- ASCII English letter count
- digit count
- useful punctuation count
- suspicious character count
- language ratio
- useful character ratio
- suspicious character ratio
- word-like token count
- non-empty line count

#### Orientation Decision Rule

- `rotated.score > original.score + 6.0`

#### Inferred Intent

The app was already designed to avoid blindly trusting OCR output length alone and instead combine several quality signals before deciding orientation.

## Verification Status For Backfilled Notes

These notes were verified by reading the current codebase, not by replaying the original implementation history.

No additional historical commit data was available in this session.

## 2026-04-06 OCR Orientation Scoring Refinement

### Summary

The OCR text quality scoring logic was refined to reduce false positives when choosing between the original image and the 180-degree rotated image.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/TextOrientationHelper.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/TextOrientationHelperTest.kt`

### What Changed

The existing scoring logic already considered:

- total text length
- ratio of Hangul, English letters, and digits
- ratio of useful punctuation
- ratio of suspicious or unknown characters
- count of word-like tokens
- count of non-empty lines

Three additional heuristics were added:

1. Punctuation pattern scoring
2. Repeated short-line penalty
3. Hangul composition scoring

### Why It Changed

OCR noise can still score too well when:

- punctuation appears in unnatural clusters
- short junk lines repeat many times
- Korean text is recognized as isolated jamo instead of composed Hangul syllables

Those cases often happen in low-quality OCR output and can cause wrong orientation selection. The new rules are intended to lower those false decisions without replacing the existing scoring model.

### How It Works

#### 1. Punctuation Pattern Scoring

The scorer now checks:

- punctuation density relative to total characters
- repeated punctuation runs such as `!!!`, `???`, `----`, `____`

Behavior:

- moderate punctuation density gets a small bonus
- excessive punctuation density gets a penalty
- repeated punctuation sequences add extra penalty

This helps distinguish natural text from OCR garbage.

#### 2. Repeated Short-Line Penalty

The scorer now:

- trims lines
- normalizes short lines to alphanumeric and Hangul-only form
- checks for repeated very short lines
- checks for consecutive repeated short lines

Behavior:

- repeated short fragments like `가`, `11`, `OO`, `lI` lower the score
- normal multi-line sentences are not affected much

This targets OCR outputs that break into many tiny repeated fragments.

#### 3. Hangul Composition Scoring

The scorer now separates:

- composed Hangul syllables like `한`, `글`
- Hangul jamo like `ㅎ`, `ㅏ`, `ㄴ`

Behavior:

- a high composed-syllable ratio gets a bonus
- a low composed-syllable ratio gets a penalty

This helps prefer readable Korean sentences over OCR results that split characters into jamo.

### Verification

Added unit tests in `TextOrientationHelperTest.kt` for:

- normal Korean text scoring higher than punctuation-heavy noise
- varied sentence lines scoring higher than repeated short lines
- composed Hangul scoring higher than isolated jamo

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-07 Orientation Selection Improvement With Paragraph Flow Diagnostics

### Summary

Improved OCR-based orientation selection by keeping the existing readability scoring but adding a new paragraph-flow scoring layer that compares current line order against reversed line order.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/OcrDebugModels.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextOrientationHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/TextOrientationHelperTest.kt`

### What Changed

#### 1. Reworked orientation scoring into clearer components

The orientation score is now separated into:

- base OCR quality
- paragraph flow score in current line order
- paragraph flow score in reversed line order
- reversed-order advantage
- layout structure score
- final layout/flow contribution
- final combined score

#### 2. Added line transition and paragraph flow heuristics

Implemented lightweight paragraph-flow helpers:

- `computeLineTransitionScore(...)`
- `computeParagraphFlowScore(...)`
- `computeReversedOrderAdvantage(...)`
- `scoreOcrResult(...)`
- `chooseBestOrientation(...)`

New transition heuristics now check:

- sentence-ending versus continuation-ending patterns
- awkward line starts that look more like continuation fragments than new sentence starts
- cross-line punctuation and bracket context
- simple sequence-marker order such as `먼저 -> 다음으로 -> 마지막으로`

#### 3. Compare current order versus reversed order explicitly

For each OCR result:

- current line order is scored
- reversed line order is also scored
- if reversed order looks more coherent, that path is penalized

This directly targets cases where each line is readable but the paragraph order is backwards.

#### 4. Updated final orientation decision logic

The decision now uses:

- strong rule for clear total-score wins
- weak rule for smaller score gaps when paragraph-flow evidence is clearly better
- uncertain state when neither score gap nor flow evidence is convincing

Decision debug now records:

- strong rule triggered or not
- weak rule triggered or not
- exact decision reason

#### 5. Expanded debug output

Debug information now includes:

- base OCR quality score
- current-order paragraph flow score
- reversed-order paragraph flow score
- reversed-order advantage
- layout structure score
- final layout/flow contribution
- final combined score
- line-transition diagnostics

Both debug UI and Logcat output were updated to expose these values.

### Why It Changed

The previous system still leaned too heavily on character-level readability.
That works poorly when ML Kit reads each line reasonably well even though the page is upside down and the line order is reversed.

The new flow layer improves those cases because:

- readable lines alone are no longer enough
- the app now checks whether adjacent lines behave like a real paragraph in the observed order
- if reversed line order looks more coherent than current order, the candidate loses score

### How It Works

1. OCR runs on original and 180-degree rotated images.
2. The filtered OCR text and kept text blocks are converted into ordered lines.
3. Base OCR quality is computed from:
   - Hangul ratio
   - English/digit ratio
   - suspicious symbol ratio
   - useful token ratio
   - punctuation quality
   - Hangul composition
   - line readability
   - evidence amount
4. Paragraph flow is computed twice:
   - current order
   - reversed order
5. Layout and flow produce an additional contribution term.
6. Final combined score is used in strong-rule and weak-rule orientation selection.

### Verification

Updated unit tests now cover:

- clear normal paragraph order
- reversed line-order case where each line is still readable
- ambiguous low-text case
- similar character quality but better paragraph flow in the correct direction
- reversed-order advantage penalty

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-07 Temporary Simplification To Coordinate-Based Text Order Correction

### Summary

Temporarily disabled the three heavier OCR post-processing paths and switched the app to a simpler single-pass OCR flow that only uses ML Kit line bounding-box y coordinates to detect upside-down pages and reverse line order when needed.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextOrderCorrector.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/TextOrderCorrectorTest.kt`

### What Changed

#### 1. Temporarily disabled the previous three OCR post-processing features

The current OCR pipeline no longer executes these paths:

- document-region improvement and crop
- body-text-focused filtering
- score-comparison-based original-vs-rotated orientation selection

The related helper classes were intentionally left in the project, but the main OCR path now bypasses them.

#### 2. Added a coordinate-based text order correction helper

Created `TextOrderCorrector.kt` with a lightweight utility that:

- accepts ML Kit `Text`
- extracts each recognized `Line`
- reads each line's bounding-box center y coordinate
- runs simple linear regression on `(lineIndex, centerY)`
- interprets positive slope as normal order
- interprets negative slope as upside-down order
- reverses the line list when upside-down is detected

#### 3. Simplified the OCR entry flow

`TextRecognitionHelper.recognizeBestOrientation(...)` now performs:

1. load image
2. run ML Kit OCR once
3. pass the `Text` object to `TextOrderCorrector`
4. return corrected text based on line-order reversal only when needed

#### 4. Updated UI messaging

The processing/status text now explains that the app is using line-coordinate analysis rather than original-vs-rotated score comparison.

### Why It Changed

This was done to isolate one specific hypothesis:

- line content may remain readable even when the page is upside down
- the larger issue may be reversed line order rather than per-line character quality

By temporarily disabling crop/filter/score-comparison logic, it becomes easier to observe whether a coordinate-only line-order correction helps or not.

### How It Works

`TextOrderCorrector` preserves the ML Kit emitted line order, then computes a regression slope using:

- x = line index in emitted order
- y = bounding-box center y coordinate

Behavior:

- slope > threshold: `NORMAL`
- slope < -threshold: `UPSIDE_DOWN`
- near-zero slope or too few lines: `UNCERTAIN`

When `UPSIDE_DOWN` is detected, the helper reverses the recognized line list and returns the reordered text as a single string.

### Verification

Added unit tests for:

- positive slope -> normal orientation
- negative slope -> upside-down orientation with reversed line order
- too few lines -> uncertain
- near-flat slope -> uncertain

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-07 Lightweight Orientation Resolver With N-gram Flow And Page Number Heuristic

### Summary

Removed the temporary regression-only line-order helper and replaced it with a lightweight orientation resolver that combines:

- base OCR quality
- Korean-friendly line-flow scoring
- character/token n-gram style boundary scoring
- page-number position heuristic

The previous three heavier post-processing features are still bypassed in the main OCR path.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/OcrOrientationResolver.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/OcrOrientationResolverTest.kt`

### What Changed

#### 1. Replaced the temporary coordinate-regression helper

Removed the temporary `TextOrderCorrector` approach and introduced `OcrOrientationResolver.kt`.

This new helper scores four candidates:

- original OCR as-is
- original OCR with reversed block/line order
- rotated OCR as-is
- rotated OCR with reversed block/line order

#### 2. Added lightweight base OCR quality scoring

`computeBaseOcrQuality(...)` now uses:

- total character count
- Hangul ratio
- alphanumeric ratio
- weird symbol ratio
- average confidence when available
- short-line penalty

#### 3. Added line-transition and paragraph-flow scoring

`computeLineTransitionScore(...)` and `computeParagraphFlowScore(...)` now score adjacent lines using:

- sentence-ending and continuation-ending clues
- natural or awkward next-line starts
- punctuation / bracket / quote continuity
- character boundary n-gram hints
- token/eojeol pair hints
- OCR junk penalties

`computeReversedOrderAdvantage(...)` is also available for plain line-list testing.

#### 4. Added conservative page-number heuristic

`detectPageNumberCandidates(...)` looks for likely page numbers using:

- short digit-like OCR text
- light wrappers such as `[12]` or `- 12 -`
- isolated block structure
- bottom/top page position
- narrow width
- bottom-center / bottom-left / bottom-right style alignment

Bottom-positioned page numbers increase the orientation score.
Top-positioned page numbers reduce it.

#### 5. Connected the helper into the simplified OCR path

`TextRecognitionHelper` now:

1. loads the original image
2. runs OCR on the original bitmap
3. runs OCR on the 180-degree rotated bitmap
4. sends both ML Kit `Text` results into `OcrOrientationResolver`
5. picks the best candidate and returns its text

The following remain intentionally bypassed in the current main flow:

- document-region improvement
- body-text-focused filtering
- the older orientation scoring helper

### Why It Changed

The regression-only line-order approach was too weak because it only looked at y-coordinate trend.

This new resolver is still mobile-friendly, but better reflects real upside-down OCR behavior:

- line text can still look readable
- line order can still be globally reversed
- page number location can add a strong orientation clue when present

### How It Works

The final score is:

- weighted base OCR quality
- weighted line-flow score
- weighted page-number score

The helper compares all four candidates and returns the best one.
If the best-vs-second-best gap is too small, it falls back to a safe original-as-is candidate with `UNCERTAIN`.

### Verification

Added tests for:

- natural paragraph flow beating reversed flow
- bottom page number producing a positive clue
- top page number producing a negative clue
- scoring with plain fake line boxes
- a case where rotated-as-is beats original-as-is because page number location and flow are better

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-07 Orientation Score Debug Log Expansion

### Summary

Expanded Logcat output for the lightweight orientation resolver so score calculation details are visible per candidate.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/OcrOrientationResolver.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`

### What Changed

Added score-breakdown data for each candidate:

- base OCR quality breakdown
- weighted base / flow / page-number contribution
- page-number candidate details
- per-transition heuristic / char-ngram / token-ngram scores
- first few ordered lines with bounding boxes

### Why It Changed

The previous log only showed final candidate scores, which was not enough to understand why a specific orientation path won.

### How It Works

`OcrOrientationResolver` now returns a structured base-quality breakdown inside `OcrCandidateScore`.
`TextRecognitionHelper` serializes that data into Logcat for each of the 4 orientation candidates.

### Verification

Ran unit tests and confirmed the project still compiles after the log expansion.

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-07 Orientation Debug UI And Clipboard Wiring

### Summary

Connected the new lightweight orientation resolver debug output to both the in-app debug card and the `Copy debug log` button.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`

### What Changed

- `TextRecognitionHelper` now returns:
  - `debugSummary`
  - `debugLog`
- `OcrAppScreen` now stores and renders those strings directly
- `Copy debug log` now copies the current resolver log instead of the old unused debug model
- the debug UI card now shows the same score decomposition that is sent to Logcat

### Why It Changed

The project had moved to the new n-gram/page-number orientation resolver, but the debug UI was still wired to the older debug model. That meant the button and on-screen debug card were no longer reflecting the real scoring path.

### How It Works

The resolver builds:

- overall candidate ranking
- weighted base / flow / page-number contributions
- base OCR quality breakdown
- page-number candidate details
- line transition scores
- first few ordered OCR lines

Those details are now exposed both:

- in Logcat
- in the debug UI card
- through clipboard copy

### Verification

Ran unit tests after wiring the new debug strings into the UI flow.

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-07 Page Number Edge Priority And Minimal N-gram Logging

### Summary

Revised the lightweight orientation resolver so page-number cues now prioritize numbers on the first or last OCR text edge line, and simplified n-gram logging to only the minimum flow information needed for tuning.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/OcrOrientationResolver.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`

### What Changed

- page-number candidates are now evaluated from the first or last line of each candidate's ordered text first
- page-number-present weights were increased to:
  - base `0.25`
  - flow `0.10`
  - page `0.65`
- page-number inspection now records whether a candidate came from:
  - `first`
  - `last`
  - `middle`
- debug logging was reduced to:
  - candidate flow/page summary
  - selected page-number candidate
  - compact page-number inspection lines
  - compact n-gram transition lines

### Why It Changed

Observed behavior showed that page numbers are often semantically at the text edge, and the previous logs contained too much non-essential information when tuning n-gram and page-number heuristics.

### How It Works

For each candidate:

- only first/last line page-number positions are prioritized
- a number near the bottom contributes strongly toward normal orientation
- a number near the top contributes strongly toward upside-down orientation
- n-gram logs now keep only total/heuristic/char/token contribution and context lengths

### Verification

Ran unit tests after updating page-number edge handling and reducing the debug output.

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-07 Removed Uncertain Orientation Outcome

### Summary

Updated orientation selection so the app no longer returns `UNCERTAIN`. It now always chooses either normal or upside-down based on the highest-scoring candidate.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/OcrOrientationResolver.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextOrientationHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/TextOrientationHelperTest.kt`

### What Changed

- removed the `UNCERTAIN` fallback from the new lightweight orientation resolver
- removed the remaining `UNCERTAIN` fallback from the older orientation helper used by tests
- final decision now always resolves to one of:
  - `NORMAL`
  - `UPSIDE_DOWN`

### Why It Changed

The desired product behavior is to force a concrete orientation choice instead of preserving an ambiguous state.

### How It Works

- the highest-scoring candidate is always selected in the current OCR pipeline
- when older helper rules do not reach a strong or weak threshold, they now fall back to the higher score rather than returning `UNCERTAIN`

### Verification

Updated tests and reran unit tests after removing the remaining uncertain branches.

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-06 Orientation Score Recalibration For Better Interpretability

### Summary

Recalibrated the upside-down detection scoring model so orientation scores are easier to interpret and less likely to underrate the correct reading direction.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/TextOrientationHelper.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/TextOrientationHelperTest.kt`

### What Changed

#### 1. Replaced raw additive score with normalized quality scoring

The previous orientation score was a direct sum of many positive and negative heuristics.
That made the absolute score hard to interpret and allowed some pages to end up with unexpectedly low totals.

The new model now builds:

- `textScore` on an interpretable 0 to 100 scale
- `layoutScore` on an interpretable 0 to 100 scale
- final score as a weighted combination of text and layout quality

#### 2. Reduced over-penalizing sparse or imperfect layouts

The previous layout logic could drive scores down too aggressively when:

- few paragraph-like blocks were found
- layout evidence was sparse
- text was real but block structure was incomplete

The new layout model is more neutral in sparse cases and rewards stable structure without heavily punishing missing structure.

#### 3. Kept 3-state orientation decision with recalibrated thresholds

The 3-state decision remains:

- `NORMAL`
- `UPSIDE_DOWN`
- `UNCERTAIN`

But the decision thresholds were updated to match the new normalized score range.

### Why It Changed

Observed issue:

- orientation scores were often very low
- the correct direction could receive an unexpectedly weak score

Main cause:

- the previous score acted like an internal heuristic accumulator rather than a stable quality scale

The new calibration makes debug output easier to reason about and makes wrong-direction wins less likely when the correct text is readable but layout evidence is incomplete.

### How It Works

`textScore` is now composed from normalized sub-qualities:

- character-set quality
- punctuation quality
- Hangul composition quality
- token or word quality
- line-structure quality
- evidence quality from text length and line count

`layoutScore` is now composed from normalized layout qualities:

- line-length stability
- left-alignment consistency
- paragraph consistency
- reading-order coherence

Final score:

- `score = textScore * 0.78 + layoutScore * 0.22`

### Verification

Added a test that verifies readable body text now receives a more interpretable score range rather than a near-zero value.

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-06 Document Region And Cut-Off Warning Accuracy Improvement

### Summary

Improved document-region preprocessing and cut-off warning quality by adding a second edge-based boundary analysis path, conservative crop combination, lightweight deskew support, graded warning severity, actionable retake guidance, and a small future-ready capture guidance layer.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/DocumentRegionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/OcrDebugModels.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/main/java/com/example/smartbookocr/ui/camera/CameraCaptureScreen.kt`
- `app/src/main/java/com/example/smartbookocr/ui/camera/CaptureGuidanceHelper.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/DocumentRegionHelperTest.kt`

### What Changed

#### 1. Added dual-path document boundary analysis

The preprocessing step now estimates candidate page/content bounds from two lightweight sources:

- existing brightness / foreground-density analysis
- new edge / gradient-density analysis

These two candidate rectangles are combined conservatively:

- use a union when both candidates overlap strongly
- otherwise prefer the safer rectangle that removes more clear margin without becoming too aggressive

#### 2. Added lightweight deskew support

The helper now estimates dominant horizontal drift from edge centers across rows and applies deskew only when:

- confidence is high enough
- the estimated angle is large enough to matter
- the angle stays within a small safe range

This keeps the behavior lightweight and conservative for phone-demo stability.

#### 3. Improved cut-off warning severity and direction

Cut-off warnings are no longer only binary.

The helper now distinguishes:

- likely bottom cut-off
- likely side cut-off
- corner risk
- mild warning
- strong warning

The warning model now also includes:

- severity
- rule IDs
- actionable retake guidance

#### 4. Improved user-facing retake guidance

Warning messages now give more practical recovery instructions such as:

- include more bottom area
- keep more left/right margin
- move the page more toward the center and step back slightly

#### 5. Added future-ready capture guidance structure

Added `CaptureGuidanceHelper.kt` to provide a small architecture hook for preview-time guidance.

The current version uses a static guidance state in the camera screen, but the structure is now ready for future live analysis integration.

### Why It Should Improve Accuracy

- edge-based analysis helps when brightness-based foreground separation is weak or inconsistent
- conservative crop combination reduces both missed margins and over-cropping
- mild/strong directional warnings are more useful than a single generic warning
- deskew helps OCR when the page is noticeably tilted, without trying to become a heavy document scanner
- retake instructions improve practical demo quality because users know how to correct the framing

### Verification

Unit tests now cover:

- bottom-edge cut-off
- side-edge cut-off
- centered pages with no warning
- crop combination behavior where edge-based analysis improves reliability

Manual verification on emulator and phone:

- bottom cut-off image:
  - crop a page photo so the bottom lines touch the frame
  - expected: bottom-focused warning and guidance to include more bottom area
- side cut-off image:
  - use a page photo with text close to the left or right edge
  - expected: side-focused warning and guidance to keep more left/right margin
- centered full page:
  - use a well-framed page with margin on all sides
  - expected: no cut-off warning
- tilted page:
  - take a photo with noticeable tilt
  - expected: document status may mention tilt correction when confidence is sufficient
- debug UI:
  - turn on `Show debug info`
  - inspect warning severity, warning rules, and retake guidance

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-06 Body-Text Filtering Accuracy Improvement With Relative Page Consensus

### Summary

Improved body-text-focused OCR filtering by moving from mostly fixed absolute rules to page-relative comparisons, dominant body-block consensus, stronger contextual caption and footnote detection, and a 3-step fallback path.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/BodyTextFilterHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/OcrDebugModels.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/BodyTextFilterHelperTest.kt`

### What Changed

#### 1. Replaced mostly fixed block rules with page-relative features

The filter now computes page-relative body statistics from likely paragraph blocks:

- dominant block width ratio
- dominant line count
- dominant average line length
- dominant line height

Each block is then scored by how similar it is to the page's dominant body structure instead of relying mainly on hard-coded absolute limits.

#### 2. Added dominant body-block consensus

The helper now finds an initial group of likely body blocks and uses that group as a reference cluster.

Blocks are rewarded when they match the dominant cluster in:

- width
- line count
- average line length
- line height

Blocks are penalized when they strongly deviate from that dominant reading structure.

#### 3. Improved caption detection with context

Caption-like blocks are now detected not only by keywords but also by contextual features such as:

- narrow width compared with dominant body paragraphs
- short centered placement
- large whitespace gap above or below
- keyword plus narrow-block combination

This helps catch captions even when keyword-only detection is weak.

#### 4. Improved footnote and annotation detection

Bottom notes are now penalized when they combine:

- bottom-page position
- narrower width than main body text
- smaller line height than dominant body text
- short note-like prefix structure such as `*`, `※`, or `주:`

#### 5. Added multi-stage fallback behavior

The filter no longer jumps directly from strong filtering to raw OCR.

Current fallback order:

- strong filter
- weaker filter
- raw OCR only if both filtered stages fail confidence checks

#### 6. Expanded debug-friendly reasons

Each block now records reasons such as:

- `dominant_body_cluster_match`
- `narrow_relative_to_body_cluster`
- `centered_short_block_with_whitespace_context`
- `bottom_with_small_line_height`
- `note_like_structure`
- `fragment_deviates_from_main_body_structure`

The debug model also now records which filter stage was used through `filterMode`.

### Why It Should Improve Accuracy

- page-relative similarity is more stable than one-size-fits-all thresholds
- dominant body consensus helps preserve true body text even when one paragraph is slightly narrower or shorter than another
- caption detection improves because layout context matters, not only keywords
- footnote detection improves because line height and bottom placement are strong visual cues
- multi-stage fallback reduces over-filtering without immediately giving up and showing raw OCR

### Verification

Unit tests now cover:

- caption-like blocks
- bottom footnotes
- narrow fragments
- real body blocks that should remain
- mixed-content pages

Manual verification suggestions:

- page with figure caption:
  - confirm body text remains while short centered caption is removed
- page with bottom note:
  - confirm note block is removed but main paragraphs remain
- page with small OCR fragments:
  - confirm tiny narrow fragments are excluded
- page with slightly narrower real paragraph:
  - confirm true body text is preserved
- mixed-content page:
  - confirm body blocks remain while caption, footnote, and fragments are excluded

For debug UI verification:

- turn on `Show debug info`
- inspect `필터 모드`
- inspect removed block reasons under each orientation path

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-06 Orientation Accuracy Improvement With Layout Signals

### Summary

Improved upside-down page detection by combining the existing text-quality heuristics with lightweight layout-based signals and by replacing the fixed binary threshold with a 3-state adaptive decision rule.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/TextOrientationHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/BodyTextFilterHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/OcrDebugModels.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/TextOrientationHelperTest.kt`

### What Changed

#### 1. Added layout-based orientation scoring

`TextOrientationHelper` now evaluates not only text content quality but also layout coherence using OCR block and line geometry.

New layout signals:

- line-length stability across paragraph-like lines
- left alignment consistency across lines
- paragraph-like block consistency across the page
- reading-order coherence across neighboring blocks

These signals are combined into a `layoutScore`, then added to the previous text-only score.

#### 2. Added adaptive 3-state orientation decision

Replaced the fixed `rotated.score > original.score + 6.0` rule with:

- `NORMAL`
- `UPSIDE_DOWN`
- `UNCERTAIN`

The decision now uses:

- adaptive score gap thresholds based on text length and line count
- a weak-evidence floor for very short or poor OCR outputs
- no automatic rotation when evidence is weak

#### 3. Updated OCR pipeline integration

`TextRecognitionHelper` now:

- evaluates orientation using filtered body-text blocks when available
- keeps original orientation when the decision is `UNCERTAIN`
- rotates automatically only for strong `UPSIDE_DOWN` decisions

#### 4. Updated UI feedback

`OcrAppScreen` now shows:

- upside-down status when rotation is strongly supported
- uncertain status when evidence is weak

The user-facing result remains simple, but uncertain cases are no longer silently treated as normal.

#### 5. Extended debug information

Orientation debug data now includes:

- text score and layout score per path
- character, line, and block counts per path
- final orientation decision
- adaptive threshold
- score difference and decision reason

### Why The New Signals Should Help

- line-length stability:
  - real body text usually produces more consistent line structure than bad upside-down OCR fragments
- left alignment consistency:
  - paragraph text usually shares a stable left edge, while poor OCR often shifts line starts unpredictably
- paragraph-like block consistency:
  - correct orientation tends to preserve multi-line paragraph blocks instead of many small fragments
- reading-order coherence:
  - neighboring blocks in the correct orientation are more likely to follow a stable top-to-bottom reading flow
- adaptive threshold plus uncertain state:
  - weak OCR should not force a confident rotation decision

### Verification

Unit test coverage now includes:

- clear normal text
- clear upside-down cases
- ambiguous low-text cases
- cases where layout consistency helps more than raw text length

Manual image verification suggestions:

- normal page:
  - use a clear upright book page with 2 or more paragraphs
  - expected result: `정방향으로 판단되었습니다.`
- upside-down page:
  - rotate the same page by 180 degrees
  - expected result: rotated image chosen with upside-down message
- ambiguous short-text page:
  - use a cover, title page, or image containing only 1 to 3 short words
  - expected result: uncertain message and no auto-rotation
- layout-sensitive page:
  - use a paragraph-heavy page where one orientation gives stable blocks and the other gives fragmented OCR
  - expected result: debug info should show a better `layoutScore` for the selected orientation

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success

## 2026-04-06 Body-Text-Focused OCR Filtering

### Summary

Added OCR post-processing that tries to keep body-text-like blocks and reduce captions, bottom annotations, and short fragmented non-body text.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/BodyTextFilterHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/main/res/values/strings.xml`
- `app/src/test/java/com/example/smartbookocr/ocr/BodyTextFilterHelperTest.kt`

### What Changed

#### 1. Added body-text filtering helper

Created `BodyTextFilterHelper.kt` with:

- OCR line model
- OCR block model
- filter config object
- body-text filter result object
- scoring and keep/remove rules

#### 2. Integrated filtering into OCR pipeline

Updated `TextRecognitionHelper.kt` so that:

- ML Kit block and line results are converted into simple internal models
- body-text filtering is applied after OCR recognition
- filtered text is used as the final text shown to the user
- filter status message is returned with the OCR comparison result
- orientation scoring uses filtered text rather than raw OCR text

#### 3. Updated UI to show filter status

Updated `OcrAppScreen.kt` so the screen can display:

- orientation status
- body-text filter status

#### 4. Added string resource

Added `filter_result_title` in `strings.xml`.

#### 5. Added unit tests

Created `BodyTextFilterHelperTest.kt` covering:

- caption-like block removal
- bottom footnote-like block removal
- short fragmented block removal

### Why It Changed

For the phone demo, the OCR output needs to look closer to body text from a book page and less like raw page extraction.

The target was not full layout understanding. The target was a stable, adjustable heuristic layer that:

- skips obvious captions when possible
- skips likely bottom notes when possible
- removes tiny OCR fragments
- preserves reading order of remaining body-like blocks

### How It Works

The filter uses ML Kit OCR block and line geometry after recognition.

Each text block is analyzed using:

- line count
- total character count
- average line length
- block width relative to page width
- vertical position on the page
- presence of caption keywords

Current main rules:

- short blocks with keywords like `그림`, `표`, `fig`, `table`, `caption` are caption candidates
- small blocks near the bottom are treated as annotation or footnote candidates
- very short fragmented blocks are penalized
- multi-line, wider, paragraph-like blocks are preferred
- remaining kept blocks are sorted in reading order using top then left position

Fallback behavior:

- if filtering cannot confidently keep any block, the app falls back to the raw OCR text instead of returning an empty result

### Verification

Unit tests added for filtering behavior.

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Expected Demo Outcome

- OCR output should contain more body text and fewer obvious captions or annotation fragments
- behavior is still heuristic and can be tuned later by editing `BodyTextFilterConfig`

## 2026-04-06 Document Region Improvement And Cut-Off Warning

### Summary

Added a lightweight document-region improvement step before OCR and a warning flow for images that appear partially cut off.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/DocumentRegionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/main/res/values/strings.xml`
- `app/src/test/java/com/example/smartbookocr/ocr/DocumentRegionHelperTest.kt`

### What Changed

#### 1. Added document-region helper

Created `DocumentRegionHelper.kt` with:

- lightweight image-based region analysis before OCR
- optional crop of the likely main document region
- likely cut-off warning detection
- OCR text-edge warning helper

#### 2. Applied region improvement before OCR comparison

Updated `TextRecognitionHelper.kt` so that:

- the original bitmap is first passed through document-region improvement
- OCR runs on the improved bitmap instead of always using the raw original image
- the 180-degree rotated comparison now uses the improved bitmap
- document status and page warning messages are returned in the result model

#### 3. Updated UI status feedback

Updated `OcrAppScreen.kt` so the app can show:

- document-region status
- page cut-off warning

#### 4. Added unit tests

Created `DocumentRegionHelperTest.kt` covering:

- warning when multiple OCR lines touch the image bottom edge
- no warning for safely centered body text

### Why It Changed

The OCR demo needs a practical improvement for page photos where:

- the page is surrounded by extra background or desk area
- the visible document region could be tightened before OCR
- the bottom of the page is sometimes cut off, causing broken reading flow

The goal was not full document scanning. The goal was a stable first-pass improvement that is realistic for tomorrow's Android demo.

### How It Works

#### 1. Image-based document-region improvement

Before OCR:

- the bitmap is scaled down for analysis
- corner luminance is sampled to estimate background brightness
- per-row and per-column foreground density is estimated using:
  - brightness difference from the background
  - local contrast between neighboring pixels
- the likely content bounds are detected
- a padded crop rectangle is created
- the crop is used only when it removes enough margin and still keeps a large enough area

This behaves like a conservative margin-trimming step rather than a full scanner.

#### 2. Likely cut-off warning

Two warning paths are used:

- image-based warning when the detected document/content region strongly touches bottom or side edges
- OCR-based warning when recognized text lines reach the bottom edge of the processed image

If either path indicates a problem, the user sees a warning suggesting that the page may be partially outside the frame.

## 2026-04-06 Korean OCR Recognizer Fix

### Summary

Changed the ML Kit text recognizer from the generic Latin recognizer setup to the Korean recognizer so Korean text can actually be recognized.

### Files Changed

- `gradle/libs.versions.toml`
- `app/build.gradle.kts`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`

### What Changed

#### 1. Switched ML Kit dependency

Replaced the bundled ML Kit artifact:

- from `com.google.mlkit:text-recognition`
- to `com.google.mlkit:text-recognition-korean`

#### 2. Switched recognizer options

Updated the recognizer creation in `TextRecognitionHelper`:

- from `TextRecognizerOptions.DEFAULT_OPTIONS`
- to `KoreanTextRecognizerOptions.Builder().build()`

### Why It Changed

The previous recognizer configuration was effectively Latin-oriented, so Korean text recognition was failing in practice.

For this app, Korean OCR is a core requirement, so the recognizer must use the Korean ML Kit model and options.

### How It Works

ML Kit provides script-specific text recognition artifacts and option classes.

With the Korean artifact and `KoreanTextRecognizerOptions`, OCR requests now run against the Korean recognizer model instead of the Latin-oriented recognizer path.

### Verification

Planned verification:

- run `./gradlew testDebugUnitTest`
- run a debug build to confirm dependency resolution and compilation
- verify on-device or emulator with a Korean book page image

## 2026-04-06 OCR Accuracy Debug And Evaluation Support

### Summary

Added a structured debug layer on top of the OCR pipeline so orientation choice, body-text filtering, document cropping, and cut-off warnings can be inspected directly from the app.

### Files Changed

- `app/src/main/java/com/example/smartbookocr/ocr/OcrDebugModels.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/TextRecognitionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/BodyTextFilterHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ocr/DocumentRegionHelper.kt`
- `app/src/main/java/com/example/smartbookocr/ui/screen/OcrAppScreen.kt`
- `app/src/main/res/values/strings.xml`
- `app/src/test/java/com/example/smartbookocr/ocr/BodyTextFilterHelperTest.kt`
- `app/src/test/java/com/example/smartbookocr/ocr/DocumentRegionHelperTest.kt`

### What Changed

#### 1. Added lightweight OCR debug models

Created structured debug data classes for:

- raw and filtered OCR text per path
- orientation scores per path
- body-text filtering results and removed block reasons
- crop application status and crop rectangle
- cut-off warning trigger state and rule IDs

#### 2. Extended OCR pipeline outputs

Updated `TextRecognitionHelper` so each OCR path now records:

- raw OCR text before filtering
- filtered OCR text
- filter application and removed block details
- orientation score
- combined cut-off warning rules

The final comparison result now also records:

- whether rotated OCR was selected
- document-region debug state

#### 3. Added readable debug UI

Updated `OcrAppScreen` with:

- a `Show debug info` toggle
- a hidden-by-default debug card
- a pipeline summary covering crop, warning rules, raw texts, filtered texts, scores, and removed blocks

#### 4. Added regression tests for debug signals

Extended tests to verify:

- removed block reasons are exposed for body-text filtering
- cut-off warning rule IDs are exposed by the OCR-edge warning logic

### Why It Changed

The current OCR quality issues are hard to improve when only the final text is visible.

This debug layer makes it possible to inspect:

- whether bad results come from the recognizer itself
- whether body-text filtering removed the wrong blocks
- whether orientation scoring preferred the wrong path
- whether document cropping or cut-off detection contributed to the result

### How It Works

The pipeline now carries structured debug metadata alongside the normal user-facing OCR result.

When debug UI is off, the main demo flow stays simple.
When debug UI is on, the app renders a readable summary of the internal pipeline decisions without changing the actual OCR behavior.

### Verification

Suggested verification for each debug field:

- raw original OCR text:
  - choose an image with caption and body text, compare the `원본 OCR 텍스트` section against the final filtered output
- raw rotated OCR text:
  - use the same image and compare `회전 경로` raw text against `원본 경로`
- filtered text for each path:
  - confirm `필터 후 텍스트` is shorter or more body-focused than raw text when captions or fragments exist
- orientation scores:
  - compare `원본 점수` and `회전본 점수` in debug UI
- rotated selection:
  - confirm `선택된 경로` matches the displayed preview orientation and final OCR text
- body-text filtering applied:
  - check `필터 적용` and confirm removed blocks are listed
- removed blocks and reasons:
  - use a page with `그림`, `표`, or short bottom notes and confirm reasons such as `caption_keyword_short_block` or `bottom_annotation_candidate`
- crop applied:
  - use an image with large margins and confirm `문서 크롭 적용: true`
- crop rectangle values:
  - inspect `크롭 사각형` when crop is applied
- cut-off warning triggered and rules:
  - use a deliberately cut-off page image and confirm warning rule IDs such as `image_bottom_edge_density` or `ocr_bottom_text_edge`

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Verification

Added `DocumentRegionHelperTest.kt` and kept existing OCR tests.

### Test Command

```bash
./gradlew testDebugUnitTest
```

### Result

- Unit tests passed
- Build status: success
