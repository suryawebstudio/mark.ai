package com.surya.jarvis

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Reports runtime facts only. It never changes permissions, roles, settings, or
 * app state, and it does not infer that a protected setting can be changed.
 */
object CapabilityReporter {
    fun report(context: Context): JSONObject {
        val packageManager = context.packageManager
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val displays = displayManager?.displays ?: emptyArray()
        val metrics = context.resources.displayMetrics
        val capabilities = JSONObject()

        capabilities.put("accessibility", capability(
            status = if (JarvisAccessibilityService.isEnabled()) "available" else "blocked",
            details = "MARK accessibility service status",
            requiresUserAction = !JarvisAccessibilityService.isEnabled()
        ))
        capabilities.put("microphone", permissionCapability(
            context,
            Manifest.permission.RECORD_AUDIO,
            "Microphone permission for voice control"
        ))
        capabilities.put("camera", when {
            !packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) -> capability(
                "not_installed", "No camera hardware reported by Android", false
            )
            else -> permissionCapability(
                context,
                Manifest.permission.CAMERA,
                "Camera permission for flashlight and explicit still capture"
            )
        })
        capabilities.put("notifications", capability(
            status = if (hasNotificationAccess(context)) "available" else "blocked",
            details = "MARK notification-listener access",
            requiresUserAction = !hasNotificationAccess(context)
        ))
        capabilities.put("storage", when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> capability(
                "unknown", "Full shared-storage access is not supported on this API level", false
            )
            JarvisFileManager(context).isFullAccessEnabled() -> capability(
                "available", "Full shared-storage access is enabled", false
            )
            else -> capability(
                "blocked", "Full shared-storage access is not enabled", true
            )
        })
        capabilities.put("default_assistant", assistantCapability(context))
        capabilities.put("screenshot", capability(
            status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "available" else "blocked",
            details = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                "One-shot Android screenshot API is available; secure windows may still block capture"
            } else {
                "One-shot screenshot capture requires Android 11 or newer"
            },
            requiresUserAction = false
        ))
        capabilities.put("camera_flashlight", capability(
            status = if (packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) "available" else "not_installed",
            details = "Camera flash hardware capability",
            requiresUserAction = false
        ))

        return JSONObject()
            .put("success", true)
            .put("status", "available")
            .put("android", JSONObject()
                .put("sdk_int", Build.VERSION.SDK_INT)
                .put("release", Build.VERSION.RELEASE ?: "unknown")
                .put("manufacturer", Build.MANUFACTURER ?: "unknown")
                .put("model", Build.MODEL ?: "unknown"))
            .put("display", JSONObject()
                .put("width_px", metrics.widthPixels)
                .put("height_px", metrics.heightPixels)
                .put("density", metrics.density)
                .put("density_dpi", metrics.densityDpi)
                .put("display_count", displays.size)
                .put("multiple_displays", displays.size > 1)
                .put("foldable_sensor_feature", packageManager.hasSystemFeature("android.hardware.sensor.hinge")))
            .put("capabilities", capabilities)
            .put("observed_at_ms", System.currentTimeMillis())
    }

    private fun permissionCapability(
        context: Context,
        permission: String,
        details: String
    ): JSONObject {
        val granted = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        return capability(if (granted) "available" else "blocked", details, !granted)
    }

    private fun assistantCapability(context: Context): JSONObject {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return capability("unknown", "Default assistant role APIs require Android 10 or newer", false)
        }
        val roleManager = context.getSystemService(RoleManager::class.java)
            ?: return capability("unknown", "Android RoleManager is unavailable", false)
        if (!roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
            return capability("not_installed", "This device does not expose the assistant role", false)
        }
        val held = roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        return capability(
            if (held) "available" else "blocked",
            if (held) "MARK holds the Android assistant role" else "MARK is not the current default assistant",
            !held
        )
    }

    private fun hasNotificationAccess(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        return enabled.split(':').any { component ->
            component.startsWith("${context.packageName}/")
        }
    }

    private fun capability(status: String, details: String, requiresUserAction: Boolean): JSONObject =
        JSONObject()
            .put("status", status)
            .put("details", details)
            .put("requires_user_action", requiresUserAction)
}
