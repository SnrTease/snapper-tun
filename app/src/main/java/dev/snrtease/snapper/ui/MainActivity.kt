package dev.snrtease.snapper.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.snrtease.snapper.ui.theme.SnapperTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SnapperTheme {
                SnapperApp()
            }
        }
    }
}

@Composable
private fun SnapperApp(
    viewModel: SnapperViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshBatteryOptimizationState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val vpnConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startVpn()
        }
    }

    val startWithVpnConsentCheck = {
        val consentIntent = viewModel.prepareVpnIntent()
        if (consentIntent != null) {
            vpnConsentLauncher.launch(consentIntent)
        } else {
            viewModel.startVpn()
        }
    }

    val importConfigLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importWarpConfig(uri)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        startWithVpnConsentCheck()
    }

    val handleToggleVpn: (Boolean) -> Unit = { enable ->
        if (!enable) {
            viewModel.stopVpn()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startWithVpnConsentCheck()
        }
    }

    BackHandler(enabled = state.currentScreen != SnapperScreen.Home) {
        viewModel.navigateBack()
    }

    when (state.currentScreen) {
        SnapperScreen.Home -> HomeScreen(
            state = state,
            onToggleVpn = handleToggleVpn,
            onReloadConfig = viewModel::reloadConfig,
            onCheckTrace = viewModel::checkTrace,
            onOpenUpstream = { viewModel.navigateTo(SnapperScreen.Upstream) },
            onOpenApps = { viewModel.navigateTo(SnapperScreen.Apps) },
            onOpenDomains = { viewModel.navigateTo(SnapperScreen.Domains) },
            onOpenCapture = { viewModel.navigateTo(SnapperScreen.Capture) },
            onOpenBatterySettings = {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                runCatching { context.startActivity(intent) }
            },
        )

        SnapperScreen.Upstream -> UpstreamScreen(
            state = state,
            onBack = viewModel::navigateBack,
            onSelectMode = viewModel::selectUpstreamMode,
            onSelectUsqueTransport = viewModel::selectUsqueTransport,
            onRegisterWarp = viewModel::registerWarpConfig,
            onImportWarpConfig = { importConfigLauncher.launch(arrayOf("*/*")) },
            onVlessInputChange = viewModel::onVlessInputChange,
            onSaveVless = viewModel::saveVlessProfile,
            onClearVless = viewModel::clearVlessProfile,
            onSocksHostChange = viewModel::onSocksHostChange,
            onSocksPortChange = viewModel::onSocksPortChange,
            onSocksUsernameChange = viewModel::onSocksUsernameChange,
            onSocksPasswordChange = viewModel::onSocksPasswordChange,
            onSaveSocks5 = viewModel::saveSocks5Profile,
            onClearSocks5 = viewModel::clearSocks5Profile,
            onReloadConfig = viewModel::reloadConfig,
        )

        SnapperScreen.Apps -> AppsScreen(
            state = state,
            onBack = viewModel::navigateBack,
            onSearchQueryChange = viewModel::onAppSearchQueryChange,
            onTogglePackage = viewModel::togglePackage,
        )

        SnapperScreen.Domains -> DomainsScreen(
            state = state,
            onBack = viewModel::navigateBack,
            onInputChange = viewModel::onDomainInputChange,
            onSubmitDomain = viewModel::submitDomain,
            onRemoveDomain = viewModel::removeDomain,
            onApplyPreset = viewModel::applyPreset,
            onOpenCapture = { viewModel.navigateTo(SnapperScreen.Capture) },
        )

        SnapperScreen.Capture -> CaptureDomainsScreen(
            state = state,
            onBack = viewModel::navigateBack,
            onStartCapture = viewModel::startDomainCapture,
            onStopCapture = viewModel::stopDomainCapture,
            onAddDomain = viewModel::addCapturedDomain,
            onReloadConfig = viewModel::reloadConfig,
        )
    }
}
