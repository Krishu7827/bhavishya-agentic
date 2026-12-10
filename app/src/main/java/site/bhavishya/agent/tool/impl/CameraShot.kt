// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * One photo or selfie: the phone's camera app is opened on the wanted lens and its shutter is
 * tapped straight away. Android reports which lens is open, so the choice is checked, not assumed.
 */
// Q171: no longer used by take_photo (PhotoActivity takes the photo itself); kept for reference.
internal object CameraShot {
    private const val TAG = "CameraShot"
    private const val OPEN_MS = 5_000L
    private const val SWITCH_MS = 2_500L
    private const val EXPOSE_MS = 600L
    private const val SAVE_MS = 5_000L

    class Photo(val path: String?)

    private val app get() = BhavishyaApplication.instance
    private val shutterLabel = Regex(
        "shutter|^(take|capture)( a)? (photo|picture)|^capture$|^photo button$|फ़ोटो लें|फोटो लें|शटर", RegexOption.IGNORE_CASE
    )
    private val switchLabel = Regex(
        "(switch|flip|swap|toggle|change|rotate).{0,30}(camera|front|back|rear|selfie)|^switch camera$|" +
            "front.{0,10}(back|rear)|कैमरा बदलें",
        RegexOption.IGNORE_CASE
    )
    private val shutterId = Regex("shutter", RegexOption.IGNORE_CASE)
    private val switchId = Regex("switch.?camera|camera.?switch|camera.?picker|switch.?facing|front.?back", RegexOption.IGNORE_CASE)

    fun take(front: Boolean): Photo {
        val service = BhavishyaAccessibilityService.getConnectedInstance(2_000)
            ?: throw ScriptedUi.Failed("Accessibility service is not running.")
        val cameras = app.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val wanted = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val open = AtomicReference<String?>(null) // written on the main thread, read on this one
        val watcher = object : CameraManager.AvailabilityCallback() {
            override fun onCameraUnavailable(cameraId: String) {
                open.set(cameraId)
            }

            override fun onCameraAvailable(cameraId: String) {
                open.compareAndSet(cameraId, null)
            }
        }
        fun lens(): Int? = open.get()?.let {
            runCatching { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) }.getOrNull()
        }

        cameras.registerAvailabilityCallback(watcher, Handler(Looper.getMainLooper()))
        try {
            val camera = cameraPackage()
            ScriptedUi.start(
                Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                    .setPackage(camera)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    // Honoured by some camera apps; the lens is verified below either way.
                    .putExtra("android.intent.extras.CAMERA_FACING", if (front) 1 else 0)
                    .putExtra("android.intent.extra.USE_FRONT_CAMERA", front)
            )
            ScriptedUi.waitFor(OPEN_MS) { if (inFront(service, camera) && shutter(service) != null) true else null }
                ?: throw ScriptedUi.Failed("The camera's shutter button was not found; the camera is open.")
            ScriptedUi.waitFor(1_000) { lens() }
            if (lens() != null && lens() != wanted) {
                val button = ScriptedUi.nodes(service) { matches(it, switchLabel, switchId) }
                    .maxByOrNull { if (it.isClickable) 1 else 0 }
                    ?: throw ScriptedUi.Failed("The button that switches the camera was not found; no photo was taken.")
                service.clickNode(button)
                ScriptedUi.waitFor(SWITCH_MS) { if (lens() == wanted) true else null }
                    ?: throw ScriptedUi.Failed("The camera did not switch lens; no photo was taken.")
            }
            ScriptedUi.pause(EXPOSE_MS)
            val before = lastImageId()
            val tappedAt = System.currentTimeMillis()
            val button = shutter(service) ?: throw ScriptedUi.Failed("The shutter button disappeared; no photo was taken.")
            if (!service.clickNode(button)) throw ScriptedUi.Failed("The shutter button could not be tapped.")
            if (before == null || !canReadAll()) return Photo(null)
            val path = ScriptedUi.waitFor(SAVE_MS) { imageAfter(before, tappedAt) }
                ?: throw ScriptedUi.Failed("The shutter was tapped but no new photo appeared; check the camera.")
            return Photo(path)
        } finally {
            cameras.unregisterAvailabilityCallback(watcher)
        }
    }

    private fun cameraPackage(): String {
        val manager = app.packageManager
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        val chosen = manager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (chosen != null && chosen != "android") return chosen
        // No default chosen: the built-in camera, so no "open with" dialog appears.
        return manager.queryIntentActivities(intent, 0)
            .firstOrNull { it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            ?.activityInfo?.packageName
            ?: throw ScriptedUi.Failed("No camera app was found.")
    }

    private fun inFront(service: BhavishyaAccessibilityService, camera: String) =
        service.getRootInActiveWindow()?.packageName?.toString() == camera

    private fun matches(node: AccessibilityNodeInfo, label: Regex, id: Regex): Boolean {
        if (!node.isEnabled) return false
        val text = (node.contentDescription ?: node.text)?.toString().orEmpty()
        return label.containsMatchIn(text) || id.containsMatchIn(node.viewIdResourceName.orEmpty().substringAfter('/'))
    }

    private fun shutter(service: BhavishyaAccessibilityService) =
        ScriptedUi.nodes(service) { matches(it, shutterLabel, shutterId) && !matches(it, switchLabel, switchId) }
            .maxByOrNull { if (it.isClickable) 1 else 0 }

    private fun canReadAll() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(app, android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun lastImageId(): Long? = runCatching {
        app.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID), null, null, "${MediaStore.Images.Media._ID} DESC"
        )?.use { if (it.moveToFirst()) it.getLong(0) else 0L }
    }.onFailure { XLog.w(TAG, "gallery not readable: ${it.javaClass.simpleName}") }.getOrNull()

    @Suppress("DEPRECATION")
    private fun imageAfter(id: Long, writtenAfter: Long): String? = runCatching {
        app.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media.DATA),
            "${MediaStore.Images.Media._ID} > ?",
            arrayOf(id.toString()),
            "${MediaStore.Images.Media._ID} DESC"
        )?.use { cursor ->
            var path: String? = null
            while (path == null && cursor.moveToNext()) {
                path = cursor.getString(0)?.takeIf { File(it).length() > 0 && File(it).lastModified() >= writtenAfter - 5_000 }
            }
            path
        }
    }.onFailure { XLog.w(TAG, "photo lookup failed: ${it.javaClass.simpleName}") }.getOrNull()
}
