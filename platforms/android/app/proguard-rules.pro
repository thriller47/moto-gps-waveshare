# Keep the JNI entry points used by native Android libraries.
-keepclasseswithmembernames class * {
    native <methods>;
}

# Valhalla's JNI-facing API must keep the names and constructors expected by
# its native library. Other dependencies retain their own consumer rules.
-keep class com.valhalla.valhalla.** { *; }

# LiteRT-LM JNI configs, native bridge classes, and MessageCallback invoked from C++.
-keep class com.google.ai.edge.litertlm.** { *; }

# MotoGPS JNI and BLE protocol models passed across native boundaries.
-keep class com.motogps.android.jni.** { *; }

# ONNX Runtime JNI-facing types
-keep class ai.onnxruntime.** { *; }
