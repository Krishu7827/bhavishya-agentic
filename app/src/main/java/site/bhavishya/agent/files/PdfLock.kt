// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.files

import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import site.bhavishya.agent.profile.MyDetails
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.io.File

/**
 * Q174/Q179: password-protected PDFs (e-Aadhaar is one). Android 15+ opens them with a password; the password that
 * worked is saved on the phone for that file and never sent to the AI. Aadhaar files are opened by themselves from
 * the user's name and birth year (Mere details).
 */
object PdfLock {
    private const val TAG = "PdfLock"
    private const val KEY = "pdf_pw_"

    enum class State { Open, Locked, Broken }

    val canUnlock: Boolean get() = Build.VERSION.SDK_INT >= 35

    private fun key(f: File) = KEY + f.canonicalPath.hashCode().toUInt().toString(16)

    fun savedPassword(f: File): String? = KVUtils.getString(key(f), "").takeIf { it.isNotEmpty() }

    fun isAadhaar(f: File): Boolean = Regex("aadh?aa?r|uidai|आधार", RegexOption.IGNORE_CASE).containsMatchIn(f.name)

    /** Opens a renderer, with the saved password when the file needs one. Caller closes both. */
    fun renderer(fd: ParcelFileDescriptor, f: File): PdfRenderer {
        val pw = savedPassword(f)
        if (pw != null && Build.VERSION.SDK_INT >= 35) {
            return PdfRenderer(fd, android.graphics.pdf.LoadParams.Builder().setPassword(pw).build())
        }
        return PdfRenderer(fd)
    }

    fun state(f: File): State = try {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> renderer(fd, f).use { } }
        State.Open
    } catch (e: SecurityException) {
        State.Locked
    } catch (e: Exception) {
        XLog.w(TAG, "pdf broken: ${e.message}")
        State.Broken
    }

    /** True and saved when [password] opens it (Android 15+). */
    fun tryPassword(f: File, password: String): Boolean {
        if (Build.VERSION.SDK_INT < 35 || password.isEmpty()) return false
        val ok = runCatching {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd, android.graphics.pdf.LoadParams.Builder().setPassword(password).build()).use { it.pageCount > 0 }
            }
        }.getOrDefault(false)
        if (ok) KVUtils.putString(key(f), password)
        XLog.i(TAG, "password for ${f.name}: ${if (ok) "worked" else "wrong"}")
        return ok
    }

    /** Aadhaar: try the UIDAI password built from Mere details. True when the file is now open. */
    fun autoUnlock(f: File): Boolean {
        if (!isAadhaar(f) || !canUnlock) return false
        val pw = MyDetails.aadhaarPassword() ?: return false
        return tryPassword(f, pw)
    }
}
