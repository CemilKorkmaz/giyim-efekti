# ONNX Runtime JNI resolves classes and constructors by name in minified builds.
# https://onnxruntime.ai/docs/build/android.html
-keep class ai.onnxruntime.** { *; }
