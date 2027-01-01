package dev.snrtease.snapper.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.snrtease.snapper.BuildConfig
import dev.snrtease.snapper.config.DomainNormalizer
import dev.snrtease.snapper.config.DomainNormalizer.NormalizationResult
import dev.snrtease.snapper.config.DomainNormalizer.RejectionReason
import dev.snrtease.snapper.config.Presets
import dev.snrtease.snapper.config.RulePreset
import dev.snrtease.snapper.config.SmartDnsParser
import dev.snrtease.snapper.core.ApkDownloadResult
import dev.snrtease.snapper.core.AppReleaseInfo
import dev.snrtease.snapper.core.AppUpdater
import dev.snrtease.snapper.core.CapturedDomain
import dev.snrtease.snapper.core.DomainCaptureBuffer
import dev.snrtease.snapper.core.LibboxLogStreamSource
import dev.snrtease.snapper.core.ProcessUsqueController
import dev.snrtease.snapper.core.ReleaseCheckResult
import dev.snrtease.snapper.core.SmartDnsCheckResult
import dev.snrtease.snapper.core.SmartDnsChecker
import dev.snrtease.snapper.core.TraceCheckResult
import dev.snrtease.snapper.core.TraceChecker
import dev.snrtease.snapper.core.TraceResult
import dev.snrtease.snapper.core.TunnelStatus
import dev.snrtease.snapper.data.AppCatalogProvider
import dev.snrtease.snapper.data.AppEntry
import dev.snrtease.snapper.data.CatalogRefreshResult
import dev.snrtease.snapper.data.RoutingRules
import dev.snrtease.snapper.data.RuleRepository
import dev.snrtease.snapper.data.SmartDnsCatalogCache
import dev.snrtease.snapper.data.SmartDnsCatalogEntry
import dev.snrtease.snapper.data.SmartDnsCatalogRepository
import dev.snrtease.snapper.data.SmartDnsCatalogValidator
import dev.snrtease.snapper.data.SmartDnsProfile
import dev.snrtease.snapper.data.SmartDnsProtocol
import dev.snrtease.snapper.data.SmartDnsRepository
import dev.snrtease.snapper.data.UsqueTransport
import dev.snrtease.snapper.data.WarpSettings
import dev.snrtease.snapper.data.WarpSettingsRepository
import java.io.File
import java.util.UUID
import dev.snrtease.snapper.vpn.SplitTunnelVpnService
import dev.snrtease.snapper.vpn.VpnStateHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SnapperScreen {
    Home,
    Warp,
    SmartDns,
    Apps,
    Domains,
    Capture,
}

sealed interface SmartDnsCheckUiState {
    data object Idle : SmartDnsCheckUiState
    data object Checking : SmartDnsCheckUiState
    data class Done(val result: SmartDnsCheckResult) : SmartDnsCheckUiState
}

data class SmartDnsFormState(
    val isOpen: Boolean = false,
    val editingId: String? = null,
    val name: String = "",
    val protocol: SmartDnsProtocol = SmartDnsProtocol.DOT,
    val server: String = "",
    val note: String = "",
    val domains: Set<String> = emptySet(),
    val domainInput: String = "",
    val serverError: String? = null,
    val domainError: String? = null,
    val formError: String? = null,
    val enabled: Boolean = true,
)

sealed interface TraceUiState {
    data object Idle : TraceUiState
    data object Checking : TraceUiState
    data class Result(val trace: TraceResult) : TraceUiState
    data class Error(val message: String) : TraceUiState
}

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val currentVersion: String) : UpdateUiState
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateUiState
    data class Downloading(
        val release: AppReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateUiState

    data class ReadyToInstall(
        val release: AppReleaseInfo,
        val file: File,
        val sha256Verified: Boolean,
    ) : UpdateUiState

    data class Error(
        val message: String,
        val release: AppReleaseInfo? = null,
    ) : UpdateUiState
}

data class SnapperUiState(
    val currentScreen: SnapperScreen = SnapperScreen.Home,
    val tunnelStatus: TunnelStatus = TunnelStatus.Disconnected,
    val rules: RoutingRules = RoutingRules(),
    val appliedRules: RoutingRules? = null,
    val warpSettings: WarpSettings = WarpSettings(),
    val appliedWarpSettings: WarpSettings? = null,
    val smartDnsProfiles: List<SmartDnsProfile> = emptyList(),
    val appliedSmartDnsProfiles: List<SmartDnsProfile>? = null,
    val smartDnsCheckStates: Map<String, SmartDnsCheckUiState> = emptyMap(),
    val smartDnsForm: SmartDnsFormState = SmartDnsFormState(),
    val smartDnsCatalogCache: SmartDnsCatalogCache = SmartDnsCatalogCache(),
    val catalogUrlInput: String = SmartDnsCatalogValidator.DEFAULT_CATALOG_URL,
    val catalogUrlError: String? = null,
    val isRefreshingCatalog: Boolean = false,
    val catalogStatusMessage: String? = null,
    val catalogError: String? = null,
    val catalogCheckStates: Map<String, SmartDnsCheckUiState> = emptyMap(),
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val updateState: UpdateUiState = UpdateUiState.Idle,
    val installError: String? = null,
    val captureTargetSmartDnsId: String? = null,
    val traceState: TraceUiState = TraceUiState.Idle,
    val apps: List<AppEntry> = emptyList(),
    val isLoadingApps: Boolean = false,
    val appSearchQuery: String = "",
    val domainInput: String = "",
    val domainError: String? = null,
    val isBatteryOptimizationIgnored: Boolean = false,
    val isCaptureRecording: Boolean = false,
    val captureRemainingSeconds: Int = 0,
    val capturedDomains: List<CapturedDomain> = emptyList(),
    val isCaptureUsingStub: Boolean = true,
    val isWarpConfigured: Boolean = false,
    val isRegisteringWarp: Boolean = false,
    val isImportingWarpConfig: Boolean = false,
    val warpRegisterError: String? = null,
    val warpConfigMessage: String? = null,
    val sniInput: String = WarpSettings.DEFAULT_SNI_ADDRESS,
    val sniError: String? = null,
    val sniMessage: String? = null,
) {
    val isTunnelActive: Boolean
        get() = tunnelStatus == TunnelStatus.Connected || tunnelStatus == TunnelStatus.Connecting

    val hasPendingChanges: Boolean
        get() = isTunnelActive &&
            ((appliedRules != null && rules != appliedRules) ||
                (appliedWarpSettings != null && warpSettings != appliedWarpSettings) ||
                (appliedSmartDnsProfiles != null && smartDnsProfiles != appliedSmartDnsProfiles))

    val smartDnsSummary: String
        get() {
            val total = smartDnsProfiles.size
            val active = smartDnsProfiles.count { it.enabled && it.domains.isNotEmpty() }
            return when {
                total == 0 -> "Не настроен"
                active == 0 -> "Активных: 0 из $total"
                else -> "Активных: $active из $total"
            }
        }

    val warpSummary: String
        get() {
            val transport = when (warpSettings.usqueTransport) {
                UsqueTransport.HTTP3 -> "HTTP/3"
                UsqueTransport.HTTP2 -> "HTTP/2"
            }
            val cfgState = if (isWarpConfigured) "готов" else "нужен config.json"
            return "$transport · ${warpSettings.sniAddress} · $cfgState"
        }

    val presets: List<RulePreset>
        get() = Presets.ALL

    val warpPresets: List<RulePreset>
        get() = listOf(Presets.YOUTUBE)

    val sortedDomains: List<String>
        get() = rules.customDomains.sorted()

    val filteredApps: List<AppEntry>
        get() {
            val query = appSearchQuery.trim()
            if (query.isEmpty()) return apps
            return apps.filter { entry ->
                entry.label.contains(query, ignoreCase = true) ||
                    entry.packageName.contains(query, ignoreCase = true)
            }
        }
}

class SnapperViewModel(
    application: Application,
) : AndroidViewModel(application) {

    private val ruleRepository = RuleRepository.create(application)
    private val warpSettingsRepository = WarpSettingsRepository.create(application)
    private val smartDnsRepository = SmartDnsRepository.create(application)
    private val smartDnsCatalogRepository = SmartDnsCatalogRepository.create(application)
    private val appCatalogProvider = AppCatalogProvider(application)
    private val traceChecker = TraceChecker()
    private val smartDnsChecker = SmartDnsChecker()
    private val appUpdater = AppUpdater(application)
    private val usqueRegistrar = ProcessUsqueController(application)
    private val logStreamSource = LibboxLogStreamSource(application)
    private val domainCaptureBuffer = DomainCaptureBuffer(
        scope = viewModelScope,
        logSource = logStreamSource,
    )

    private val _uiState = MutableStateFlow(
        SnapperUiState(
            isBatteryOptimizationIgnored = queryIgnoringBatteryOptimizations(),
            isCaptureUsingStub = false,
            isWarpConfigured = usqueRegistrar.hasConfig(),
        ),
    )
    val uiState: StateFlow<SnapperUiState> = _uiState.asStateFlow()

    private var appsLoaded = false
    private var sniHydrated = false
    private var catalogUrlHydrated = false
    private var traceJob: Job? = null
    private var updateDownloadJob: Job? = null

    init {
        viewModelScope.launch {
            ruleRepository.rules.collect { rules ->
                _uiState.update { state ->
                    if (state.captureTargetSmartDnsId == null) {
                        domainCaptureBuffer.updateCustomDomains(rules.customDomains)
                    }
                    state.copy(rules = rules)
                }
            }
        }
        viewModelScope.launch {
            smartDnsRepository.profiles.collect { profiles ->
                _uiState.update { state ->
                    val targetId = state.captureTargetSmartDnsId
                    val targetProfile = targetId?.let { id -> profiles.firstOrNull { it.id == id } }
                    val validTargetId = targetProfile?.id
                    if (targetProfile != null) {
                        domainCaptureBuffer.updateCustomDomains(targetProfile.domains)
                    } else if (targetId != null) {
                        domainCaptureBuffer.updateCustomDomains(state.rules.customDomains)
                    }
                    state.copy(
                        smartDnsProfiles = profiles,
                        captureTargetSmartDnsId = validTargetId,
                    )
                }
            }
        }
        viewModelScope.launch {
            smartDnsCatalogRepository.cache.collect { cache ->
                _uiState.update { state ->
                    val shouldHydrate = !catalogUrlHydrated
                    if (shouldHydrate) {
                        catalogUrlHydrated = true
                    }
                    state.copy(
                        smartDnsCatalogCache = cache,
                        catalogUrlInput = if (shouldHydrate) cache.catalogUrl else state.catalogUrlInput,
                    )
                }
            }
        }
        viewModelScope.launch {
            warpSettingsRepository.settings.collect { settings ->
                _uiState.update { state ->
                    val shouldHydrate = !sniHydrated
                    if (shouldHydrate) {
                        sniHydrated = true
                    }
                    state.copy(
                        warpSettings = settings,
                        sniInput = if (shouldHydrate) settings.sniAddress else state.sniInput,
                    )
                }
            }
        }
        viewModelScope.launch {
            domainCaptureBuffer.isRecording.collect { recording ->
                _uiState.update { it.copy(isCaptureRecording = recording) }
            }
        }
        viewModelScope.launch {
            domainCaptureBuffer.remainingSeconds.collect { remaining ->
                _uiState.update { it.copy(captureRemainingSeconds = remaining) }
            }
        }
        viewModelScope.launch {
            domainCaptureBuffer.capturedDomains.collect { captured ->
                _uiState.update { it.copy(capturedDomains = captured) }
            }
        }
        viewModelScope.launch {
            VpnStateHolder.status.collect { status ->
                _uiState.update { state ->
                    val nextAppliedRules = when (status) {
                        TunnelStatus.Connecting, TunnelStatus.Connected -> state.appliedRules ?: state.rules
                        TunnelStatus.Disconnected, is TunnelStatus.Error -> null
                    }
                    val nextAppliedWarp = when (status) {
                        TunnelStatus.Connecting, TunnelStatus.Connected ->
                            state.appliedWarpSettings ?: state.warpSettings
                        TunnelStatus.Disconnected, is TunnelStatus.Error -> null
                    }
                    val nextAppliedSmartDns = when (status) {
                        TunnelStatus.Connecting, TunnelStatus.Connected ->
                            state.appliedSmartDnsProfiles ?: state.smartDnsProfiles
                        TunnelStatus.Disconnected, is TunnelStatus.Error -> null
                    }
                    val nextTrace = if (status == TunnelStatus.Disconnected) {
                        TraceUiState.Idle
                    } else {
                        state.traceState
                    }
                    if (status == TunnelStatus.Disconnected || status is TunnelStatus.Error) {
                        domainCaptureBuffer.stop()
                    }
                    state.copy(
                        tunnelStatus = status,
                        appliedRules = nextAppliedRules,
                        appliedWarpSettings = nextAppliedWarp,
                        appliedSmartDnsProfiles = nextAppliedSmartDns,
                        traceState = nextTrace,
                    )
                }
            }
        }
    }

    fun navigateTo(screen: SnapperScreen) {
        _uiState.update { it.copy(currentScreen = screen) }
        if (screen == SnapperScreen.Apps) {
            loadAppsIfNeeded()
        }
    }

    fun navigateBack() {
        _uiState.update { it.copy(currentScreen = SnapperScreen.Home) }
    }

    fun prepareVpnIntent(): Intent? = VpnService.prepare(getApplication())

    fun startVpn() {
        val context = getApplication<Application>()
        _uiState.update { state ->
            state.copy(
                appliedRules = state.rules,
                appliedWarpSettings = state.warpSettings,
                appliedSmartDnsProfiles = state.smartDnsProfiles,
                traceState = TraceUiState.Idle,
            )
        }
        ContextCompat.startForegroundService(context, SplitTunnelVpnService.startIntent(context))
    }

    fun stopVpn() {
        traceJob?.cancel()
        val context = getApplication<Application>()
        context.startService(SplitTunnelVpnService.stopIntent(context))
    }

    fun reloadConfig() {
        val state = _uiState.value
        if (!state.isTunnelActive) return
        val context = getApplication<Application>()
        _uiState.update {
            it.copy(
                appliedRules = it.rules,
                appliedWarpSettings = it.warpSettings,
                appliedSmartDnsProfiles = it.smartDnsProfiles,
                traceState = TraceUiState.Idle,
            )
        }
        context.startService(SplitTunnelVpnService.reloadIntent(context))
    }

    fun checkTrace() {
        if (!_uiState.value.isTunnelActive) return
        traceJob?.cancel()
        traceJob = viewModelScope.launch {
            _uiState.update { it.copy(traceState = TraceUiState.Checking) }
            val result = traceChecker.check()
            _uiState.update { current ->
                val nextTrace = when (result) {
                    is TraceCheckResult.Success -> TraceUiState.Result(result.trace)
                    is TraceCheckResult.Failure -> TraceUiState.Error(result.message)
                }
                current.copy(traceState = nextTrace)
            }
        }
    }

    fun selectUsqueTransport(transport: UsqueTransport) {
        viewModelScope.launch {
            warpSettingsRepository.setUsqueTransport(transport)
        }
    }

    fun onSniInputChange(value: String) {
        _uiState.update { it.copy(sniInput = value, sniError = null, sniMessage = null) }
    }

    fun applySniPreset(sni: String) {
        saveNormalizedSni(sni)
    }

    fun saveSni() {
        saveNormalizedSni(_uiState.value.sniInput)
    }

    private fun saveNormalizedSni(raw: String) {
        when (val result = DomainNormalizer.normalizeDetailed(raw)) {
            is NormalizationResult.Valid -> {
                val normalized = result.domain
                _uiState.update {
                    it.copy(
                        sniInput = normalized,
                        sniError = null,
                        sniMessage = "SNI сохранён: $normalized",
                    )
                }
                viewModelScope.launch {
                    warpSettingsRepository.setSniAddress(normalized)
                }
            }

            is NormalizationResult.Invalid -> {
                _uiState.update {
                    it.copy(sniError = rejectionMessage(result.reason), sniMessage = null)
                }
            }
        }
    }

    fun refreshBatteryOptimizationState() {
        _uiState.update {
            it.copy(
                isBatteryOptimizationIgnored = queryIgnoringBatteryOptimizations(),
                isWarpConfigured = usqueRegistrar.hasConfig(),
            )
        }
    }

    fun registerWarpConfig() {
        if (_uiState.value.isRegisteringWarp || _uiState.value.isImportingWarpConfig) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRegisteringWarp = true,
                    warpRegisterError = null,
                    warpConfigMessage = null,
                )
            }
            val result = runCatching { usqueRegistrar.registerOnly() }
            _uiState.update { state ->
                state.copy(
                    isRegisteringWarp = false,
                    isWarpConfigured = usqueRegistrar.hasConfig(),
                    warpRegisterError = result.exceptionOrNull()?.message,
                    warpConfigMessage = if (result.isSuccess && usqueRegistrar.hasConfig()) {
                        "config.json создан (права 0600)"
                    } else {
                        null
                    },
                )
            }
        }
    }

    fun importWarpConfig(uri: Uri) {
        if (_uiState.value.isRegisteringWarp || _uiState.value.isImportingWarpConfig) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isImportingWarpConfig = true,
                    warpRegisterError = null,
                    warpConfigMessage = null,
                )
            }
            val result = runCatching { usqueRegistrar.importConfigFromUri(uri) }
            _uiState.update { state ->
                state.copy(
                    isImportingWarpConfig = false,
                    isWarpConfigured = usqueRegistrar.hasConfig(),
                    warpRegisterError = result.exceptionOrNull()?.message,
                    warpConfigMessage = if (result.isSuccess) {
                        "config.json импортирован (права 0600)"
                    } else {
                        null
                    },
                )
            }
        }
    }

    fun onAppSearchQueryChange(query: String) {
        _uiState.update { it.copy(appSearchQuery = query) }
    }

    fun togglePackage(packageName: String) {
        viewModelScope.launch {
            ruleRepository.togglePackage(packageName)
        }
    }

    fun onDomainInputChange(value: String) {
        _uiState.update {
            it.copy(domainInput = value, domainError = null)
        }
    }

    fun submitDomain() {
        val raw = _uiState.value.domainInput
        when (val result = DomainNormalizer.normalizeDetailed(raw)) {
            is NormalizationResult.Valid -> {
                _uiState.update { it.copy(domainInput = "", domainError = null) }
                viewModelScope.launch {
                    ruleRepository.addDomain(result.domain)
                }
            }

            is NormalizationResult.Invalid -> {
                _uiState.update {
                    it.copy(domainError = rejectionMessage(result.reason))
                }
            }
        }
    }

    fun removeDomain(domain: String) {
        viewModelScope.launch {
            ruleRepository.removeDomain(domain)
        }
    }

    fun applyPreset(preset: RulePreset) {
        viewModelScope.launch {
            preset.packages.forEach { packageName ->
                ruleRepository.addPackage(packageName)
            }
            preset.domains.forEach { domain ->
                ruleRepository.addDomain(domain)
            }
        }
    }

    fun startDomainCapture() {
        if (!_uiState.value.isTunnelActive) return
        domainCaptureBuffer.start()
    }

    fun stopDomainCapture() {
        domainCaptureBuffer.stop()
    }

    fun openCaptureForSmartDns(profileId: String?) {
        selectCaptureTarget(profileId)
        navigateTo(SnapperScreen.Capture)
    }

    fun selectCaptureTarget(profileId: String?) {
        _uiState.update { state ->
            val target = profileId?.let { id -> state.smartDnsProfiles.firstOrNull { it.id == id } }
            val existingDomains = target?.domains ?: state.rules.customDomains
            domainCaptureBuffer.updateCustomDomains(existingDomains)
            state.copy(captureTargetSmartDnsId = target?.id)
        }
    }

    fun addCapturedDomain(domain: String) {
        val targetId = _uiState.value.captureTargetSmartDnsId
        val normalized = DomainNormalizer.normalize(domain)
        if (targetId != null && normalized != null) {
            // Keep an open edit form in sync so tapping "Сохранить" later does not erase captured domains.
            _uiState.update { state ->
                val form = state.smartDnsForm
                if (form.isOpen && form.editingId == targetId) {
                    state.copy(
                        smartDnsForm = form.copy(
                            domains = (form.domains + normalized).sorted().toSet(),
                        ),
                    )
                } else {
                    state
                }
            }
        }
        viewModelScope.launch {
            if (targetId != null) {
                smartDnsRepository.addDomain(targetId, domain)
            } else {
                ruleRepository.addDomain(domain)
            }
        }
    }

    fun startAddSmartDnsProfile() {
        _uiState.update { it.copy(smartDnsForm = SmartDnsFormState(isOpen = true)) }
    }

    fun editSmartDnsProfile(profile: SmartDnsProfile) {
        _uiState.update {
            it.copy(
                smartDnsForm = SmartDnsFormState(
                    isOpen = true,
                    editingId = profile.id,
                    name = profile.name,
                    protocol = profile.protocol,
                    server = profile.server,
                    note = profile.note,
                    domains = profile.domains,
                    enabled = profile.enabled,
                ),
            )
        }
    }

    fun cancelSmartDnsForm() {
        _uiState.update { it.copy(smartDnsForm = SmartDnsFormState()) }
    }

    fun onSmartDnsFormNameChange(value: String) {
        _uiState.update { it.copy(smartDnsForm = it.smartDnsForm.copy(name = value, formError = null)) }
    }

    fun onSmartDnsFormProtocolChange(protocol: SmartDnsProtocol) {
        _uiState.update {
            it.copy(smartDnsForm = it.smartDnsForm.copy(protocol = protocol, serverError = null))
        }
    }

    fun onSmartDnsFormServerChange(value: String) {
        _uiState.update {
            it.copy(smartDnsForm = it.smartDnsForm.copy(server = value, serverError = null))
        }
    }

    fun onSmartDnsFormNoteChange(value: String) {
        _uiState.update { it.copy(smartDnsForm = it.smartDnsForm.copy(note = value)) }
    }

    fun onSmartDnsFormDomainInputChange(value: String) {
        _uiState.update {
            it.copy(smartDnsForm = it.smartDnsForm.copy(domainInput = value, domainError = null))
        }
    }

    fun addSmartDnsFormDomain() {
        val raw = _uiState.value.smartDnsForm.domainInput
        when (val result = DomainNormalizer.normalizeDetailed(raw)) {
            is NormalizationResult.Valid -> {
                _uiState.update { state ->
                    state.copy(
                        smartDnsForm = state.smartDnsForm.copy(
                            domains = (state.smartDnsForm.domains + result.domain).sorted().toSet(),
                            domainInput = "",
                            domainError = null,
                        ),
                    )
                }
            }

            is NormalizationResult.Invalid -> {
                _uiState.update { state ->
                    state.copy(
                        smartDnsForm = state.smartDnsForm.copy(
                            domainError = rejectionMessage(result.reason),
                        ),
                    )
                }
            }
        }
    }

    fun removeSmartDnsFormDomain(domain: String) {
        _uiState.update { state ->
            state.copy(
                smartDnsForm = state.smartDnsForm.copy(
                    domains = state.smartDnsForm.domains - domain,
                ),
            )
        }
    }

    fun addSmartDnsFormExistingDomain(domain: String) {
        val normalized = DomainNormalizer.normalize(domain) ?: return
        _uiState.update { state ->
            state.copy(
                smartDnsForm = state.smartDnsForm.copy(
                    domains = (state.smartDnsForm.domains + normalized).sorted().toSet(),
                    domainError = null,
                ),
            )
        }
    }

    fun saveSmartDnsForm() {
        val form = _uiState.value.smartDnsForm
        val trimmedName = form.name.trim()
        if (trimmedName.isEmpty()) {
            _uiState.update { it.copy(smartDnsForm = form.copy(formError = "Укажите название профиля")) }
            return
        }
        val parsed = SmartDnsParser.parse(form.protocol, form.server)
        val canonicalServer = when (parsed) {
            is SmartDnsParser.ParseResult.Valid -> parsed.endpoint.canonicalServer
            is SmartDnsParser.ParseResult.Invalid -> {
                _uiState.update { it.copy(smartDnsForm = form.copy(serverError = parsed.message)) }
                return
            }
        }
        val pendingDomain = form.domainInput.trim()
        val finalDomains = if (pendingDomain.isNotEmpty()) {
            when (val res = DomainNormalizer.normalizeDetailed(pendingDomain)) {
                is NormalizationResult.Valid -> (form.domains + res.domain).sorted().toSet()
                is NormalizationResult.Invalid -> {
                    _uiState.update {
                        it.copy(smartDnsForm = form.copy(domainError = rejectionMessage(res.reason)))
                    }
                    return
                }
            }
        } else {
            form.domains
        }

        val profileId = form.editingId ?: UUID.randomUUID().toString().take(8)
        val profile = SmartDnsProfile(
            id = profileId,
            name = trimmedName,
            protocol = form.protocol,
            server = canonicalServer,
            note = form.note.trim(),
            domains = finalDomains,
            enabled = form.enabled,
        )
        _uiState.update { state ->
            state.copy(
                smartDnsForm = SmartDnsFormState(),
                smartDnsCheckStates = state.smartDnsCheckStates - profileId,
            )
        }
        viewModelScope.launch {
            smartDnsRepository.saveProfile(profile)
        }
    }

    fun toggleSmartDnsEnabled(id: String) {
        viewModelScope.launch {
            smartDnsRepository.toggleEnabled(id)
        }
    }

    fun deleteSmartDnsProfile(id: String) {
        _uiState.update { state ->
            state.copy(
                smartDnsCheckStates = state.smartDnsCheckStates - id,
                smartDnsForm = if (state.smartDnsForm.editingId == id) {
                    SmartDnsFormState()
                } else {
                    state.smartDnsForm
                },
            )
        }
        viewModelScope.launch {
            smartDnsRepository.deleteProfile(id)
        }
    }

    fun checkSmartDnsProfile(profile: SmartDnsProfile) {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    smartDnsCheckStates = state.smartDnsCheckStates + (profile.id to SmartDnsCheckUiState.Checking),
                )
            }
            val result = smartDnsChecker.check(profile)
            _uiState.update { state ->
                state.copy(
                    smartDnsCheckStates = state.smartDnsCheckStates + (profile.id to SmartDnsCheckUiState.Done(result)),
                )
            }
        }
    }

    fun onCatalogUrlInputChange(value: String) {
        _uiState.update {
            it.copy(catalogUrlInput = value, catalogUrlError = null, catalogError = null)
        }
    }

    fun resetCatalogUrl() {
        viewModelScope.launch {
            val defaultUrl = smartDnsCatalogRepository.resetCatalogUrl()
            _uiState.update {
                it.copy(
                    catalogUrlInput = defaultUrl,
                    catalogUrlError = null,
                    catalogError = null,
                    catalogStatusMessage = "URL сброшен к каталогу по умолчанию",
                )
            }
        }
    }

    fun refreshSmartDnsCatalog() {
        if (_uiState.value.isRefreshingCatalog) return
        val rawUrl = _uiState.value.catalogUrlInput
        val validUrl = SmartDnsCatalogValidator.validateCatalogUrl(rawUrl)
        if (validUrl == null) {
            _uiState.update {
                it.copy(catalogUrlError = "Укажите корректный HTTPS URL (http:// запрещён)")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    catalogUrlInput = validUrl,
                    catalogUrlError = null,
                    isRefreshingCatalog = true,
                    catalogError = null,
                    catalogStatusMessage = null,
                )
            }
            when (val result = smartDnsCatalogRepository.refresh(validUrl)) {
                is CatalogRefreshResult.Success -> {
                    val msg = buildString {
                        append("Обновлено (записей: ${result.catalog.entries.size})")
                        if (result.skippedCount > 0) {
                            append(", пропущено битых/дублей: ${result.skippedCount}")
                        }
                    }
                    _uiState.update {
                        it.copy(
                            isRefreshingCatalog = false,
                            catalogStatusMessage = msg,
                            catalogError = null,
                        )
                    }
                }

                is CatalogRefreshResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isRefreshingCatalog = false,
                            catalogError = result.message,
                        )
                    }
                }
            }
        }
    }

    fun checkCatalogEntry(entry: SmartDnsCatalogEntry) {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    catalogCheckStates = state.catalogCheckStates + (entry.id to SmartDnsCheckUiState.Checking),
                )
            }
            // Directly probes (protocol, server) without saving a profile to SmartDnsRepository.
            val result = smartDnsChecker.check(
                protocol = entry.protocol,
                server = entry.server,
                idHint = entry.id,
            )
            _uiState.update { state ->
                state.copy(
                    catalogCheckStates = state.catalogCheckStates + (entry.id to SmartDnsCheckUiState.Done(result)),
                )
            }
        }
    }

    fun addCatalogEntryAsDisabled(entry: SmartDnsCatalogEntry) {
        val exists = _uiState.value.smartDnsProfiles.any { it.id == entry.id }
        if (exists) return
        viewModelScope.launch {
            smartDnsRepository.saveProfile(entry.toDisabledProfile())
        }
    }

    fun updateProfileFromCatalog(entry: SmartDnsCatalogEntry) {
        val existing = _uiState.value.smartDnsProfiles.firstOrNull { it.id == entry.id } ?: return
        val updated = entry.toDisabledProfile().copy(enabled = existing.enabled)
        _uiState.update { state ->
            state.copy(smartDnsCheckStates = state.smartDnsCheckStates - entry.id)
        }
        viewModelScope.launch {
            smartDnsRepository.saveProfile(updated)
        }
    }

    fun checkForUpdates() {
        val current = _uiState.value.updateState
        if (current is UpdateUiState.Checking || current is UpdateUiState.Downloading) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(updateState = UpdateUiState.Checking, installError = null)
            }
            val result = appUpdater.checkLatestRelease(_uiState.value.currentVersionName)
            _uiState.update { state ->
                val next = when (result) {
                    is ReleaseCheckResult.UpToDate -> UpdateUiState.UpToDate(result.currentVersion)
                    is ReleaseCheckResult.UpdateAvailable -> UpdateUiState.UpdateAvailable(result.release)
                    is ReleaseCheckResult.NoReleases -> UpdateUiState.Error(result.message)
                    is ReleaseCheckResult.RateLimited -> UpdateUiState.Error(result.message)
                    is ReleaseCheckResult.Error -> UpdateUiState.Error(result.message)
                }
                state.copy(updateState = next)
            }
        }
    }

    fun startUpdateDownload(release: AppReleaseInfo) {
        if (updateDownloadJob?.isActive == true) return
        updateDownloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateState = UpdateUiState.Downloading(
                        release = release,
                        downloadedBytes = 0L,
                        totalBytes = release.apkAsset?.sizeBytes ?: -1L,
                    ),
                    installError = null,
                )
            }
            try {
                when (
                    val result = appUpdater.downloadApk(release) { downloaded, total ->
                        _uiState.update { state ->
                            if (state.updateState is UpdateUiState.Downloading) {
                                state.copy(
                                    updateState = UpdateUiState.Downloading(release, downloaded, total),
                                )
                            } else {
                                state
                            }
                        }
                    }
                ) {
                    is ApkDownloadResult.Success -> {
                        _uiState.update {
                            it.copy(
                                updateState = UpdateUiState.ReadyToInstall(
                                    release = release,
                                    file = result.file,
                                    sha256Verified = result.sha256Verified,
                                ),
                            )
                        }
                    }

                    is ApkDownloadResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                updateState = UpdateUiState.Error(result.message, release = release),
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                _uiState.update {
                    it.copy(updateState = UpdateUiState.UpdateAvailable(release))
                }
                throw cancelled
            } finally {
                updateDownloadJob = null
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
    }

    fun setInstallError(message: String?) {
        _uiState.update { it.copy(installError = message) }
    }

    override fun onCleared() {
        updateDownloadJob?.cancel()
        domainCaptureBuffer.stop()
        usqueRegistrar.terminateImmediately()
        super.onCleared()
    }

    private fun loadAppsIfNeeded() {
        if (appsLoaded || _uiState.value.isLoadingApps) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingApps = true) }
            val loaded = appCatalogProvider.loadApps()
            appsLoaded = true
            _uiState.update {
                it.copy(
                    apps = loaded,
                    isLoadingApps = false,
                )
            }
        }
    }

    private fun queryIgnoringBatteryOptimizations(): Boolean {
        val context = getApplication<Application>()
        val powerManager = context.getSystemService(PowerManager::class.java) ?: return true
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    private fun rejectionMessage(reason: RejectionReason): String = when (reason) {
        RejectionReason.BLANK -> "Введите домен"
        RejectionReason.CONTAINS_WHITESPACE -> "Домен не должен содержать пробелы"
        RejectionReason.INVALID_URI -> "Некорректный формат URL или домена"
        RejectionReason.MISSING_HOST -> "Не удалось извлечь имя хоста"
        RejectionReason.INVALID_PORT -> "Указан некорректный порт"
        RejectionReason.IP_ADDRESS -> "IP-адреса не поддерживаются, укажите домен"
        RejectionReason.MISSING_DOT -> "Домен должен содержать точку (например, example.com)"
        RejectionReason.INVALID_LABEL -> "Недопустимые символы в имени домена"
        RejectionReason.INVALID_LENGTH -> "Слишком длинное имя домена"
    }
}
