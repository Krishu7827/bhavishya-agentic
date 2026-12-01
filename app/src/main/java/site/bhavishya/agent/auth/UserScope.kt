// Copyright 2026 Bhavishya. All rights reserved.

package site.bhavishya.agent.auth

import android.content.Context
import site.bhavishya.agent.utils.KVUtils
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.security.MessageDigest

/**
 * Per-account storage. Every Google account gets its own "container" for conversation
 * history (chat files, search index, summaries, last-open chat), so signing in with another
 * Gmail never shows the previous account's chats. Folders are keyed by a hash of the account id,
 * not the email, so the email isn't written to disk paths.
 */
object UserScope {
    private const val TAG = "UserScope"
    private const val GUEST = "guest"
    private const val LEGACY_CLAIMED_KEY = "LEGACY_CHATS_CLAIMED_BY"

    /** Stable key for the signed-in account ("guest" when signed out). */
    fun key(context: Context): String {
        val state = AuthSession.getInstance(context).state.value
        val userId = (state as? AuthSession.State.Available)?.user?.id?.takeIf { it.isNotBlank() } ?: return GUEST
        val digest = MessageDigest.getInstance("SHA-256").digest(userId.toByteArray())
        return "u_" + digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /** Root of all chat folders (old builds kept every account's chats directly in here). */
    private fun chatsRoot(context: Context): File = File(context.getExternalFilesDir(null), "chats")

    /** This account's conversation folder: markdown chats + .memory.md summaries. */
    fun chatDir(context: Context): File {
        val key = key(context)
        val dir = File(chatsRoot(context), key)
        if (!dir.exists()) dir.mkdirs()
        if (key != GUEST) claimLegacyChats(context, key, dir)
        return dir
    }

    /** SQLite file for this account's chat search index. */
    fun databaseName(context: Context): String = "bhavishya_${key(context)}.db"

    /** Namespaces a preference key (e.g. the last-open conversation) to this account. */
    fun prefKey(context: Context, base: String): String = "${base}_${key(context)}"

    /**
     * Chats saved before per-account storage had no owner. They go to the first account that
     * signs in after the update (the person who was using the app), once; later accounts start empty.
     */
    @Synchronized
    private fun claimLegacyChats(context: Context, key: String, target: File) {
        if (KVUtils.getString(LEGACY_CLAIMED_KEY, "").isNotEmpty()) return
        KVUtils.putString(LEGACY_CLAIMED_KEY, key)
        val legacy = chatsRoot(context).listFiles { f -> f.isFile && f.name.endsWith(".md") }.orEmpty()
        var moved = 0
        legacy.forEach { file ->
            if (file.renameTo(File(target, file.name))) moved++
        }
        context.deleteDatabase("bhavishya.db") // old shared index; rebuilt per account on next save
        val oldCurrent = KVUtils.getString("CURRENT_CONVERSATION_ID", "")
        if (oldCurrent.isNotEmpty()) {
            KVUtils.putString("CURRENT_CONVERSATION_ID_$key", oldCurrent)
            KVUtils.remove("CURRENT_CONVERSATION_ID")
        }
        XLog.i(TAG, "legacy chats claimed by account container: moved=$moved")
    }
}
