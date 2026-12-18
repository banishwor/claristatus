package com.claristatus.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.claristatus.app.EmptyPickerScreen
import com.claristatus.app.data.model.SplitSegment
import com.claristatus.app.data.model.TrimRange
import com.claristatus.app.ui.components.PureStatusEditorCard
import com.claristatus.app.ui.components.TranscodeProgressDialog
import com.claristatus.app.ui.theme.ClariStatusTheme
import com.claristatus.app.ui.theme.ObsidianBackground

/**
 * Compile-only previews for the main screens (UI pack C7), so layout
 * regressions have a cheap local check. Sample data lives here only;
 * nothing in this file runs in the app.
 */
@Preview(showBackground = true)
@Composable
private fun EmptyPickerPreview() {
    ClariStatusTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBackground)
        ) {
            EmptyPickerScreen(onPickVideo = {})
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun EditorCardPreview() {
    ClariStatusTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBackground)
        ) {
            PureStatusEditorCard(
                splitSegments = listOf(
                    SplitSegment(partIndex = 1, totalParts = 2, trimRange = TrimRange(0L, 30_000L)),
                    SplitSegment(partIndex = 2, totalParts = 2, trimRange = TrimRange(30_000L, 55_000L))
                ),
                selectedPartIndex = 1,
                qualityOption = "1080p",
                splitDurationMs = 30_000L,
                onSelectPart = {},
                onQualitySelected = {},
                onSplitDurationSelected = {},
                onToggleTrimEditor = {},
                onCompress = {}
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TranscodeProgressPreview() {
    ClariStatusTheme {
        TranscodeProgressDialog(
            progressPercentage = 40,
            currentPart = 2,
            totalParts = 3,
            onCancel = {}
        )
    }
}
