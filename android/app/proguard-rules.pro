# Ferrostar calls its Rust engine through JNA, which finds classes and fields by name.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class uniffi.** { *; }
-dontwarn java.awt.**

# The routing engine creates and reads these from C++, by name.
-keep class com.valhalla.valhalla.ValhallaKotlin { *; }
-keep class com.valhalla.valhalla.http.** { *; }
# Its errors are read by reflection.
-keepclassmembers class com.valhalla.valhalla.ErrorResponse { *; }
-keep class kotlin.Metadata { *; }
