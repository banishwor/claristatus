package com.claristatus.app.ui.theme

import androidx.compose.ui.graphics.Color

// Premium Emerald & Obsidian Palette
val EmeraldPrimary = Color(0xFF00E676)
val EmeraldLight = Color(0xFF69F0AE)
// Blue accent (UI pack C5: previously misnamed as an emerald).
val AccentBlue = Color(0xFF00B0FF)

val ObsidianBackground = Color(0xFF0F141C)
val ObsidianSurface = Color(0xFF192231)
val ObsidianCard = Color(0xFF222D40)
val ObsidianBorder = Color(0xFF2D3C55)

val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFF94A3B8)

// Warning amber (Material Amber 500).
val WarningYellow = Color(0xFFFFC107)
val ErrorRed = Color(0xFFFF5252)
val SuccessGreen = Color(0xFF00E676)
val BadgeHd = Color(0xFF7C4DFF)

// Editor card palette (UI pack C1 tokens, C8 dark values). The card used
// to be a light sheet over the dark Obsidian UI; with dark-only (C8) the
// tokens now carry dark values mapped by role onto the Obsidian palette,
// preserving the card's three elevation steps (card -> panel -> inner
// container) and its text hierarchy. EditorEmerald now equals
// EmeraldPrimary: one green across the app. EditorMutedFill and
// EditorBadgeRed keep their values — both already read correctly on dark
// (muted fills / red badge with white text).
val EditorCardBackground = Color(0xFF192231) // ObsidianSurface
val EditorPanelBackground = Color(0xFF222D40) // ObsidianCard
val EditorInnerSurface = Color(0xFF2D3C55) // ObsidianBorder value; containers nested on the panel
val EditorBorderLight = Color(0xFF2D3C55) // ObsidianBorder
val EditorBorder = Color(0xFF3A4A63) // one step lighter than ObsidianBorder; preserves the two border weights
val EditorInk = Color(0xFFE2E8F0)
val EditorInkStrong = Color(0xFFF1F5F9) // TextPrimary
val EditorTextLabel = Color(0xFFCBD5E1)
val EditorTextMuted = Color(0xFF94A3B8) // TextSecondary
val EditorMutedFill = Color(0xFF94A3B8) // TextSecondary value; unchanged
val EditorSelectionBlue = Color(0xFF00B0FF) // AccentBlue
val EditorEmerald = Color(0xFF00E676) // EmeraldPrimary
val EditorBadgeRed = Color(0xFFEF4444) // unchanged; better white-text contrast than ErrorRed
