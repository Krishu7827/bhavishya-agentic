// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.agent

/**
 * Stops two false endings: saying a phone action was done when no tool ran for it (the model
 * copies earlier replies from the chat history), and forgetting to share an image it just made.
 * Each is pushed back to the model once; a repeated unsupported claim is replaced by the truth.
 */
internal class ActionClaimGuard(request: String) {

    // "Spotify Channa Mereya song" has no verb but is still a request to play.
    private val wantsAction = device.containsMatchIn(request) &&
        (imperative.containsMatchIn(request) || media.containsMatchIn(request))
    private val wantsShare = share.containsMatchIn(request)
    private var acted = false
    private var scheduled = false
    private var madeImage = false
    private var shareTried = false
    private var corrected = false
    private var remindedShare = false
    private val wantsResearch = needsCurrentInfo(request)
    private var searched = false
    private var remindedSearch = false
    private var remindedNarration = false
    private var remindedLogin = false

    fun record(toolName: String, success: Boolean) {
        if (toolName == "web_search") searched = true
        if (success && toolName == "schedule_task") scheduled = true
        else if (success && toolName !in lookOnly) acted = true
        if (toolName == "meta_ai_image" && success) madeImage = true
        if (toolName in sharing) shareTried = true
    }

    /** A message to send back to the model instead of accepting [reply] as the end, or null. */
    fun objection(reply: String): String? {
        // Q180/Q189: session log — "Main aapke login ya OTP fill nahi kar sakta, security policy" five times in a row.
        if (!remindedLogin && loginRefusal.containsMatchIn(reply)) {
            remindedLogin = true
            return "[System Guard] The user asked you to log in to their OWN account for their own task, and they allow it " +
                "(Rule 4). Use their phone number from \"The user's own details\" (missing → ask_user once, then " +
                "save_my_detail), tap Get OTP / Send code, call read_otp, type the code. Only an account password or card " +
                "number is left to the user. Do it now."
        }
        // Q177: a request to act answered with "मैं समझा! आप चाहते हैं कि…" and no tool.
        if (!remindedNarration && !acted && narration.containsMatchIn(reply)) {
            remindedNarration = true
            return "[System Guard] Don't restate or acknowledge the request. If it asks you to do something, call the tool " +
                "that does it now. If it is a rule for the future, call remember_rule and finish with one short line."
        }
        if (needsSearch(reply)) {
            remindedSearch = true
            return "[System Guard] You have live internet access: call web_search now with a specific query (for " +
                "\"search that\" use the question asked earlier in the chat) and answer from its result. Do not " +
                "refuse, do not answer from memory, and do not just open an app."
        }
        if (wantsShare && madeImage && !shareTried && !remindedShare) {
            remindedShare = true
            return "[System Guard] The image is made but not shared yet, and the user asked for it to be shared. " +
                "Call whatsapp_share now with the saved image_path (to_status=true for status)."
        }
        if (unsupported(reply) && !corrected) {
            corrected = true
            return "[System Guard] No tool that does this has run in this task, so nothing happened. " +
                "Earlier replies in the chat are not proof. Call the right tool now (phone_action, play_media, " +
                "whatsapp_share, or the screen tools), or say plainly that it was not done."
        }
        return null
    }

    /** True when [reply] would end a current-information request, or refuse one, without searching. */
    fun needsSearch(reply: String) = !searched && !remindedSearch && (wantsResearch || noInternet.containsMatchIn(reply))

    /** True when the reply still claims something nothing here did. */
    fun unsupported(reply: String) = wantsAction && !acted && claim.containsMatchIn(reply) &&
        // Scheduling something proves only a reply about later, not "it is on now".
        !(scheduled && later.containsMatchIn(reply))

    companion object {
        const val NOT_DONE = "Yeh kaam hua nahi. Dobara seedha bolo, jaise \"torch on karo\"."

        private val lookOnly = setOf(
            "web_search", "get_screen_info", "take_screenshot", "find_node_info", "get_device_info", "get_installed_apps",
            "get_notifications", "list_scheduled_tasks", "ask_user", "finish", "wait"
        )
        private val narration = Regex(
            "^\\s*(मैं समझा|मैं समझ गया|main samajh? ?gaya|main samjha|samajh gaya|i understand|understood|got it)",
            RegexOption.IGNORE_CASE,
        )
        private val loginRefusal = Regex(
            "(login|log in|sign in|otp|लॉगिन|ओटीपी).{0,80}(nahi kar sakta|nahin kar sakta|नहीं कर सकता|can't|cannot|not able)|" +
                "security policy|सुरक्षा नीति",
            RegexOption.IGNORE_CASE,
        )
        private val sharing = setOf("whatsapp_share", "send_message", "send_file", "share_file", "tap", "tap_node", "find_and_tap")
        private val imperative = Regex(
            "\\b(kar ?do|karo|kardo|kro|krdo|kar de|kar dena|bhej ?do|bhejo|send|share|lagao|laga do|chalao|chala do|" +
                "play|bajao|baja do|le lo|selfie lo|photo lo|khicho|take|open|kholo|turn (on|off)|switch (on|off)|set|banao|bnao|dal ?do|call)\\b|" +
                "कर दो|करो|भेजो|भेज दो|लगाओ|लगा दो|चलाओ|खोलो",
            RegexOption.IGNORE_CASE
        )
        private val device = Regex(
            "selfie|camera|bluetooth|सेल्फी|torch|flash|wifi|wi-fi|bluetooth|volume|awaz|aawaz|alarm|timer|theme|dark|mode|setting|whatsapp|message|" +
                "msg|call|gaana|gana|gane|song|music|video|youtube|spotify|app|photo|image|poster|status|calendar|phone|" +
                "टॉर्च|वाईफाई|आवाज|अलार्म|टाइमर|फ़ोन|फोन|मैसेज|गाना|फोटो",
            RegexOption.IGNORE_CASE
        )
        private val media = Regex(
            "spotify|youtube|yt ?music|jio ?saavn|wynk|\\b(gaana|gana|gane|gaane|song|songs)\\b|गाना|गाने",
            RegexOption.IGNORE_CASE
        )
        private val research = Regex(
            "\\b(news|headlines?|khabar|samachar|research|google (search|kar\\w*|kro|pe|par)|search google)\\b|" +
                "न्यूज़|न्यूज|खबर|समाचार|रिसर्च|गूगल (सर्च|पर|पे)",
            RegexOption.IGNORE_CASE
        )
        private val topic = Regex("\\b(score|mausam|weather|bhav|price|election)\\b|मौसम|भाव|स्कोर", RegexOption.IGNORE_CASE)
        private val asking = Regex("\\b(aaj|abhi|today|latest|current|kya|kitn\\w*|batao|what)\\b|आज|अभी|क्या|कितन|बताओ", RegexOption.IGNORE_CASE)
        /** Requests that name an app or a phone job are not web research. */
        private val ownApp = Regex(
            "youtube|instagram|whatsapp|twitter|spotify|play ?store|amazon|flipkart|blinkit|contact|notification|" +
                "clipboard|message|uber|rapido|\\bapp\\b|alarm|schedul|\\broz\\b|daily|bhej|\\bsend\\b|monitor|भेज",
            RegexOption.IGNORE_CASE
        )
        private val noInternet = Regex(
            "(news|internet|browsing|websites?|real-?time)[^.\\n]{0,80}(access|tool)\\b[^.\\n]{0,30}(nahi\\b|nahin\\b)|" +
                "(cannot|can't|unable to) (access|browse)[^.\\n]{0,40}(news|internet|web|real-?time)|" +
                "(इंटरनेट|न्यूज़|खबर)[^।\\n]{0,40}(access|एक्सेस)[^।\\n]{0,30}नहीं",
            RegexOption.IGNORE_CASE
        )

        private fun needsCurrentInfo(request: String) = !ownApp.containsMatchIn(request) &&
            (research.containsMatchIn(request) || topic.containsMatchIn(request) && asking.containsMatchIn(request))

        private val later = Regex("schedul|baad|later|minute|min\\b|daily|roz|kal|बाद|मिनट|रोज़|रोज", RegexOption.IGNORE_CASE)
        private val share = Regex("\\b(bhej\\w*|send|share|status)\\b|भेज|शेयर|स्टेटस", RegexOption.IGNORE_CASE)
        private val claim = Regex(
            "\\b(kar di(ya|ye)?|le li|ho ga(ya|yi|ye)|ho raha hai|baj (raha|rahi) hai|chal (raha|rahi) hai|now playing|bhej di(ya)?|laga di(ya)?|chala di(ya)?|turned (on|off)|" +
                "enabled|disabled|successfully|(is|has been) (on|off|sent|set|playing|opened))\\b|" +
                "कर दिया|हो गया|भेज दिया|लगा दिया|बज रहा|चल रहा",
            RegexOption.IGNORE_CASE
        )
    }
}
