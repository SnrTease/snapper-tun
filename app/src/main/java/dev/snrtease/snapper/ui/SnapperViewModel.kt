package dev.snrtease.snapper.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.snrtease.snapper.config.DomainNormalizer
import dev.snrtease.snapper.config.DomainNormalizer.NormalizationResult
import dev.snrtease.snapper.config.DomainNormalizer.RejectionReason
import dev.snrtease.snapper.config.Presets
import dev.snrtease.snapper.config.RulePreset
import dev.snrtease.snapper.core.CapturedDomain
import dev.snrtease.snapper.core.DomainCaptureBuffer
import dev.snrtease.snapper.core.LibboxLogStreamSource
import dev.snrtease.snapper.core.ProcessUsqueController
import dev.snrtease.snapper.core.TraceCheckResult
import dev.snrtease.snapper.core.TraceChecker
import dev.snrtease.snapper.core.TraceResult
import dev.snrtease.snapper.core.TunnelStatus
import dev.snrtease.snapper.data.AppCatalogProvider
import dev.snrtease.snapper.data.AppEntry
import dev.snrtease.snapper.data.RoutingRules
import dev.snrtease.snapper.data.RuleRepository
import dev.snrtease.snapper.data.UsqueTransport
import dev.snrtease.snapper.data.WarpSettings
import dev.snrtease.snapper.data.WarpSettingsRepository
import dev.snrtease.snapper.vpn.SplitTunnelVpnService
import dev.snrtease.snapper.vpn.VpnStateHolder
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SnapperScreen {
    Home,
    Warp,
    Apps,
    Domains,
    Capture,
}

sealed interface TraceUiState {
    data object Idle : TraceUiState
    data object Checking : TraceUiState
    data class Result(val trace: TraceResult) : TraceUiState
    data class Error(val message: String) : TraceUiState
}

data class SnapperUiState(
    val currentScreen: SnapperScreen = SnapperScreen.Home,
    val tunnelStatus: TunnelStatus = TunnelStatus.Disconnected,
    val rules: RoutingRules = RoutingRules(),
    val appliedRules: RoutingRules? = null,
    val warpSettings: WarpSettings = WarpSettings(),
    val appliedWarpSettings: WarpSettings? = null,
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
                (appliedWarpSettings != null && warpSettings != appliedWarpSettings))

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
    private val appCatalogProvider = AppCatalogProvider(application)
    private val traceChecker = TraceChecker()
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
    private var traceJob: Job? = null

    init {
        viewModelScope.launch {
            ruleRepository.rules.collect { rules ->
                domainCaptureBuffer.updateCustomDomains(rules.customDomains)
                _uiState.update { state ->
                    state.copy(rules = rules)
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
                    val nextTrace = if (status == TunnelStatus.Disconnected) {
                        TraceUiState.Idle
                    } else {
                        state.traceState
                    }
                    state.copy(
                        tunnelStatus = status,
                        appliedRules = nextAppliedRules,
                        appliedWarpSettings = nextAppliedWarp,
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
        domainCaptureBuffer.start()
    }

    fun stopDomainCapture() {
        domainCaptureBuffer.stop()
    }

    fun addCapturedDomain(domain: String) {
        viewModelScope.launch {
            ruleRepository.addDomain(domain)
        }
    }

    override fun onCleared() {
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
