# Preserva assinatura JNI do modulo :core:crypto-jni sob R8 full mode
-keep class br.com.cryp.core.crypto.NativeVaultBridge {
    native <methods>;
}
-keep class br.com.cryp.core.crypto.NativeOpenPayload { *; }
-keep class br.com.cryp.core.crypto.NativeCreatePayload { *; }
-keep class br.com.cryp.core.crypto.VaultJsonDto { *; }
-keep class br.com.cryp.core.crypto.NoteJsonDto { *; }
