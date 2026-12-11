// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import site.bhavishya.agent.R
import site.bhavishya.agent.autoskill.ui.SkillsActivity
import site.bhavishya.agent.service.BhavishyaAccessibilityService
import site.bhavishya.agent.utils.XLog

/**
 * Teach mode: the user does the work once in the real app; this turns their taps and typing into
 * skill steps. Taps on Bhavishya itself, the keyboard, the status bar and the home screen are not
 * recorded. Passwords, PINs and OTPs are never stored: such a field becomes a "you type this" step.
 * Scrolling is not recorded (a run scrolls by itself to find things). Events arrive on the main
 * thread; work here stays small.
 */
object SkillRecorder {
    private const val TAG = "SkillRecorder"
    private const val DOUBLE_EVENT_MS = 400L

    @Volatile
    var active = false
        private set

    private var name = ""
    private var appPkg = ""
    private var appLabel = ""
    private val steps = ArrayList<SkillStep>()
    private var launchers = emptySet<String>()
    private var keyboards = emptySet<String>()
    private var lastFront = ""
    private var lastClickKey = ""
    private var lastClickAt = 0L
    private var textsBeforeLastTap: Set<String> = emptySet()
    private var lastTapAt = 0L
    private var nextId = 1

    private fun t(id: Int, vararg args: Any) = SkillNotices.t(id, *args)

    /** Starts teaching on [pkg]. Returns null when started, or a reason for the user. */
    fun start(context: Context, skillName: String, pkg: String, label: String): String? {
        XLog.i(TAG, "start '$skillName' on $pkg")
        val svc = BhavishyaAccessibilityService.getInstance() ?: return t(R.string.sk_err_a11y)
        if (SkillRunner.isRunning) return t(R.string.sk_err_busy)
        if (runCatching { site.bhavishya.agent.BhavishyaApplication.appViewModelInstance.isTaskRunning() }.getOrDefault(false)) {
            return t(R.string.sk_err_task_running)
        }
        synchronized(this) {
            name = skillName.trim().ifEmpty { label }
            appPkg = pkg
            appLabel = label
            steps.clear()
            nextId = 1
            steps.add(SkillStep(id = newId(), action = StepAction.OPEN_APP, find = Find(pkg = pkg)))
            launchers = SkillLaunch.launchers(context)
            keyboards = SkillLaunch.keyboards(context)
            lastFront = ""
            lastClickKey = ""
            textsBeforeLastTap = emptySet()
            lastTapAt = 0L
            active = true
        }
        SkillPill.show(
            svc, t(R.string.sk_rec_pill),
            SkillPill.Button(t(R.string.sk_rec_done), true) { stop(svc, save = true) },
            SkillPill.Button(t(R.string.common_cancel), false) { stop(svc, save = false) },
        )
        SkillNotices.recording(name)
        if (!SkillLaunch.openClean(svc, pkg)) {
            stop(svc, save = false)
            return t(R.string.sk_err_open)
        }
        return null
    }

    /** From BhavishyaAccessibilityService.onAccessibilityEvent. */
    @JvmStatic
    fun onEvent(svc: BhavishyaAccessibilityService, e: AccessibilityEvent?) {
        if (!active || e == null) return
        try {
            handle(svc, e)
        } catch (err: Throwable) {
            XLog.w(TAG, "event ${e.eventType} not recorded", err)
        }
    }

    @Synchronized
    private fun handle(svc: BhavishyaAccessibilityService, e: AccessibilityEvent) {
        if (!active) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == svc.packageName || pkg == "com.android.systemui" || pkg in keyboards) return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg == lastFront) return
                val prev = lastFront
                lastFront = pkg
                // The user went home and opened another app: that is an "open app" step.
                val lastPkg = steps.lastOrNull { it.find?.pkg != null }?.find?.pkg
                if (pkg !in launchers && prev in launchers && pkg != lastPkg && SkillLaunch.isInstalled(svc, pkg)) {
                    add(SkillStep(id = newId(), action = StepAction.OPEN_APP, find = Find(pkg = pkg)))
                    XLog.i(TAG, "step: open $pkg")
                }
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> {
                if (pkg in launchers) return
                val src = e.source
                val find = if (src != null) describe(svc, src) else Find(
                    pkg = pkg,
                    text = e.text.joinToString(" ").trim().takeIf { it.isNotEmpty() }?.take(80),
                    cls = e.className?.toString(),
                )
                if (find.editable) return // focusing a field; the typing is recorded
                if (!find.hasIdentity && find.x < 0f) return
                val key = "${find.id}|${find.shown}|${find.x}|${find.y}"
                val now = SystemClock.elapsedRealtime()
                if (key == lastClickKey && now - lastClickAt < DOUBLE_EVENT_MS) return
                lastClickKey = key
                lastClickAt = now
                textsBeforeLastTap = NodeFinder.screenTexts(svc)
                lastTapAt = now
                val long = e.eventType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
                add(
                    SkillStep(
                        id = newId(),
                        action = if (long) StepAction.LONG_TAP else StepAction.TAP,
                        find = find,
                        risk = TextMatch.looksRisky(find.shown),
                    )
                )
                XLog.i(TAG, "step: ${if (long) "long tap" else "tap"} '${find.shown ?: find.id}' risk=${TextMatch.looksRisky(find.shown)}")
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val src = e.source ?: return
                if (!src.isEditable) return
                val find = describe(svc, src).copy(text = null)
                val hint = if (android.os.Build.VERSION.SDK_INT >= 26) src.hintText?.toString() else null
                val secret = e.isPassword || src.isPassword || TextMatch.looksSecret(find.id, hint, find.desc)
                val key = fieldKey(find)
                val last = steps.lastOrNull()
                if (secret) {
                    if (last != null && last.action == StepAction.WAIT_USER && fieldKey(last.find) == key) return
                    if (last != null && last.action == StepAction.SET_TEXT && fieldKey(last.find) == key) steps.removeAt(steps.lastIndex)
                    add(SkillStep(id = newId(), action = StepAction.WAIT_USER, find = find, note = t(R.string.sk_note_secret)))
                    XLog.i(TAG, "step: secret field → user types it (value not stored)")
                    return
                }
                val value = (src.text ?: e.text.joinToString("")).toString()
                if (last != null && last.action == StepAction.SET_TEXT && fieldKey(last.find) == key) {
                    steps[steps.lastIndex] = last.copy(value = value)
                } else {
                    add(SkillStep(id = newId(), action = StepAction.SET_TEXT, find = find, value = value))
                    XLog.i(TAG, "step: type into '${find.label ?: find.id}'")
                }
            }
        }
    }

    /** Ends teaching. With [save], the draft is stored and opened for review. */
    fun stop(svc: BhavishyaAccessibilityService, save: Boolean) {
        var draft: TaughtSkill? = null
        synchronized(this) {
            if (!active) return
            active = false
            if (save) draft = buildDraft(svc)
            steps.clear()
        }
        val made: TaughtSkill? = draft
        SkillPill.hide()
        SkillNotices.clearRecording()
        XLog.i(TAG, "stop save=$save steps=${made?.steps?.size}")
        if (!save) return
        if (made == null) {
            SkillNotices.toast(t(R.string.sk_rec_nothing))
            svc.startActivity(SkillsActivity.listIntent(svc))
            return
        }
        val saved = SkillStore.save(made)
        svc.startActivity(SkillsActivity.editIntent(svc, saved.id, fresh = true))
    }

    /** Called when the notification's "Done" is tapped. */
    fun stopFromNotification() {
        val svc = BhavishyaAccessibilityService.getInstance()
        if (svc == null) {
            active = false
            SkillPill.hide()
            SkillNotices.clearRecording()
            return
        }
        stop(svc, save = true)
    }

    private fun buildDraft(svc: BhavishyaAccessibilityService): TaughtSkill? {
        val list = steps.toList()
        if (list.none { it.action != StepAction.OPEN_APP }) return null
        // What appeared after the last tap is a good "it worked" check ("Punched in", "Saved").
        val after = if (lastTapAt > 0) NodeFinder.screenTexts(svc) else emptySet()
        val toasts = if (lastTapAt > 0) ScreenSignal.toastsSince(lastTapAt) else emptyList()
        // Not a tapped label or a typed value: those change per entry and would "verify" anything.
        val labels = (list.mapNotNull { it.find?.shown } + list.mapNotNull { it.value }).map { TextMatch.norm(it) }.toSet()
        val markers = (toasts + (after - textsBeforeLastTap))
            .map { it.trim() }
            .filter { it.length in 3..40 && it.any(Char::isLetter) && !TextMatch.looksLikeCode(it) && TextMatch.norm(it) !in labels }
            .distinct()
            .take(3)
        val now = System.currentTimeMillis()
        return TaughtSkill(
            id = SkillStore.newId(),
            name = name,
            appPkg = appPkg,
            appLabel = appLabel,
            steps = list,
            success = markers,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun add(step: SkillStep) {
        steps.add(step)
        SkillPill.update(t(R.string.sk_rec_pill_n, steps.size - 1))
    }

    private fun newId(): String = "s${nextId++}"

    private fun fieldKey(f: Find?): String = if (f == null) "" else "${f.pkg}|${f.id ?: ""}|${f.label ?: ""}|${f.desc ?: ""}"

    /** How to find [n] again: id, text, description, inner text, class, place. */
    private fun describe(svc: BhavishyaAccessibilityService, n: AccessibilityNodeInfo): Find {
        val r = android.graphics.Rect()
        n.getBoundsInScreen(r)
        val dm = svc.resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(1).toFloat()
        val h = dm.heightPixels.coerceAtLeast(1).toFloat()
        val editable = n.isEditable
        val text = if (editable) null else n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
        val desc = n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
        val hint = if (android.os.Build.VERSION.SDK_INT >= 26) n.hintText?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.take(80) else null
        return Find(
            pkg = n.packageName?.toString(),
            id = n.viewIdResourceName,
            text = text,
            desc = desc,
            cls = n.className?.toString(),
            label = if (editable) hint else if (text == null && desc == null) NodeFinder.innerText(n) else null,
            x = if (r.isEmpty) -1f else r.exactCenterX() / w,
            y = if (r.isEmpty) -1f else r.exactCenterY() / h,
            editable = editable,
        )
    }
}
