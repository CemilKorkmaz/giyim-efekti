# Studio -> Android research checkpoint

Desktop commit 1f1879a, CI 49528944578: real Chromium E2E passed, 20 unit tests,
30 inference scenarios technically completed, brush removed 473 pixels, refit did
not run a neural model, original preserved, valid ZIP, zero page errors and
external HTTP requests in that test. Flat tee fixture only.

The desktop BGR candidate is now expressible in Android prototype
EngineOptions(channelOrder = ParserChannelOrder.BGR). RGB remains default;
no production or UI caller changed. ParserInputChannels is the actual packing
helper used by HumanParsingEngine. Targeted Android JVM tests exercise channel
order, planar layout, normalization and legacy default. The new CI workflow
does not download parser weights, assemble an APK or publish a release.
It compiles Android source and executes targeted tests. Its result is not
yet verified.

This is channel-packing parity only. Bitmap resizing, logit interpolation,
mask cleanup, actual ARM64 ONNX inference, Android renderer/Studio parity,
memory and latency remain unverified. Desktop FP16 and INT8 results do not
authorize changing the Android shipped model. The exact training preprocessing
and commercial rights for the third-party weights remain open. No merge,
release or redistribution is authorized by this checkpoint.

Next acceptance gate: real full-front worn shirts (independent reference
masks), then an instrumented Android RGB/BGR comparison using the same pinned
model and photos. Only after results justify it should an experimental UI
selection or default change be considered. Main app remains untouched.

## Android test compilation correction

CI 49530142299 (a697b1c) reached Kotlin unit-test compilation, then failed in existing CoordinateSpacesTest.kt: four Float assertions used Double tolerance literals and one assertTrue used Kotlin-test argument order with JUnit Assert. Corrected the literal types and argument order without altering values, tolerance magnitudes, or conditions. The new workflow now runs both the channel packing and coordinate regression classes. No runtime code or model changes in this correction; no APK assembled. New CI result pending.

## Android logit sampling checkpoint

CI 49532522213 (c0088ec): Android compile and targeted channel/coordinate JVM tests succeeded. Source comparison revealed Android used align-corners interpolation while desktop OpenCV uses half-pixel coordinates. The actual parser now calls a pure JVM ParserLogits helper; the default legacy align-corners calculation is preserved. OPENCV_HALF_PIXEL is independently selectable via EngineOptions.logitSampling, without changing UI callers or the model.

The CI generates OpenCV class/confidence references from the existing 20x119x119 stored logits, with five up/down/singleton resolutions, then runs the actual Kotlin helper. It requires >=99.99% class agreement and max confidence error <=0.0001, reports legacy agreement too, and checks all three new tests actually execute. These are identical-logit comparisons, not model-inference or ground-truth accuracy; no APK, model download, or release. Exact-SHA results pending. Bitmap input resizing, crop decisions and mask cleanup still differ; actual Android runtime and commercial licensing are not resolved.

## Independent pure-Kotlin parity gate

CI 49539737613 attempts 1 and 2 both failed at checkDebugAarMetadata: Maven Central HTTP 429 for OpenCV 4.10.0 and ONNX Runtime Android 1.19.2. The five OpenCV reference sets were generated before the failure. Studio CI 49539737644 passed. No evidence yet that the new interpolation algorithm fails.

Added an independent pure-kotlin job compiling the exact ParserLogits.kt and ParserInputChannels.kt production helper sources with the runner's installed Kotlin compiler (version logged), not copied implementations, Android stubs, or replacement dependencies. It executes the five identical-logit OpenCV comparisons with unchanged thresholds and checks RGB/BGR and singleton sampling. The full Android Gradle/JUnit job remains required and independent; a pure Kotlin pass cannot count as a successful Android compile. No dependency versions, model weights, runtime defaults, or application source were changed. New CI results pending.

## Real Android runtime research gate

CI 49552162525: both pure Kotlin and full Android Gradle jobs succeeded, all five
stored-logit cases had class agreement 1.0 with OpenCV (max confidence error
1.7881393e-7). CI 49552162413 Studio checks also passed. This is not a garment
accuracy score. Added separate debug-only Android runtime workflow. It uses
the existing exact SHA-pinned QDQ model and three repository test photos,
decoded into identical PNGs and transferred to private debug app storage.
Three modes (RGB legacy, RGB half-pixel, BGR half-pixel) isolate sampling
from channel order. Nine cases run the real Android engine on API 33 x86_64.
The report compares class maps, raw and refined mask IoU, existing marked
probes, crop and timing with the same model on desktop. No accuracy threshold
is invented; missing outputs, wrong digest, invalid masks or failed execution
fail the workflow. No APK or model weights are uploaded or released; a
temporary debug APK is built and installed only in CI. Production defaults,
main mobile app, model weights and release workflows are unchanged. New CI
result is not verified. ARM64 hardware performance, independent full frontal
acceptance set and commercial rights remain unresolved.

## Emulator acceleration preflight correction

CI 49562382323 (5dd5dbe) verified the model preparation and successfully assembled the debug APK (BUILD SUCCESSFUL), then failed the KVM read/write check before emulator launch. The previous log does not establish whether the device was missing or permissions were insufficient. The revised workflow probes CPU flags, device presence and emulator acceleration, attempts normal kernel module loading where available and grants the ephemeral runner account access if a KVM device exists. Without usable KVM it attempts software emulation with a bounded boot check; process exit, timeout, missing output or any of the nine failed cases still fail the job. Acceleration mode and logs are retained; emulated timings are not phone performance measurements. Preflight occurs before model download and Gradle build. Runtime defaults, weights and comparison checks are unchanged. New test result pending; no APK or model is uploaded as an artifact.

## AVD registration correction

CI 49566480813 (cd15979) confirmed /dev/kvm existed but the runner lacked access; changing ownership to the ephemeral runner made KVM version 12 usable and selected acceleration on. The debug build succeeded. Emulator launch then failed with Unknown AVD name parity33 and missing parity33.ini. avdmanager had returned success; its actual registration path was not logged. The next workflow explicitly shares ANDROID_AVD_HOME and ANDROID_USER_HOME across steps, gives avdmanager an explicit data path, and requires both registration and config files plus an exact emulator -list-avds match immediately after creation and again before boot. Both are outside app/build and Gradle cache locations. No comparison thresholds, model, or runtime source changed. Nine-case Android inference is not yet verified; no phone installation or release requested.

## Measured Android candidate -> debug editor

CI 49569114444 (91b3f39) ran all nine real Android QDQ cases successfully.
RGB legacy -> BGR half mask pixels: 109443 -> 105945, 0 -> 21248,
1785 -> 27194. Marked balanced probe scores: 1 -> 1, .5 -> .9285714,
.5 -> 1; BGR Android/desktop refined-mask IoU .98663/.97044/.98257.
These three development examples are not independent whole-mask accuracy
or a complete-shirt fitting test. Visual inspection of actual cutout PNGs
shows incomplete fabric on all three (cropped hem, occlusion, side view),
and remaining artifacts; no hidden fabric is reconstructed.

The standalone prototype's ordinary editor now exposes a debug-only,
default-off BGR experiment switch. Its next automatic worn extraction uses
the same named EngineOptions.experimentalBgr() preset as the emulator test.
A SHA-256/size check requires the exact measured QDQ model for the experiment.
The parser is reloaded when the setting changes; the existing cutout does not
change until re-extraction. Legacy RGB and release behavior remain default.
The switch is not a production quality endorsement. Android source/JVM and
runtime workflows will validate the updated code; UI gesture automation and
new exact-SHA results are not verified yet. No APK or weights published.
Next priority: complete frontal quality gate and real avatar composition
in Android, independent full-front evaluation and model rights before release.

## Frontal preview guard
CI 49739977803 and 49739978028 (633934c) succeeded: nine real inference cases,
BGR refined-mask IoU .98890/.97107/.98023 versus desktop, marked probe
scores 1/.92857/1. UI gesture automation remains unverified.
The prototype editor checks the current displayed cutout alpha before entering
the mannequin preview. It preserves the cutout, rejects empty/tiny/incomplete,
asymmetric, fragmented, boundary-touching or missing-sleeve short-sleeve
silhouettes, retains the existing plausibility check and removes the unconditional
force-fit bypass. A new photo or visible-cloth brush edit can be evaluated again.
Both worn and flat frontal previews use the conservative rule; this may reject
legitimate unusual or occluded shirts. This is not pose detection or reconstruction.
New synthetic JVM tests exercise a complete shirt and failure cases. Android
runtime CI compares the same binary masks against desktop fit_quality.py and
requires exact reason agreement (not different model outputs). Editor evaluates
the displayed feathered alpha, so the gate in real-image parity tests measures
the binary-mask variant rather than UI gesture behavior. Neither the model
defaults nor the main React Native app was changed. New CI results pending;
actual avatar composition/fit quality and independent frontal acceptance
remain unresolved.

## Android raster and first positive fit runtime gate
CI 49757012607 and 49757017462 (452c09e) passed: all nine real-mask
frontal decisions matched Python; all were blocked. The synthetic complete
shape passed. This is not independent frontal photo acceptance.
Corrected GarmentWarper's pixel-edge vs pixel-centre sampling and replaced the
old opaque-area ratio with actual source-centre forward support (alpha>40,
one-pixel tolerance; out-of-canvas centres count as lost). Expected geometric
area now uses the local Jacobian including torso squeeze. FitViewModel
reports measured coverage and reads the captured state during rendering.
New JVM tests check identity, empty output, clipping and squeeze. Runtime CI
prepares the existing real flat tee using desktop MobileSAM; the identical
cutout is then checked and rendered by actual Android GarmentPlacer,
GarmentWarper, MannequinRenderer and ImageComposer on regular male/female
bodies, uniform and shaped (four PNG pairs), requiring >=.99 forward support.
This verifies Android fitting on a desktop-extracted real flat shirt, not
Android SAM parity or worn-shirt quality. Neither hidden fabric generation
nor new adaptive shoulder fitting is claimed. New exact-SHA CI pending;
no APK/model distribution or main app changes.

## Visual alignment correction
CI 49762482584 at ba9fa53 succeeded: all nine worn inference cases and four
actual flat compositions passed, all forward coverage 1.0 (185243 source
pixels, 91–174 ms warp only on x86 emulator). Artifact 16983045314 was
visually reviewed: torso cloth intact but arms mostly hidden, hands near
or below the low hem. Separate CI 49762482668 pure Kotlin passed; Gradle
failed resolving Kotlin/coroutines artifacts from Maven before compile.
Failed-job rerun requested; JVM results not yet confirmed.
Corrected reversed outward arm-joint sign, set bounded elbow spacing,
capped automatic scale by collar-to-hem and sleeve width, corrected
canvas clamp around the collar, included upper shoulders in target top.
Added six-body geometry checks and retriggered runtime/units.
Visual improvement and new exact-SHA tests pending. No model or main app
change. One flat photo only; frontal worn acceptance and final avatar
design, UI gestures, commercial rights and ARM64 performance unresolved.

## Connected lower-body renderer
CI 49765457657 and 49765457662 at bbc8572 succeeded; the previous
Gradle rerun 49762482668 also succeeded. All four flat-shirt forward
coverage scores were 1.0. Actual artifact 16981888950 compared against
16983045314 showed visible arms and a shorter shirt, but the exposed
skin-colored pelvis and separate leg shapes were visually disconnected.
Replaced the old leg art with one connected dark trouser silhouette
starting above the nominal hem, and overlapping light shoe shapes.
The shirt extraction, placement and warp logic are unchanged. Runtime
checks now render all six built-in bodies, verify the pelvis sample and
measure connectivity of navy trouser pixels, while preserving all
four existing real flat fit coverage checks. Pants and shoes are an
editorial prototype styling choice, not a user-approved final avatar.
New exact-SHA results/visual review pending; complete worn frontal photo
acceptance and main RN integration still unresolved.

## Native flat-shirt extraction to avatar
CI 49767048070 at df0b3bb succeeded: all six trouser connectivity scores
1.0, all four forward coverage 1.0. Visual review confirmed connected
trousers and shoes; a neck gap was addressed by overlapping neck and torso.
Separate JVM CI 49767048105 failed resolving OpenCV/ORT before compilation.
Repository root contains only TShirtLab, not the Expo application.
Fixed disabled embedding preparation in the editor's flat mode.
Shared FlatGarmentMask uses desktop logit-to-source resize then threshold
and conservative cleanup, without human skin/hip filters.
Both flat extraction paths use it. Emulator now runs hash-verified
MobileSAM assets on its own sample JPG, saves binary mask, feathered
cutout and all four fits, and checks mask IoU >=.90 against desktop.
No desktop cutout transferred as fit input. New tests pending. One flat
sample, not general quality or worn-shirt acceptance. No main app
integration or APK distribution.

## Native integration boundary
CI 49773898479 and 49773898551 at c50c557 passed. Android MobileSAM
mask IoU with desktop .99954659 on the one real flat photo; 185199
binary pixels, encoder 3713 ms, decoder 282 ms, warp 88–234 ms on x86.
All four forward coverage scores 1.0 and six trouser connectivity scores 1.0.
The native extraction API now supports flat-only construction and validated
multiple prompts. GarmentPreviewEngine provides a blocked/ready outcome
before export and enforces the shape and coverage gates. It does not
invoke inference; the debug test closes extraction sessions before fitting
the same cutout four times, and checks an empty cutout cannot produce a fit.
See EXPO_ANDROID_INTEGRATION.md for the proposed host contract.
New exact-SHA tests pending. No Expo host project, JS bridge, iOS port,
commercial rights, independent frontal worn acceptance or real-device
performance verified. No APK published.
