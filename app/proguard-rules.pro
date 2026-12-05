# Keep Gson models if R8/ProGuard is enabled later
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.flightlogger.app.domain.model.** { *; }
-keep class com.flightlogger.app.data.remote.** { *; }
