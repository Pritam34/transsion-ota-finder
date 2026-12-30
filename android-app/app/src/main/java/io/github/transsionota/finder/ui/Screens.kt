package io.github.transsionota.finder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.transsionota.finder.core.DeviceProfile
import io.github.transsionota.finder.core.PartitionManifest
import io.github.transsionota.finder.core.formatBytes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun stripHtmlSimple(raw: String): String =
    raw.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("""</p>""", RegexOption.IGNORE_CASE), "\n\n")
        .replace(Regex("""</li>""", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("""<li[^>]*>""", RegexOption.IGNORE_CASE), "• ")
        .replace(Regex("""<[^>]+>"""), "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&nbsp;", " ")
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()

private fun formatUnixDate(sec: Long): String {
    if (sec <= 0L) return "Unknown"
    return runCatching {
        SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(sec * 1000L))
    }.getOrDefault("Unknown")
}

@Composable
private fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun InfoTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun regionDisplayName(code: String): String = when (code.uppercase()) {
    "OP" -> "OP · Open"
    "IN" -> "IN · India"
    "GL" -> "GL · Global"
    "RU" -> "RU · Russia"
    "TR" -> "TR · Turkey"
    "EU" -> "EU · Europe"
    "EEA" -> "EEA · Europe"
    "ID" -> "ID · Indonesia"
    else -> code.uppercase()
}

// =========================================================================
// TAB 1: UPDATES (Oxygen Updater-inspired step-by-step home screen)
// =========================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdatesScreen(
    state: AppUiState,
    onSelectBrand: (String) -> Unit,
    onSelectModel: (io.github.transsionota.finder.core.TranssionPreset) -> Unit,
    onSelectRegion: (io.github.transsionota.finder.core.RegionPreset) -> Unit,
    onApplyCustomRegion: (String) -> Unit,
    onSetVersionMode: (VersionMode) -> Unit,
    onCheckUpdate: () -> Unit,
    onCopyLink: (String) -> Unit,
    onInspectOta: (String) -> Unit,
    onOpenSubmission: () -> Unit,
) {
    var changelogExpanded by remember { mutableStateOf(true) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showCustomRegionDialog by remember { mutableStateOf(false) }
    val profile = state.activeProfile
    val res = state.checkinResult
    val manifest = state.manifest
    val currentPreset = state.selectedPreset

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Universal mode notice when running on non-Transsion phone
        if (!state.isHostTranssion) {
            item {
                Surface(
                    color = AppColors.SkyContainer.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, AppColors.Sky.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            AppIcons.Devices,
                            contentDescription = null,
                            tint = AppColors.Sky,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Universal mode on ${state.hostDeviceSummary} — select any Transsion model below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // Step-by-Step Selector Card: 1) Company -> 2) Model -> 3) Region -> 4) Version Mode
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    // STEP 1: Company / Brand
                    Text(
                        text = "1. Company",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("Infinix", "TECNO", "Itel").forEach { brand ->
                            val selected = state.selectedBrand.equals(brand, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectBrand(brand) },
                                label = {
                                    Text(
                                        text = brand,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // STEP 2: Device Model Dropdown Picker
                    Text(
                        text = "2. Model",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showModelPicker = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = currentPreset?.marketName ?: (profile?.model ?: "Choose model"),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${profile?.device ?: "-"} · ${profile?.product ?: "-"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "Select ▾",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // STEP 3: Region Selector
                    Text(
                        text = "3. Region",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        currentPreset?.regions.orEmpty().forEach { reg ->
                            val selected = state.customRegionSuffix.isBlank() && state.selectedRegion?.product == reg.product
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectRegion(reg) },
                                label = { Text(regionDisplayName(reg.region), maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                            )
                        }
                        FilterChip(
                            selected = state.customRegionSuffix.isNotBlank(),
                            onClick = { showCustomRegionDialog = true },
                            label = {
                                Text(
                                    text = if (state.customRegionSuffix.isNotBlank()) {
                                        "Custom: ${state.customRegionSuffix}"
                                    } else {
                                        "+ Custom"
                                    },
                                    maxLines = 1,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AppColors.AmberContainer,
                                selectedLabelColor = AppColors.Amber,
                            ),
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    // STEP 4: Version Mode (Latest vs Try Older)
                    Text(
                        text = "4. Version",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        VersionMode.entries.forEach { mode ->
                            val selected = state.versionMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { onSetVersionMode(mode) },
                                label = {
                                    Text(
                                        text = mode.label,
                                        maxLines = 1,
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = if (mode == VersionMode.LATEST) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        AppColors.AmberContainer
                                    },
                                    selectedLabelColor = if (mode == VersionMode.LATEST) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        AppColors.Amber
                                    },
                                ),
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Button(
                        onClick = onCheckUpdate,
                        enabled = !state.isChecking && profile != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            disabledContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    ) {
                        if (state.isChecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (state.versionMode == VersionMode.LATEST) {
                                    "Checking Google Check-in…"
                                } else {
                                    "Sweeping SDK 32–35 & Archive…"
                                },
                                fontWeight = FontWeight.SemiBold,
                            )
                        } else {
                            Icon(AppIcons.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (state.versionMode == VersionMode.LATEST) {
                                    "Check Latest Full OTA"
                                } else {
                                    "Try Older Versions"
                                },
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        // Older versions scan note & candidate list (shown in Try Older mode)
        if (state.olderSearchNote != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, AppColors.Amber.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Older Versions Result",
                            style = MaterialTheme.typography.titleMedium,
                            color = AppColors.Amber,
                        )
                        Text(
                            text = state.olderSearchNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        state.olderCandidates.forEach { item ->
                            Surface(
                                color = MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StatusPill(
                                            text = item.source,
                                            containerColor = AppColors.SkyContainer,
                                            contentColor = AppColors.Sky,
                                        )
                                        if (item.size.isNotBlank()) {
                                            StatusPill(
                                                text = item.size,
                                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                                contentColor = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                    }
                                    Text(item.title, style = MaterialTheme.typography.labelMedium)
                                    if (item.url.isNotBlank()) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TextButton(onClick = { onInspectOta(item.url) }) { Text("Extract") }
                                            TextButton(onClick = { onCopyLink(item.url) }) { Text("Copy Link") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // GitHub Cache Status Banner (if configured / checked)
        if (state.catalogMatch != null) {
            val match = state.catalogMatch
            item {
                Surface(
                    color = if (match.found) AppColors.EmeraldContainer.copy(alpha = 0.7f)
                    else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (match.found) AppColors.Emerald.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.outline,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            AppIcons.Shield,
                            contentDescription = null,
                            tint = if (match.found) AppColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (match.found) "GitHub Cache HIT — Verified Images Available"
                                else "GitHub Cache Status",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = match.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Error card if Check-in failed
        if (state.checkinError != null) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Check-in Failed",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = state.checkinError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // Main Update Hero Card (Oxygen Updater style)
        if (res != null && res.hasUpdate) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, AppColors.Emerald.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val badgeLabel = when {
                                manifest != null -> "${manifest.otaTypeLabel} OTA"
                                res.isFullHint -> "FULL T-Card"
                                else -> "OTA AVAILABLE"
                            }
                            val isFull = manifest?.isIncremental == false || (manifest == null && res.isFullHint)
                            StatusPill(
                                text = badgeLabel,
                                containerColor = if (isFull) AppColors.EmeraldContainer else AppColors.AmberContainer,
                                contentColor = if (isFull) AppColors.Emerald else AppColors.Amber,
                            )
                            StatusPill(
                                text = "Google Check-in",
                                containerColor = AppColors.SkyContainer,
                                contentColor = AppColors.Sky,
                            )
                        }

                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = res.updateTitle.ifBlank { "Transsion OTA Package" },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            InfoTile(
                                label = "Package Size",
                                value = res.updateSize.ifBlank {
                                    manifest?.let { formatBytes(it.archiveSize) } ?: "Check manifest"
                                },
                                modifier = Modifier.weight(1f),
                            )
                            InfoTile(
                                label = "Build Timestamp",
                                value = manifest?.let { formatUnixDate(it.maxTimestamp) } ?: "Inspect to read",
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Direct Google OTA URL",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = res.primaryUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(10.dp),
                            )
                        }

                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { onInspectOta(res.primaryUrl) },
                                modifier = Modifier
                                    .weight(1.25f)
                                    .height(46.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(AppIcons.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Extract boot.img", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = { onCopyLink(res.primaryUrl) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(AppIcons.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Link", maxLines = 1, softWrap = false)
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            onClick = onOpenSubmission,
                            modifier = Modifier.align(Alignment.End),
                        ) {
                            Text("Catalog / GitHub Submission JSON")
                        }
                    }
                }
            }

            // Expandable Changelog Card
            if (res.updateDescription.isNotBlank()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { changelogExpanded = !changelogExpanded },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Changelog", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = if (changelogExpanded) "Hide" else "Show",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            AnimatedVisibility(visible = changelogExpanded) {
                                Column {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = stripHtmlSimple(res.updateDescription),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else if (res != null && !res.hasUpdate) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text("No OTA Returned", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Google Check-in responded OK (${res.settings.size} settings), " +
                                "but returned no OTA URL for ${profile?.product}. Try another region suffix " +
                                "(e.g. OP, IN, GL, RU) or paste a captured OTA URL in the Devices tab.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else if (!state.isChecking) {
            // Friendly Oxygen Updater-style empty state
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    AppIcons.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "Ready to fetch Full T-Card OTA",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Tap \"Check for Full OTA Update\" to query Google's Check-in server directly " +
                                "using synthetic device parameters. No root or Transsion phone required — " +
                                "extract only boot.img / init_boot.img / vbmeta.img over HTTP Range without " +
                                "downloading the full 7–10 GB archive.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "${state.presets.size} live-verified Infinix, TECNO & Itel models bundled",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        // Compact inline Debug preview card if showDebugPanel is ON
        if (state.showDebugPanel && state.debugLogs.isNotEmpty()) {
            item {
                val last = state.debugLogs.last()
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Live Debug · ${last.timestamp} [${last.tag}]",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (last.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = last.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (showModelPicker) {
        val brandModels = state.presets.filter { it.brand.equals(state.selectedBrand, ignoreCase = true) }
        ModelPickerDialog(
            brand = state.selectedBrand,
            models = brandModels,
            selectedId = currentPreset?.id,
            onSelect = {
                showModelPicker = false
                onSelectModel(it)
            },
            onDismiss = { showModelPicker = false },
        )
    }

    if (showCustomRegionDialog) {
        CustomRegionDialog(
            productCode = currentPreset?.code ?: "MODEL",
            initialSuffix = state.customRegionSuffix,
            onApply = {
                showCustomRegionDialog = false
                onApplyCustomRegion(it)
            },
            onDismiss = { showCustomRegionDialog = false },
        )
    }
}

@Composable
private fun ModelPickerDialog(
    brand: String,
    models: List<io.github.transsionota.finder.core.TranssionPreset>,
    selectedId: String?,
    onSelect: (io.github.transsionota.finder.core.TranssionPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(models, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) models
        else models.filter {
            it.marketName.lowercase().contains(q) ||
                it.code.lowercase().contains(q) ||
                it.device.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select $brand Model") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search model or code…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                Column(
                    modifier = Modifier
                        .height(340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    filtered.forEach { m ->
                        val isSel = m.id == selectedId
                        Surface(
                            color = if (isSel) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(m) },
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(
                                    text = m.marketName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "${m.code} · Regions: ${m.regions.joinToString(", ") { it.region }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        Text(
                            text = "No matching $brand models found.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun CustomRegionDialog(
    productCode: String,
    initialSuffix: String,
    onApply: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var suffix by remember { mutableStateOf(initialSuffix) }
    val clean = suffix.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Region Code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Enter a region suffix like OP, IN, GL, RU, TR, EU, EEA, or ID.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = suffix,
                    onValueChange = { suffix = it },
                    label = { Text("Region suffix") },
                    placeholder = { Text("e.g. TR") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Will probe product: $productCode-${clean.ifBlank { "OP" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onApply(clean) },
                enabled = clean.isNotEmpty(),
            ) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

// =========================================================================
// TAB 2: DEVICES (Infinix / TECNO / Itel selector + Custom + Direct URL)
// =========================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesScreen(
    state: AppUiState,
    onBrandFilter: (String) -> Unit,
    onSearchChange: (String) -> Unit,
    onSelectPreset: (io.github.transsionota.finder.core.TranssionPreset, io.github.transsionota.finder.core.RegionPreset) -> Unit,
    onAutoDetect: () -> Unit,
    onOpenCustomDialog: () -> Unit,
    onDirectUrlChange: (String) -> Unit,
    onInspectDirectUrl: (String) -> Unit,
) {
    val filtered = remember(state.presets, state.brandFilter, state.deviceSearch) {
        val q = state.deviceSearch.trim().lowercase()
        state.presets.filter { p ->
            val brandOk = state.brandFilter == "All" || p.brand.equals(state.brandFilter, ignoreCase = true)
            val qOk = q.isEmpty() ||
                p.marketName.lowercase().contains(q) ||
                p.code.lowercase().contains(q) ||
                p.device.lowercase().contains(q) ||
                p.regions.any { it.product.lowercase().contains(q) }
            brandOk && qOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Direct OTA URL Box
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Direct OTA URL (Paste & Extract)", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = state.directOtaUrlInput,
                        onValueChange = onDirectUrlChange,
                        placeholder = { Text("https://android.googleapis.com/packages/ota-api/package/…zip") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onInspectDirectUrl(state.directOtaUrlInput) },
                            enabled = state.directOtaUrlInput.startsWith("http"),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Inspect Partitions")
                        }
                        OutlinedButton(
                            onClick = onOpenCustomDialog,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Custom Profile")
                        }
                    }
                }
            }
        }

        // Auto-Detect Card
        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onAutoDetect() },
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.isHostTranssion) "Auto-Detect This Transsion Phone"
                            else "Host Phone: ${state.hostDeviceSummary}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (state.isHostTranssion) "Tap to read Build.* and check live OTA"
                            else "Select any preset below (works from any Android brand)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.isHostTranssion) {
                        StatusPill("READ", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // Search & Brand Filter Chips
        item {
            OutlinedTextField(
                value = state.deviceSearch,
                onValueChange = onSearchChange,
                leadingIcon = { Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                placeholder = { Text("Search GT 20 Pro, X6871, Camon 30, S25…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("All", "Infinix", "TECNO", "Itel").forEach { brand ->
                    FilterChip(
                        selected = state.brandFilter.equals(brand, ignoreCase = true),
                        onClick = { onBrandFilter(brand) },
                        label = {
                            val count = if (brand == "All") state.presets.size
                            else state.presets.count { it.brand.equals(brand, ignoreCase = true) }
                            Text("$brand ($count)")
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }
        }

        // Device Preset Cards
        items(filtered, key = { it.id }) { preset ->
            val isSelectedModel = state.selectedPreset?.id == preset.id
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(
                    1.dp,
                    if (isSelectedModel) AppColors.Emerald else MaterialTheme.colorScheme.outline,
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = preset.marketName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${preset.device} · SDK ${preset.sdkDefault}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        StatusPill(
                            text = preset.brand,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        preset.regions.forEach { reg ->
                            val isActive = isSelectedModel && state.selectedRegion?.product == reg.product
                            Surface(
                                color = if (isActive) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                contentColor = if (isActive) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onPrimaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable { onSelectPreset(preset, reg) },
                            ) {
                                Text(
                                    text = if (reg.lastKnownSize.isNotBlank()) "${reg.region} · ${reg.lastKnownSize}"
                                    else reg.region,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(12.dp))
        }
    }
}

// =========================================================================
// TAB 3: PARTITIONS (HTTP Range Manifest Inspector + Verified Extractor)
// =========================================================================

@Composable
fun PartitionsScreen(
    state: AppUiState,
    onInspectCurrent: () -> Unit,
    onSearchChange: (String) -> Unit,
    onTogglePartition: (String) -> Unit,
    onSelectRootEssentials: () -> Unit,
    onExtractSelected: () -> Unit,
    onCancelExtract: () -> Unit,
    onVerifyLocalFile: () -> Unit,
    onCopySha: (String) -> Unit,
) {
    val manifest = state.manifest
    val sortedParts = remember(manifest, state.partitionSearch) {
        val q = state.partitionSearch.trim().lowercase()
        manifest?.partitions.orEmpty()
            .filter { q.isEmpty() || it.name.lowercase().contains(q) }
            .sortedWith(
                compareByDescending<PartitionManifest> { it.isCriticalRootPartition }
                    .thenBy { it.name },
            )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header / Summary Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Payload Inspector", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = onVerifyLocalFile) {
                            Text("Verify .img")
                        }
                    }
                    if (manifest != null) {
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill(
                                text = manifest.otaTypeLabel,
                                containerColor = if (!manifest.isIncremental) AppColors.EmeraldContainer else AppColors.AmberContainer,
                                contentColor = if (!manifest.isIncremental) AppColors.Emerald else AppColors.Amber,
                            )
                            StatusPill(
                                text = "${manifest.partitions.size} partitions",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            )
                            StatusPill(
                                text = "Read ${formatBytes(manifest.bytesFetchedForManifest)}",
                                containerColor = AppColors.SkyContainer,
                                contentColor = AppColors.Sky,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Archive: ${formatBytes(manifest.archiveSize)} · minor_version=${manifest.minorVersion} · block=${manifest.blockSize}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (state.isInspecting) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Fetching ZIP64 + CrAU v2 manifest via HTTP Range…", style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = state.inspectError
                                ?: "Check an update on the Updates tab (or paste an OTA URL in Devices) to inspect partitions with ~400 KB of traffic.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.inspectError != null) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.checkinResult?.hasUpdate == true || state.directOtaUrlInput.startsWith("http")) {
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = onInspectCurrent, shape = RoundedCornerShape(10.dp)) {
                                Text("Inspect Current OTA URL")
                            }
                        }
                    }
                }
            }
        }

        // Extraction Progress Card
        if (state.extractProgress.active) {
            val p = state.extractProgress
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AppColors.EmeraldContainer.copy(alpha = 0.55f)),
                    border = BorderStroke(1.dp, AppColors.Emerald.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(p.statusText, style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.height(8.dp))
                        val frac = if (p.totalBytesEstimate > 0L) {
                            (p.bytesDownloaded.toFloat() / p.totalBytesEstimate.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(99.dp)),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Image ${p.partitionIndex}/${p.partitionCount} · ${formatBytes(p.bytesDownloaded)} / ${formatBytes(p.totalBytesEstimate)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = onCancelExtract) {
                                Text("Cancel", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        // Verified Saved Results Card
        if (state.extractedResults.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, AppColors.Emerald),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.CheckCircle, contentDescription = null, tint = AppColors.Emerald, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "SHA-256 Verified & Saved (${state.extractedResults.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = AppColors.Emerald,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        state.extractedResults.forEach { r ->
                            Surface(
                                color = MaterialTheme.colorScheme.background,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clickable { onCopySha(r.sha256) },
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "${r.name}.img (${formatBytes(r.size)})",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                    Text(
                                        text = r.savedLocation,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = "SHA-256: ${r.sha256}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AppColors.Emerald,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (manifest != null) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = state.partitionSearch,
                        onValueChange = onSearchChange,
                        placeholder = { Text("Filter partitions…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onSelectRootEssentials,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Root Essentials")
                    }
                    Button(
                        onClick = onExtractSelected,
                        enabled = state.selectedPartitions.isNotEmpty() && !state.extractProgress.active,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Extract (${state.selectedPartitions.size})")
                    }
                }
            }

            items(sortedParts, key = { it.name }) { part ->
                val checked = part.name in state.selectedPartitions
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        when {
                            checked -> AppColors.Emerald
                            part.isCriticalRootPartition -> AppColors.Sky.copy(alpha = 0.45f)
                            else -> MaterialTheme.colorScheme.outline
                        },
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = part.extractableStandalone) { onTogglePartition(part.name) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            enabled = part.extractableStandalone,
                            onCheckedChange = { onTogglePartition(part.name) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = part.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (part.isCriticalRootPartition) {
                                    Spacer(Modifier.width(6.dp))
                                    StatusPill("BOOT/ROOT", AppColors.SkyContainer, AppColors.Sky)
                                }
                                if (!part.extractableStandalone) {
                                    Spacer(Modifier.width(6.dp))
                                    StatusPill("DIFF", AppColors.AmberContainer, AppColors.Amber)
                                }
                            }
                            Text(
                                text = "${formatBytes(part.newSize)} · ${part.opCounts.entries.joinToString(", ") { "${it.key}×${it.value}" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (part.newSha256.isNotBlank()) {
                                Text(
                                    text = "sha256: ${part.newSha256.take(24)}…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// TAB 4: DEBUG & SETTINGS (Transparent log console + GitHub Catalog + Shizuku)
// =========================================================================

@Composable
fun DebugSettingsScreen(
    state: AppUiState,
    onToggleDebugPanel: (Boolean) -> Unit,
    onSaveCatalogUrl: (String) -> Unit,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onCopyAdbCommand: () -> Unit,
    onPastedLogcatChange: (String) -> Unit,
    onParseLogcat: () -> Unit,
) {
    var catInput by remember(state.catalogUrl) { mutableStateOf(state.catalogUrl) }
    val adbCmd = "adb logcat -d | grep -iE 'ota-api/package|googleapis.com/packages'"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // GitHub Catalog Cache Setting
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("GitHub Catalog Cache (Optional)", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Checked BEFORE querying Google so verified boot images download directly without re-extracting.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = catInput,
                        onValueChange = { catInput = it },
                        placeholder = { Text("https://raw.githubusercontent.com/<user>/<repo>/main/catalog/models.json") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { onSaveCatalogUrl(catInput) },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Save Catalog URL")
                    }
                }
            }
        }

        // Optional Shizuku / ADB Logcat URL Fallback
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Logcat OTA Grabber (Fallback)", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            text = if (state.shizukuInstalled) "Shizuku Found" else "ADB Ready",
                            containerColor = if (state.shizukuInstalled) AppColors.EmeraldContainer else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (state.shizukuInstalled) AppColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "If a real Transsion phone gets a newer incremental update not returned to synthetic profiles, run this command and paste the output below:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onCopyAdbCommand() },
                    ) {
                        Text(
                            text = adbCmd,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = state.pastedLogcatText,
                        onValueChange = onPastedLogcatChange,
                        placeholder = { Text("Paste logcat output line here…") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onCopyAdbCommand, shape = RoundedCornerShape(10.dp)) {
                            Text("Copy ADB Cmd")
                        }
                        Button(onClick = onParseLogcat, shape = RoundedCornerShape(10.dp)) {
                            Text("Extract & Copy URL")
                        }
                    }
                }
            }
        }

        // Transparent Debug Console Toggle + Logs
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Show Live Debug Panel", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Toggle visibility of request/response & SHA-256 logs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = state.showDebugPanel, onCheckedChange = onToggleDebugPanel)
                    }

                    AnimatedVisibility(visible = state.showDebugPanel) {
                        Column {
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = onCopyLogs, shape = RoundedCornerShape(10.dp)) {
                                    Text("Copy Log")
                                }
                                TextButton(onClick = onClearLogs) {
                                    Text("Clear")
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    if (state.debugLogs.isEmpty()) {
                                        Text(
                                            text = "No logs yet.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    } else {
                                        state.debugLogs.asReversed().take(80).forEach { e ->
                                            Text(
                                                text = "${e.timestamp} [${e.tag}] ${e.message}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (e.isError) MaterialTheme.colorScheme.error
                                                else MaterialTheme.colorScheme.onSurface,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                            )
                                            HorizontalDivider(
                                                modifier = Modifier.padding(vertical = 4.dp),
                                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// DIALOGS
// =========================================================================

@Composable
fun CustomProfileDialog(
    initial: DeviceProfile?,
    onDismiss: () -> Unit,
    onApply: (DeviceProfile) -> Unit,
) {
    var brand by remember { mutableStateOf(initial?.brand ?: "Infinix") }
    var model by remember { mutableStateOf(initial?.model ?: "Infinix X6871") }
    var device by remember { mutableStateOf(initial?.device ?: "Infinix-X6871") }
    var product by remember { mutableStateOf(initial?.product ?: "X6871-OP") }
    var sdkText by remember { mutableStateOf((initial?.sdkVersion ?: 34).toString()) }
    var fingerprint by remember { mutableStateOf(initial?.fingerprint ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Transsion Profile") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Only brand + model + device + product region suffix are required (leave fingerprint empty to synthesize automatically).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(brand, { brand = it }, label = { Text("Brand (Infinix / TECNO / Itel)") }, singleLine = true)
                OutlinedTextField(model, { model = it }, label = { Text("Model (e.g. Infinix X6871)") }, singleLine = true)
                OutlinedTextField(device, { device = it }, label = { Text("Device (e.g. Infinix-X6871)") }, singleLine = true)
                OutlinedTextField(product, { product = it }, label = { Text("Product+Region (e.g. X6871-OP)") }, singleLine = true)
                OutlinedTextField(sdkText, { sdkText = it.filter(Char::isDigit) }, label = { Text("SDK Version (e.g. 34)") }, singleLine = true)
                OutlinedTextField(fingerprint, { fingerprint = it }, label = { Text("Fingerprint (optional)") }, maxLines = 2)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val sdk = sdkText.toIntOrNull()?.coerceIn(26, 37) ?: 34
                    onApply(
                        DeviceProfile(
                            brand = brand.trim(),
                            manufacturer = brand.trim(),
                            model = model.trim(),
                            device = device.trim(),
                            product = product.trim(),
                            sdkVersion = sdk,
                            timestamp = 1672531200L,
                            fingerprint = fingerprint.trim(),
                            isCustom = true,
                        ),
                    )
                },
                enabled = brand.isNotBlank() && product.isNotBlank() && device.isNotBlank(),
            ) {
                Text("Apply & Check")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun VerifyResultDialog(
    result: io.github.transsionota.finder.core.VerifyFileResult,
    onCopySha: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (result.matchesExpected) {
                    true -> "SHA-256 Match — Verified!"
                    false -> "SHA-256 MISMATCH!"
                    null -> "File SHA-256 Computed"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("File: ${result.fileName}", style = MaterialTheme.typography.bodyMedium)
                Text("Size: ${formatBytes(result.size)} (${result.size} bytes)", style = MaterialTheme.typography.bodySmall)
                if (result.matchedPartition != null) {
                    Text(
                        text = if (result.matchesExpected == true) {
                            "Matches manifest partition '${result.matchedPartition}'"
                        } else {
                            "Does NOT match manifest partition '${result.matchedPartition}'!"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (result.matchesExpected == true) AppColors.Emerald else MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = result.sha256,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onCopySha(result.sha256) }) { Text("Copy SHA-256") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
fun SubmissionJsonDialog(
    json: String,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("GitHub Catalog Entry JSON") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "Check models.json for duplicates before submitting. No secret tokens are stored in this app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = json,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onCopy) { Text("Copy JSON") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
