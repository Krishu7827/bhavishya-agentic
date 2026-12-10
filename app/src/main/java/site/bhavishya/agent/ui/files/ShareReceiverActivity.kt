// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.files

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.chat.ChatFiles
import site.bhavishya.agent.ui.chat.ComposeChatActivity
import site.bhavishya.agent.utils.XLog

/**
 * "Share to Bhavishya" from any app (Q145/Q162): the files are copied in (kept in Files as "shared"),
 * then a new chat opens with them attached, the "What's inside" card already showing and Momo asking
 * "Iska kya karun?". No screen of its own.
 */
class ShareReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent
        val uris = uris(incoming)
        val text = incoming?.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (uris.isEmpty() && text.isEmpty()) { finish(); return }
        if (uris.isNotEmpty()) Toast.makeText(this, R.string.share_in_copying, Toast.LENGTH_SHORT).show()
        val app = applicationContext
        Thread({
            val files = uris.take(10).mapNotNull { ChatFiles.import(app, it, ChatFiles.Source.Shared) }
            XLog.i("ShareIn", "shared in: ${files.size} file(s), text=${text.isNotEmpty()}")
            site.bhavishya.agent.utils.SessionTrace.event("shared_in", "files" to files.map { it.name }, "text" to text)
            runOnUiThread {
                if (uris.isNotEmpty() && files.isEmpty()) {
                    Toast.makeText(app, R.string.files_import_fail, Toast.LENGTH_SHORT).show()
                    finish()
                    return@runOnUiThread
                }
                app.startActivity(Intent(app, ComposeChatActivity::class.java)
                    .putStringArrayListExtra(ComposeChatActivity.EXTRA_ATTACH, ArrayList(files.map { it.absolutePath }))
                    .putExtra(ComposeChatActivity.EXTRA_SHARED, true)
                    .putExtra(ComposeChatActivity.EXTRA_PREFILL, text)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                finish()
            }
        }, "ShareIn").start()
    }

    @Suppress("DEPRECATION")
    private fun uris(i: Intent?): List<Uri> {
        if (i == null) return emptyList()
        return when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM),
            )
            Intent.ACTION_SEND_MULTIPLE ->
                (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM))
                    .orEmpty()
            Intent.ACTION_VIEW -> listOfNotNull(i.data)
            else -> emptyList()
        }
    }
}
