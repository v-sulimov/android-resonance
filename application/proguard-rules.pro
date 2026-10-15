# Application-specific ProGuard/R8 rules.
# Note: Consumer ProGuard rules from dependencies (such as libsubsonic and AndroidX) are automatically merged by R8.

-keepattributes SourceFile,LineNumberTable

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
