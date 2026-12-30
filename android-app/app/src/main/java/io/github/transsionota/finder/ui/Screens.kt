package io.github.transsionota.finder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.transsionota.finder.core.DeviceProfile
import io.github.transsionota.finder.core.PartitionManifest
import io.github.transsionota.finder.core.RegionPreset
import io.github.transsionota.finder.core.TranssionPreset
import io.github.transsionota.finder.core.VerifyFileResult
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

@Composable
private fun StatusPill(text: String, bg: Color, fg: Color) {
    Surface(color = bg, contentColor = fg, shape = CircleShape) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun GlassChip(
    label: String,
    selected: Boolean,
    colors: GlassColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentOverride: Color? = null,
) {
    val shape = CircleShape
    val chipMod = if (selected) {
        modifier
            .height(38.dp)
            .clip(shape)
            .then(
                if (accentOverride != null) {
                    Modifier.background(accentOverride.copy(alpha = 0.22f)).border(1.dp, accentOverride, shape)
                } else {
                    Modifier.appAccentSurface(colors, shape)
                },
            )
            .clickable(onClick = onClick)
    } else {
        modifier
            .height(38.dp)
            .clip(shape)
            .background(colors.surfaceSoft)
            .border(1.dp, colors.border, shape)
            .clickable(onClick = onClick)
    }
    val fg = when {
        selected && accentOverride != null -> accentOverride
        selected -> onAccentColor(colors.seed)
        else -> colors.text.copy(alpha = 0.88f)
    }
    Box(modifier = chipMod.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun InfoTile(label: String, value: String, colors: GlassColors, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceSoft)
            .border(1.dp, colors.border.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column {
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = colors.muted)
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// =========================================================================
// TAB 1: UPDATES (Clean Liquid Glass home with Bubu & Dudu mascot!)
// =========================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdatesScreen(
    state: AppUiState,
    colors: GlassColors,
    listState: LazyListState,
    onSelectBrand: (String) -> Unit,
    onSelectModel: (TranssionPreset) -> Unit,
    onSelectRegion: (RegionPreset) -> Unit,
    onApplyCustomRegion: (String) -> Unit,
    onSetVersionMode: (VersionMode) -> Unit,
    onCheckUpdate: () -> Unit,
    onDeepScan: () -> Unit,
    onCopyLink: (String) -> Unit,
    onDownloadFullOta: (String, String) -> Unit,
    onExtractImages: (String) -> Unit,
    onExtractChain: (List<String>, String) -> Unit,
) {
    var changelogExpanded by remember { mutableStateOf(true) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showCustomRegionDialog by remember { mutableStateOf(false) }
    val profile = state.activeProfile
    val res = state.checkinResult
    val manifest = state.manifest
    val currentPreset = state.selectedPreset
    val cardShape = RoundedCornerShape(colors.cardRadiusDp.dp)

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .rubberBandOverscroll(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Subtle status pill (auto-detected Transsion OR universal mode)
        item {
            val pillBg = if (state.isHostTranssion) colors.pass.copy(alpha = 0.16f) else colors.seed2.copy(alpha = 0.15f)
            val pillFg = if (state.isHostTranssion) colors.pass else colors.seed2
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(pillBg)
                    .border(1.dp, pillFg.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 13.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (state.isHostTranssion) AppIcons.CheckCircle else AppIcons.Devices,
                    contentDescription = null,
                    tint = pillFg,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = if (state.isHostTranssion) {
                        "Auto-detected: ${state.hostDeviceSummary}"
                    } else {
                        "Universal mode · ${state.hostDeviceSummary}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.text,
                    maxLines = 2,
                )
            }
        }

        // Main Hero Setup Card with peeking interactive Bubu & Dudu mascot!
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    BearDuoPeek(mood = state.bearMood)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(colors = colors, shape = cardShape)
                        .padding(18.dp),
                ) {
                    // 1. Company
                    Text("Company", style = MaterialTheme.typography.labelMedium, color = colors.muted)
                    Spacer(Modifier.height(7.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Infinix", "TECNO", "Itel").forEach { brand ->
                            GlassChip(
                                label = brand,
                                selected = state.selectedBrand.equals(brand, ignoreCase = true),
                                colors = colors,
                                onClick = { onSelectBrand(brand) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // 2. Model Picker
                    Text("Model", style = MaterialTheme.typography.labelMedium, color = colors.muted)
                    Spacer(Modifier.height(7.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.surfaceSoft)
                            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                            .clickable { showModelPicker = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentPreset?.marketName ?: (profile?.model ?: "Choose model"),
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${profile?.device ?: "-"} · ${profile?.product ?: "-"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.muted,
                            )
                        }
                        Text(
                            text = "Select ▾",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.seed,
                        )
                    }

                    Spacer(Modifier.height(14.dp))

                    // 3. Region
                    Text("Region", style = MaterialTheme.typography.labelMedium, color = colors.muted)
                    Spacer(Modifier.height(7.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        currentPreset?.regions.orEmpty().forEach { reg ->
                            val selected = state.customRegionSuffix.isBlank() && state.selectedRegion?.product == reg.product
                            GlassChip(
                                label = regionDisplayName(reg.region),
                                selected = selected,
                                colors = colors,
                                onClick = { onSelectRegion(reg) },
                            )
                        }
                        GlassChip(
                            label = if (state.customRegionSuffix.isNotBlank()) "Custom: ${state.customRegionSuffix}" else "+ Custom",
                            selected = state.customRegionSuffix.isNotBlank(),
                            colors = colors,
                            accentOverride = colors.warn,
                            onClick = { showCustomRegionDialog = true },
                        )
                    }

                    Spacer(Modifier.height(14.dp))

                    // 4. Version (Latest / Try Older)
                    Text("Version", style = MaterialTheme.typography.labelMedium, color = colors.muted)
                    Spacer(Modifier.height(7.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VersionMode.entries.forEach { mode ->
                            GlassChip(
                                label = mode.label,
                                selected = state.versionMode == mode,
                                colors = colors,
                                accentOverride = if (mode == VersionMode.TRY_OLDER) colors.warn else null,
                                onClick = { onSetVersionMode(mode) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    // Liquid Glass Primary CTA
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .appAccentSurface(colors, RoundedCornerShape(16.dp))
                            .clickable(enabled = !state.isChecking && profile != null) { onCheckUpdate() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.isChecking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = onAccentColor(colors.seed),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Checking…",
                                    color = onAccentColor(colors.seed),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                )
                            } else {
                                Icon(
                                    imageVector = AppIcons.Refresh,
                                    contentDescription = null,
                                    tint = onAccentColor(colors.seed),
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (state.versionMode == VersionMode.LATEST) "Check Latest OTA" else "Try Older Versions",
                                    color = onAccentColor(colors.seed),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                )
                            }
                        }
                    }
                }
            }
        }

        // GitHub Cache hit banner (only shown when actually found!)
        if (state.catalogMatch?.found == true) {
            val match = state.catalogMatch
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(colors, RoundedCornerShape(18.dp), borderTint = colors.pass)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(AppIcons.Shield, contentDescription = null, tint = colors.pass, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Cached Verified Images Ready", style = MaterialTheme.typography.labelMedium, color = colors.pass)
                        Text(match.statusMessage, style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    }
                }
            }
        }

        // Older Versions Result Card
        if (state.olderSearchNote != null) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(colors, cardShape, borderTint = colors.warn)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Older Versions", style = MaterialTheme.typography.titleMedium, color = colors.warn)
                    Text(state.olderSearchNote, style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    state.olderCandidates.forEach { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceSoft)
                                .border(1.dp, colors.border.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusPill(item.source, colors.seed2.copy(alpha = 0.18f), colors.seed2)
                                if (item.size.isNotBlank()) {
                                    StatusPill(item.size, colors.surfaceSolid, colors.text)
                                }
                            }
                            Text(item.title, style = MaterialTheme.typography.labelMedium, color = colors.text)
                            if (item.url.isNotBlank()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { onExtractImages(item.url) }) { Text("Extract Images") }
                                    TextButton(onClick = { onDownloadFullOta(item.url, item.title) }) { Text("Download Full") }
                                    TextButton(onClick = { onCopyLink(item.url) }) { Text("Copy") }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Error card
        if (state.checkinError != null) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(colors, cardShape, borderTint = colors.err)
                        .padding(16.dp),
                ) {
                    Text("Could not reach update server", style = MaterialTheme.typography.titleMedium, color = colors.err)
                    Spacer(Modifier.height(4.dp))
                    Text(state.checkinError, style = MaterialTheme.typography.bodySmall, color = colors.text)
                }
            }
        }

        // Clean Consumer OTA Result Card (shows LATEST hop in chain + Extract Latest Images + Download + Copy Link!)
        if (res != null && res.hasUpdate) {
            val latestHop = state.otaChain.lastOrNull()
            val isChainLatestDelta = latestHop != null && latestHop.hop > 0
            val heroTitle = latestHop?.title?.ifBlank { res.updateTitle } ?: res.updateTitle
            val heroSize = latestHop?.size?.ifBlank { res.updateSize } ?: res.updateSize
            val heroUrl = latestHop?.url?.ifBlank { res.primaryUrl } ?: res.primaryUrl
            val heroDate = latestHop?.postTimestamp?.takeIf { it > 0L }?.let { formatUnixDate(it) }
                ?: manifest?.let { formatUnixDate(it.maxTimestamp) }
                ?: "Tap Extract Images"
            val heroBorder = if (isChainLatestDelta) colors.pass else colors.seed

            item {
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn() + expandVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .appCardSurface(colors, cardShape, borderTint = heroBorder)
                            .padding(18.dp),
                    ) {
                        val isFull = !isChainLatestDelta && (manifest?.isIncremental == false || (manifest == null && res.isFullHint))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill(
                                text = when {
                                    isChainLatestDelta -> "LATEST · DELTA (Hop ${latestHop!!.hop})"
                                    manifest != null -> "${manifest.otaTypeLabel} OTA"
                                    res.isFullHint -> "FULL T-Card"
                                    else -> "OTA AVAILABLE"
                                },
                                bg = (if (isFull || isChainLatestDelta) colors.pass else colors.warn).copy(alpha = 0.18f),
                                fg = if (isFull || isChainLatestDelta) colors.pass else colors.warn,
                            )
                            StatusPill(
                                text = profile?.product ?: "Transsion",
                                bg = colors.seed2.copy(alpha = 0.16f),
                                fg = colors.seed2,
                            )
                            if (!latestHop?.securityPatch.isNullOrBlank()) {
                                StatusPill(
                                    text = "Patch ${latestHop!!.securityPatch}",
                                    bg = colors.surfaceSoft,
                                    fg = colors.text,
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = heroTitle.ifBlank { "Transsion OTA Package" },
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.text,
                        )

                        Spacer(Modifier.height(14.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            InfoTile(
                                label = "Package Size",
                                value = heroSize.ifBlank { manifest?.let { formatBytes(it.archiveSize) } ?: "Check manifest" },
                                colors = colors,
                                modifier = Modifier.weight(1f),
                            )
                            InfoTile(
                                label = "Build Date",
                                value = heroDate,
                                colors = colors,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        // Primary row: Extract Images (auto-chains Base FULL -> Delta hops!)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .appAccentSurface(colors, RoundedCornerShape(14.dp))
                                .clickable {
                                    if (isChainLatestDelta) {
                                        onExtractChain(state.otaChain.map { it.url }, heroTitle)
                                    } else {
                                        onExtractImages(heroUrl)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(AppIcons.Layers, contentDescription = null, tint = onAccentColor(colors.seed), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (isChainLatestDelta) "Extract Latest Images" else "Extract Images",
                                    color = onAccentColor(colors.seed),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.5.sp,
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        // Secondary row: Download OTA (.zip) + Copy Link
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                modifier = Modifier
                                    .weight(1.35f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.surfaceSoft)
                                    .border(1.dp, colors.seed.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                                    .clickable { onDownloadFullOta(heroUrl, heroTitle) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(AppIcons.Package, contentDescription = null, tint = colors.seed, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (isChainLatestDelta) "Download Delta ZIP" else "Download Full OTA",
                                        color = colors.text,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .weight(0.95f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.surfaceSoft)
                                    .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                                    .clickable { onCopyLink(heroUrl) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(AppIcons.Copy, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy Link", color = colors.text, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, softWrap = false)
                                }
                            }
                        }

                        // Deep Scan button for small staged rollouts (e.g. ~7% rollout buckets)
                        if (state.otaChain.isNotEmpty() && !state.isChecking) {
                            Spacer(Modifier.height(10.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceSoft.copy(alpha = 0.7f))
                                    .border(1.dp, colors.border.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                                    .clickable { onDeepScan() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Deep Scan for Staged Rollouts (60×)",
                                    color = colors.seed2,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }

            // Update Chain Timeline Card (shows Full Base -> Delta Hop 1 -> Delta Hop 2...)
            if (state.otaChain.size > 1) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .appCardSurface(colors, cardShape)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Update Chain (${state.otaChain.size} hops)",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.text,
                        )
                        state.otaChain.forEachIndexed { idx, hop ->
                            val isLatest = idx == state.otaChain.lastIndex
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.surfaceSoft)
                                    .border(
                                        1.dp,
                                        if (isLatest) colors.pass.copy(alpha = 0.65f) else colors.border.copy(alpha = 0.5f),
                                        RoundedCornerShape(14.dp),
                                    )
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    StatusPill(
                                        text = if (hop.hop == 0) "BASE · FULL" else "HOP ${hop.hop} · DELTA",
                                        bg = (if (hop.hop == 0) colors.seed2 else colors.warn).copy(alpha = 0.18f),
                                        fg = if (hop.hop == 0) colors.seed2 else colors.warn,
                                    )
                                    if (isLatest) {
                                        StatusPill("LATEST", colors.pass.copy(alpha = 0.18f), colors.pass)
                                    }
                                    if (hop.size.isNotBlank()) {
                                        StatusPill(hop.size, colors.surfaceSolid, colors.text)
                                    }
                                    if (hop.securityPatch.isNotBlank()) {
                                        StatusPill(hop.securityPatch, colors.surfaceSolid, colors.muted)
                                    }
                                }
                                Text(hop.title, style = MaterialTheme.typography.labelMedium, color = colors.text)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        onClick = {
                                            val slice = state.otaChain.take(idx + 1).map { it.url }
                                            onExtractChain(slice, hop.title)
                                        },
                                    ) { Text("Extract", color = colors.seed) }
                                    TextButton(onClick = { onDownloadFullOta(hop.url, hop.title) }) {
                                        Text("Download", color = colors.text)
                                    }
                                    TextButton(onClick = { onCopyLink(hop.url) }) {
                                        Text("Copy", color = colors.muted)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Expandable Changelog Card
            if (res.updateDescription.isNotBlank()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .appCardSurface(colors, cardShape)
                            .clickable { changelogExpanded = !changelogExpanded }
                            .padding(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (state.otaChain.size > 1) "Base Build Notes" else "What's New",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.text,
                            )
                            Text(if (changelogExpanded) "Hide" else "Show", style = MaterialTheme.typography.labelMedium, color = colors.seed)
                        }
                        AnimatedVisibility(visible = changelogExpanded, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                            Column {
                                Spacer(Modifier.height(8.dp))
                                Text(stripHtmlSimple(res.updateDescription), style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                            }
                        }
                    }
                }
            }
        } else if (res != null && !res.hasUpdate && state.olderSearchNote == null) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(colors, cardShape, borderTint = colors.warn)
                        .padding(18.dp),
                ) {
                    Text("No OTA Found", style = MaterialTheme.typography.titleMedium, color = colors.warn)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "No update package was returned for ${profile?.product}. Try another region suffix (+ Custom) or paste a direct OTA link in Devices.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                    )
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
            colors = colors,
            onSelect = { showModelPicker = false; onSelectModel(it) },
            onDismiss = { showModelPicker = false },
        )
    }

    if (showCustomRegionDialog) {
        CustomRegionDialog(
            productCode = currentPreset?.code ?: "MODEL",
            initialSuffix = state.customRegionSuffix,
            onApply = { showCustomRegionDialog = false; onApplyCustomRegion(it) },
            onDismiss = { showCustomRegionDialog = false },
        )
    }
}

// =========================================================================
// TAB 2: DEVICES (Searchable catalog + Auto-Detect + Custom + Direct URL)
// =========================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesScreen(
    state: AppUiState,
    colors: GlassColors,
    listState: LazyListState,
    onBrandFilter: (String) -> Unit,
    onSearchChange: (String) -> Unit,
    onSelectPreset: (TranssionPreset, RegionPreset) -> Unit,
    onAutoDetect: () -> Unit,
    onOpenCustomDialog: () -> Unit,
    onDirectUrlChange: (String) -> Unit,
    onInspectDirectUrl: (String) -> Unit,
) {
    val cardShape = RoundedCornerShape(colors.cardRadiusDp.dp)
    val filtered = remember(state.presets, state.brandFilter, state.deviceSearch) {
        val q = state.deviceSearch.trim().lowercase()
        state.presets.filter { p ->
            val brandOk = state.brandFilter == "All" || p.brand.equals(state.brandFilter, ignoreCase = true)
            val qOk = q.isEmpty() || p.marketName.lowercase().contains(q) || p.code.lowercase().contains(q) ||
                p.device.lowercase().contains(q) || p.regions.any { it.product.lowercase().contains(q) }
            brandOk && qOk
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .rubberBandOverscroll(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Direct OTA URL paste card
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .appCardSurface(colors, cardShape)
                    .padding(16.dp),
            ) {
                Text("Direct OTA Link", style = MaterialTheme.typography.titleMedium, color = colors.text)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = state.directOtaUrlInput,
                    onValueChange = onDirectUrlChange,
                    placeholder = { Text("Paste android.googleapis.com .zip URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .height(40.dp)
                            .appAccentSurface(colors, RoundedCornerShape(12.dp))
                            .clickable(enabled = state.directOtaUrlInput.startsWith("http")) {
                                onInspectDirectUrl(state.directOtaUrlInput)
                            }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Inspect Images", color = onAccentColor(colors.seed), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                    OutlinedButton(onClick = onOpenCustomDialog, shape = RoundedCornerShape(12.dp)) {
                        Text("Custom Profile", color = colors.text)
                    }
                }
            }
        }

        // Auto-detect banner when on Transsion hardware
        if (state.isHostTranssion) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(colors, RoundedCornerShape(18.dp), borderTint = colors.pass)
                        .clickable { onAutoDetect() }
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("This Transsion Phone", style = MaterialTheme.typography.labelMedium, color = colors.pass)
                        Text(state.hostDeviceSummary, style = MaterialTheme.typography.bodySmall, color = colors.text)
                    }
                    StatusPill("USE", colors.pass.copy(alpha = 0.2f), colors.pass)
                }
            }
        }

        // Search & brand chips
        item {
            OutlinedTextField(
                value = state.deviceSearch,
                onValueChange = onSearchChange,
                leadingIcon = { Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                placeholder = { Text("Search GT 30 Pro, Camon 40, S25…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            )
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All", "Infinix", "TECNO", "Itel").forEach { brand ->
                    val count = if (brand == "All") state.presets.size else state.presets.count { it.brand.equals(brand, ignoreCase = true) }
                    GlassChip(
                        label = "$brand ($count)",
                        selected = state.brandFilter.equals(brand, ignoreCase = true),
                        colors = colors,
                        onClick = { onBrandFilter(brand) },
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { preset ->
            val isSel = state.selectedPreset?.id == preset.id
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .appCardSurface(colors, RoundedCornerShape(20.dp), borderTint = if (isSel) colors.seed else null)
                    .padding(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(preset.marketName, style = MaterialTheme.typography.titleMedium, color = colors.text)
                        Text("${preset.device} · ${preset.code}", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    }
                    StatusPill(preset.brand, colors.surfaceSoft, colors.muted)
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    preset.regions.forEach { reg ->
                        val active = isSel && state.selectedRegion?.product == reg.product
                        GlassChip(
                            label = if (reg.lastKnownSize.isNotBlank()) "${reg.region} · ${reg.lastKnownSize}" else reg.region,
                            selected = active,
                            colors = colors,
                            onClick = { onSelectPreset(preset, reg) },
                        )
                    }
                }
            }
        }
    }
}

// =========================================================================
// TAB 3: PARTITIONS (Clean Liquid Glass image inspector & SHA-256 extractor)
// =========================================================================

@Composable
fun PartitionsScreen(
    state: AppUiState,
    colors: GlassColors,
    listState: LazyListState,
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
    val cardShape = RoundedCornerShape(colors.cardRadiusDp.dp)
    val sortedParts = remember(manifest, state.partitionSearch) {
        val q = state.partitionSearch.trim().lowercase()
        manifest?.partitions.orEmpty()
            .filter { q.isEmpty() || it.name.lowercase().contains(q) }
            .sortedWith(compareByDescending<PartitionManifest> { it.isCriticalRootPartition }.thenBy { it.name })
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .rubberBandOverscroll(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .appCardSurface(colors, cardShape)
                    .padding(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Firmware Images", style = MaterialTheme.typography.titleLarge, color = colors.text)
                    TextButton(onClick = onVerifyLocalFile) { Text("Verify .img", color = colors.seed) }
                }
                if (manifest != null) {
                    val isChain = state.activeChainUrls.size > 1
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(
                            text = if (isChain) "CHAIN · ${state.activeChainUrls.size} hops" else manifest.otaTypeLabel,
                            bg = (if (isChain || !manifest.isIncremental) colors.pass else colors.warn).copy(alpha = 0.18f),
                            fg = if (isChain || !manifest.isIncremental) colors.pass else colors.warn,
                        )
                        StatusPill("${manifest.partitions.size} images", colors.surfaceSoft, colors.text)
                        StatusPill("Read ${formatBytes(manifest.bytesFetchedForManifest)}", colors.seed2.copy(alpha = 0.18f), colors.seed2)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Archive size: ${formatBytes(manifest.archiveSize)} · Block ${manifest.blockSize} B",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                    )
                } else {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = state.inspectError ?: "Check an OTA update first to browse & extract individual images like boot, init_boot, vendor_boot, and vbmeta.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.inspectError != null) colors.err else colors.muted,
                    )
                    if (state.checkinResult?.hasUpdate == true || state.directOtaUrlInput.startsWith("http")) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .height(42.dp)
                                .appAccentSurface(colors, RoundedCornerShape(12.dp))
                                .clickable { onInspectCurrent() }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Load Image List", color = onAccentColor(colors.seed), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Extraction progress card
        if (state.extractProgress.active) {
            val p = state.extractProgress
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(colors, RoundedCornerShape(20.dp), borderTint = colors.seed)
                        .padding(14.dp),
                ) {
                    Text(p.statusText, style = MaterialTheme.typography.labelMedium, color = colors.text)
                    Spacer(Modifier.height(8.dp))
                    val frac = if (p.totalBytesEstimate > 0L) (p.bytesDownloaded.toFloat() / p.totalBytesEstimate.toFloat()).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(
                        progress = { frac },
                        color = colors.seed,
                        trackColor = colors.surfaceSoft,
                        modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${p.partitionIndex}/${p.partitionCount} · ${formatBytes(p.bytesDownloaded)} / ${formatBytes(p.totalBytesEstimate)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.muted,
                        )
                        TextButton(onClick = onCancelExtract) { Text("Cancel", color = colors.err) }
                    }
                }
            }
        }

        // Verified saved images card
        if (state.extractedResults.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(colors, RoundedCornerShape(20.dp), borderTint = colors.pass)
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.CheckCircle, contentDescription = null, tint = colors.pass, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Verified & Saved (${state.extractedResults.size})", style = MaterialTheme.typography.titleMedium, color = colors.pass)
                    }
                    Spacer(Modifier.height(8.dp))
                    state.extractedResults.forEach { r ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceSoft)
                                .clickable { onCopySha(r.sha256) }
                                .padding(10.dp),
                        ) {
                            Text("${r.name}.img (${formatBytes(r.size)})", style = MaterialTheme.typography.labelMedium, color = colors.text)
                            Text(r.savedLocation, style = MaterialTheme.typography.bodySmall, color = colors.muted)
                            Text("SHA-256: ${r.sha256.take(24)}… (tap to copy)", style = MaterialTheme.typography.labelSmall, color = colors.pass)
                        }
                    }
                }
            }
        }

        if (manifest != null) {
            item {
                OutlinedTextField(
                    value = state.partitionSearch,
                    onValueChange = onSearchChange,
                    placeholder = { Text("Filter images…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onSelectRootEssentials, shape = RoundedCornerShape(12.dp)) {
                        Text("Boot / Root", color = colors.text)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .appAccentSurface(colors, RoundedCornerShape(12.dp))
                            .clickable(enabled = state.selectedPartitions.isNotEmpty() && !state.extractProgress.active) {
                                onExtractSelected()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.Download, contentDescription = null, tint = onAccentColor(colors.seed), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Extract (${state.selectedPartitions.size})", color = onAccentColor(colors.seed), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            items(sortedParts, key = { it.name }) { part ->
                val allowChain = state.activeChainUrls.size > 1
                val canExtract = if (allowChain) part.extractableWithOld else part.extractableStandalone
                val checked = part.name in state.selectedPartitions
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(
                            colors = colors,
                            shape = RoundedCornerShape(16.dp),
                            borderTint = when {
                                checked -> colors.seed
                                part.isCriticalRootPartition -> colors.seed2.copy(alpha = 0.55f)
                                else -> null
                            },
                        )
                        .clickable(enabled = canExtract) { onTogglePartition(part.name) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, enabled = canExtract, onCheckedChange = { onTogglePartition(part.name) })
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(part.name, style = MaterialTheme.typography.titleMedium, color = colors.text)
                            if (part.isCriticalRootPartition) {
                                Spacer(Modifier.width(6.dp))
                                StatusPill("ROOT", colors.seed2.copy(alpha = 0.18f), colors.seed2)
                            }
                            if (!part.extractableStandalone && allowChain && part.extractableWithOld) {
                                Spacer(Modifier.width(6.dp))
                                StatusPill("CHAIN", colors.pass.copy(alpha = 0.18f), colors.pass)
                            } else if (!canExtract) {
                                Spacer(Modifier.width(6.dp))
                                StatusPill("DIFF", colors.warn.copy(alpha = 0.18f), colors.warn)
                            }
                        }
                        Text(
                            text = formatBytes(part.newSize),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.muted,
                        )
                    }
                }
            }
        }
    }
}

// =========================================================================
// CLEAN SETTINGS SHEET (replaces cluttered Debug tab!)
// =========================================================================

@Composable
private fun AboutLinkRow(
    label: String,
    value: String,
    colors: GlassColors,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.text)
        Text(value, style = MaterialTheme.typography.labelMedium, color = colors.seed)
    }
}

@Composable
fun SettingsSheetContent(
    state: AppUiState,
    colors: GlassColors,
    appVersion: String,
    onSetThemeMode: (String) -> Unit,
    onSaveCatalogUrl: (String) -> Unit,
    onReplayIntro: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onDownloadAppUpdate: (io.github.transsionota.finder.core.AppUpdateState.Available) -> Unit,
    onCancelAppUpdate: () -> Unit,
    onInstallAppUpdate: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onDonateUpi: () -> Unit,
    onCopyUpi: () -> Unit,
    onSubmitDevice: () -> Unit,
    onCopyAdbCommand: () -> Unit,
    onPastedLogcatChange: (String) -> Unit,
    onParseLogcat: () -> Unit,
    onClose: () -> Unit,
) {
    var catInput by remember(state.catalogUrl) { mutableStateOf(state.catalogUrl) }
    var showAdvanced by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Settings & About", style = MaterialTheme.typography.headlineSmall, color = colors.text)

        // Built-in GitHub Release App Updater
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(colors.surfaceSoft)
                .border(1.dp, colors.border.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("App Updates", style = MaterialTheme.typography.titleMedium, color = colors.text)
                    Text("Installed: v$appVersion", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                }
                when (val upd = state.appUpdateState) {
                    is io.github.transsionota.finder.core.AppUpdateState.Checking ->
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.seed)
                    is io.github.transsionota.finder.core.AppUpdateState.UpToDate ->
                        StatusPill("Up to date", colors.pass.copy(alpha = 0.18f), colors.pass)
                    is io.github.transsionota.finder.core.AppUpdateState.Available ->
                        StatusPill(upd.tag, colors.seed.copy(alpha = 0.22f), colors.seed)
                    else -> Unit
                }
            }

            when (val upd = state.appUpdateState) {
                is io.github.transsionota.finder.core.AppUpdateState.Available -> {
                    Text(
                        text = "${upd.title} · ${formatBytes(upd.apkSizeBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.text,
                    )
                    when (val dl = state.appDownloadState) {
                        is io.github.transsionota.finder.core.AppDownloadState.Downloading -> {
                            val frac = if (dl.totalBytes > 0L) (dl.bytesRead.toFloat() / dl.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                            LinearProgressIndicator(
                                progress = { frac },
                                color = colors.seed,
                                trackColor = colors.surfaceSolid,
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${formatBytes(dl.bytesRead)} / ${formatBytes(dl.totalBytes)}", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                                TextButton(onClick = onCancelAppUpdate) { Text("Cancel", color = colors.err) }
                            }
                        }
                        is io.github.transsionota.finder.core.AppDownloadState.Ready -> {
                            Button(onClick = onInstallAppUpdate, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                                Text("Install ${upd.tag} Now")
                            }
                        }
                        else -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (upd.apkUrl != null) {
                                    Button(onClick = { onDownloadAppUpdate(upd) }, shape = RoundedCornerShape(12.dp)) {
                                        Text("Download & Install")
                                    }
                                }
                                OutlinedButton(onClick = { onOpenUrl(upd.htmlUrl) }, shape = RoundedCornerShape(12.dp)) {
                                    Text("Release Notes")
                                }
                            }
                            if (dl is io.github.transsionota.finder.core.AppDownloadState.Error) {
                                Text(dl.message, style = MaterialTheme.typography.bodySmall, color = colors.err)
                            }
                        }
                    }
                }
                is io.github.transsionota.finder.core.AppUpdateState.Error -> {
                    Text(upd.message, style = MaterialTheme.typography.bodySmall, color = colors.err)
                    OutlinedButton(onClick = onCheckAppUpdate, shape = RoundedCornerShape(12.dp)) { Text("Retry Check") }
                }
                else -> {
                    OutlinedButton(
                        onClick = onCheckAppUpdate,
                        enabled = state.appUpdateState !is io.github.transsionota.finder.core.AppUpdateState.Checking,
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Check for App Update") }
                }
            }
        }

        // Theme Mode
        Column(modifier = Modifier.fillMaxWidth()) {
            Text("Appearance", style = MaterialTheme.typography.labelMedium, color = colors.muted)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "System", "dark" to "Dark", "light" to "Light").forEach { (id, label) ->
                    GlassChip(
                        label = label,
                        selected = state.themeMode == id,
                        colors = colors,
                        onClick = { onSetThemeMode(id) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Optional Archive Catalog URL
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceSoft)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Archive Catalog URL (Optional)", style = MaterialTheme.typography.labelMedium, color = colors.text)
            OutlinedTextField(
                value = catInput,
                onValueChange = { catInput = it },
                placeholder = { Text("https://raw.githubusercontent.com/.../models.json") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onSaveCatalogUrl(catInput) }, shape = RoundedCornerShape(10.dp)) { Text("Save") }
                TextButton(onClick = onReplayIntro) { Text("Replay Intro", color = colors.seed) }
            }
        }

        // About Section (matching Arundhara Mods Root Detector!)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(colors.surfaceSoft)
                .border(1.dp, colors.border.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Transsion OTA Finder", style = MaterialTheme.typography.titleMedium, color = colors.text)
                    Text("By ArundharaMods (@Pritam34)", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                }
                StatusPill("v$appVersion", colors.surfaceSolid, colors.muted)
            }
            Spacer(Modifier.height(6.dp))
            AboutLinkRow("GitHub", "github.com/Pritam34/transsion-ota-finder →", colors) {
                onOpenUrl(io.github.transsionota.finder.core.UpdateChecker.repoWebUrl())
            }
            AboutLinkRow("Telegram · @arundhara", "t.me/arundhara →", colors) {
                onOpenUrl(io.github.transsionota.finder.core.UpdateChecker.TELEGRAM_URL)
            }
            AboutLinkRow("Donate · UPI", "${io.github.transsionota.finder.core.UpdateChecker.UPI_ID} →", colors, onDonateUpi)
            AboutLinkRow("Copy UPI ID", "Copy", colors, onCopyUpi)
            AboutLinkRow("Submit This Device", "GitHub Issue →", colors, onSubmitDevice)
        }

        // Collapsed Advanced (Logcat OTA grabber only when explicitly opened!)
        TextButton(onClick = { showAdvanced = !showAdvanced }) {
            Text(if (showAdvanced) "Hide Advanced ▴" else "Advanced (Logcat URL Grabber) ▾", color = colors.muted)
        }
        AnimatedVisibility(visible = showAdvanced) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.surfaceSoft)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = state.pastedLogcatText,
                    onValueChange = onPastedLogcatChange,
                    placeholder = { Text("Paste logcat output line…") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onCopyAdbCommand, shape = RoundedCornerShape(10.dp)) { Text("Copy ADB Cmd") }
                    Button(onClick = onParseLogcat, shape = RoundedCornerShape(10.dp)) { Text("Grab URL") }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
            Text("Done")
        }
        Spacer(Modifier.height(14.dp))
    }
}

// =========================================================================
// DIALOGS
// =========================================================================

@Composable
private fun ModelPickerDialog(
    brand: String,
    models: List<TranssionPreset>,
    selectedId: String?,
    colors: GlassColors,
    onSelect: (TranssionPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(models, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) models else models.filter {
            it.marketName.lowercase().contains(q) || it.code.lowercase().contains(q) || it.device.lowercase().contains(q)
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
                Column(modifier = Modifier.height(340.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    filtered.forEach { m ->
                        val isSel = m.id == selectedId
                        Surface(
                            color = if (isSel) colors.seed.copy(alpha = 0.22f) else colors.surfaceSoft,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().clickable { onSelect(m) },
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(m.marketName, style = MaterialTheme.typography.titleMedium, color = if (isSel) colors.seed else colors.text)
                                Text("${m.code} · Regions: ${m.regions.joinToString(", ") { it.region }}", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        Text("No matching $brand models found.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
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
                Text("Enter a suffix like OP, IN, GL, RU, TR, EU, EEA, or ID.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(suffix, { suffix = it }, label = { Text("Region suffix") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Product: $productCode-${clean.ifBlank { "OP" }}", style = MaterialTheme.typography.labelSmall, color = AppColors.Emerald)
            }
        },
        confirmButton = { Button(onClick = { onApply(clean) }, enabled = clean.isNotEmpty()) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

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
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(brand, { brand = it }, label = { Text("Brand (Infinix / TECNO / Itel)") }, singleLine = true)
                OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true)
                OutlinedTextField(device, { device = it }, label = { Text("Device") }, singleLine = true)
                OutlinedTextField(product, { product = it }, label = { Text("Product+Region") }, singleLine = true)
                OutlinedTextField(sdkText, { sdkText = it.filter(Char::isDigit) }, label = { Text("SDK Version") }, singleLine = true)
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
            ) { Text("Apply & Check") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun VerifyResultDialog(
    result: VerifyFileResult,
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
                Text("Size: ${formatBytes(result.size)}", style = MaterialTheme.typography.bodySmall)
                if (result.matchedPartition != null) {
                    Text(
                        text = if (result.matchesExpected == true) "Matches '${result.matchedPartition}'" else "Does NOT match '${result.matchedPartition}'!",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (result.matchesExpected == true) AppColors.Emerald else AppColors.Danger,
                    )
                }
                Text(result.sha256, style = MaterialTheme.typography.labelSmall, color = AppColors.Emerald)
            }
        },
        confirmButton = { Button(onClick = { onCopySha(result.sha256) }) { Text("Copy SHA-256") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
