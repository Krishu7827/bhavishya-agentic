// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

import java.time.DayOfWeek
import java.time.ZonedDateTime

/** When a skill's reminder fires next. Pure (java.time), unit-tested. */
object TriggerTime {

    /** The first time strictly after [now] that matches [trigger]; null when it is switched off. */
    fun next(trigger: SkillTrigger, now: ZonedDateTime): ZonedDateTime? {
        if (!trigger.enabled) return null
        if (trigger.hour !in 0..23 || trigger.minute !in 0..59) return null
        var at = now.toLocalDate().atTime(trigger.hour, trigger.minute).atZone(now.zone)
        if (!at.isAfter(now)) at = at.plusDays(1)
        if (trigger.repeat == SkillTrigger.REPEAT_WEEKDAYS) {
            while (at.dayOfWeek == DayOfWeek.SATURDAY || at.dayOfWeek == DayOfWeek.SUNDAY) at = at.plusDays(1)
        }
        return at
    }
}
