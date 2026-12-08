package dev.vigil.os.backend.appsec

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import dev.vigil.os.appsecurity.InstalledApp
import dev.vigil.os.appsecurity.InstallerSource
import dev.vigil.os.appsecurity.InventorySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * PackageManager-backed inventory source.
 *
 * Uses only public APIs: package list + requested permissions +
 * install-source metadata. Installer attribution follows the platform's own
 * disclosure rules — `installSourceInfo` (API 30+) when available, the
 * deprecated `getInstallSourcePackageName` below that, and an honest
 * [InstallerSource.SIDELOADED] when no installer of record exists.
 */
class AndroidInventorySource(private val context: Context) : InventorySource {

    override suspend fun snapshot(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val flags = PackageManager.GET_PERMISSIONS
        val packages: List<PackageInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(flags)
        }

        packages.mapNotNull { info ->
            val appInfo = info.applicationInfo ?: return@mapNotNull null
            if (appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) return@mapNotNull null

            InstalledApp(
                packageName = info.packageName,
                label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(info.packageName),
                versionName = info.versionName,
                isSystemApp = false,
                installerSource = installerSource(pm, info.packageName),
                requestedPermissions = info.requestedPermissions?.toList().orEmpty(),
                targetSdk = appInfo.targetSdkVersion.takeIf { it > 0 },
                firstInstallAtEpochMs = info.firstInstallTime.takeIf { it > 0 },
                lastUpdateAtEpochMs = info.lastUpdateTime.takeIf { it > 0 },
            )
        }
    }

    private fun installerSource(pm: PackageManager, packageName: String): InstallerSource = try {
        val initiating: String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            pm.getInstallSourceInfo(packageName)?.initiatingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(packageName)
        }
        when (initiating) {
            "com.android.vending" -> InstallerSource.PLAY_STORE
            null -> InstallerSource.SIDELOADED // no installer of record (adb / file manager)
            else -> InstallerSource.OTHER_STORE
        }
    } catch (_: Exception) {
        InstallerSource.UNKNOWN
    }
}
