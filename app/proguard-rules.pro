# Minimal R8 / ProGuard rules for Groo release builds.
# Room, Biometric, DataStore, Navigation, and Coroutines supply their own
# targeted consumer keep rules via AARs.

# Strip verbose debug/info logging calls from release bytecode.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Remove unneeded Kotlin runtime parameter/assertion checks in optimized release.
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkNotNull(java.lang.Object);
    public static void checkNotNull(java.lang.Object, java.lang.String);
    public static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
    public static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullParameter(java.lang.Object, java.lang.String);
}

# Preserve Groo enum values referenced by name (DataStore AppearanceMode persistence).
-keepclassmembers enum com.groo.app.data.settings.AppearanceMode {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Preserve source/line mapping info obfuscated safely for crash diagnostics.
-renamesourcefileattribute SourceFile
