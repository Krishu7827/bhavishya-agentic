// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.agent

import site.bhavishya.agent.utils.XLog
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Words the user says to Momo while a task runs ("nahi, Rahul Sharma wala").
 * The agent loop drains this before every step and adds each line as a user instruction.
 * The only change to the agent flow for Momo v2.
 */
object SteeringQueue {
    private const val TAG = "SteeringQueue"
    private val queue = ConcurrentLinkedQueue<String>()

    fun offer(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        queue.add(t)
        XLog.i(TAG, "offer: '$t' (pending=${queue.size})")
    }

    fun drain(): List<String> {
        val out = ArrayList<String>()
        while (true) out.add(queue.poll() ?: break)
        if (out.isNotEmpty()) XLog.i(TAG, "drain: ${out.size} line(s)")
        return out
    }

    fun clear() {
        if (queue.isNotEmpty()) XLog.d(TAG, "clear: dropped ${queue.size} stale line(s)")
        queue.clear()
    }

    /** The prompt line the model sees. */
    fun asInstruction(text: String): String =
        "[The user just said this while you were working — follow it from now on, it overrides earlier instructions where they conflict]: $text"
}
