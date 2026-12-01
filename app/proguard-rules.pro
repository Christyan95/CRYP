# R8 Full Mode - Hardening de Release CRYP

# Remove completamente chamadas de log em builds de release (Zero Vazamento Logcat)
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# Mantem apenas atributos necessarios ao Kotlin Serialization / JNI
-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses,EnclosingMethod
