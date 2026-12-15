package io.github.artcraftandroid.capcraft

import android.content.Intent

/**
 * The ClariStatus handoff: when the host launches [MainActivity] for a result with
 * [EXTRA_HANDOFF] set, a finished video export is not published to MediaStore; instead the
 * exported file's path is returned to the caller as [EXTRA_EXPORT_PATH] with RESULT_OK and
 * the editor activity finishes. The file stays in the app cache (`cache/exports/`), so the
 * caller should copy it promptly. Export settings are preset to a 1440 short side at
 * 50 Mbps (see EditorScreen); the user can still change them in the export sheet.
 */
object ClariStatusHandoff {
    const val EXTRA_HANDOFF = "claristatus_handoff"
    const val EXTRA_EXPORT_PATH = "claristatus_export_path"
    const val EXTRA_AUTO_CONVERT = "claristatus_auto_convert"

    /** Whether the current editor launch asked for the handoff. */
    @Volatile
    var enabled: Boolean = false
        private set

    /**
     * Destination chosen for the next export: true = Post HD (export
     * intermediate, hand straight to ClariStatus conversion/post, no
     * Saved page); false = Export (publish to device, Saved page,
     * optional Post to WhatsApp from the saved file). Reset by deliver.
     */
    @Volatile
    var postHd: Boolean = false

    /**
     * Set by [MainActivity]; invoked once with the exported file's path
     * and whether ClariStatus should auto-start conversion on receipt
     * (Saved page "Post to WhatsApp": already edited, so no basic-edit
     * landing). Post HD passes false for now; its landing is unchanged
     * until the direct-encoder route is decided.
     */
    @Volatile
    var onExported: ((String, Boolean) -> Unit)? = null

    fun update(intent: Intent?) {
        enabled = intent?.getBooleanExtra(EXTRA_HANDOFF, false) ?: false
    }

    /** Hands [path] to the caller and clears the handoff, so it fires at most once. */
    fun deliver(path: String, autoConvert: Boolean = false) {
        val callback = onExported
        onExported = null
        enabled = false
        postHd = false
        callback?.invoke(path, autoConvert)
    }
}
