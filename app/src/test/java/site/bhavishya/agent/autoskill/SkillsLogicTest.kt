package site.bhavishya.agent.autoskill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class TextMatchTest {
    @Test fun `norm drops punctuation and case`() = assertEquals("punch in", TextMatch.norm("Punch-In!"))

    @Test fun `similar names match`() {
        assertTrue(TextMatch.similarity("SHARMA STORES", "Sharma Store") >= 0.85)
        assertTrue(TextMatch.similarity("Save", "Cancel") < 0.5)
        assertEquals(1.0, TextMatch.similarity("पंच इन", "पंच इन"), 0.0001)
    }

    @Test fun `risky buttons`() {
        assertTrue(TextMatch.looksRisky("Punch In"))
        assertTrue(TextMatch.looksRisky("Submit order"))
        assertTrue(TextMatch.looksRisky("Mark as delivered"))
        assertFalse(TextMatch.looksRisky("Settings"))
        assertFalse(TextMatch.looksRisky("Search"))
        assertFalse(TextMatch.looksRisky(null))
    }

    @Test fun `secret fields but not pincode or spinner`() {
        assertTrue(TextMatch.looksSecret("com.app:id/et_password"))
        assertTrue(TextMatch.looksSecret("otp_input"))
        assertTrue(TextMatch.looksSecret("et_pin"))
        assertTrue(TextMatch.looksSecret("upi_pin"))
        assertTrue(TextMatch.looksSecret(null, "Enter OTP"))
        assertFalse(TextMatch.looksSecret("com.app:id/pincode"))
        assertFalse(TextMatch.looksSecret("spinner_shop"))
        assertFalse(TextMatch.looksSecret(null, null))
    }

    @Test fun `variables`() {
        assertEquals(listOf("shop", "qty"), TextMatch.varsIn("{shop} {qty}"))
        assertEquals("12 pcs", TextMatch.fill("{qty} pcs", mapOf("qty" to "12")))
        assertEquals("{x}", TextMatch.fill("{x}", emptyMap()))
        assertEquals("shop_name", TextMatch.varName("Shop name"))
        assertEquals("v_123", TextMatch.varName("123"))
        assertEquals("value", TextMatch.varName(""))
    }

    @Test fun `codes are not success markers`() {
        assertTrue(TextMatch.looksLikeCode("482913"))
        assertFalse(TextMatch.looksLikeCode("Saved"))
    }
}

class RowsParserTest {
    private val vars = listOf("shop", "qty")

    @Test fun `comma rows`() {
        val rows = RowsParser.parse("Sharma Store, 12\nGupta Kirana, 8", vars)!!
        assertEquals(2, rows.size)
        assertEquals("Sharma Store", rows[0]["shop"])
        assertEquals("8", rows[1]["qty"])
    }

    @Test fun `header sets the order`() {
        val rows = RowsParser.parse("qty,shop\n5,Verma", vars)!!
        assertEquals(1, rows.size)
        assertEquals("Verma", rows[0]["shop"])
        assertEquals("5", rows[0]["qty"])
    }

    @Test fun `tab rows from a spreadsheet`() {
        val rows = RowsParser.parse("Sharma\t12\nGupta\t8", vars)!!
        assertEquals("Gupta", rows[1]["shop"])
    }

    @Test fun `free speech is left for AI`() = assertNull(RowsParser.parse("Sharma 12 Gupta 8", vars))

    @Test fun `single variable list on one line`() {
        val rows = RowsParser.parse("Sharma, Gupta, Verma", listOf("shop"))!!
        assertEquals(listOf("Sharma", "Gupta", "Verma"), rows.map { it["shop"] })
    }

    @Test fun `single variable with header`() {
        val rows = RowsParser.parse("shop\nA\nB", listOf("shop"))!!
        assertEquals(2, rows.size)
    }

    @Test fun `back to text`() =
        assertEquals("A, 1\nB, 2", RowsParser.toText(listOf(mapOf("shop" to "A", "qty" to "1"), mapOf("shop" to "B", "qty" to "2")), vars))
}

class LocatorScoreTest {
    private val want = Find(pkg = "app", id = "app:id/punch", text = "Punch In", cls = "android.widget.Button", x = 0.5f, y = 0.8f)

    private fun facts(id: String?, text: String?, x: Float = 0.5f, y: Float = 0.8f) =
        NodeFacts(id = id, text = text, desc = null, cls = "android.widget.Button", label = null, x = x, y = y, clickable = true, editable = false)

    @Test fun `same button moved is found`() {
        val s = LocatorScore.score(want, facts("app:id/punch", "Punch In", y = 0.3f), mustText = false, relaxed = false)
        assertTrue(s >= LocatorScore.MIN)
    }

    @Test fun `renamed id with same text is still found`() {
        val s = LocatorScore.score(want, facts("app:id/btn_punch_in", "Punch In"), mustText = false, relaxed = false)
        assertTrue(s >= LocatorScore.MIN)
    }

    @Test fun `different button in the same place is not`() {
        val s = LocatorScore.score(want, facts("app:id/cancel", "Cancel"), mustText = false, relaxed = true)
        assertTrue(s < LocatorScore.MIN_RELAXED)
    }

    @Test fun `variable text must match`() {
        val w = Find(text = "Sharma Store")
        assertEquals(0, LocatorScore.score(w, facts("app:id/name", "Gupta Kirana"), mustText = true, relaxed = false))
        assertTrue(LocatorScore.score(w, facts("app:id/name", "SHARMA STORES"), mustText = true, relaxed = false) >= LocatorScore.MIN_RELAXED)
    }

    @Test fun `a tie is refused on a risky step without a saved place`() {
        val w = Find(id = "app:id/save")
        val a = LocatorScore.Scored("a", 50, facts("app:id/save", null, 0.2f, 0.2f))
        val b = LocatorScore.Scored("b", 50, facts("app:id/save", null, 0.8f, 0.8f))
        assertNull(LocatorScore.best(listOf(a, b), w, LocatorScore.MIN, strict = true))
        assertNotNull(LocatorScore.best(listOf(a, b), w, LocatorScore.MIN, strict = false))
        val placed = w.copy(x = 0.79f, y = 0.81f)
        assertEquals("b", LocatorScore.best(listOf(a, b), placed, LocatorScore.MIN, strict = true)?.item)
    }
}

class TriggerTimeTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val fridayTen = ZonedDateTime.of(2026, 12, 11, 10, 0, 0, 0, zone)

    @Test fun `later today`() {
        val next = TriggerTime.next(SkillTrigger(11, 30), fridayTen)!!
        assertEquals(11, next.dayOfMonth)
        assertEquals(11, next.hour)
    }

    @Test fun `tomorrow when the time passed`() = assertEquals(12, TriggerTime.next(SkillTrigger(9, 0), fridayTen)!!.dayOfMonth)

    @Test fun `weekdays skip the weekend`() {
        val next = TriggerTime.next(SkillTrigger(9, 0, SkillTrigger.REPEAT_WEEKDAYS), fridayTen)!!
        assertEquals(DayOfWeek.MONDAY, next.dayOfWeek)
    }

    @Test fun `off means none`() = assertNull(TriggerTime.next(SkillTrigger(9, 0, enabled = false), fridayTen))
}

class SkillVoiceTest {
    private val punch = TaughtSkill(id = "a", name = "Punch in", appPkg = "x", appLabel = "X", steps = emptyList(), voice = listOf("attendance laga do"))
    private val delivery = TaughtSkill(id = "b", name = "Delivery entry", appPkg = "y", appLabel = "Y", steps = emptyList())
    private val all = listOf(punch, delivery)

    @Test fun `run word starts it`() = assertEquals("a", SkillVoice.matchIn("punch in chalao", all)?.skill?.id)
    @Test fun `exact name starts it`() = assertEquals("a", SkillVoice.matchIn("Punch in", all)?.skill?.id)
    @Test fun `own phrase starts it`() = assertEquals("a", SkillVoice.matchIn("attendance laga do", all)?.skill?.id)
    @Test fun `question does not`() = assertNull(SkillVoice.matchIn("punch in kab karna hai?", all))
    @Test fun `talking about it does not`() = assertNull(SkillVoice.matchIn("mujhe punch in ke baare me batao", all))

    @Test fun `data after the phrase`() {
        val m = SkillVoice.matchIn("delivery entry: Sharma 12, Gupta 8 chalao", all)!!
        assertEquals("b", m.skill.id)
        assertEquals("Sharma 12, Gupta 8", m.rest)
    }
}

class TaughtSkillTest {
    @Test fun `variables come from typed values and tapped names`() {
        val s = TaughtSkill(
            id = "x", name = "n", appPkg = "p", appLabel = "P",
            steps = listOf(
                SkillStep("s1", StepAction.OPEN_APP, Find(pkg = "p")),
                SkillStep("s2", StepAction.TAP, Find(text = "{shop}")),
                SkillStep("s3", StepAction.SET_TEXT, Find(id = "q"), value = "{qty}"),
                SkillStep("s4", StepAction.TAP, Find(text = "Save"), risk = true),
            ),
        )
        assertEquals(listOf("shop", "qty"), s.vars)
        assertTrue(s.hasRisk)
    }
}
