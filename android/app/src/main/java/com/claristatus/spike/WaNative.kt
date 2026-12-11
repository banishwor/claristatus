package com.claristatus.spike

/**
 * Guarded access to the whatsapp-rust native surface, shared by the
 * combined app's post dialog (src/main) and the debug spike screen
 * (src/debug). The .so ships only in debug builds for now
 * (src/debug/jniLibs/arm64-v8a, never committed); anywhere it is absent
 * callers get [NativeResult.LibMissing] and degrade to a message — the
 * PC companion route keeps working regardless.
 */

/** Result of one guarded native call: value, or why it could not run. */
sealed interface NativeResult {
    data class Ok(val value: String) : NativeResult
    data object LibMissing : NativeResult
    data class Failed(val message: String) : NativeResult
}

/**
 * WaSpike's init block calls System.loadLibrary, so a missing .so surfaces
 * as ExceptionInInitializerError on first touch and NoClassDefFoundError
 * after that. Catch both (plus UnsatisfiedLinkError for safety). Once
 * init has failed it cannot succeed again in this process — hence
 * "restart the app" in the UI copy.
 */
fun nativeCall(block: () -> String): NativeResult = try {
    NativeResult.Ok(block())
} catch (e: UnsatisfiedLinkError) {
    NativeResult.LibMissing
} catch (e: ExceptionInInitializerError) {
    if (e.cause is UnsatisfiedLinkError) NativeResult.LibMissing
    else NativeResult.Failed("init failed: ${e.cause?.message ?: e.message}")
} catch (e: NoClassDefFoundError) {
    NativeResult.LibMissing
} catch (e: Exception) {
    NativeResult.Failed(e.message ?: e.javaClass.simpleName)
}

/** Pull one key out of a native "k=v k=v" string; null when absent. */
fun kv(raw: String, key: String): String? =
    raw.split(' ').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')
