package com.claristatus.app.ui.components

internal fun captionForPart(text: String, index: Int) = if (index == 0) text.trim() else ""

internal fun confirmedAudience(observed: Boolean, blocked: Boolean, mode: String, count: String): Int? =
    count.toIntOrNull()?.takeIf { observed && !blocked && mode == "allow_list" && it > 0 }

internal fun pendingParts(size: Int, confirmed: Set<Int>, only: Int?): List<Int> =
    (0 until size).filter { it !in confirmed && (only == null || only == it) }
