// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.agent.PermissionConsentSession
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.service.PermissionDialogUnavailable
import site.bhavishya.agent.utils.XLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs a taught skill: once, or once per data row. Every step is FIND → CHECK → ACT → WAIT FOR THE
 * SCREEN, with no AI in a normal run:
 *  1. find the element in the accessibility tree ([NodeFinder], scored by id/text/description/place);
 *  2. if missing: relaxed match, close a "not now" popup, scroll ([NodeFinder.recover]);
 *  3. if still missing and allowed: ask AI once for that step ([AiHeal]); a fix is saved into the skill.
 * Risky steps (save / submit / punch) are covered by the one consent given when the run started,
 * are never tapped twice, and a row is marked done the moment its risky tap is sent, so a re-run or
 * a crash never submits it again. Success is reported only when the skill's success text (or toast)
 * is actually seen; otherwise the result says "not confirmed".
 */
object SkillRunner {
    private const val TAG = "SkillRunner"
    private const val OPEN_MS = 10_000L
    private const val FIND_MS = 5_000L
    private const val REACT_MS = 700L
    private const val RISK_REACT_MS = 3_000L
    private const val VERIFY_MS = 6_000L
    private const val START_CHECK_MS = 1_200L
    private const val WAIT_USER_MS = 180_000L
    private const val WAKE_MS = 20 * 60_000L

    enum class Source { MANUAL, SCHEDULE, VOICE }

    enum class Status { VERIFIED, DONE, ALREADY, SKIPPED_DUP, UNVERIFIED, FAILED, NOT_RUN }

    internal val GOOD = setOf(Status.VERIFIED, Status.DONE, Status.ALREADY, Status.SKIPPED_DUP)

    class RowResult(val index: Int, val label: String, val status: Status, val reason: String = "")

    class Outcome(
        val execId: String,
        val skill: TaughtSkill,
        val source: Source,
        val planned: Int,
        val rows: List<RowResult>,
        val cancelled: Boolean,
        val healed: Int,
        val startedAt: Long,
        val ms: Long,
        val crash: String?,
    ) {
        val okCount: Int get() = rows.count { it.status in GOOD }
        val allOk: Boolean get() = !cancelled && crash == null && rows.size == planned && rows.all { it.status in GOOD }

        /** Plain words for chat, the notification and Momo. */
        fun message(): String {
            val name = skill.name
            if (planned <= 1) {
                val r = rows.firstOrNull()
                return when {
                    cancelled -> SkillNotices.t(R.string.sk_msg_cancelled_one, name)
                    r == null -> SkillNotices.t(R.string.sk_msg_failed, name, crash ?: "?")
                    r.status == Status.VERIFIED -> SkillNotices.t(R.string.sk_msg_verified, name)
                    r.status == Status.DONE -> SkillNotices.t(R.string.sk_msg_done_unchecked, name)
                    r.status == Status.ALREADY || r.status == Status.SKIPPED_DUP -> SkillNotices.t(R.string.sk_msg_already, name)
                    r.status == Status.UNVERIFIED -> SkillNotices.t(R.string.sk_msg_unverified, name, r.reason)
                    else -> SkillNotices.t(R.string.sk_msg_failed, name, r.reason)
                }
            }
            val head = if (cancelled) SkillNotices.t(R.string.sk_msg_batch_cancelled, okCount, planned)
            else SkillNotices.t(R.string.sk_msg_batch, okCount, planned)
            val dups = rows.count { it.status == Status.SKIPPED_DUP }
            val dupLine = if (dups > 0) SkillNotices.t(R.string.sk_msg_dups, dups) else ""
            val bad = rows.filter { it.status !in GOOD }.take(5).joinToString("\n") { "• ${it.label}: ${it.reason}" }
            val more = rows.count { it.status !in GOOD } - 5
            val moreLine = if (more > 0) SkillNotices.t(R.string.sk_msg_more, more) else ""
            return listOf(head, dupLine, bad, moreLine, crash ?: "").filter { it.isNotBlank() }.joinToString("\n")
        }

        fun short(): String = message().lineSequence().first().take(90)
    }

    interface Listener {
        fun onProgress(line: String) {}
        fun onDone(outcome: Outcome)
    }

    private val busy = AtomicBoolean(false)
    @Volatile private var session: PermissionConsentSession? = null
    @Volatile private var thread: Thread? = null
    @Volatile var runningSkillId: String? = null
        private set

    val isRunning: Boolean get() = busy.get()

    private fun t(id: Int, vararg args: Any): String = SkillNotices.t(id, *args)

    /**
     * Starts [skill] in the background. Returns null when started, or a reason (for the user) when
     * it can't start. [ownsTaskLock]: the caller (TaskOrchestrator) already holds the app's task lock.
     */
    fun start(
        context: Context,
        skill: TaughtSkill,
        rows: List<Map<String, String>>,
        source: Source,
        ownsTaskLock: Boolean,
        listener: Listener?,
    ): String? {
        XLog.i(TAG, "start ${skill.id} '${skill.name}' rows=${rows.size} source=$source ownsLock=$ownsTaskLock")
        val reason = when {
            SkillRecorder.active -> t(R.string.sk_err_recording)
            !ownsTaskLock && runCatching { BhavishyaApplication.appViewModelInstance.isTaskRunning() }.getOrDefault(false) ->
                t(R.string.sk_err_task_running)
            BhavishyaAccessibilityService.getInstance() == null -> t(R.string.sk_err_a11y)
            skill.steps.none { it.action != StepAction.OPEN_APP } -> t(R.string.sk_err_empty)
            skill.vars.isNotEmpty() && rows.isEmpty() -> t(R.string.sk_err_no_rows)
            !SkillLaunch.isInstalled(context, skill.appPkg) -> t(R.string.sk_err_app_missing, skill.appLabel)
            else -> null
        }
        if (reason != null) {
            XLog.w(TAG, "not started: $reason")
            return reason
        }
        if (!busy.compareAndSet(false, true)) {
            XLog.w(TAG, "not started: another skill is running ($runningSkillId)")
            return t(R.string.sk_err_busy)
        }
        val s = PermissionConsentSession()
        session = s
        runningSkillId = skill.id
        val th = Thread({ body(context.applicationContext, s, skill, rows, source, listener) }, "skill-${skill.id}")
        thread = th
        th.start()
        return null
    }

    /** Stop button, "stop" by voice, or the task being cancelled. */
    fun cancel() {
        val s = session ?: return
        XLog.i(TAG, "cancel requested for $runningSkillId")
        s.cancel()
        thread?.interrupt()
    }

    private class Run(var skill: TaughtSkill, val execId: String, val listener: Listener?) {
        val results = ArrayList<RowResult>()
        var healed = 0
        val aiTried = HashSet<String>()
        val newFinds = HashMap<String, Find>()
        var riskClicked = false
        var rowKey: String? = null
        var rowMarked = false
        var totalRows = 1
        var rowLabel = ""
        var rowStartedAt = 0L
    }

    private sealed class StepRes {
        object Ok : StepRes()
        class Already(val why: String) : StepRes()
        class Fail(val why: String) : StepRes()
    }

    private fun body(
        context: Context,
        s: PermissionConsentSession,
        skill: TaughtSkill,
        rows: List<Map<String, String>>,
        source: Source,
        listener: Listener?,
    ) {
        val started = System.currentTimeMillis()
        val t0 = SystemClock.elapsedRealtime()
        val run = Run(skill, "run_" + started.toString(36), listener)
        val planned = if (skill.vars.isEmpty()) 1 else rows.size.coerceAtMost(RowsParser.MAX_ROWS)
        var cancelled = false
        var crash: String? = null
        val wake = acquireWake(context)
        try {
            BhavishyaAccessibilityService.getInstance()?.let { svc ->
                SkillPill.show(svc, "▶ ${skill.name}", SkillPill.Button(t(R.string.sk_stop), false) { cancel() })
            }
            s.run { execute(context, run, rows) }
        } catch (e: InterruptedException) {
            cancelled = true
            XLog.i(TAG, "run ${run.execId} cancelled")
        } catch (e: java.util.concurrent.CancellationException) {
            cancelled = true
            XLog.i(TAG, "run ${run.execId} cancelled")
        } catch (e: Throwable) {
            crash = t(R.string.sk_err_crash)
            XLog.e(TAG, "run ${run.execId} crashed", e)
        } finally {
            releaseWake(wake)
            SkillPill.hide()
            val outcome = Outcome(
                execId = run.execId, skill = run.skill, source = source, planned = planned,
                rows = run.results.toList(), cancelled = cancelled, healed = run.healed,
                startedAt = started, ms = SystemClock.elapsedRealtime() - t0, crash = crash,
            )
            XLog.i(TAG, "done ${run.execId}: ok=${outcome.okCount}/$planned cancelled=$cancelled healed=${run.healed} ms=${outcome.ms}")
            runCatching { record(run, outcome) }.onFailure { XLog.e(TAG, "saving run stats failed", it) }
            session = null
            thread = null
            runningSkillId = null
            busy.set(false)
            try {
                listener?.onDone(outcome)
            } catch (e: Exception) {
                XLog.e(TAG, "onDone failed", e)
            }
        }
    }

    private fun execute(context: Context, run: Run, rows: List<Map<String, String>>) {
        val skill = run.skill
        val vars = skill.vars
        val list: List<Map<String, String>> = if (vars.isEmpty()) listOf(emptyMap()) else rows.take(RowsParser.MAX_ROWS)
        run.totalRows = list.size
        val dedupe = vars.isNotEmpty()
        val done: MutableSet<String> = if (dedupe) SkillStore.doneKeys(skill.id).toMutableSet() else mutableSetOf()

        for ((i, row) in list.withIndex()) {
            PermissionConsentSession.checkCancellation()
            val label = rowLabel(row, vars, i)
            run.rowLabel = label
            run.riskClicked = false
            run.rowMarked = false
            run.aiTried.clear()
            val thisKey: String? = if (dedupe) SkillStore.rowKey(row, vars) else null
            run.rowKey = thisKey
            if (thisKey != null && done.contains(thisKey)) {
                XLog.i(TAG, "row ${i + 1} '$label' already done today; skipped")
                run.results.add(RowResult(i, label, Status.SKIPPED_DUP, t(R.string.sk_err_dup)))
                continue
            }
            val r = runRow(context, run, row, i, label)
            XLog.i(TAG, "row ${i + 1}/${list.size} '$label' → ${r.status} ${r.reason}")
            run.results.add(r)
            val key = run.rowKey
            if (dedupe && key != null && !run.rowMarked && (r.status in GOOD || r.status == Status.UNVERIFIED)) {
                SkillStore.markDone(skill.id, key)
            }
            if (key != null && (run.rowMarked || r.status in GOOD)) done.add(key)

            if (r.status == Status.FAILED || r.status == Status.UNVERIFIED) {
                if (list.size == 1) break
                if (i < list.lastIndex) {
                    val svc = service()
                    if (svc == null || !backToStart(svc, run)) {
                        for (j in i + 1 until list.size) {
                            run.results.add(RowResult(j, rowLabel(list[j], vars, j), Status.NOT_RUN, t(R.string.sk_err_lost)))
                        }
                        break
                    }
                }
            }
        }
        if (run.newFinds.isNotEmpty()) {
            run.skill = run.skill.copy(steps = run.skill.steps.map { st -> run.newFinds[st.id]?.let { st.copy(find = it) } ?: st })
            XLog.i(TAG, "healed ${run.newFinds.size} step(s) saved into ${skill.id}")
        }
    }

    private fun runRow(context: Context, run: Run, row: Map<String, String>, i: Int, label: String): RowResult {
        val steps = run.skill.steps
        val svc = service() ?: return RowResult(i, label, Status.FAILED, t(R.string.sk_err_a11y))
        run.rowStartedAt = SystemClock.elapsedRealtime()
        var from = 0
        if (i > 0 && steps.firstOrNull()?.action == StepAction.OPEN_APP && atStart(svc, run.skill)) {
            XLog.d(TAG, "row ${i + 1}: already on the start screen; app not reopened")
            from = 1
        }
        for (si in from until steps.size) {
            PermissionConsentSession.checkCancellation()
            val step = steps[si]
            report(run, progressLine(run, i, si, steps.size, step, row))
            val res = try {
                doStep(svc, run, step, si, row)
            } catch (e: InterruptedException) {
                throw e
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (e: PermissionDialogUnavailable) {
                StepRes.Fail(t(R.string.sk_err_blocked))
            } catch (e: Exception) {
                XLog.e(TAG, "step ${si + 1} (${step.action.key}) threw", e)
                StepRes.Fail(t(R.string.sk_err_action))
            }
            when (res) {
                is StepRes.Ok -> Unit
                is StepRes.Already -> return RowResult(i, label, Status.ALREADY, res.why)
                is StepRes.Fail -> {
                    if (step.optional) {
                        XLog.i(TAG, "optional step ${si + 1} skipped: ${res.why}")
                        continue
                    }
                    val why = t(R.string.sk_err_step, si + 1, stepName(run.skill, step, row)) + " — " + res.why
                    return RowResult(i, label, if (run.riskClicked) Status.UNVERIFIED else Status.FAILED, why)
                }
            }
        }
        val success = run.skill.success
        if (success.isEmpty()) return RowResult(i, label, Status.DONE)
        report(run, t(R.string.sk_verifying))
        val since = run.rowStartedAt
        val seen = ScreenSignal.await(VERIFY_MS) {
            NodeFinder.anyText(svc, success)
                ?: ScreenSignal.toastsSince(since).firstOrNull { toast -> success.any { TextMatch.containsWords(toast, it) } }
        }
        return if (seen != null) {
            XLog.i(TAG, "verified by '$seen'")
            RowResult(i, label, Status.VERIFIED)
        } else {
            RowResult(i, label, Status.UNVERIFIED, t(R.string.sk_err_unverified))
        }
    }

    private fun doStep(svc: BhavishyaAccessibilityService, run: Run, step: SkillStep, si: Int, row: Map<String, String>): StepRes =
        when (step.action) {
            StepAction.OPEN_APP -> {
                val pkg = step.find?.pkg ?: run.skill.appPkg
                if (!SkillLaunch.openClean(svc, pkg)) {
                    StepRes.Fail(t(R.string.sk_err_open))
                } else {
                    val limit = if (step.timeoutMs > 0) step.timeoutMs else OPEN_MS
                    val front = ScreenSignal.await(limit) { if (NodeFinder.frontPackage(svc) == pkg) true else null }
                    if (front == null) StepRes.Fail(t(R.string.sk_err_open)) else StepRes.Ok
                }
            }
            StepAction.BACK -> {
                val v = ScreenSignal.version
                svc.pressBack()
                ScreenSignal.awaitChange(v, 1_500L)
                StepRes.Ok
            }
            StepAction.WAIT_USER -> waitUser(svc, run, step)
            StepAction.TAP, StepAction.LONG_TAP, StepAction.SET_TEXT -> act(svc, run, step, row)
        }

    private fun act(svc: BhavishyaAccessibilityService, run: Run, step: SkillStep, row: Map<String, String>): StepRes {
        val raw = step.find ?: return StepRes.Fail(t(R.string.sk_err_no_target))
        val mustText = TextMatch.hasVars(raw.text)
        val want = raw.copy(text = TextMatch.fill(raw.text, row))
        val strict = step.risk
        val limit = if (step.timeoutMs > 0) step.timeoutMs else FIND_MS

        // Layer 1: the fast path.
        var seen = ScreenSignal.await(limit) { NodeFinder.find(svc, want, step.action, mustText, strict, relaxed = false) }
        // Layer 2: relaxed match, popup, scroll.
        if (seen == null) {
            report(run, t(R.string.sk_recovering))
            XLog.w(TAG, "step ${step.id}: '${want.shown ?: want.id}' not found; recovering")
            seen = NodeFinder.recover(svc, want, step.action, mustText, strict)
        }
        // Layer 3: AI, once per step per row.
        var healedFacts: NodeFacts? = null
        if (seen == null && run.skill.aiHeal && run.aiTried.add(step.id)) {
            report(run, t(R.string.sk_ai_fixing))
            val pick = AiHeal.pick(svc, run.skill, step, want)
            if (pick != null) {
                seen = pick
                healedFacts = pick.facts
            }
        }
        if (seen == null) return StepRes.Fail(t(R.string.sk_err_not_found, want.shown ?: want.id?.substringAfter(":id/") ?: "?"))

        // A risky step on a single run: if the screen already says it worked, don't do it again.
        if (step.risk && run.totalRows == 1 && run.skill.success.isNotEmpty()) {
            NodeFinder.anyText(svc, run.skill.success)?.let { return StepRes.Already(t(R.string.sk_already_seen, it)) }
        }

        val node = seen.node
        val ok = when (step.action) {
            StepAction.TAP -> tap(svc, run, node, step.risk)
            StepAction.LONG_TAP -> longTap(svc, node)
            StepAction.SET_TEXT -> setText(svc, node, TextMatch.fill(step.value, row) ?: "", step.submit)
            else -> false
        }
        if (!ok) return StepRes.Fail(t(R.string.sk_err_action))
        if (healedFacts != null) {
            run.healed++
            if (!mustText) {
                run.newFinds[step.id] = Find(
                    pkg = raw.pkg, id = healedFacts.id, text = healedFacts.text, desc = healedFacts.desc,
                    cls = healedFacts.cls, label = healedFacts.label, x = healedFacts.x, y = healedFacts.y,
                    editable = healedFacts.editable,
                )
            }
        }
        return StepRes.Ok
    }

    private fun tap(svc: BhavishyaAccessibilityService, run: Run, node: AccessibilityNodeInfo, risk: Boolean): Boolean {
        val v = ScreenSignal.version
        var clicked = svc.clickNode(node)
        if (!clicked && !risk) {
            // One more try on a fresh copy; never for a submit, which may have gone through.
            node.refresh()
            clicked = svc.clickNode(node)
        }
        if (!clicked) return false
        if (risk) {
            run.riskClicked = true
            val key = run.rowKey
            if (key != null && !run.rowMarked) {
                SkillStore.markDone(run.skill.id, key)
                run.rowMarked = true
            }
        }
        ScreenSignal.awaitChange(v, if (risk) RISK_REACT_MS else REACT_MS)
        return true
    }

    private fun longTap(svc: BhavishyaAccessibilityService, node: AccessibilityNodeInfo): Boolean {
        val r = android.graphics.Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        val v = ScreenSignal.version
        val ok = svc.performLongPress(r.centerX(), r.centerY(), 650L)
        if (ok) ScreenSignal.awaitChange(v, REACT_MS)
        return ok
    }

    private fun setText(svc: BhavishyaAccessibilityService, node: AccessibilityNodeInfo, value: String, submit: Boolean): Boolean {
        var ok = svc.setNodeText(node, value)
        if (ok && value.isNotEmpty()) {
            node.refresh()
            val now = node.text?.toString() ?: ""
            if (TextMatch.norm(now).replace(" ", "") != TextMatch.norm(value).replace(" ", "")) {
                XLog.w(TAG, "field kept '${now.take(30)}' after set; typing instead")
                ok = false
            }
        }
        if (!ok) {
            runCatching { svc.clickNode(node) }
            ok = svc.typeIntoFocusedField(value, true)
        }
        if (ok && submit) {
            val v = ScreenSignal.version
            svc.pressImeEnter()
            ScreenSignal.awaitChange(v, REACT_MS)
        }
        return ok
    }

    /** The user does this part (password, OTP, selfie). Continues on "Aage", or when success shows. */
    private fun waitUser(svc: BhavishyaAccessibilityService, run: Run, step: SkillStep): StepRes {
        val note = step.note?.takeIf { it.isNotBlank() } ?: t(R.string.sk_wait_default)
        val go = CountDownLatch(1)
        SkillPill.show(
            svc, note,
            SkillPill.Button(t(R.string.sk_next), true) { go.countDown() },
            SkillPill.Button(t(R.string.sk_stop), false) { cancel() },
        )
        SkillNotices.progress(run.skill.name, note)
        val end = SystemClock.elapsedRealtime() + (if (step.timeoutMs > 0) step.timeoutMs else WAIT_USER_MS)
        var lastCheck = 0L
        try {
            while (true) {
                PermissionConsentSession.checkCancellation()
                if (go.await(300L, TimeUnit.MILLISECONDS)) return StepRes.Ok
                val now = SystemClock.elapsedRealtime()
                if (run.skill.success.isNotEmpty() && now - lastCheck > 1_000L) {
                    lastCheck = now
                    if (NodeFinder.anyText(svc, run.skill.success) != null) return StepRes.Ok
                }
                if (now > end) return StepRes.Fail(t(R.string.sk_err_wait_timeout))
            }
        } finally {
            SkillPill.show(svc, "▶ ${run.skill.name}", SkillPill.Button(t(R.string.sk_stop), false) { cancel() })
        }
    }

    // ---------- Loop: back to the first screen between rows ----------

    private fun startTarget(skill: TaughtSkill): Pair<SkillStep, Find>? {
        val st = skill.steps.firstOrNull { it.action == StepAction.TAP || it.action == StepAction.LONG_TAP || it.action == StepAction.SET_TEXT }
            ?: return null
        val f = st.find ?: return null
        val g = if (TextMatch.hasVars(f.text)) f.copy(text = null) else f
        return if (g.hasIdentity) st to g else null
    }

    private fun atStart(svc: BhavishyaAccessibilityService, skill: TaughtSkill): Boolean {
        val (st, f) = startTarget(skill) ?: return false
        return ScreenSignal.await(START_CHECK_MS) {
            NodeFinder.find(svc, f, st.action, mustText = false, strict = false, relaxed = false)
        } != null
    }

    private fun backToStart(svc: BhavishyaAccessibilityService, run: Run): Boolean {
        report(run, t(R.string.sk_back_to_start))
        if (atStart(svc, run.skill)) return true
        repeat(3) {
            val v = ScreenSignal.version
            svc.pressBack()
            ScreenSignal.awaitChange(v, 1_200L)
            if (atStart(svc, run.skill)) return true
        }
        if (!SkillLaunch.openClean(svc, run.skill.appPkg)) return false
        val (st, f) = startTarget(run.skill) ?: return ScreenSignal.await(OPEN_MS) {
            if (NodeFinder.frontPackage(svc) == run.skill.appPkg) true else null
        } != null
        return ScreenSignal.await(OPEN_MS) { NodeFinder.find(svc, f, st.action, mustText = false, strict = false, relaxed = false) } != null
    }

    // ---------- Words ----------

    private fun rowLabel(row: Map<String, String>, vars: List<String>, i: Int): String =
        if (vars.isEmpty()) "" else vars.mapNotNull { row[it]?.takeIf { v -> v.isNotBlank() } }.joinToString(" · ").take(40).ifBlank { "#${i + 1}" }

    fun stepName(skill: TaughtSkill, step: SkillStep, row: Map<String, String> = emptyMap()): String = when (step.action) {
        StepAction.OPEN_APP -> t(R.string.sk_step_open, skill.appLabel)
        StepAction.BACK -> t(R.string.sk_step_back)
        StepAction.WAIT_USER -> step.note?.takeIf { it.isNotBlank() } ?: t(R.string.sk_step_wait)
        StepAction.SET_TEXT -> t(
            R.string.sk_step_type,
            TextMatch.fill(step.value, row)?.take(30) ?: "",
            step.find?.label ?: step.find?.desc ?: t(R.string.sk_field),
        )
        StepAction.TAP, StepAction.LONG_TAP ->
            TextMatch.fill(step.find?.shown, row)?.take(40) ?: step.find?.id?.substringAfter(":id/") ?: t(R.string.sk_step_tap)
    }

    private fun progressLine(run: Run, row: Int, si: Int, total: Int, step: SkillStep, values: Map<String, String>): String {
        val name = stepName(run.skill, step, values)
        return if (run.totalRows > 1) t(R.string.sk_progress_row, row + 1, run.totalRows, run.rowLabel, name)
        else t(R.string.sk_progress, si + 1, total, name)
    }

    private fun report(run: Run, line: String) {
        XLog.d(TAG, "progress: $line")
        SkillPill.update("▶ $line")
        SkillNotices.progress(run.skill.name, line)
        try {
            run.listener?.onProgress(line)
        } catch (e: Exception) {
            XLog.w(TAG, "listener progress failed", e)
        }
    }

    private fun service(): BhavishyaAccessibilityService? = BhavishyaAccessibilityService.getConnectedInstance(3_000L)

    // ---------- Bookkeeping ----------

    private fun record(run: Run, o: Outcome) {
        val stored = SkillStore.get(run.skill.id) ?: run.skill
        val steps = if (run.newFinds.isEmpty()) stored.steps
        else stored.steps.map { st -> run.newFinds[st.id]?.let { st.copy(find = it) } ?: st }
        SkillStore.saveRun(
            stored.copy(steps = steps, runs = stored.runs + 1, lastRunAt = o.startedAt, lastResult = (if (o.allOk) "✓ " else "⚠ ") + o.short())
        )
        val rows = JSONArray()
        o.rows.take(50).forEach { r ->
            rows.put(JSONObject().put("i", r.index).put("label", r.label).put("status", r.status.name).put("reason", r.reason))
        }
        SkillStore.log(
            JSONObject()
                .put("exec", o.execId).put("skill", o.skill.id).put("name", o.skill.name).put("source", o.source.name)
                .put("start", o.startedAt).put("ms", o.ms).put("planned", o.planned).put("ok", o.okCount)
                .put("cancelled", o.cancelled).put("healed", o.healed).put("allOk", o.allOk)
                .put("summary", o.short()).put("rows", rows)
        )
    }

    @Suppress("DEPRECATION")
    private fun acquireWake(context: Context): PowerManager.WakeLock? = try {
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE, "Bhavishya::Skill")
            .apply { acquire(WAKE_MS) }
    } catch (e: Exception) {
        XLog.w(TAG, "wake lock unavailable", e)
        null
    }

    private fun releaseWake(w: PowerManager.WakeLock?) {
        try {
            if (w?.isHeld == true) w.release()
        } catch (e: Exception) {
            XLog.w(TAG, "wake lock release failed", e)
        }
    }
}
