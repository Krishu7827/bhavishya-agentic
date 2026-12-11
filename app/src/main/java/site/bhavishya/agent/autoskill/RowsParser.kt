// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.autoskill

/**
 * Turns pasted or typed data into rows for a skill's variables, on the phone and without AI:
 * one row per line, cells split by tab, `|`, `;` or `,`. A first line that names the variables is a
 * header and sets the column order. Returns null when the text does not fit this shape, so the
 * caller can ask AI once (voice like "Sharma 12, Gupta 8" or a register photo). Pure Kotlin.
 */
object RowsParser {
    private val SEPARATORS = listOf('\t', '|', ';', ',')
    const val MAX_ROWS = 300

    fun parse(text: String, vars: List<String>): List<Map<String, String>>? {
        if (vars.isEmpty()) return null
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()

        if (vars.size == 1) {
            // "Sharma, Gupta, Verma" on one line is a list too.
            val list = if (lines.size == 1 && lines[0].contains(',')) {
                lines[0].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            } else lines
            val body = if (isHeader(list.first(), null, vars)) list.drop(1) else list
            return body.take(MAX_ROWS).map { mapOf(vars[0] to it) }
        }

        for (sep in SEPARATORS) {
            val cells = lines.map { line -> line.split(sep).map { it.trim() } }
            val headerOrder = headerOrder(cells.first(), vars)
            val body = if (headerOrder != null) cells.drop(1) else cells
            if (body.isEmpty()) continue
            if (body.any { it.size != vars.size }) continue
            val order = headerOrder ?: vars
            return body.take(MAX_ROWS).map { row -> order.indices.associate { i -> order[i] to row[i] } }
        }
        return null
    }

    /** The variable order a header line gives, or null when the line is data. */
    private fun headerOrder(cells: List<String>, vars: List<String>): List<String>? {
        if (cells.size != vars.size) return null
        val named = cells.map { TextMatch.varName(it) }
        return if (named.toSet() == vars.toSet()) named else null
    }

    private fun isHeader(line: String, sep: Char?, vars: List<String>): Boolean =
        TextMatch.varName(if (sep == null) line else line.substringBefore(sep)) == vars[0]

    /** Rows back to editable text, in [vars] order, comma separated (commas inside a value become spaces). */
    fun toText(rows: List<Map<String, String>>, vars: List<String>): String =
        rows.joinToString("\n") { row -> vars.joinToString(", ") { (row[it] ?: "").replace(',', ' ') } }
}
