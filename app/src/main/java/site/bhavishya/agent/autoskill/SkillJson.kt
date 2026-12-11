// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.utils.XLog

/**
 * Skill ⇄ JSON. Schema version `v`; older files are upgraded in [migrate]. Empty fields are left
 * out, so a 5-step skill is about 1–2 KB.
 */
object SkillJson {
    private const val TAG = "SkillJson"

    fun toJson(s: TaughtSkill): JSONObject = JSONObject().apply {
        put("v", TaughtSkill.SCHEMA)
        put("id", s.id)
        put("name", s.name)
        put("app", s.appPkg)
        put("appLabel", s.appLabel)
        if (s.voice.isNotEmpty()) put("voice", JSONArray(s.voice))
        if (s.success.isNotEmpty()) put("success", JSONArray(s.success))
        s.trigger?.let { t ->
            put("trigger", JSONObject().put("hour", t.hour).put("minute", t.minute).put("repeat", t.repeat).put("on", t.enabled))
        }
        put("aiHeal", s.aiHeal)
        put("created", s.createdAt)
        put("updated", s.updatedAt)
        put("runs", s.runs)
        put("lastRunAt", s.lastRunAt)
        if (s.lastResult.isNotEmpty()) put("lastResult", s.lastResult)
        put("steps", JSONArray().apply { s.steps.forEach { put(stepJson(it)) } })
    }

    private fun stepJson(st: SkillStep): JSONObject = JSONObject().apply {
        put("id", st.id)
        put("do", st.action.key)
        st.find?.let { put("find", findJson(it)) }
        st.value?.let { put("value", it) }
        st.note?.let { put("note", it) }
        if (st.risk) put("risk", true)
        if (st.submit) put("submit", true)
        if (st.optional) put("optional", true)
        if (st.timeoutMs > 0) put("timeout", st.timeoutMs)
    }

    fun findJson(f: Find): JSONObject = JSONObject().apply {
        f.pkg?.let { put("pkg", it) }
        f.id?.let { put("rid", it) }
        f.text?.let { put("text", it) }
        f.desc?.let { put("desc", it) }
        f.cls?.let { put("cls", it) }
        f.label?.let { put("label", it) }
        if (f.x >= 0f && f.y >= 0f) {
            put("x", f.x.toDouble())
            put("y", f.y.toDouble())
        }
        if (f.editable) put("editable", true)
    }

    /** Null when the file is not a skill. Unknown step kinds (from a newer app) are dropped. */
    fun fromJson(raw: JSONObject): TaughtSkill? = try {
        val o = migrate(raw)
        val steps = ArrayList<SkillStep>()
        val usedIds = HashSet<String>()
        val arr = o.optJSONArray("steps") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val so = arr.optJSONObject(i) ?: continue
            val action = StepAction.from(so.optString("do")) ?: continue
            // Step ids must be unique (the editor list is keyed by them).
            var stepId = so.optString("id").ifBlank { "s${i + 1}" }
            while (!usedIds.add(stepId)) stepId += "_"
            steps.add(
                SkillStep(
                    id = stepId,
                    action = action,
                    find = so.optJSONObject("find")?.let(::findFrom),
                    value = so.optStr("value"),
                    note = so.optStr("note"),
                    risk = so.optBoolean("risk", false),
                    submit = so.optBoolean("submit", false),
                    optional = so.optBoolean("optional", false),
                    timeoutMs = so.optLong("timeout", 0L),
                )
            )
        }
        val id = o.optString("id")
        if (id.isBlank()) null else TaughtSkill(
            id = id,
            name = o.optString("name").ifBlank { "Skill" },
            appPkg = o.optString("app"),
            appLabel = o.optString("appLabel"),
            steps = steps,
            voice = o.optJSONArray("voice").strings(),
            success = o.optJSONArray("success").strings(),
            trigger = o.optJSONObject("trigger")?.let { t ->
                SkillTrigger(
                    hour = t.optInt("hour", 9),
                    minute = t.optInt("minute", 0),
                    repeat = t.optString("repeat", SkillTrigger.REPEAT_DAILY),
                    enabled = t.optBoolean("on", true),
                )
            },
            aiHeal = o.optBoolean("aiHeal", true),
            createdAt = o.optLong("created", 0L),
            updatedAt = o.optLong("updated", 0L),
            runs = o.optInt("runs", 0),
            lastRunAt = o.optLong("lastRunAt", 0L),
            lastResult = o.optString("lastResult", ""),
        )
    } catch (e: Exception) {
        XLog.e(TAG, "unreadable skill json", e)
        null
    }

    fun findFrom(f: JSONObject): Find = Find(
        pkg = f.optStr("pkg"),
        id = f.optStr("rid"),
        text = f.optStr("text"),
        desc = f.optStr("desc"),
        cls = f.optStr("cls"),
        label = f.optStr("label"),
        x = if (f.has("x")) f.optDouble("x", -1.0).toFloat() else -1f,
        y = if (f.has("y")) f.optDouble("y", -1.0).toFloat() else -1f,
        editable = f.optBoolean("editable", false),
    )

    /** Upgrades older schema versions in place. Version 1 is the first; nothing to do yet. */
    fun migrate(o: JSONObject): JSONObject {
        val v = o.optInt("v", 1)
        if (v > TaughtSkill.SCHEMA) XLog.w(TAG, "skill ${o.optString("id")} has newer schema v$v; reading what this app knows")
        return o
    }

    private fun JSONObject.optStr(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optString(it).trim().takeIf { s -> s.isNotEmpty() } }
    }
}
