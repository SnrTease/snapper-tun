package dev.snrtease.snapper.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class AppEntry(
    val packageName: String,
    val label: String,
    val icon: Bitmap?,
)

/**
 * Loads launchable applications that hold [Manifest.permission.INTERNET] using `<queries>`
 * (`ACTION_MAIN` + `CATEGORY_LAUNCHER`), without requiring `QUERY_ALL_PACKAGES`.
 */
class AppCatalogProvider(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val packageManager: PackageManager = appContext.packageManager
    private val iconCache = ConcurrentHashMap<String, Bitmap>()

    suspend fun loadApps(): List<AppEntry> = withContext(Dispatchers.IO) {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, 0)
        }

        val ownPackage = appContext.packageName
        activities
            .asSequence()
            .mapNotNull { resolveInfo ->
                val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
                val packageName = activityInfo.packageName ?: return@mapNotNull null
                if (packageName == ownPackage) return@mapNotNull null
                val hasInternet = packageManager.checkPermission(
                    Manifest.permission.INTERNET,
                    packageName,
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasInternet) return@mapNotNull null

                val label = resolveInfo.loadLabel(packageManager)
                    ?.toString()
                    ?.takeIf(String::isNotBlank)
                    ?: packageName

                val cachedIcon = iconCache[packageName] ?: runCatching {
                    resolveInfo.loadIcon(packageManager)?.toBitmap(ICON_SIZE_PX, ICON_SIZE_PX)
                }.getOrNull()?.also { bitmap ->
                    iconCache[packageName] = bitmap
                }

                AppEntry(
                    packageName = packageName,
                    label = label,
                    icon = cachedIcon,
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(
                compareBy<AppEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.label }
                    .thenBy { it.packageName },
            )
            .toList()
    }

    private companion object {
        const val ICON_SIZE_PX = 96
    }
}
