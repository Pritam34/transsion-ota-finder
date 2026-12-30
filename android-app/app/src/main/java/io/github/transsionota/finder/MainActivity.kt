package io.github.transsionota.finder

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.transsionota.finder.ui.AppColors
import io.github.transsionota.finder.ui.AppIcons
import io.github.transsionota.finder.ui.AppTab
import io.github.transsionota.finder.ui.CustomProfileDialog
import io.github.transsionota.finder.ui.DebugSettingsScreen
import io.github.transsionota.finder.ui.DevicesScreen
import io.github.transsionota.finder.ui.MainController
import io.github.transsionota.finder.ui.PartitionsScreen
import io.github.transsionota.finder.ui.SubmissionJsonDialog
import io.github.transsionota.finder.ui.TranssionOtaTheme
import io.github.transsionota.finder.ui.UpdatesScreen
import io.github.transsionota.finder.ui.VerifyResultDialog

class MainActivity : ComponentActivity() {

    private lateinit var controller: MainController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        controller = MainController(application)

        setContent {
            TranssionOtaTheme {
                TranssionOtaApp(controller)
            }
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

@Composable
private fun TranssionOtaApp(controller: MainController) {
    val state by controller.state.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showCustomDialog by remember { mutableStateOf(false) }

    val openFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            controller.verifyLocalFile(uri)
        }
    }

    LaunchedEffect(Unit) {
        controller.toast.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Download,
                        contentDescription = null,
                        tint = AppColors.Emerald,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Transsion OTA",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "Infinix · TECNO · Itel Full Firmware & boot.img",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                AppTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        AppTab.UPDATES -> AppIcons.Download
                        AppTab.DEVICES -> AppIcons.Devices
                        AppTab.PARTITIONS -> AppIcons.Layers
                        AppTab.DEBUG -> AppIcons.Terminal
                    }
                    NavigationBarItem(
                        selected = state.activeTab == tab,
                        onClick = { controller.setTab(tab) },
                        icon = { Icon(icon, contentDescription = tab.label, modifier = Modifier.size(22.dp)) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (state.activeTab) {
                AppTab.UPDATES -> UpdatesScreen(
                    state = state,
                    onSelectBrand = { controller.selectBrandOnHome(it) },
                    onSelectModel = { controller.selectModelOnHome(it) },
                    onSelectRegion = { controller.selectRegionOnHome(it) },
                    onApplyCustomRegion = { controller.applyCustomRegionOnHome(it) },
                    onSetVersionMode = { controller.setVersionMode(it) },
                    onCheckUpdate = { controller.checkForUpdates() },
                    onCopyLink = { url -> copyText(context, "OTA URL", url, "Link copied") },
                    onInspectOta = { url -> controller.inspectOta(url, openPartitionsTab = true) },
                    onOpenSubmission = { controller.buildGitHubSubmission() },
                )

                AppTab.DEVICES -> DevicesScreen(
                    state = state,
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
                    onInspectCurrent = { controller.inspectOta(openPartitionsTab = false) },
                    onSearchChange = { controller.setPartitionSearch(it) },
                    onTogglePartition = { controller.togglePartition(it) },
                    onSelectRootEssentials = { controller.selectRootEssentials() },
                    onExtractSelected = { controller.extractSelectedPartitions() },
                    onCancelExtract = { controller.cancelExtraction() },
                    onVerifyLocalFile = { openFileLauncher.launch(arrayOf("*/*")) },
                    onCopySha = { sha -> copyText(context, "SHA-256", sha, "SHA-256 copied") },
                )

                AppTab.DEBUG -> DebugSettingsScreen(
                    state = state,
                    onToggleDebugPanel = { controller.setShowDebugPanel(it) },
                    onSaveCatalogUrl = { controller.setCatalogUrl(it) },
                    onCopyLogs = {
                        val txt = state.debugLogs.joinToString("\n") { "${it.timestamp} [${it.tag}] ${it.message}" }
                        copyText(context, "Debug Logs", txt, "Logs copied")
                    },
                    onClearLogs = { controller.clearLogs() },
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
                        if (url != null) {
                            copyText(context, "OTA URL", url, "Link copied")
                        }
                    },
                )
            }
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

    state.submissionJson?.let { json ->
        SubmissionJsonDialog(
            json = json,
            onCopy = { copyText(context, "Catalog JSON", json, "JSON copied") },
            onDismiss = { controller.dismissSubmissionDialog() },
        )
    }
}
