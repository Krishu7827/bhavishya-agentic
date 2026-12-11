// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import android.content.Context
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * Skills on the phone only: `files/autoskill/skills/<id>.json`, a run log (`runs.jsonl`, last 300)
 * and the rows already done today (`done/<id>-<date>.txt`, so a re-run never submits a row twice).
 * Writes go to a temp file first, so a crash never leaves half a skill.
 */
object SkillStore {
    private const val TAG = "SkillStore"
    private const val MAX_LOG = 300

    private val ctx: Context get() = BhavishyaApplication.instance
    private val root: File get() = File(ctx.filesDir, "autoskill").apply { mkdirs() }
    private val skillsDir: File get() = File(root, "skills").apply { mkdirs() }
    private val doneDir: File get() = File(root, "done").apply { mkdirs() }
    private val logFile: File get() = File(root, "runs.jsonl")

    @Volatile private var cache: List<TaughtSkill>? = null

    fun newId(): String = "sk_" + UUID.randomUUID().toString().replace("-", "").take(12)

    @Synchronized
    fun all(): List<TaughtSkill> {
        cache?.let { return it }
        val list = (skillsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { f ->
                runCatching { SkillJson.fromJson(JSONObject(f.readText())) }
                    .onFailure { XLog.e(TAG, "skip unreadable ${f.name}", it) }
                    .getOrNull()
            }
            .sortedByDescending { maxOf(it.lastRunAt, it.updatedAt) }
        cache = list
        XLog.d(TAG, "loaded ${list.size} skills")
        return list
    }

    fun get(id: String?): TaughtSkill? = if (id.isNullOrBlank()) null else all().firstOrNull { it.id == id }

    @Synchronized
    fun save(skill: TaughtSkill): TaughtSkill {
        val now = System.currentTimeMillis()
        val out = skill.copy(updatedAt = now, createdAt = if (skill.createdAt > 0) skill.createdAt else now)
        writeAtomic(File(skillsDir, fileName(out.id)), SkillJson.toJson(out).toString(2))
        cache = null
        XLog.i(TAG, "saved ${out.id} '${out.name}' steps=${out.steps.size} vars=${out.vars}")
        return out
    }

    /** Run stats only; keeps the edit time. */
    @Synchronized
    fun saveRun(skill: TaughtSkill) {
        writeAtomic(File(skillsDir, fileName(skill.id)), SkillJson.toJson(skill).toString(2))
        cache = null
    }

    @Synchronized
    fun delete(id: String) {
        File(skillsDir, fileName(id)).delete()
        doneDir.listFiles { f -> f.name.startsWith("$id-") }?.forEach { it.delete() }
        cache = null
        XLog.i(TAG, "deleted $id")
    }

    private fun fileName(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
    }

    // ---------- Rows done today (duplicate guard) ----------

    private fun doneFile(id: String, day: LocalDate = LocalDate.now()) = File(doneDir, "${fileName(id).removeSuffix(".json")}-$day.txt")

    @Synchronized
    fun doneKeys(id: String): Set<String> {
        val f = doneFile(id)
        return if (f.isFile) f.readLines().filter { it.isNotBlank() }.toSet() else emptySet()
    }

    @Synchronized
    fun markDone(id: String, key: String) {
        doneFile(id).appendText(key.replace('\n', ' ') + "\n")
        // Older days are not needed.
        doneDir.listFiles { f -> f.name.startsWith(fileName(id).removeSuffix(".json") + "-") && f.name != doneFile(id).name }
            ?.forEach { it.delete() }
    }

    @Synchronized
    fun clearDone(id: String) {
        doneFile(id).delete()
    }

    /** One key per row: its values in variable order. */
    fun rowKey(row: Map<String, String>, vars: List<String>): String =
        vars.joinToString("\u001F") { TextMatch.norm(row[it]) }

    // ---------- Run log ----------

    @Synchronized
    fun log(entry: JSONObject) {
        try {
            val lines = if (logFile.isFile) logFile.readLines() else emptyList()
            val kept = (lines + entry.toString()).takeLast(MAX_LOG)
            writeAtomic(logFile, kept.joinToString("\n") + "\n")
        } catch (e: Exception) {
            XLog.e(TAG, "run log write failed", e)
        }
    }

    @Synchronized
    fun history(id: String, limit: Int = 10): List<JSONObject> {
        if (!logFile.isFile) return emptyList()
        return logFile.readLines().asReversed().asSequence()
            .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            .filter { it.optString("skill") == id }
            .take(limit).toList()
    }
}
