// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.tool.impl

import android.os.SystemClock
import java.io.File

/**
 * The image made or photo taken last, so a follow-up ("the spelling is Aadarsh", "put it on status") can use it.
 * The chat history only carries the replies' text, so without this the model makes it again.
 */
object RecentImage {
    private const val FRESH_MS = 30 * 60_000L

    @Volatile private var path: String? = null
    @Volatile private var madeAt = 0L
    @Volatile var delivered = false
        private set

    fun made(file: String) {
        path = file
        madeAt = SystemClock.elapsedRealtime()
        delivered = false
    }

    fun delivered(file: String) {
        if (file == path) delivered = true
    }

    /** The path, while it is recent and the file still exists. */
    fun current(): String? = path?.takeIf { SystemClock.elapsedRealtime() - madeAt < FRESH_MS && File(it).isFile }

    fun promptSection(): String {
        val file = current() ?: return ""
        val state = if (delivered) "already shared once" else "NOT yet shared"
        return "\n\n## Recent image (made or just taken)\nPath: $file ($state).\n" +
            "When the user corrects a contact name, picks a contact, or asks to send it or put it on status, " +
            "call whatsapp_share with this path. Do not create it again unless the user asks for a new or changed image.\n"
    }
}
