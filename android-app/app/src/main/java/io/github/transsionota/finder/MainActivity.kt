package io.github.transsionota.finder

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.transsionota.finder.core.AppUpdateState
import io.github.transsionota.finder.core.UpdateChecker
import io.github.transsionota.finder.ui.AppIcons
import io.github.transsionota.finder.ui.AppTab
import io.github.transsionota.finder.ui.CustomProfileDialog
import io.github.transsionota.finder.ui.DevicesScreen
import io.github.transsionota.finder.ui.FloatingNavDock
import io.github.transsionota.finder.ui.GlassAmbientBackdrop
import io.github.transsionota.finder.ui.MainController
import io.github.transsionota.finder.ui.OtaIntroOverlay
import io.github.transsionota.finder.ui.OtaLoadingOverlay
import io.github.transsionota.finder.ui.PartitionsScreen
import io.github.transsionota.finder.ui.SettingsSheetContent
import io.github.transsionota.finder.ui.TranssionOtaTheme
import io.github.transsionota.finder.ui.UpdatesScreen
import io.github.transsionota.finder.ui.VerifyResultDialog
import io.github.transsionota.finder.ui.rememberGlassColors
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var controller: MainController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        controller = MainController(application)
        setContent {
            TranssionOtaApp(controller)
        }
    }

    override fun onDestroy() {
        controller.destroy()
        super.onDestroy()
    }
}

private fun copyText(context: Context, label: String, text: String, toastMessage: String = "Link copied") {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun TranssionOtaApp(controller: MainController) {
    val state by controller.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (state.themeMode) {
        "dark" -> true
        "light" -> false
        else -> systemDark
    }
    val colors = remember(isDark) { rememberGlassColors(isDark) }
    val snackbarHostState = remember { SnackbarHostState() }

    val tabs = remember { AppTab.entries }
    val pagerState = rememberPagerState(initialPage = state.activeTab.ordinal, pageCount = { tabs.size })

    val updatesList = rememberLazyListState()
    val devicesList = rememberLazyListState()
    val partitionsList = rememberLazyListState()
    var dockVisible by remember { mutableStateOf(true) }

    var showSettings by remember { mutableStateOf(false) }
    var showCustomDialog by remember { mutableStateOf(false) }
    var dismissedUpdateTag by remember { mutableStateOf("") }
    var showIntro by remember { mutableStateOf(true) }
    var introPlayId by remember { mutableIntStateOf(0) }
    var outroProgress by remember { mutableFloatStateOf(1f) }

    // Sync ViewModel tab changes (e.g. Extract Images -> Partitions) to HorizontalPager
    LaunchedEffect(state.activeTab) {
        if (pagerState.currentPage != state.activeTab.ordinal) {
            pagerState.animateScrollToPage(state.activeTab.ordinal)
        }
        dockVisible = true
    }

    // Sync user swipe back to ViewModel
    LaunchedEffect(pagerState.settledPage) {
        val tab = tabs[pagerState.settledPage]
        if (tab != state.activeTab) controller.setTab(tab)
    }

    // Auto-hide floating dock on scroll down, snap back on scroll up (like Root Detector!)
    LaunchedEffect(pagerState.currentPage) {
        val activeList = when (tabs[pagerState.currentPage]) {
            AppTab.UPDATES -> updatesList
            AppTab.DEVICES -> devicesList
            AppTab.PARTITIONS -> partitionsList
        }
        var lastIdx = activeList.firstVisibleItemIndex
        var lastOff = activeList.firstVisibleItemScrollOffset
        snapshotFlow { activeList.firstVisibleItemIndex to activeList.firstVisibleItemScrollOffset }
            .collect { (idx, off) ->
                if (idx == 0 && off < 40) {
                    dockVisible = true
                } else if (idx > lastIdx || (idx == lastIdx && off - lastOff > 18)) {
                    dockVisible = false
                } else if (idx < lastIdx || (idx == lastIdx && lastOff - off > 12)) {
                    dockVisible = true
                }
                lastIdx = idx
                lastOff = off
            }
    }

    val openFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) controller.verifyLocalFile(uri)
    }

    LaunchedEffect(Unit) {
        controller.toast.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    TranssionOtaTheme(colors = colors) {
        CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.bg),
        ) {
            // Vivid Liquid Glass wallpaper orbs behind cards
            GlassAmbientBackdrop(colors = colors)

            // Main app shell with smooth intro outro zoom
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = if (showIntro) outroProgress else 1f
                        val sc = 0.96f + 0.04f * p
                        scaleX = sc
                        scaleY = sc
                    },
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Clean Header Bar (Logo + Title + Single Settings Gear)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.app_logo_badge),
                            contentDescription = "Transsion OTA logo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .border(1.dp, colors.border, CircleShape),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Transsion OTA",
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.text,
                            )
                            Text(
                                text = "Infinix · TECNO · itel",
                                fontSize = 12.sp,
                                color = colors.muted,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceSoft)
                                .border(
                                    1.dp,
                                    if (state.appUpdateState is AppUpdateState.Available) colors.seed else colors.border,
                                    CircleShape,
                                )
                                .clickable { showSettings = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = AppIcons.Settings,
                                contentDescription = "Settings",
                                tint = if (state.appUpdateState is AppUpdateState.Available) colors.seed else colors.text,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    // Swipeable 3-tab HorizontalPager
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f),
                    ) { page ->
                        when (tabs[page]) {
                            AppTab.UPDATES -> UpdatesScreen(
                                state = state,
                                colors = colors,
                                listState = updatesList,
                                onSelectBrand = { controller.selectBrandOnHome(it) },
                                onSelectModel = { controller.selectModelOnHome(it) },
                                onSelectRegion = { controller.selectRegionOnHome(it) },
                                onApplyCustomRegion = { controller.applyCustomRegionOnHome(it) },
                                onSetVersionMode = { controller.setVersionMode(it) },
                                onCheckUpdate = { controller.checkForUpdates() },
                                onDeepScan = { controller.deepScanChain() },
                                onCopyLink = { url -> copyText(context, "OTA URL", url, "Link copied") },
                                onDownloadFullOta = { url, title -> controller.downloadFullOta(url, title) },
                                onExtractImages = { url -> controller.inspectOta(url, openPartitionsTab = true) },
                                onExtractChain = { urls, title -> controller.inspectOta(urls.lastOrNull(), openPartitionsTab = true, chainUrls = urls, buildTitleOverride = title) },
                            )

                            AppTab.DEVICES -> DevicesScreen(
                                state = state,
                                colors = colors,
                                listState = devicesList,
                                onBrandFilter = { controller.setBrandFilter(it) },
                                onSearchChange = { controller.setDeviceSearch(it) },
                                onSelectPreset = { preset, reg -> controller.selectPreset(preset, reg, autoCheck = true) },
                                onAutoDetect = { controller.autoDetectThisPhone() },
                                onOpenCustomDialog = { showCustomDialog = true },
                                onDirectUrlChange = { controller.setDirectOtaUrlInput(it) },
                                onInspectDirectUrl = { url -> controller.inspectOta(url, openPartitionsTab = true) },
                            )

                            AppTab.PARTITIONS -> PartitionsScreen(
                                state = state,
                                colors = colors,
                                listState = partitionsList,
                                onInspectCurrent = { controller.inspectOta(openPartitionsTab = false) },
                                onSearchChange = { controller.setPartitionSearch(it) },
                                onTogglePartition = { controller.togglePartition(it) },
                                onSelectRootEssentials = { controller.selectRootEssentials() },
                                onExtractSelected = { controller.extractSelectedPartitions() },
                                onCancelExtract = { controller.cancelExtraction() },
                                onVerifyLocalFile = { openFileLauncher.launch(arrayOf("*/*")) },
                                onCopySha = { sha -> copyText(context, "SHA-256", sha, "SHA-256 copied") },
                            )
                        }
                    }
                }

                // Snackbar anchored above floating dock
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 86.dp),
                )

                // Floating Liquid Glass 3-tab Bottom Dock
                val pagerFraction = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                    .coerceIn(0f, (tabs.size - 1).toFloat())
                FloatingNavDock(
                    tabs = tabs,
                    selectedTab = tabs[pagerState.currentPage],
                    pagerFraction = pagerFraction,
                    visible = dockVisible,
                    colors = colors,
                    onSelect = { tab ->
                        controller.setTab(tab)
                        scope.launch { pagerState.animateScrollToPage(tab.ordinal) }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            // Real-time Liquid Glass progress overlay (ZERO fake loops — real bytes & real events only!)
            OtaLoadingOverlay(
                visible = state.isChecking || state.isInspecting,
                title = if (state.isInspecting) "Reading Firmware Manifest" else "Checking Latest OTA & Chain",
                subtitle = state.loadingSubtitle,
                stageIndex = state.loadingStageIndex,
                realProgressFraction = state.loadingProgressFraction,
                recentEvents = state.debugLogs,
                stages = if (state.isInspecting) {
                    listOf("CONNECT", "ZIP64", "MANIFEST", "PARSE")
                } else {
                    listOf("REQUEST", "CACHE", "CHECKIN", "READY")
                },
                colors = colors,
            )

            // Crisp 3.2s Bubu & Dudu Walking Intro (tap anywhere to skip!)
            if (showIntro) {
                OtaIntroOverlay(
                    colors = colors,
                    onOutroProgress = { outroProgress = it },
                    onFinished = { showIntro = false },
                    replayKey = introPlayId,
                )
            }
        }

        // Settings Modal Bottom Sheet
        if (showSettings) {
            ModalBottomSheet(
                onDismissRequest = { showSettings = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = colors.surfaceSolid,
                contentColor = colors.text,
            ) {
                SettingsSheetContent(
                    state = state,
                    colors = colors,
                    appVersion = remember { UpdateChecker.currentVersion(context) },
                    onSetThemeMode = { controller.setThemeMode(it) },
                    onSaveCatalogUrl = { controller.setCatalogUrl(it) },
                    onReplayIntro = {
                        showSettings = false
                        outroProgress = 0f
                        introPlayId++
                        showIntro = true
                    },
                    onCheckAppUpdate = { controller.checkAppUpdate(silentIfUpToDate = false) },
                    onDownloadAppUpdate = { avail -> controller.downloadAppUpdate(avail) },
                    onCancelAppUpdate = { controller.cancelAppUpdateDownload() },
                    onInstallAppUpdate = { controller.installDownloadedUpdate() },
                    onOpenUrl = { url ->
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    },
                    onDonateUpi = {
                        val upiUri = Uri.parse(
                            "upi://pay?pa=${UpdateChecker.UPI_ID}&pn=Arundhara%20Mods&tn=Support%20Transsion%20OTA&cu=INR",
                        )
                        val launched = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, upiUri)) }.isSuccess
                        if (!launched) {
                            copyText(context, "UPI ID", UpdateChecker.UPI_ID, "Copied UPI ID: ${UpdateChecker.UPI_ID}")
                        }
                    },
                    onCopyUpi = {
                        copyText(context, "UPI ID", UpdateChecker.UPI_ID, "Copied: ${UpdateChecker.UPI_ID}")
                    },
                    onSubmitDevice = {
                        val title = Uri.encode("Add device: ${Build.BRAND} ${Build.MODEL} (${Build.DEVICE})")
                        val body = Uri.encode(
                            "### Transsion Device Submission\n" +
                                "- **Brand / Model:** `${Build.BRAND}` / `${Build.MODEL}`\n" +
                                "- **Device / Product:** `${Build.DEVICE}` / `${Build.PRODUCT}`\n" +
                                "- **Android / SDK:** `${Build.VERSION.RELEASE}` / `${Build.VERSION.SDK_INT}`\n" +
                                "- **Security Patch:** `${Build.VERSION.SECURITY_PATCH}`\n",
                        )
                        val issueUrl = "${UpdateChecker.repoWebUrl()}/issues/new?title=$title&body=$body"
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(issueUrl))) }
                    },
                    onCopyAdbCommand = {
                        copyText(
                            context,
                            "ADB Command",
                            "adb logcat -d | grep -iE 'ota-api/package|googleapis.com/packages'",
                            "ADB command copied",
                        )
                    },
                    onPastedLogcatChange = { controller.setPastedLogcatText(it) },
                    onParseLogcat = {
                        val url = controller.parseLogcatForOtaUrl()
                        if (url != null) copyText(context, "OTA URL", url, "Link copied")
                    },
                    onClose = { showSettings = false },
                )
            }
        }

        if (showCustomDialog) {
            CustomProfileDialog(
                initial = state.activeProfile,
                onDismiss = { showCustomDialog = false },
                onApply = { profile ->
                    showCustomDialog = false
                    controller.applyCustomProfile(profile, autoCheck = true)
                },
            )
        }

        state.verifyResult?.let { vr ->
            VerifyResultDialog(
                result = vr,
                onCopySha = { sha -> copyText(context, "SHA-256", sha, "SHA-256 copied") },
                onDismiss = { controller.dismissVerifyResult() },
            )
        }

        // Automatic update pop-up on launch when a newer GitHub Release is available
        val availUpdate = state.appUpdateState as? AppUpdateState.Available
        if (availUpdate != null && !showIntro && !showSettings && dismissedUpdateTag != availUpdate.tag) {
            AlertDialog(
                onDismissRequest = { dismissedUpdateTag = availUpdate.tag },
                containerColor = colors.surfaceSolid,
                titleContentColor = colors.text,
                textContentColor = colors.muted,
                title = { Text("Update Available · ${availUpdate.tag}") },
                text = {
                    val body = availUpdate.notes.trim().take(360).ifBlank {
                        "A newer version (${availUpdate.tag}) of Transsion OTA Finder is ready on GitHub."
                    }
                    Text(body)
                },
                dismissButton = {
                    TextButton(onClick = { dismissedUpdateTag = availUpdate.tag }) {
                        Text("Later", color = colors.muted)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            dismissedUpdateTag = availUpdate.tag
                            if (availUpdate.apkUrl != null) {
                                controller.downloadAppUpdate(availUpdate)
                                showSettings = true
                            } else {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(availUpdate.htmlUrl)))
                                }
                            }
                        },
                    ) {
                        Text(if (availUpdate.apkUrl != null) "Update Now" else "View Release")
                    }
                },
            )
        }
        }
    }
}
