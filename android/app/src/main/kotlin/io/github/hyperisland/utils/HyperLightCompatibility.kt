package io.github.hyperisland.utils

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.PatternMatcher

internal enum class HyperLightCompatibility {
    Missing, Unsupported, Supported;

    companion object {
        const val PACKAGE_NAME = "com.kiminonawa.HyperLight"
        private val versionPrefix = Regex("""^(\d+)\.(\d+)\.(\d+)""")

        fun check(context: Context): HyperLightCompatibility {
            val packageInfo = runCatching {
                context.packageManager.getPackageInfo(PACKAGE_NAME, PackageManager.PackageInfoFlags.of(0))
            }.getOrNull() ?: return Missing
            return if (isSupportedVersion(packageInfo.versionName)) Supported else Unsupported
        }

        fun isSupportedVersion(versionName: String?): Boolean {
            val version = versionName?.let(versionPrefix::find) ?: return false
            val major = version.groupValues[1].toIntOrNull() ?: return false
            val minor = version.groupValues[2].toIntOrNull() ?: return false
            val patch = version.groupValues[3].toIntOrNull() ?: return false
            return major > 1 || (major == 1 && (minor > 2 || (minor == 2 && patch >= 5)))
        }

        fun packageChanges() = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
            addDataSchemeSpecificPart(PACKAGE_NAME, PatternMatcher.PATTERN_LITERAL)
        }
    }
}
