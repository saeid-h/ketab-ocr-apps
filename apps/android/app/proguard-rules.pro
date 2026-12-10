# ONNX Runtime and OpenCV call into Java from native code: keep their classes and members as they are.
-keep class ai.onnxruntime.** { *; }
-keep class org.opencv.** { *; }
