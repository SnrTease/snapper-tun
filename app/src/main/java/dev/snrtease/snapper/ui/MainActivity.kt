package dev.snrtease.snapper.ui

import android.Manifest
import android.app.Activity
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.snrtease.snapper.ui.theme.SnapperTheme
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Lock portrait on phones, while allowing landscape on Google TV / Android TV.
        if (!isTelevisionDevice(this)) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        enableEdgeToEdge()
        setContent {
            SnapperTheme {
                SnapperApp()
            }
        }
    }
}

internal fun isTelevisionDevice(context: Context): Boolean {
    val uiModeManager = context.getSystemService(UiModeManager::class.java)
    if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
        return true
    }
    return context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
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

    var pendingInstallFile by remember { mutableStateOf<File?>(null) }
    var unverifiedInstallWarning by remember { mutableStateOf<File?>(null) }

    val launchInstaller: (File) -> Unit = { apkFile ->
        val error = openApkInstaller(context, apkFile)
        viewModel.setInstallError(error)
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        val apkFile = pendingInstallFile
        pendingInstallFile = null
        if (apkFile != null && context.packageManager.canRequestPackageInstalls()) {
            launchInstaller(apkFile)
        } else if (apkFile != null) {
            viewModel.setInstallError("Не выдано разрешение на установку APK из неизвестных источников")
        }
    }

    val proceedWithInstall: (File) -> Unit = { apkFile ->
        viewModel.setInstallError(null)
        if (context.packageManager.canRequestPackageInstalls()) {
            launchInstaller(apkFile)
        } else {
            pendingInstallFile = apkFile
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            )
            try {
                unknownSourcesLauncher.launch(settingsIntent)
            } catch (_: ActivityNotFoundException) {
                pendingInstallFile = null
                viewModel.setInstallError("Не удалось открыть настройки установки неизвестных приложений")
            }
        }
    }

    val handleInstallRequest: (File, Boolean) -> Unit = { apkFile, sha256Verified ->
        if (sha256Verified) {
            proceedWithInstall(apkFile)
        } else {
            unverifiedInstallWarning = apkFile
        }
    }

    val warningFile = unverifiedInstallWarning
    if (warningFile != null) {
        AlertDialog(
            onDismissRequest = { unverifiedInstallWarning = null },
            title = { Text("Нет контрольной суммы SHA-256") },
            text = {
                Text("В релизе не указана контрольная сумма SHA-256 для проверки целостности APK. Продолжить установку на свой риск?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        unverifiedInstallWarning = null
                        proceedWithInstall(warningFile)
                    },
                ) {
                    Text("Продолжить")
                }
            },
            dismissButton = {
                TextButton(onClick = { unverifiedInstallWarning = null }) {
                    Text("Отмена")
                }
            },
        )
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
            onOpenWarp = { viewModel.navigateTo(SnapperScreen.Warp) },
            onOpenSmartDns = { viewModel.navigateTo(SnapperScreen.SmartDns) },
            onOpenApps = { viewModel.navigateTo(SnapperScreen.Apps) },
            onOpenDomains = { viewModel.navigateTo(SnapperScreen.Domains) },
            onOpenCapture = { viewModel.openCaptureForSmartDns(null) },
            onOpenBatterySettings = {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                runCatching { context.startActivity(intent) }
            },
            onCheckUpdates = viewModel::checkForUpdates,
            onDownloadUpdate = viewModel::startUpdateDownload,
            onCancelUpdateDownload = viewModel::cancelUpdateDownload,
            onInstallUpdate = handleInstallRequest,
            onOpenReleaseInBrowser = { url ->
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: ActivityNotFoundException) {
                    viewModel.setInstallError("Браузер не найден для открытия ссылки")
                }
            },
        )

        SnapperScreen.Warp -> WarpScreen(
            state = state,
            onBack = viewModel::navigateBack,
            onSelectUsqueTransport = viewModel::selectUsqueTransport,
            onSniInputChange = viewModel::onSniInputChange,
            onApplySniPreset = viewModel::applySniPreset,
            onSaveSni = viewModel::saveSni,
            onRegisterWarp = viewModel::registerWarpConfig,
            onImportWarpConfig = { importConfigLauncher.launch(arrayOf("*/*")) },
            onReloadConfig = viewModel::reloadConfig,
        )

        SnapperScreen.SmartDns -> SmartDnsScreen(
            state = state,
            onBack = viewModel::navigateBack,
            onReloadConfig = viewModel::reloadConfig,
            onCatalogUrlChange = viewModel::onCatalogUrlInputChange,
            onResetCatalogUrl = viewModel::resetCatalogUrl,
            onRefreshCatalog = viewModel::refreshSmartDnsCatalog,
            onCheckCatalogEntry = viewModel::checkCatalogEntry,
            onAddCatalogEntry = viewModel::addCatalogEntryAsDisabled,
            onUpdateProfileFromCatalog = viewModel::updateProfileFromCatalog,
            onStartAddProfile = viewModel::startAddSmartDnsProfile,
            onEditProfile = viewModel::editSmartDnsProfile,
            onCancelEdit = viewModel::cancelSmartDnsForm,
            onToggleProfileEnabled = viewModel::toggleSmartDnsEnabled,
            onDeleteProfile = viewModel::deleteSmartDnsProfile,
            onCheckProfile = viewModel::checkSmartDnsProfile,
            onOpenCaptureForProfile = viewModel::openCaptureForSmartDns,
            onFormNameChange = viewModel::onSmartDnsFormNameChange,
            onFormProtocolChange = viewModel::onSmartDnsFormProtocolChange,
            onFormServerChange = viewModel::onSmartDnsFormServerChange,
            onFormNoteChange = viewModel::onSmartDnsFormNoteChange,
            onFormDomainInputChange = viewModel::onSmartDnsFormDomainInputChange,
            onFormAddDomain = viewModel::addSmartDnsFormDomain,
            onFormAddExistingDomain = viewModel::addSmartDnsFormExistingDomain,
            onFormRemoveDomain = viewModel::removeSmartDnsFormDomain,
            onSaveForm = viewModel::saveSmartDnsForm,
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
            onOpenCapture = { viewModel.openCaptureForSmartDns(null) },
            onOpenSmartDns = { viewModel.navigateTo(SnapperScreen.SmartDns) },
        )

        SnapperScreen.Capture -> CaptureDomainsScreen(
            state = state,
            onBack = viewModel::navigateBack,
            onStartCapture = viewModel::startDomainCapture,
            onStopCapture = viewModel::stopDomainCapture,
            onAddDomain = viewModel::addCapturedDomain,
            onSelectTarget = viewModel::selectCaptureTarget,
            onReloadConfig = viewModel::reloadConfig,
        )
    }
}

private fun openApkInstaller(context: Context, apkFile: File): String? {
    if (!apkFile.exists()) {
        return "Скачанный APK-файл не найден — повторите загрузку"
    }
    return try {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        "Установщик пакетов не найден на устройстве"
    } catch (error: IllegalArgumentException) {
        error.message ?: "Не удалось подготовить URI для установки APK"
    }
}
