package com.claristatus.spike

/**
 * JNI surface v3 (combined convert+post) (Friday, Rust harness side; Sophi integrates).
 * Lives in src/main for the combined build; package name is load-
 * bearing — JNI symbols are Java_com_claristatus_spike_WaSpike_*.
 * Call nativeStart from a background thread; poll nativeState() for phase
 * and nativePairCode() for the 8-digit code to show the user.
 *
 * All returned strings are key=value pairs, counts/mode names only:
 * no JIDs, no names, no pair code inside nativeState.
 */
object WaSpike {
    init { System.loadLibrary("claristatus_wa_spike") }
    external fun nativeVersion(): String

    /**
     * dbPath: app-private file, session persists in sqlite there.
     * Android side MUST exclude it from backup/transfer.
     * phone: digits incl. country code, or "" to resume session only.
     */
    external fun nativeStart(dbPath: String, phone: String): String

    /** Current pair code, or "" when none / expired / connected. */
    external fun nativePairCode(): String
    external fun nativeLogout(): String

    /**
     * Distinct phases, never collapsed:
     * phase=not-started|starting|pair-code-pending|pair-code-expired|
     * pair-code-error|connected|disconnected|logged-out|error
     * plus pair_code_remaining_s, pair_code_refresh_requests,
     * connect_count, disconnect_count, reconnect_count,
     * last_disconnect_reason, error.
     * On pair-code-expired / refresh request, Android decides whether to
     * re-request (native never auto-retries: throttling risk).
     */
    external fun nativeState(): String

    /**
     * Counts-only audience/contact-sync observation.
     * audience_observed=false or fail_closed=true => do not post.
     * contacts_seen completeness is unproven until the phone test.
     */
    external fun nativeAudienceCounts(): String

    /**
     * Thumbnail interface: validate converter JPEG before posting.
     * "ok thumb_bytes=N thumb_width=W thumb_height=H" or "error: ...".
     * Spike cap 512 KiB; flag in #dev if real thumbs exceed it.
     */
    external fun nativeThumbnailInfo(thumbPath: String): String

    /**
     * Blocking: call off the main thread. No recipients argument: native
     * derives them from the observed audience (allow_list only proven;
     * contacts/deny/unknown/custom/close-friends all refuse fail-closed).
     * App supplies path/thumb/duration/width/height from the encode
     * result; thumbPath is REQUIRED and must be a valid JPEG.
     * Evidence proves upload bytes as-is only; quality needs
     * received-file numbers from Bani's phone test.
     */
    /** Lines "handle\tDisplay Name"; opaque handles only, no JIDs. */
    external fun nativeContacts(): String
    external fun nativeDeliveryDirectory(salt: String): String
    external fun nativeRegisterManualContact(e164Digits: String): String
    external fun nativeSendVideoToContact(
        handle: String, path: String, thumbPath: String, durationS: Int,
        caption: String, width: Int, height: Int
    ): String
    external fun nativePostVideoStatus(
        path: String, thumbPath: String, durationS: Int, caption: String,
        width: Int, height: Int
    ): String
}
