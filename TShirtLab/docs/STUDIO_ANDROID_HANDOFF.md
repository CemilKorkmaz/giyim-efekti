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
