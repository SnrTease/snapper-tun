package dev.snrtease.snapper.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.snrtease.snapper.config.ConfigBuilder
import dev.snrtease.snapper.config.DomainNormalizer
import dev.snrtease.snapper.config.DomainNormalizer.NormalizationResult
import dev.snrtease.snapper.config.DomainNormalizer.RejectionReason
import dev.snrtease.snapper.config.Presets
import dev.snrtease.snapper.config.RulePreset
import dev.snrtease.snapper.config.VlessUriParser
import dev.snrtease.snapper.core.CapturedDomain
import dev.snrtease.snapper.core.DomainCaptureBuffer
import dev.snrtease.snapper.core.LibboxLogStreamSource
import dev.snrtease.snapper.core.ProcessUsqueController
import dev.snrtease.snapper.core.TraceCheckResult
import dev.snrtease.snapper.core.TraceChecker
import dev.snrtease.snapper.core.TraceResult
import dev.snrtease.snapper.core.TunnelStatus
import dev.snrtease.snapper.core.UsqueConfig
import dev.snrtease.snapper.data.AppCatalogProvider
import dev.snrtease.snapper.data.AppEntry
import dev.snrtease.snapper.data.RoutingRules
import dev.snrtease.snapper.data.RuleRepository
import dev.snrtease.snapper.data.Socks5Profile
import dev.snrtease.snapper.data.UpstreamMode
import dev.snrtease.snapper.data.UpstreamRepository
import dev.snrtease.snapper.data.UpstreamSettings
import dev.snrtease.snapper.data.UsqueTransport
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
    Upstream,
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
    val upstream: UpstreamSettings = UpstreamSettings(),
    val appliedUpstream: UpstreamSettings? = null,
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
    val vlessInput: String = "",
    val vlessError: String? = null,
    val vlessMessage: String? = null,
    val socksHostInput: String = "",
    val socksPortInput: String = "1080",
    val socksUsernameInput: String = "",
    val socksPasswordInput: String = "",
    val socksError: String? = null,
    val socksMessage: String? = null,
) {
    val isTunnelActive: Boolean
        get() = tunnelStatus == TunnelStatus.Connected || tunnelStatus == TunnelStatus.Connecting

    val hasPendingChanges: Boolean
        get() = isTunnelActive &&
            ((appliedRules != null && rules != appliedRules) ||
                (appliedUpstream != null && upstream != appliedUpstream))

    val upstreamSummary: String
        get() = when (upstream.mode) {
            UpstreamMode.USQUE -> {
                val transport = when (upstream.usqueTransport) {
                    UsqueTransport.HTTP3 -> "HTTP/3"
                    UsqueTransport.HTTP2 -> "HTTP/2"
                }
                val cfgState = if (isWarpConfigured) "готов" else "нужен config.json"
                "Cloudflare WARP ($transport, $cfgState)"
            }

            UpstreamMode.VLESS -> {
                val profile = upstream.vless
                if (profile != null) {
                    "VLESS: ${profile.server}:${profile.serverPort}"
                } else {
                    "VLESS: не настроен"
                }
            }

            UpstreamMode.SOCKS5 -> {
                val profile = upstream.socks5
                if (profile != null) {
                    "SOCKS5: ${profile.server}:${profile.serverPort}"
                } else {
                    "SOCKS5: не настроен"
                }
            }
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
    private val upstreamRepository = UpstreamRepository.create(application)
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
    private var socksFieldsHydrated = false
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
            upstreamRepository.settings.collect { upstream ->
                _uiState.update { state ->
                    val shouldHydrate = !socksFieldsHydrated && upstream.socks5 != null
                    if (shouldHydrate) {
                        socksFieldsHydrated = true
                    }
                    state.copy(
                        upstream = upstream,
                        socksHostInput = if (shouldHydrate) {
                            upstream.socks5!!.server
                        } else {
                            state.socksHostInput
                        },
                        socksPortInput = if (shouldHydrate) {
                            upstream.socks5!!.serverPort.toString()
                        } else {
                            state.socksPortInput
                        },
                        socksUsernameInput = if (shouldHydrate) {
                            upstream.socks5!!.username.orEmpty()
                        } else {
                            state.socksUsernameInput
                        },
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
                    val nextAppliedUpstream = when (status) {
                        TunnelStatus.Connecting, TunnelStatus.Connected -> state.appliedUpstream ?: state.upstream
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
                        appliedUpstream = nextAppliedUpstream,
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
                appliedUpstream = state.upstream,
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
                appliedUpstream = it.upstream,
                traceState = TraceUiState.Idle,
            )
        }
        context.startService(SplitTunnelVpnService.reloadIntent(context))
    }

    fun checkTrace() {
        val state = _uiState.value
        if (!state.isTunnelActive) return
        val activeUpstream = state.appliedUpstream ?: state.upstream
        val (probeHost, probePort) = if (activeUpstream.mode == UpstreamMode.USQUE) {
            UsqueConfig.DEFAULT_HOST to UsqueConfig.DEFAULT_PORT
        } else {
            ConfigBuilder.PROBE_HOST to ConfigBuilder.PROBE_PORT
        }

        traceJob?.cancel()
        traceJob = viewModelScope.launch {
            _uiState.update { it.copy(traceState = TraceUiState.Checking) }
            val result = traceChecker.check(host = probeHost, port = probePort)
            _uiState.update { current ->
                val nextTrace = when (result) {
                    is TraceCheckResult.Success -> TraceUiState.Result(result.trace)
                    is TraceCheckResult.Failure -> TraceUiState.Error(result.message)
                }
                current.copy(traceState = nextTrace)
            }
        }
    }

    fun selectUpstreamMode(mode: UpstreamMode) {
        viewModelScope.launch {
            upstreamRepository.setMode(mode)
        }
    }

    fun selectUsqueTransport(transport: UsqueTransport) {
        viewModelScope.launch {
            upstreamRepository.setUsqueTransport(transport)
        }
    }

    fun onVlessInputChange(value: String) {
        _uiState.update { it.copy(vlessInput = value, vlessError = null, vlessMessage = null) }
    }

    fun saveVlessProfile() {
        val raw = _uiState.value.vlessInput
        when (val result = VlessUriParser.parse(raw)) {
            is VlessUriParser.ParseResult.Valid -> {
                val profile = result.profile
                _uiState.update {
                    it.copy(
                        vlessInput = "",
                        vlessError = null,
                        vlessMessage = "Профиль сохранён: ${profile.server}:${profile.serverPort}",
                    )
                }
                viewModelScope.launch {
                    upstreamRepository.saveVless(profile, selectMode = true)
                }
            }

            is VlessUriParser.ParseResult.Invalid -> {
                _uiState.update { it.copy(vlessError = result.message, vlessMessage = null) }
            }
        }
    }

    fun clearVlessProfile() {
        _uiState.update { it.copy(vlessInput = "", vlessError = null, vlessMessage = null) }
        viewModelScope.launch {
            upstreamRepository.clearVless()
        }
    }

    fun onSocksHostChange(value: String) {
        _uiState.update { it.copy(socksHostInput = value, socksError = null, socksMessage = null) }
    }

    fun onSocksPortChange(value: String) {
        _uiState.update { it.copy(socksPortInput = value, socksError = null, socksMessage = null) }
    }

    fun onSocksUsernameChange(value: String) {
        _uiState.update { it.copy(socksUsernameInput = value, socksError = null, socksMessage = null) }
    }

    fun onSocksPasswordChange(value: String) {
        _uiState.update { it.copy(socksPasswordInput = value, socksError = null, socksMessage = null) }
    }

    fun saveSocks5Profile() {
        val state = _uiState.value
        val host = state.socksHostInput.trim()
        if (host.isEmpty() || host.any(Char::isWhitespace)) {
            _uiState.update { it.copy(socksError = "Укажите корректный адрес сервера (без пробелов)", socksMessage = null) }
            return
        }
        val port = state.socksPortInput.trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            _uiState.update { it.copy(socksError = "Укажите порт от 1 до 65535", socksMessage = null) }
            return
        }
        val username = state.socksUsernameInput.trim().takeIf(String::isNotEmpty)
        val password = state.socksPasswordInput.takeIf(String::isNotEmpty)
        val profile = Socks5Profile(
            server = host,
            serverPort = port,
            username = username,
            password = password,
        )
        _uiState.update {
            it.copy(
                socksPasswordInput = "",
                socksError = null,
                socksMessage = "Профиль сохранён: ${profile.server}:${profile.serverPort}",
            )
        }
        viewModelScope.launch {
            upstreamRepository.saveSocks5(profile, selectMode = true)
        }
    }

    fun clearSocks5Profile() {
        _uiState.update {
            it.copy(
                socksHostInput = "",
                socksPortInput = "1080",
                socksUsernameInput = "",
                socksPasswordInput = "",
                socksError = null,
                socksMessage = null,
            )
        }
        viewModelScope.launch {
            upstreamRepository.clearSocks5()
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
