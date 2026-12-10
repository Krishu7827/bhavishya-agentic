// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.XLog

/**
 * Q210: a see-through screen that shows Android's own permission dialog for one runtime permission, then closes.
 * When Android won't show the dialog any more ("don't ask again"), the app's settings page opens instead, so the
 * user can still allow it there ([ToolAccess] watches for the switch).
 */
class PermissionAskActivity : ComponentActivity() {
    private var askedAt = 0L

    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val permission = intent.getStringExtra(EXTRA_PERMISSION).orEmpty()
        val quick = SystemClock.elapsedRealtime() - askedAt < 400
        if (!granted && quick && !shouldShowRequestPermissionRationale(permission)) {
            // No dialog was shown: the user said "don't ask again" earlier → the app's settings page.
            XLog.i(TAG, "dialog blocked for $permission: opening app settings")
            runCatching {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val permission = intent.getStringExtra(EXTRA_PERMISSION)
        if (permission.isNullOrEmpty() || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            finish(); return
        }
        if (savedInstanceState == null) {
            askedAt = SystemClock.elapsedRealtime()
            ask.launch(permission)
        }
    }

    companion object {
        private const val TAG = "PermissionAskActivity"
        private const val EXTRA_PERMISSION = "permission"

        /** Opens the dialog (works from the background through the accessibility service or overlay). */
        fun request(context: Context, permission: String) {
            val app = context.applicationContext
            val intent = Intent(app, PermissionAskActivity::class.java)
                .putExtra(EXTRA_PERMISSION, permission)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            runCatching { (BhavishyaAccessibilityService.getInstance() ?: app).startActivity(intent) }
                .onFailure { XLog.w(TAG, "could not open the permission dialog", it) }
        }
    }
}
