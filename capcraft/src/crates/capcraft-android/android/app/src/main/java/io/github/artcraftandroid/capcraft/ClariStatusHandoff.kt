package io.github.artcraftandroid.capcraft

import android.content.Intent
import androidx.compose.runtime.Composable
import io.github.artcraftandroid.capcraft.core.MobileSession

/** Direct posting consumes the live session. The Saved page can separately
 * return a published export to the host through the activity result. */
object ClariStatusHandoff {
    const val EXTRA_HANDOFF = "claristatus_handoff"
    const val EXTRA_EXPORT_PATH = "claristatus_export_path"
    const val EXTRA_AUTO_CONVERT = "claristatus_auto_convert"

    @Volatile
    var enabled: Boolean = false
        private set

    // Installed by the host without capturing an Activity or a project.
    var directPost: (@Composable (MobileSession, () -> Unit) -> Unit)? = null

    /**
     * Set by [MainActivity]; invoked once with the exported file's path
     * and whether ClariStatus should auto-start conversion on receipt
     * (Saved page "Post to WhatsApp": already edited, so no basic-edit
     * landing). Direct Post HD consumes the session separately.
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
        callback?.invoke(path, autoConvert)
    }
}
