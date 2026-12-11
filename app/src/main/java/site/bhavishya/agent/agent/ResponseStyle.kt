package site.bhavishya.agent.agent

/** Per-request presentation, independent of recognition language and TTS playback state. */
enum class ResponseStyle {
    TEXT,
    SPOKEN;

    fun promptSection(): String = "\n\n## Response style for this turn\n" + when (this) {
        TEXT -> "Write for reading in chat. Use paragraphs, headings, bullets, tables or code when useful. " +
            "Do not inherit spoken-only formatting from earlier turns."
        SPOKEN -> "The user is speaking with you and your reply will be read aloud. " +
            "Respond naturally in conversational sentences and paragraphs, not a written report. " +
            "Unless explicitly requested or required by the content, avoid Markdown headings, bullet lists, " +
            "numbered lists and tables; connect ideas with natural spoken transitions instead. " +
            "Keep all information, steps and examples needed to answer the request. When asked for detail, " +
            "give full detail; do not impose a sentence/word limit or replace the answer with a short summary. " +
            "Honor explicit requests for lists, code, tables, exact wording or another language. " +
            "Keep warmth and appropriate emotional expression through natural wording and punctuation; " +
            "existing expressive cues may still be used when appropriate. Do not generate SSML or stage directions. " +
            "Apply this style to user-facing answers, finish summaries and clarification questions, " +
            "not tool schemas or content the user asks you to compose for someone else. " +
            "This changes presentation only, not tool use, factual accuracy or permission/consent requirements."
    }
}
