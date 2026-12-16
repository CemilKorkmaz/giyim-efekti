# Expo / React Native Android integration boundary

Status: native research prototype, not a packaged Expo module or release.
The host Expo repository and versions are not in this repository. No JS bridge
has been installed or tested. Model commercial rights remain a release blocker.

## Native contract

- Android initializes OpenCV as the prototype does in TShirtLabApp.
- Decode a user-selected local URI with EXIF orientation and bounded resolution.
  A first bridge should cap the decoded longest edge (e.g. 1400) and reject remote
  URLs, oversized files and unsupported formats. No photo upload is necessary.
- Flat: create GarmentExtractionEngine(promptable = MobileSamEngine(...)).
  No worn model is required. Pass 1–32 PromptPoint objects in decoded bitmap
  pixel coordinates, at least one positive point. For normalized JS points,
  multiply by decoded dimensions and clamp strictly inside the image.
- Worn: create GarmentExtractionEngine(parser = HumanParsingEngine(...)).
  Research BGR requires the measured hash-pinned model, and must remain explicit.
- Call extractStandalone or extractWorn on a serialized coroutine worker.
  Close the extractor when finished; the returned Cutout owns a new bitmap,
  binary mask, bounds and diagnostics. It is independent of inference sessions.
- GarmentPreviewEngine.preview(cutout, mannequinId, bodyOnlyCorrection)
  returns Blocked(reasons) or Ready(fit). Blocked has no composited image;
  retain the cutout for correction or another photo. Reuse one cutout for
  other mannequin IDs without rerunning inference. The supported IDs are
  m_slim, m_regular, m_built, f_slim, f_regular, f_curvy.
- The caller owns and recycles returned bitmaps when no longer displayed.
  The fit's raster.bitmap and warped refer to the same object. Do not recycle
  the input cutout until all previews have finished.

## Android session (native only)

A host bridge can keep an extracted cutout in `GarmentPreviewSession`, preview it on
different 2D mannequins, and release it once the JS UI is done reading its file URIs.
A session accepts at most two cutouts (longest edge ≤ 1400), serializes access, and
stores PNGs in app-private cache. Call `close()` when the owning module is destroyed.
Release and close recycle owned bitmaps and remove their cached files; after process
death the handles are invalid. The host still needs URI decoding, a module wrapper
and startup cleanup for abandoned cache directories. Do not pass the private file
URIs to another app.

## Android host adapter (flat garment only)

`LocalGarmentBridge` accepts an Android picker `content://` URI or an Expo picker
`file://` URI under this app's cache directory. It caps the input at 24 MiB,
supports JPEG/PNG/WebP, caps decoded resolution at a 1400-pixel longest edge,
applies EXIF rotation/mirroring, and takes normalized prompts relative to the
upright photo. There is no network path. The bridge closes inference after
a single extraction and returns an opaque handle for the app-private preview
session. A host must release the handle when done and close the bridge on module
destruction. Worn photo mode and Expo module registration are not implemented.

## Proposed JS contract (not implemented)

extract({uri, mode, points}) -> {id, cutoutUri, width, height, warnings, bounds}
preview({id, mannequinId, shaped}) -> {status:"blocked", reasons} OR
{status:"preview", imageUri, coverage, warnings}
release({id}) -> dispose native bitmaps and associated private cache files.

Keep cutouts in app-private bounded cache. Export PNG files rather than
base64 over the JS bridge; invalidate handles after process death. Serialize
inference, enforce URI permissions and bounded memory, and clean up temporary
files on failure. Use a custom Expo development build, not Expo Go. iOS needs a
separate Swift implementation and measured CoreML/ONNX preprocessing parity.
The existing Three.js 3D avatar is not the 2D renderer used here; applying the
cutout as 3D clothing requires a separate UV/geometry and occlusion design.

The emulator integration gate calls the real extraction and preview engine
on the bundled flat reference, closes the inference sessions before four
preview calls and checks a blocked empty-mask case. These are not tests of
Expo, phone performance, whole-mask accuracy or real garment sizing.

The runtime workflow also requires successful native session reuse across two
mannequins, PNG decoding, and handle/file invalidation after release.
