package io.github.transsionota.finder.ui

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import io.github.transsionota.finder.core.AppDownloadState
import io.github.transsionota.finder.core.AppUpdateState
import io.github.transsionota.finder.core.CatalogClient
import io.github.transsionota.finder.core.CatalogMatch
import io.github.transsionota.finder.core.UpdateChecker
import io.github.transsionota.finder.core.CheckinClient
import io.github.transsionota.finder.core.CheckinResult
import io.github.transsionota.finder.core.DebugLogEntry
import io.github.transsionota.finder.core.DeviceProfile
import io.github.transsionota.finder.core.ExtractProgress
import io.github.transsionota.finder.core.ExtractedPartitionResult
import io.github.transsionota.finder.core.OtaChainHop
import io.github.transsionota.finder.core.PayloadExtractor
import io.github.transsionota.finder.core.PayloadManifest
import io.github.transsionota.finder.core.PresetRepository
import io.github.transsionota.finder.core.RegionPreset
import io.github.transsionota.finder.core.StorageHelper
import io.github.transsionota.finder.core.TranssionPreset
import io.github.transsionota.finder.core.VerifyFileResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AppTab(val label: String) {
    UPDATES("Updates"),
    DEVICES("Devices"),
    PARTITIONS("Partitions"),
}

enum class VersionMode(val label: String) {
    LATEST("Latest"),
    TRY_OLDER("Try Older"),
}

data class OlderBuildCandidate(
    val title: String,
    val size: String,
    val source: String,
    val url: String,
    val sdkHint: Int? = null,
    val isCurrentLatest: Boolean = false,
)

data class AppUiState(
    val activeTab: AppTab = AppTab.UPDATES,
    val presets: List<TranssionPreset> = emptyList(),
    val selectedBrand: String = "Infinix",
    val selectedPreset: TranssionPreset? = null,
    val selectedRegion: RegionPreset? = null,
    val customRegionSuffix: String = "",
    val versionMode: VersionMode = VersionMode.LATEST,
    val activeProfile: DeviceProfile? = null,
    val isHostTranssion: Boolean = false,
    val hostDeviceSummary: String = "",
    val shizukuInstalled: Boolean = false,
    val brandFilter: String = "All",
    val deviceSearch: String = "",
    val partitionSearch: String = "",
    val directOtaUrlInput: String = "",
    val catalogUrl: String = "",
    val themeMode: String = "system",
    val loadingStageIndex: Int = 0,
    val loadingSubtitle: String = "Connecting to Google Check-in…",
    val loadingProgressFraction: Float? = null,
    val isChecking: Boolean = false,
    val checkinError: String? = null,
    val checkinResult: CheckinResult? = null,
    val otaChain: List<OtaChainHop> = emptyList(),
    val activeChainUrls: List<String> = emptyList(),
    val activeBuildTitle: String = "",
    val olderCandidates: List<OlderBuildCandidate> = emptyList(),
    val olderSearchNote: String? = null,
    val catalogMatch: CatalogMatch? = null,
    val isInspecting: Boolean = false,
    val inspectError: String? = null,
    val manifest: PayloadManifest? = null,
    val manifestSourceUrl: String = "",
    val selectedPartitions: Set<String> = emptySet(),
    val extractProgress: ExtractProgress = ExtractProgress(),
    val extractedResults: List<ExtractedPartitionResult> = emptyList(),
    val verifyResult: VerifyFileResult? = null,
    val debugLogs: List<DebugLogEntry> = emptyList(),
    val submissionJson: String? = null,
    val pastedLogcatText: String = "",
    val appUpdateState: AppUpdateState = AppUpdateState.Idle,
    val appDownloadState: AppDownloadState = AppDownloadState.Idle,
) {
    val bearMood: BearMood
        get() = when {
            isChecking || isInspecting || extractProgress.active -> BearMood.SCAN
            checkinError != null || inspectError != null -> BearMood.ERR
            extractedResults.isNotEmpty() -> BearMood.OK
            checkinResult?.hasUpdate == true && manifest?.isIncremental != true -> BearMood.OK
            checkinResult != null && !checkinResult.hasUpdate -> BearMood.WARN
            manifest?.isIncremental == true -> BearMood.WARN
            olderSearchNote != null && olderCandidates.size <= 1 -> BearMood.WARN
            else -> BearMood.IDLE
        }
}

class MainController(private val app: Application) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = app.getSharedPreferences("transsion_ota_prefs", Context.MODE_PRIVATE)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast = _toast.asSharedFlow()

    @Volatile
    private var cancelExtraction = false

    @Volatile
    private var cancelAppUpdate = false

    @Volatile
    private var lastOpenedPayload: PayloadExtractor.OpenedPayload? = null

    @Volatile
    private var lastChainPayloads: List<PayloadExtractor.OpenedPayload> = emptyList()

    @Volatile
    private var lastOpenedUrl: String = ""

    init {
        val presets = runCatching { PresetRepository.loadPresets(app) }.getOrElse { emptyList() }
        val savedProduct = prefs.getString("selected_product", "X6871-OP").orEmpty()
        val savedCatalogUrl = prefs.getString("catalog_url", "").orEmpty()
        val savedThemeMode = prefs.getString("theme_mode", "dark").orEmpty().ifBlank { "dark" }

        val isTranssion = PresetRepository.isCurrentDeviceTranssion()
        val hostSummary = PresetRepository.readCurrentDeviceSummary()

        var chosenPreset: TranssionPreset?
        var chosenRegion: RegionPreset?
        val initialProfile: DeviceProfile

        if (isTranssion) {
            val hostProfile = PresetRepository.readCurrentDeviceProfile()
            val matchedByProduct = presets.firstOrNull { p ->
                p.regions.any { it.product.equals(hostProfile.product, ignoreCase = true) }
            } ?: presets.firstOrNull { p ->
                p.device.equals(hostProfile.device, ignoreCase = true)
            }
            chosenPreset = matchedByProduct
            chosenRegion = matchedByProduct?.regions?.firstOrNull {
                it.product.equals(hostProfile.product, ignoreCase = true)
            } ?: matchedByProduct?.regions?.firstOrNull()
            initialProfile = hostProfile
        } else {
            chosenPreset = presets.firstOrNull { p -> p.regions.any { it.product == savedProduct } }
                ?: presets.firstOrNull { it.code == "X6871" }
                ?: presets.firstOrNull()
            chosenRegion = chosenPreset?.regions?.firstOrNull { it.product == savedProduct }
                ?: chosenPreset?.regions?.firstOrNull()
            initialProfile = if (chosenPreset != null && chosenRegion != null) {
                PresetRepository.toProfile(chosenPreset, chosenRegion)
            } else {
                DeviceProfile(
                    brand = "Infinix",
                    model = "Infinix X6871",
                    device = "Infinix-X6871",
                    product = "X6871-OP",
                    sdkVersion = 34,
                )
            }
        }

        val shizukuInstalled = runCatching {
            app.packageManager.getPackageInfo("moe.shizuku.privileged.api", PackageManager.GET_ACTIVITIES)
            true
        }.getOrDefault(false)

        _state.value = AppUiState(
            presets = presets,
            selectedBrand = chosenPreset?.brand ?: initialProfile.brand.ifBlank { "Infinix" },
            selectedPreset = chosenPreset,
            selectedRegion = chosenRegion,
            activeProfile = initialProfile,
            isHostTranssion = isTranssion,
            hostDeviceSummary = hostSummary,
            shizukuInstalled = shizukuInstalled,
            catalogUrl = savedCatalogUrl,
            themeMode = savedThemeMode,
        )

        addLog(
            "INIT",
            "Loaded ${presets.size} verified Transsion models " +
                "(${presets.sumOf { it.regions.size }} regions). Host=$hostSummary transsion=$isTranssion",
        )
        // Quietly check GitHub Releases once on startup for newer versions
        checkAppUpdate(silentIfUpToDate = true)
    }

    fun checkAppUpdate(silentIfUpToDate: Boolean = false) {
        if (_state.value.appUpdateState is AppUpdateState.Checking) return
        _state.update { it.copy(appUpdateState = AppUpdateState.Checking) }
        scope.launch {
            val res = UpdateChecker.checkLatest(app)
            _state.update { it.copy(appUpdateState = res) }
            if (!silentIfUpToDate) {
                when (res) {
                    is AppUpdateState.UpToDate -> _toast.tryEmit("You're on the latest version (v${res.current})")
                    is AppUpdateState.Available -> _toast.tryEmit("Update ${res.tag} available!")
                    is AppUpdateState.Error -> _toast.tryEmit("Update check failed: ${res.message}")
                    else -> Unit
                }
            }
        }
    }

    fun downloadAppUpdate(avail: AppUpdateState.Available) {
        val url = avail.apkUrl ?: run {
            _toast.tryEmit("No APK asset attached to ${avail.tag}")
            return
        }
        cancelAppUpdate = false
        _state.update { it.copy(appDownloadState = AppDownloadState.Downloading(0L, avail.apkSizeBytes)) }
        scope.launch {
            val res = UpdateChecker.downloadApk(
                context = app,
                apkUrl = url,
                expectedBytes = avail.apkSizeBytes,
                isCancelled = { cancelAppUpdate },
                onProgress = { read, total ->
                    _state.update { it.copy(appDownloadState = AppDownloadState.Downloading(read, total)) }
                },
            )
            res.onSuccess { file ->
                _state.update { it.copy(appDownloadState = AppDownloadState.Ready(file)) }
                if (UpdateChecker.canInstallPackages(app)) {
                    UpdateChecker.installApk(app, file)
                } else {
                    _toast.tryEmit("Allow 'Install unknown apps' to install ${avail.tag}")
                }
            }.onFailure { err ->
                _state.update { it.copy(appDownloadState = AppDownloadState.Error(err.message ?: "Download failed")) }
                _toast.tryEmit(err.message ?: "Download failed")
            }
        }
    }

    fun cancelAppUpdateDownload() {
        cancelAppUpdate = true
    }

    fun installDownloadedUpdate() {
        val ready = _state.value.appDownloadState as? AppDownloadState.Ready ?: return
        if (!UpdateChecker.canInstallPackages(app)) {
            UpdateChecker.openInstallPermissionSettings(app)
            return
        }
        UpdateChecker.installApk(app, ready.apkFile)
    }

    fun destroy() {
        cancelExtraction = true
        scope.cancel()
    }

    fun addLog(tag: String, message: String, isError: Boolean = false) {
        val entry = DebugLogEntry(
            timestamp = timeFmt.format(Date()),
            tag = tag,
            message = message,
            isError = isError,
        )
        _state.update { s ->
            val updated = (s.debugLogs + entry).takeLast(250)
            s.copy(debugLogs = updated)
        }
    }

    fun clearLogs() {
        _state.update { it.copy(debugLogs = emptyList()) }
    }

    fun setTab(tab: AppTab) {
        _state.update { it.copy(activeTab = tab) }
    }

    fun setBrandFilter(brand: String) {
        _state.update { it.copy(brandFilter = brand) }
    }

    fun setDeviceSearch(query: String) {
        _state.update { it.copy(deviceSearch = query) }
    }

    fun setPartitionSearch(query: String) {
        _state.update { it.copy(partitionSearch = query) }
    }

    fun setDirectOtaUrlInput(url: String) {
        _state.update { it.copy(directOtaUrlInput = url) }
    }

    fun setPastedLogcatText(text: String) {
        _state.update { it.copy(pastedLogcatText = text) }
    }

    fun setThemeMode(mode: String) {
        prefs.edit().putString("theme_mode", mode).apply()
        _state.update { it.copy(themeMode = mode) }
    }

    fun downloadFullOta(url: String, titleHint: String = "") {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            _toast.tryEmit("No valid Full OTA URL to download")
            return
        }
        runCatching {
            val safeName = StorageHelper.sanitizeFolderName(
                titleHint.ifBlank { cleanUrl.substringAfterLast('/').substringBefore('?').removeSuffix(".zip") },
            ) + ".zip"
            val req = DownloadManager.Request(Uri.parse(cleanUrl)).apply {
                setTitle(titleHint.ifBlank { "Transsion Full OTA" })
                setDescription("Downloading Full OTA package via DownloadManager")
                setMimeType("application/zip")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(false)
                setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "TranssionOTAFinder/$safeName",
                )
            }
            val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val id = dm.enqueue(req)
            addLog("DOWNLOAD", "Enqueued full OTA #$id → Downloads/TranssionOTAFinder/$safeName")
            _toast.tryEmit("Downloading full OTA ($safeName) — check notifications")
        }.onFailure { err ->
            addLog("DOWNLOAD", "Failed to start DownloadManager: ${err.message}", isError = true)
            _toast.tryEmit("Download failed: ${err.message}")
        }
    }

    fun setCatalogUrl(url: String) {
        val clean = url.trim()
        prefs.edit().putString("catalog_url", clean).apply()
        _state.update { it.copy(catalogUrl = clean) }
        addLog("SETTINGS", "Catalog URL updated: ${clean.ifBlank { "(disabled)" }}")
    }

    fun setVersionMode(mode: VersionMode) {
        _state.update { it.copy(versionMode = mode, olderSearchNote = null) }
    }

    fun selectBrandOnHome(brand: String) {
        val current = _state.value
        val brandModels = current.presets.filter { it.brand.equals(brand, ignoreCase = true) }
        val firstModel = brandModels.firstOrNull()
        val firstRegion = firstModel?.regions?.firstOrNull()
        val profile = if (firstModel != null && firstRegion != null) {
            PresetRepository.toProfile(firstModel, firstRegion)
        } else current.activeProfile
        if (firstRegion != null) {
            prefs.edit().putString("selected_product", firstRegion.product).apply()
        }
        lastOpenedPayload = null
        lastChainPayloads = emptyList()
        lastOpenedUrl = ""
        _state.update {
            it.copy(
                selectedBrand = brand,
                selectedPreset = firstModel,
                selectedRegion = firstRegion,
                customRegionSuffix = "",
                activeProfile = profile,
                checkinResult = null,
                otaChain = emptyList(),
                activeChainUrls = emptyList(),
                activeBuildTitle = "",
                checkinError = null,
                olderCandidates = emptyList(),
                olderSearchNote = null,
                catalogMatch = null,
                manifest = null,
                manifestSourceUrl = "",
                selectedPartitions = emptySet(),
                inspectError = null,
                extractedResults = emptyList(),
            )
        }
        addLog("DEVICE", "Brand switched to $brand → ${firstModel?.marketName ?: "-"} (${firstRegion?.product ?: "-"})")
    }

    fun selectModelOnHome(preset: TranssionPreset) {
        val preferredRegionCode = _state.value.selectedRegion?.region
        val region = preset.regions.firstOrNull { it.region == preferredRegionCode }
            ?: preset.regions.firstOrNull()
            ?: return
        val profile = PresetRepository.toProfile(preset, region)
        prefs.edit().putString("selected_product", region.product).apply()
        lastOpenedPayload = null
        lastChainPayloads = emptyList()
        lastOpenedUrl = ""
        _state.update {
            it.copy(
                selectedBrand = preset.brand,
                selectedPreset = preset,
                selectedRegion = region,
                customRegionSuffix = "",
                activeProfile = profile,
                checkinResult = null,
                otaChain = emptyList(),
                activeChainUrls = emptyList(),
                activeBuildTitle = "",
                checkinError = null,
                olderCandidates = emptyList(),
                olderSearchNote = null,
                catalogMatch = null,
                manifest = null,
                manifestSourceUrl = "",
                selectedPartitions = emptySet(),
                inspectError = null,
                extractedResults = emptyList(),
            )
        }
        addLog("DEVICE", "Model selected: ${preset.marketName} (${region.product})")
    }

    fun selectRegionOnHome(region: RegionPreset) {
        val preset = _state.value.selectedPreset ?: return
        val profile = PresetRepository.toProfile(preset, region)
        prefs.edit().putString("selected_product", region.product).apply()
        lastOpenedPayload = null
        lastChainPayloads = emptyList()
        lastOpenedUrl = ""
        _state.update {
            it.copy(
                selectedRegion = region,
                customRegionSuffix = "",
                activeProfile = profile,
                checkinResult = null,
                otaChain = emptyList(),
                activeChainUrls = emptyList(),
                activeBuildTitle = "",
                checkinError = null,
                olderCandidates = emptyList(),
                olderSearchNote = null,
                catalogMatch = null,
                manifest = null,
                manifestSourceUrl = "",
                selectedPartitions = emptySet(),
                inspectError = null,
                extractedResults = emptyList(),
            )
        }
        addLog("DEVICE", "Region switched to ${region.region} (${region.product})")
    }

    fun applyCustomRegionOnHome(rawSuffix: String) {
        val preset = _state.value.selectedPreset ?: return
        val suffix = rawSuffix.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
        if (suffix.isEmpty()) return
        val product = "${preset.code}-$suffix"
        val customRegion = RegionPreset(region = suffix, product = product)
        val profile = PresetRepository.toProfile(preset, customRegion).copy(isCustom = true)
        lastOpenedPayload = null
        lastChainPayloads = emptyList()
        lastOpenedUrl = ""
        _state.update {
            it.copy(
                selectedRegion = customRegion,
                customRegionSuffix = suffix,
                activeProfile = profile,
                checkinResult = null,
                otaChain = emptyList(),
                activeChainUrls = emptyList(),
                activeBuildTitle = "",
                checkinError = null,
                olderCandidates = emptyList(),
                olderSearchNote = null,
                catalogMatch = null,
                manifest = null,
                manifestSourceUrl = "",
                selectedPartitions = emptySet(),
                inspectError = null,
                extractedResults = emptyList(),
            )
        }
        addLog("DEVICE", "Custom region applied: $product")
    }

    fun selectPreset(preset: TranssionPreset, region: RegionPreset, autoCheck: Boolean = true) {
        val profile = PresetRepository.toProfile(preset, region)
        prefs.edit().putString("selected_product", region.product).apply()
        lastOpenedPayload = null
        lastChainPayloads = emptyList()
        lastOpenedUrl = ""
        _state.update {
            it.copy(
                selectedBrand = preset.brand,
                selectedPreset = preset,
                selectedRegion = region,
                customRegionSuffix = "",
                activeProfile = profile,
                activeTab = AppTab.UPDATES,
                checkinResult = null,
                otaChain = emptyList(),
                activeChainUrls = emptyList(),
                activeBuildTitle = "",
                checkinError = null,
                olderCandidates = emptyList(),
                olderSearchNote = null,
                catalogMatch = null,
                manifest = null,
                manifestSourceUrl = "",
                selectedPartitions = emptySet(),
                inspectError = null,
                extractedResults = emptyList(),
            )
        }
        addLog("DEVICE", "Selected ${preset.marketName} (${region.product})")
        if (autoCheck) {
            checkForUpdates()
        }
    }

    fun applyCustomProfile(profile: DeviceProfile, autoCheck: Boolean = true) {
        lastOpenedPayload = null
        _state.update {
            it.copy(
                selectedPreset = null,
                selectedRegion = null,
                activeProfile = profile.copy(isCustom = true),
                activeTab = AppTab.UPDATES,
                checkinResult = null,
                checkinError = null,
                catalogMatch = null,
                manifest = null,
                manifestSourceUrl = "",
                selectedPartitions = emptySet(),
                inspectError = null,
                extractedResults = emptyList(),
            )
        }
        addLog("DEVICE", "Applied custom profile: ${profile.brand} ${profile.model} (${profile.product})")
        if (autoCheck) {
            checkForUpdates()
        }
    }

    fun autoDetectThisPhone() {
        val profile = PresetRepository.readCurrentDeviceProfile()
        if (!PresetRepository.isCurrentDeviceTranssion()) {
            _toast.tryEmit("This phone isn't Transsion — pick Infinix/TECNO/Itel preset or enter custom profile")
            addLog("DEVICE", "Auto-detect skipped: host is ${profile.brand} ${profile.model} (non-Transsion)")
            return
        }
        applyCustomProfile(profile, autoCheck = true)
    }

    fun checkForUpdates() {
        val profile = _state.value.activeProfile ?: return
        val mode = _state.value.versionMode
        if (_state.value.isChecking) return
        _state.update {
            it.copy(
                isChecking = true,
                loadingStageIndex = 0,
                loadingSubtitle = "Sending Protobuf request for ${profile.product}…",
                loadingProgressFraction = null,
                checkinError = null,
                catalogMatch = null,
                olderCandidates = emptyList(),
                olderSearchNote = null,
            )
        }

        scope.launch {
            try {
                val catUrl = _state.value.catalogUrl
                // 1) Check GitHub catalog cache first if configured
                if (catUrl.isNotBlank()) {
                    _state.update { it.copy(loadingStageIndex = 1, loadingSubtitle = "Checking GitHub Catalog cache…") }
                    val hintBuild = _state.value.selectedRegion?.lastKnownTitle.orEmpty()
                        .ifBlank { profile.product }
                    runCatching {
                        CatalogClient.lookup(
                            catalogUrl = catUrl,
                            brand = profile.brand,
                            model = profile.model,
                            device = profile.device,
                            buildId = hintBuild,
                            onLog = ::addLog,
                        )
                    }.onSuccess { match ->
                        _state.update { it.copy(catalogMatch = match) }
                    }.onFailure { err ->
                        addLog("CATALOG", "Lookup failed: ${err.message}", isError = true)
                    }
                }

                if (mode == VersionMode.LATEST) {
                    // 2) Live Google Check-in + automatic FULL -> DELTA chain resolution with staged-rollout probing
                    _state.update {
                        it.copy(
                            loadingStageIndex = 2,
                            loadingSubtitle = "Querying Google Check-in (${profile.product})…",
                            otaChain = emptyList(),
                        )
                    }
                    val baseRes = CheckinClient.sendCheckin(profile, onLog = ::addLog)
                    _state.update {
                        it.copy(
                            checkinResult = baseRes,
                            activeBuildTitle = baseRes.updateTitle,
                            directOtaUrlInput = baseRes.primaryUrl.ifBlank { it.directOtaUrlInput },
                        )
                    }

                    var finalChain = emptyList<OtaChainHop>()
                    if (baseRes.hasUpdate) {
                        val baseMeta = runCatching {
                            PayloadExtractor.readZipMetadata(baseRes.primaryUrl, timeoutMs = 20000)
                        }.getOrDefault(emptyMap())
                        val hop0 = OtaChainHop(
                            hop = 0,
                            isIncremental = baseMeta["pre-build"].orEmpty().isNotBlank(),
                            title = baseRes.updateTitle,
                            size = baseRes.updateSize,
                            url = baseRes.primaryUrl,
                            postBuild = baseMeta["post-build"].orEmpty(),
                            postTimestamp = baseMeta["post-timestamp"]?.toLongOrNull() ?: 0L,
                            postSdkLevel = baseMeta["post-sdk-level"]?.toIntOrNull() ?: profile.sdkVersion,
                            postOsVersion = baseMeta["post-osversion"].orEmpty(),
                            securityPatch = baseMeta["post-security-patch-level"].orEmpty(),
                            preBuild = baseMeta["pre-build"].orEmpty(),
                        )
                        _state.update { it.copy(otaChain = listOf(hop0)) }
                        finalChain = CheckinClient.resolveOtaChain(
                            baseProfile = profile,
                            existingChain = listOf(hop0),
                            maxHops = 6,
                            probesPerHop = 24,
                            workers = 6,
                            onLog = ::addLog,
                            onHopFound = { hop ->
                                _state.update { s ->
                                    s.copy(
                                        otaChain = s.otaChain + hop,
                                        activeBuildTitle = hop.title.ifBlank { s.activeBuildTitle },
                                        directOtaUrlInput = hop.url.ifBlank { s.directOtaUrlInput },
                                    )
                                }
                            },
                            onLiveStatus = { stage, subtitle, frac ->
                                _state.update {
                                    it.copy(
                                        loadingStageIndex = stage,
                                        loadingSubtitle = subtitle,
                                        loadingProgressFraction = frac,
                                    )
                                }
                            },
                        )
                    }

                    val latestHop = finalChain.lastOrNull()
                    _state.update {
                        it.copy(
                            loadingStageIndex = 3,
                            isChecking = false,
                            otaChain = finalChain,
                            activeBuildTitle = latestHop?.title?.ifBlank { baseRes.updateTitle } ?: baseRes.updateTitle,
                            directOtaUrlInput = latestHop?.url?.ifBlank { baseRes.primaryUrl } ?: it.directOtaUrlInput,
                        )
                    }
                    if (finalChain.size > 1) {
                        _toast.tryEmit("Found latest delta build (Hop ${finalChain.size - 1})!")
                    }

                    // 3) Re-check GitHub catalog with the latest build title if configured
                    val catTitle = latestHop?.title?.ifBlank { baseRes.updateTitle } ?: baseRes.updateTitle
                    if (catUrl.isNotBlank() && catTitle.isNotBlank()) {
                        runCatching {
                            CatalogClient.lookup(
                                catalogUrl = catUrl,
                                brand = profile.brand,
                                model = profile.model,
                                device = profile.device,
                                buildId = catTitle,
                                onLog = ::addLog,
                            )
                        }.onSuccess { match ->
                            _state.update { it.copy(catalogMatch = match) }
                        }
                    }
                } else {
                    // TRY OLDER mode:
                    // A) Query archived builds for this exact brand/model/device from GitHub Catalog (if configured)
                    val found = linkedMapOf<String, OlderBuildCandidate>()
                    if (catUrl.isNotBlank()) {
                        runCatching {
                            CatalogClient.findAllForDevice(
                                catalogUrl = catUrl,
                                brand = profile.brand,
                                model = profile.model,
                                device = profile.device,
                                onLog = ::addLog,
                            )
                        }.onSuccess { archived ->
                            for (a in archived) {
                                val k = a.otaUrl.ifBlank { a.buildId }
                                if (k.isNotBlank()) {
                                    found[k] = OlderBuildCandidate(
                                        title = a.buildId.ifBlank { "Archived Build" },
                                        size = "",
                                        source = "GitHub Archive",
                                        url = a.otaUrl,
                                        isCurrentLatest = false,
                                    )
                                }
                            }
                        }.onFailure { err ->
                            addLog("CATALOG", "Archive scan failed: ${err.message}", isError = true)
                        }
                    }

                    // B) Sweep multiple Android SDK levels on Google Check-in to detect if older channels exist
                    var primaryResult: CheckinResult? = null
                    val sdkSweep = listOf(35, 34, 33, 32)
                    for (sdk in sdkSweep) {
                        val rel = when (sdk) {
                            35 -> "15"
                            34 -> "14"
                            33 -> "13"
                            else -> "12"
                        }
                        val fp = "${profile.brand}/${profile.product}/${profile.device}:$rel/UP1A.231005.007/240101V1:user/release-keys"
                        val testProf = profile.copy(
                            sdkVersion = sdk,
                            timestamp = 1672531200L,
                            fingerprint = fp,
                        )
                        val r = runCatching { CheckinClient.sendCheckin(testProf, onLog = ::addLog) }.getOrNull() ?: continue
                        if (primaryResult == null && r.hasUpdate) primaryResult = r
                        if (r.hasUpdate) {
                            val key = r.primaryUrl.ifBlank { r.updateTitle }
                            if (!found.containsKey(key)) {
                                found[key] = OlderBuildCandidate(
                                    title = r.updateTitle.ifBlank { "OTA Package" },
                                    size = r.updateSize,
                                    source = "Check-in (SDK $sdk)",
                                    url = r.primaryUrl,
                                    sdkHint = sdk,
                                    isCurrentLatest = found.isEmpty(),
                                )
                            }
                        }
                    }

                    val note = when {
                        found.size > 1 -> "Found ${found.size} distinct builds across Check-in & GitHub Archive."
                        found.size == 1 && catUrl.isBlank() ->
                            "Google Check-in only returned 1 active Full T-Card build across SDK 32–35. " +
                                "Transsion/Google usually keeps only the latest active OTA on Check-in; " +
                                "older builds appear here once archived in your GitHub Catalog URL (Debug tab)."
                        found.size == 1 ->
                            "Google Check-in only still serves the latest build across SDK 32–35, and no older builds are archived in the configured GitHub Catalog yet."
                        else -> "No builds returned across SDK 32–35 for ${profile.product}."
                    }

                    addLog("OLDER", note)
                    _state.update {
                        it.copy(
                            isChecking = false,
                            checkinResult = primaryResult ?: it.checkinResult,
                            olderCandidates = found.values.toList(),
                            olderSearchNote = note,
                            directOtaUrlInput = primaryResult?.primaryUrl?.ifBlank { it.directOtaUrlInput } ?: it.directOtaUrlInput,
                        )
                    }
                }
            } catch (e: Exception) {
                addLog("CHECKIN", "Error: ${e.message}", isError = true)
                _state.update {
                    it.copy(
                        isChecking = false,
                        checkinError = e.message ?: "Check-in failed",
                    )
                }
            }
        }
    }

    fun deepScanChain() {
        val snap = _state.value
        val profile = snap.activeProfile ?: return
        if (snap.isChecking || snap.otaChain.isEmpty()) return
        _state.update {
            it.copy(
                isChecking = true,
                loadingStageIndex = 2,
                loadingSubtitle = "Deep scanning for staged updates (60×)…",
                loadingProgressFraction = 0f,
                checkinError = null,
            )
        }
        scope.launch {
            try {
                val beforeCount = snap.otaChain.size
                val updated = CheckinClient.resolveOtaChain(
                    baseProfile = profile,
                    existingChain = snap.otaChain,
                    maxHops = 5,
                    probesPerHop = 60,
                    workers = 6,
                    onLog = ::addLog,
                    onHopFound = { hop ->
                        _state.update { s ->
                            s.copy(
                                otaChain = s.otaChain + hop,
                                activeBuildTitle = hop.title.ifBlank { s.activeBuildTitle },
                                directOtaUrlInput = hop.url.ifBlank { s.directOtaUrlInput },
                            )
                        }
                    },
                    onLiveStatus = { stage, subtitle, frac ->
                        _state.update {
                            it.copy(
                                loadingStageIndex = stage,
                                loadingSubtitle = subtitle,
                                loadingProgressFraction = frac,
                            )
                        }
                    },
                )
                val latestHop = updated.lastOrNull()
                _state.update {
                    it.copy(
                        isChecking = false,
                        otaChain = updated,
                        activeBuildTitle = latestHop?.title?.ifBlank { it.activeBuildTitle } ?: it.activeBuildTitle,
                        directOtaUrlInput = latestHop?.url?.ifBlank { it.directOtaUrlInput } ?: it.directOtaUrlInput,
                    )
                }
                if (updated.size > beforeCount) {
                    _toast.tryEmit("Deep scan caught ${updated.size - beforeCount} newer build(s)!")
                } else {
                    _toast.tryEmit("Already on the latest build (${updated.lastOrNull()?.title?.take(28) ?: ""})")
                }
            } catch (e: Exception) {
                addLog("CHAIN", "Deep scan failed: ${e.message}", isError = true)
                _state.update { it.copy(isChecking = false) }
                _toast.tryEmit("Deep scan failed: ${e.message}")
            }
        }
    }

    fun inspectOta(
        urlOverride: String? = null,
        openPartitionsTab: Boolean = true,
        chainUrls: List<String> = emptyList(),
        buildTitleOverride: String = "",
    ) {
        val urlsToInspect = if (chainUrls.isNotEmpty()) {
            chainUrls.filter { it.startsWith("http://") || it.startsWith("https://") }
        } else {
            val single = (urlOverride ?: _state.value.otaChain.lastOrNull()?.url ?: _state.value.checkinResult?.primaryUrl ?: _state.value.directOtaUrlInput).trim()
            if (single.startsWith("http://") || single.startsWith("https://")) listOf(single) else emptyList()
        }
        if (urlsToInspect.isEmpty()) {
            _toast.tryEmit("No valid OTA URL to inspect")
            return
        }
        if (_state.value.isInspecting) return
        val targetUrl = urlsToInspect.last()

        _state.update {
            it.copy(
                isInspecting = true,
                loadingStageIndex = 0,
                loadingSubtitle = if (urlsToInspect.size > 1) {
                    "Loading ${urlsToInspect.size}-hop OTA chain manifests…"
                } else {
                    "Opening HTTP Range connection…"
                },
                loadingProgressFraction = null,
                inspectError = null,
                manifestSourceUrl = targetUrl,
                activeChainUrls = urlsToInspect,
                activeBuildTitle = buildTitleOverride.ifBlank { it.activeBuildTitle },
                activeTab = if (openPartitionsTab) AppTab.PARTITIONS else it.activeTab,
            )
        }

        scope.launch {
            try {
                val openedList = mutableListOf<PayloadExtractor.OpenedPayload>()
                for ((i, u) in urlsToInspect.withIndex()) {
                    val label = if (urlsToInspect.size > 1) {
                        if (i == 0) "Base FULL" else "Delta hop $i/${urlsToInspect.size - 1}"
                    } else ""
                    val opened = PayloadExtractor.inspectRemote(
                        url = u,
                        onLog = ::addLog,
                        onLiveStatus = { stage, subtitle, realFrac ->
                            _state.update {
                                it.copy(
                                    loadingStageIndex = stage,
                                    loadingSubtitle = if (label.isNotBlank()) "[$label] $subtitle" else subtitle,
                                    loadingProgressFraction = realFrac,
                                )
                            }
                        },
                    )
                    openedList.add(opened)
                }

                val latestOpened = openedList.last()
                lastChainPayloads = openedList
                lastOpenedPayload = latestOpened
                lastOpenedUrl = targetUrl

                val allowChain = openedList.size > 1
                val defaultSelected = latestOpened.manifest.partitions
                    .filter {
                        it.name in setOf("boot", "init_boot", "vbmeta") &&
                            if (allowChain) it.extractableWithOld else it.extractableStandalone
                    }
                    .map { it.name }
                    .toSet()

                _state.update {
                    it.copy(
                        isInspecting = false,
                        manifest = latestOpened.manifest,
                        selectedPartitions = defaultSelected,
                        extractedResults = emptyList(),
                    )
                }
                val kindMsg = if (allowChain) "CHAIN · ${openedList.size} hops" else latestOpened.manifest.otaTypeLabel
                _toast.tryEmit("Parsed ${latestOpened.manifest.partitions.size} images ($kindMsg)")
            } catch (e: Exception) {
                addLog("PAYLOAD", "Inspect error: ${e.message}", isError = true)
                _state.update {
                    it.copy(
                        isInspecting = false,
                        inspectError = e.message ?: "Failed to parse payload.bin",
                    )
                }
            }
        }
    }

    fun togglePartition(name: String) {
        _state.update { s ->
            val next = s.selectedPartitions.toMutableSet()
            if (!next.add(name)) next.remove(name)
            s.copy(selectedPartitions = next)
        }
    }

    fun selectRootEssentials() {
        val m = _state.value.manifest ?: return
        val allowChain = _state.value.activeChainUrls.size > 1
        val essentials = m.partitions
            .filter {
                it.name in setOf("boot", "init_boot", "vendor_boot", "vbmeta") &&
                    if (allowChain) it.extractableWithOld else it.extractableStandalone
            }
            .map { it.name }
            .toSet()
        _state.update { it.copy(selectedPartitions = essentials) }
    }

    fun cancelExtraction() {
        cancelExtraction = true
        addLog("EXTRACT", "Cancellation requested…")
    }

    fun extractSelectedPartitions() {
        val stateSnap = _state.value
        val manifest = stateSnap.manifest ?: return
        val names = stateSnap.selectedPartitions.toList()
        if (names.isEmpty()) {
            _toast.tryEmit("Select at least one partition")
            return
        }
        if (stateSnap.extractProgress.active) return

        cancelExtraction = false
        val profile = stateSnap.activeProfile
        val buildTag = stateSnap.activeBuildTitle
            .ifBlank { stateSnap.otaChain.lastOrNull()?.title.orEmpty() }
            .ifBlank { stateSnap.checkinResult?.updateTitle.orEmpty() }
            .ifBlank { profile?.product.orEmpty() }
            .ifBlank { "ota" }
        val folder = "${profile?.brand ?: "Transsion"}_${profile?.codeOrDevice() ?: "model"}_$buildTag"

        _state.update {
            it.copy(
                extractProgress = ExtractProgress(
                    active = true,
                    partitionCount = names.size,
                    statusText = if (stateSnap.activeChainUrls.size > 1) {
                        "Preparing ${stateSnap.activeChainUrls.size}-hop chained extraction…"
                    } else {
                        "Preparing HTTP Range extraction…"
                    },
                ),
                extractedResults = emptyList(),
            )
        }

        scope.launch {
            val tempDir = File(app.cacheDir, "ota_extract_tmp")
            val results = mutableListOf<ExtractedPartitionResult>()
            try {
                val chainUrls = if (stateSnap.activeChainUrls.isNotEmpty()) {
                    stateSnap.activeChainUrls
                } else {
                    listOf(stateSnap.manifestSourceUrl)
                }
                val chainPayloads = if (
                    lastChainPayloads.size == chainUrls.size &&
                    lastOpenedUrl == chainUrls.last()
                ) {
                    lastChainPayloads
                } else {
                    chainUrls.map { u -> PayloadExtractor.inspectRemote(u, onLog = ::addLog) }.also {
                        lastChainPayloads = it
                        lastOpenedPayload = it.last()
                        lastOpenedUrl = chainUrls.last()
                    }
                }

                for ((idx, name) in names.withIndex()) {
                    val part = manifest.partitions.firstOrNull { it.name == name } ?: continue
                    val tempFile = PayloadExtractor.extractChainedPartitionToTemp(
                        chainPayloads = chainPayloads,
                        partitionName = name,
                        tempDir = tempDir,
                        partitionIndex = idx + 1,
                        partitionCount = names.size,
                        onProgress = { prog -> _state.update { it.copy(extractProgress = prog) } },
                        onLog = ::addLog,
                        isCancelled = { cancelExtraction },
                    )
                    try {
                        val (_, actualHash) = tempFile.inputStream().use { StorageHelper.sha256OfStream(it) }
                        val savedPath = StorageHelper.saveFileToDownloads(
                            context = app,
                            subFolder = folder,
                            fileName = "${part.name}.img",
                            mimeType = "application/octet-stream",
                            sourceFile = tempFile,
                        )
                        val shaFile = File(tempDir, "${part.name}.img.sha256").apply {
                            writeText("$actualHash  ${part.name}.img\n")
                        }
                        try {
                            StorageHelper.saveFileToDownloads(
                                context = app,
                                subFolder = folder,
                                fileName = "${part.name}.img.sha256",
                                mimeType = "text/plain",
                                sourceFile = shaFile,
                            )
                        } finally {
                            shaFile.delete()
                        }

                        results.add(
                            ExtractedPartitionResult(
                                name = part.name,
                                size = part.newSize.takeIf { it > 0L } ?: tempFile.length(),
                                sha256 = actualHash,
                                expectedSha256 = part.newSha256,
                                verifiedAgainstManifest = part.newSha256.isNotBlank(),
                                savedLocation = savedPath,
                            ),
                        )
                    } finally {
                        tempFile.delete()
                    }
                }

                // Write metadata.json alongside verified images
                val metaJson = JSONObject().apply {
                    put("ota_url", stateSnap.manifestSourceUrl)
                    put("ota_type", manifest.otaTypeLabel)
                    put("minor_version", manifest.minorVersion)
                    put("brand", profile?.brand.orEmpty())
                    put("model", profile?.model.orEmpty())
                    put("product", profile?.product.orEmpty())
                    put("build_title", buildTag)
                    val partsObj = JSONObject()
                    for (r in results) {
                        partsObj.put(
                            r.name,
                            JSONObject()
                                .put("size", r.size)
                                .put("sha256", r.sha256)
                                .put("verified", r.verifiedAgainstManifest),
                        )
                    }
                    put("partitions", partsObj)
                }
                val metaFile = File(tempDir, "metadata.json").apply { writeText(metaJson.toString(2)) }
                try {
                    StorageHelper.saveFileToDownloads(
                        context = app,
                        subFolder = folder,
                        fileName = "metadata.json",
                        mimeType = "application/json",
                        sourceFile = metaFile,
                    )
                } finally {
                    metaFile.delete()
                }

                _state.update {
                    it.copy(
                        extractProgress = ExtractProgress(active = false),
                        extractedResults = results,
                    )
                }
                _toast.tryEmit("Verified & saved ${results.size} image(s) to Downloads/TranssionOTAFinder/")
            } catch (e: Exception) {
                addLog("EXTRACT", "Failed: ${e.message}", isError = true)
                _state.update {
                    it.copy(
                        extractProgress = ExtractProgress(active = false),
                        extractedResults = results,
                    )
                }
                _toast.tryEmit("Extraction stopped: ${e.message}")
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    fun verifyLocalFile(uri: Uri) {
        scope.launch {
            try {
                val res = StorageHelper.verifySafUri(app, uri, _state.value.manifest)
                addLog(
                    "VERIFY",
                    "Local file ${res.fileName} (${res.size} B) sha256=${res.sha256} match=${res.matchesExpected}",
                )
                _state.update { it.copy(verifyResult = res) }
            } catch (e: Exception) {
                addLog("VERIFY", "Local verify failed: ${e.message}", isError = true)
                _toast.tryEmit("Failed to verify file: ${e.message}")
            }
        }
    }

    fun dismissVerifyResult() {
        _state.update { it.copy(verifyResult = null) }
    }

    fun buildGitHubSubmission() {
        val s = _state.value
        val profile = s.activeProfile ?: return
        val buildId = s.checkinResult?.updateTitle.orEmpty().ifBlank { profile.product }
        val json = CatalogClient.buildSubmissionJson(
            profile = profile,
            buildId = buildId,
            otaType = s.manifest?.otaTypeLabel ?: if (s.checkinResult?.isFullHint == true) "FULL" else "UNKNOWN",
            otaUrl = s.checkinResult?.primaryUrl ?: s.manifestSourceUrl,
            extracted = s.extractedResults,
        )
        _state.update { it.copy(submissionJson = json) }
    }

    fun dismissSubmissionDialog() {
        _state.update { it.copy(submissionJson = null) }
    }

    fun parseLogcatForOtaUrl(): String? {
        val text = _state.value.pastedLogcatText
        val found = CheckinClient.OTA_URL_REGEX.findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ')') }
            .firstOrNull { it.contains("ota-api/package", ignoreCase = true) }
            ?: CheckinClient.OTA_URL_REGEX.find(text)?.value?.trimEnd('.', ',', ';', ')')
        if (found != null) {
            _state.update { it.copy(directOtaUrlInput = found) }
            addLog("LOGCAT", "Extracted OTA URL: $found")
        } else {
            _toast.tryEmit("No OTA URL found in pasted logcat")
        }
        return found
    }

    private fun DeviceProfile.codeOrDevice(): String =
        product.substringBefore('-').ifBlank { device }
}
