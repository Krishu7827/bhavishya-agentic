// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.utils

/** Small markdown subset for replies: headings, bullets, bold, italic, code and links. */
object MarkdownLite {
    enum class Style { BOLD, ITALIC, CODE }
    data class Span(val start: Int, val end: Int, val style: Style)
    class Result(val text: String, val spans: List<Span>)

    private val heading = Regex("^\\s{0,3}#{1,6}\\s+(.*)$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val inline = Regex(
        "`([^`\\n]+)`" +
            "|\\*\\*(?!\\s)(.+?)(?<!\\s)\\*\\*" +
            "|(?<![*\\w])\\*(?![\\s*])([^*\\n]+?)(?<![\\s*])\\*(?![*\\w])" +
            "|\\[([^\\]\\n]+)]\\((https?://[^)\\s]+)\\)"
    )

    fun parse(source: String): Result {
        val out = StringBuilder()
        val spans = mutableListOf<Span>()
        var fenced = false
        var first = true
        for (line in source.lines()) {
            if (line.trimStart().startsWith("```")) { fenced = !fenced; continue }
            if (!first) out.append('\n')
            first = false
            val start = out.length
            if (fenced) {
                out.append(line)
                spans.add(Span(start, out.length, Style.CODE))
                continue
            }
            val h = heading.find(line)
            val b = bullet.find(line)
            when {
                h != null -> {
                    appendInline(h.groupValues[1], out, spans)
                    spans.add(Span(start, out.length, Style.BOLD))
                }
                b != null -> {
                    out.append(b.groupValues[1]).append("•  ")
                    appendInline(b.groupValues[2], out, spans)
                }
                else -> appendInline(line, out, spans)
            }
        }
        return Result(out.toString(), spans)
    }

    fun plain(source: String): String = parse(source).text

    private fun appendInline(text: String, out: StringBuilder, spans: MutableList<Span>) {
        var last = 0
        for (m in inline.findAll(text)) {
            out.append(text, last, m.range.first)
            val start = out.length
            val g = m.groups
            when {
                g[1] != null -> { out.append(g[1]!!.value); spans.add(Span(start, out.length, Style.CODE)) }
                g[2] != null -> { appendInline(g[2]!!.value, out, spans); spans.add(Span(start, out.length, Style.BOLD)) }
                g[3] != null -> { appendInline(g[3]!!.value, out, spans); spans.add(Span(start, out.length, Style.ITALIC)) }
                else -> out.append(g[4]!!.value).append(" (").append(g[5]!!.value).append(')')
            }
            last = m.range.last + 1
        }
        out.append(text, last, text.length)
    }

    fun spanned(source: String): CharSequence {
        val r = parse(source)
        val s = android.text.SpannableString(r.text)
        r.spans.forEach {
            val what: Any = when (it.style) {
                Style.BOLD -> android.text.style.StyleSpan(android.graphics.Typeface.BOLD)
                Style.ITALIC -> android.text.style.StyleSpan(android.graphics.Typeface.ITALIC)
                Style.CODE -> android.text.style.TypefaceSpan("monospace")
            }
            s.setSpan(what, it.start, it.end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return s
    }
}
