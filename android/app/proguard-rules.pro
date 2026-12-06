# Everything is referenced from code; no reflection. Strip all logging calls.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
