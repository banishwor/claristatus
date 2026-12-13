package com.claristatus.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.res.stringResource
import com.claristatus.app.R
import com.claristatus.app.domain.CompanionDiscoveryPhase
import com.claristatus.app.domain.PhoneNumberValidation
import com.claristatus.app.domain.PhoneNumberValidator
import com.claristatus.app.ui.CompanionSendUiState
import com.claristatus.app.ui.theme.*

/**
 * Stateless (UI pack B1): all state lives in the ViewModel's
 * [CompanionSendUiState], so rotating mid-send recreates this dialog
 * onto the in-flight send instead of losing it.
 */
@Composable
fun CompanionSendDialog(
    state: CompanionSendUiState,
    onServerIpChange: (String) -> Unit,
    onPhoneNumberChange: (String) -> Unit,
    onToggleManualIp: () -> Unit,
    onToggleHotspotHelp: () -> Unit,
    onScanAgain: () -> Unit,
    onSend: () -> Unit,
    onRetryInterrupted: () -> Unit = {},
    onDiscardInterrupted: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val discoveredPc = state.discoveredPc
    val statusMessage = state.statusMessage
    val phoneValidation = PhoneNumberValidator.validate(state.phoneNumber)
    // An empty untouched field shows the format hint, never a red
    // error; clearing a typed number does surface the empty error.
    val showPhoneError = phoneValidation.isMalformed ||
        (phoneValidation == PhoneNumberValidation.EMPTY && state.phoneNumberTouched)

    Dialog(onDismissRequest = { if (!state.isSending) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = ObsidianSurface,
            border = BorderStroke(1.dp, ObsidianBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Computer,
                        contentDescription = null,
                        tint = EmeraldPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.send_via_pc_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = stringResource(R.string.send_via_pc_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                        // Which part this dialog sends, so a multi-part
                        // batch never leaves the user guessing. A send
                        // restored after process death knows its part
                        // but not the total.
                        val partIndex = state.partIndex
                        val totalParts = state.totalParts
                        if (partIndex != null && totalParts != null && totalParts > 1) {
                            Text(
                                text = stringResource(
                                    R.string.part_of_total,
                                    partIndex,
                                    totalParts
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = EmeraldPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        } else if (partIndex != null && totalParts == null) {
                            Text(
                                text = stringResource(R.string.part_number, partIndex),
                                style = MaterialTheme.typography.bodySmall,
                                color = EmeraldPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                HorizontalDivider(color = ObsidianBorder)

                // 1. Auto-Discovery State Cards
                if (discoveredPc != null) {
                    Surface(
                        color = SuccessGreen.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = stringResource(R.string.connected),
                                tint = SuccessGreen,
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.connected_to_pc, discoveredPc?.name.orEmpty()),
                                    fontWeight = FontWeight.Bold,
                                    color = SuccessGreen,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = stringResource(R.string.pc_ip_port, discoveredPc?.ip.orEmpty(), discoveredPc?.port ?: 0),
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            IconButton(
                                onClick = onScanAgain,
                                enabled = !state.isSending && !state.isSearchingCompanion
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = stringResource(R.string.scan_again),
                                    tint = SuccessGreen,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                } else if (state.isSearchingCompanion) {
                    Surface(
                        color = ObsidianCard,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = EmeraldPrimary
                                )
                                // Real progress, not a time promise:
                                // UDP attempt count, then addresses
                                // checked out of the sweep total.
                                val progress = state.discoveryProgress
                                Text(
                                    text = when {
                                        progress == null ->
                                            stringResource(R.string.auto_scanning_pc)
                                        progress.phase ==
                                            CompanionDiscoveryPhase.UDP_BROADCAST ->
                                            stringResource(
                                                R.string.scanning_pc_attempt,
                                                progress.attempt,
                                                progress.maxAttempts
                                            )
                                        else -> stringResource(
                                            R.string.scanning_subnet_progress,
                                            progress.subnetPrefix.orEmpty(),
                                            progress.checkedAddresses,
                                            progress.totalAddresses
                                        )
                                    },
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            val scanProgress = state.discoveryProgress
                            if (scanProgress != null &&
                                scanProgress.phase ==
                                CompanionDiscoveryPhase.SUBNET_SCAN &&
                                scanProgress.totalAddresses > 0
                            ) {
                                LinearProgressIndicator(
                                    progress = { scanProgress.fraction },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = EmeraldPrimary,
                                    trackColor = ObsidianBorder
                                )
                            }
                        }
                    }
                } else {
                    // Not discovered card
                    Surface(
                        color = ObsidianCard,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Wifi,
                                    contentDescription = null,
                                    tint = WarningYellow,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.pc_not_found),
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            TextButton(
                                onClick = onScanAgain,
                                enabled = !state.isSending,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = null,
                                        tint = EmeraldPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(stringResource(R.string.scan_again), color = EmeraldPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // Phone Number Field. Supporting text is always shown:
                // the format hint normally, an inline error for clearly
                // malformed input, and a warning (Send stays enabled)
                // for a bare 10-digit number.
                OutlinedTextField(
                    value = state.phoneNumber,
                    onValueChange = onPhoneNumberChange,
                    label = { Text(stringResource(R.string.whatsapp_number_label)) },
                    placeholder = { Text(stringResource(R.string.whatsapp_number_placeholder)) },
                    supportingText = {
                        when {
                            showPhoneError -> Text(
                                text = stringResource(
                                    when (phoneValidation) {
                                        PhoneNumberValidation.LEADING_ZERO ->
                                            R.string.whatsapp_number_error_leading_zero
                                        PhoneNumberValidation.TOO_SHORT ->
                                            R.string.whatsapp_number_error_too_short
                                        PhoneNumberValidation.MALFORMED -> R.string.whatsapp_number_error_malformed
                                        PhoneNumberValidation.TOO_LONG ->
                                            R.string.whatsapp_number_error_too_long
                                        else -> R.string.whatsapp_number_error_empty
                                    }
                                ),
                                color = ErrorRed
                            )
                            phoneValidation == PhoneNumberValidation.MISSING_COUNTRY_CODE -> Text(
                                text = stringResource(R.string.whatsapp_number_warning_country_code),
                                color = WarningYellow
                            )
                            else -> Text(
                                text = stringResource(R.string.whatsapp_number_hint),
                                color = TextSecondary
                            )
                        }
                    },
                    isError = showPhoneError,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = EmeraldPrimary,
                        unfocusedBorderColor = ObsidianBorder,
                        errorBorderColor = ErrorRed,
                        errorLabelColor = ErrorRed,
                        errorSupportingTextColor = ErrorRed
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // Manual IP Toggle (if auto-discovered, hidden by default to keep it simple)
                if (discoveredPc != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onToggleManualIp() },
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (!state.showManualIp) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = null,
                                    tint = TextSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                text = if (state.showManualIp) stringResource(R.string.hide_manual_ip) else stringResource(R.string.change_ip_manually),
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // PC IP Field (shown if no discovery or toggled manually)
                AnimatedVisibility(visible = discoveredPc == null || state.showManualIp) {
                    OutlinedTextField(
                        value = state.serverIp,
                        onValueChange = onServerIpChange,
                        label = { Text(stringResource(R.string.pc_local_ip_label)) },
                        placeholder = { Text(stringResource(R.string.pc_local_ip_placeholder)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = EmeraldPrimary,
                            unfocusedBorderColor = ObsidianBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Hotspot Helper Toggle Link
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onToggleHotspotHelp() },
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (state.showHotspotHelp) Icons.Default.KeyboardArrowUp else Icons.Default.Lightbulb,
                            contentDescription = null,
                            tint = EmeraldPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (state.showHotspotHelp) stringResource(R.string.hide_hotspot_guide) else stringResource(R.string.router_blocking_hotspot),
                            color = EmeraldPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // 2. Mobile Hotspot Assistance Card (shown if toggled or on connection error)
                AnimatedVisibility(visible = state.showHotspotHelp || (state.isError && (statusMessage?.contains("connect", ignoreCase = true) == true || statusMessage?.contains("fail", ignoreCase = true) == true))) {
                    Surface(
                        color = ObsidianCard,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lightbulb,
                                    contentDescription = null,
                                    tint = EmeraldPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = stringResource(R.string.hotspot_fix_title),
                                    fontWeight = FontWeight.Bold,
                                    color = EmeraldPrimary,
                                    fontSize = 12.sp
                                )
                            }
                            Text(
                                text = stringResource(R.string.hotspot_guide),
                                color = TextSecondary,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }

                if (statusMessage != null) {
                    Surface(
                        color = if (state.isError) ErrorRed.copy(alpha = 0.15f) else SuccessGreen.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusMessage.orEmpty(),
                            color = if (state.isError) ErrorRed else SuccessGreen,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (state.interruptedSend) {
                    // Restored after process death, outcome unknown:
                    // explicit choice only — Retry re-checks status
                    // before any fresh send, Discard drops the record.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            enabled = !state.isSending,
                            colors = ButtonDefaults.textButtonColors(contentColor = TextSecondary)
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(
                            onClick = onDiscardInterrupted,
                            enabled = !state.isSending,
                            colors = ButtonDefaults.textButtonColors(contentColor = ErrorRed)
                        ) {
                            Text(stringResource(R.string.discard_send))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onRetryInterrupted,
                            enabled = !state.isSending && phoneValidation.canSend,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldPrimary,
                                contentColor = ObsidianBackground
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (state.isSending) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = ObsidianBackground,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.retry_send), fontWeight = FontWeight.Bold)
                        }
                    }
                } else Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !state.isSending,
                        colors = ButtonDefaults.textButtonColors(contentColor = TextSecondary)
                    ) {
                        Text(stringResource(R.string.cancel))
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Button(
                        onClick = onSend,
                        enabled = !state.isSending && phoneValidation.canSend,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = ObsidianBackground
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (state.isSending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = ObsidianBackground,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.sending))
                        } else {
                            Icon(imageVector = Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.send_to_status), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
