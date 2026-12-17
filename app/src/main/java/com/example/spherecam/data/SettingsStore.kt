package com.example.spherecam.data

import android.content.Context
import com.example.spherecam.stitching.SphereOutputResolution

data class SphereSettings(
    val outputResolution: SphereOutputResolution = SphereOutputResolution.RES_8K,
    val featureAlignmentEnabled: Boolean = true,
    val autoCaptureEnabled: Boolean = true,
)

/**
 * Persists user capture preferences locally in MODE_PRIVATE SharedPreferences
 * (excluded from cloud backup via backup_rules.xml / allowBackup=false).
 */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): SphereSettings {
        val resName = prefs.getString(KEY_RESOLUTION, SphereOutputResolution.RES_8K.name)
        val res = SphereOutputResolution.entries.firstOrNull { it.name == resName }
            ?: SphereOutputResolution.RES_8K
        return SphereSettings(
            outputResolution = res,
            featureAlignmentEnabled = prefs.getBoolean(KEY_FEATURE_ALIGNMENT, true),
            autoCaptureEnabled = prefs.getBoolean(KEY_AUTO_CAPTURE, true),
        )
    }

    fun saveResolution(resolution: SphereOutputResolution) {
        prefs.edit().putString(KEY_RESOLUTION, resolution.name).apply()
    }

    fun saveFeatureAlignment(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FEATURE_ALIGNMENT, enabled).apply()
    }

    fun saveAutoCapture(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CAPTURE, enabled).apply()
    }

    companion object {
        private const val PREFS_NAME = "spherecam_settings"
        private const val KEY_RESOLUTION = "output_resolution"
        private const val KEY_FEATURE_ALIGNMENT = "feature_alignment"
        private const val KEY_AUTO_CAPTURE = "auto_capture"
    }
}
