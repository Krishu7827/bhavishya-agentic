// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.shake

import kotlin.math.sqrt

/**
 * Finds a quick there-and-back flick. Gravity is filtered out, so the same light movement works
 * however the phone is held, and only swings that reverse direction count: lifting, putting down
 * or turning the phone pushes mostly one way and back once. Three such swings make a shake. After
 * one, the phone has to settle before the next counts. No allocations per sample.
 */
class ShakeDetector(var threshold: Float = DEFAULT_THRESHOLD) {

    companion object {
        /** Acceleration of the hand movement alone, in m/s². */
        const val DEFAULT_THRESHOLD = 6f
        const val MIN_THRESHOLD = 5f
        const val MAX_THRESHOLD = 14f
        private const val GRAVITY_SECONDS = 0.3f
        private const val WARM_UP_MS = 200L
        private const val MIN_SWING_GAP_MS = 60L
        private const val MAX_SWING_GAP_MS = 400L
        private const val WINDOW_MS = 700L
        private const val COOLDOWN_MS = 1_000L
        private const val SETTLE_MS = 300L
        /** Cosine between two swings below which the movement counts as reversed. */
        private const val REVERSED = -0.4f
    }

    private var gx = 0f
    private var gy = 0f
    private var gz = 0f
    private var startedAt = -1L
    private var lastSampleAt = 0L

    private var dx = 0f
    private var dy = 0f
    private var dz = 0f
    private var swings = 0
    private var swingAt = 0L
    private var previousSwingAt = 0L

    private var settling = false
    private var lockedUntil = 0L
    private var lastStrongAt = 0L

    fun reset() {
        startedAt = -1L
        swings = 0
    }

    /** @return true when this sample completes a shake. */
    fun onSample(x: Float, y: Float, z: Float, timeMs: Long): Boolean {
        if (startedAt < 0) {
            gx = x; gy = y; gz = z
            startedAt = timeMs
            lastSampleAt = timeMs
            return false
        }
        val seconds = (timeMs - lastSampleAt).coerceIn(1L, 100L) / 1000f
        lastSampleAt = timeMs
        val keep = seconds / (GRAVITY_SECONDS + seconds)
        gx += keep * (x - gx); gy += keep * (y - gy); gz += keep * (z - gz)
        if (timeMs - startedAt < WARM_UP_MS) return false

        val lx = x - gx
        val ly = y - gy
        val lz = z - gz
        val squared = lx * lx + ly * ly + lz * lz
        if (squared <= threshold * threshold) return false
        val quietFor = timeMs - lastStrongAt
        lastStrongAt = timeMs
        if (settling) {
            if (timeMs < lockedUntil || quietFor < SETTLE_MS) return false
            settling = false
        }

        val size = sqrt(squared)
        val ux = lx / size
        val uy = ly / size
        val uz = lz / size
        if (swings == 0 || timeMs - swingAt > MAX_SWING_GAP_MS) {
            swings = 1
            previousSwingAt = timeMs
        } else {
            if (ux * dx + uy * dy + uz * dz > REVERSED) return false
            if (timeMs - swingAt < MIN_SWING_GAP_MS) return false
            // Too slow overall: let the newest two swings start a fresh count.
            if (swings >= 2 && timeMs - previousSwingAt > WINDOW_MS) swings = 1
            swings++
            if (swings == 2) previousSwingAt = swingAt
        }
        dx = ux; dy = uy; dz = uz
        swingAt = timeMs
        if (swings < 3) return false
        swings = 0
        settling = true
        lockedUntil = timeMs + COOLDOWN_MS
        return true
    }
}
