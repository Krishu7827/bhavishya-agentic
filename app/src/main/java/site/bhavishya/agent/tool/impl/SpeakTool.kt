package site.bhavishya.agent.tool.impl

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject
import site.bhavishya.agent.BhavishyaApplication
import site.bhavishya.agent.R
import site.bhavishya.agent.tool.BaseTool
import site.bhavishya.agent.tool.ToolParameter
import site.bhavishya.agent.tool.ToolResult
import site.bhavishya.agent.voice.TaskSpeech
import site.bhavishya.agent.utils.XLog

class SpeakTool : BaseTool() {
    override fun getName() = "speak"
    override fun getDisplayName() = BhavishyaApplication.instance.getString(R.string.tool_name_speak)
    override fun getDescriptionEN() =
        "Generate and play synthesized speech for the user's requested words, including voice messages/notes. " +
        "Call speak(text) only when ready to speak: synthesis starts now and cloud audio plays incrementally through the phone speaker. " +
        "Waits for actual playback completion. Android phone TTS is engine-controlled and its tool audio is buffered, not cloud streaming. " +
        "Exact text only, 1-6000 characters, maximum 32 MiB cloud audio. No prepare/play IDs or automatic replay on failure. " +
        "Automatic task narration stays silent after this call, including between tool calls and the final reply. " +
        "You decide app actions and timing from the user's request and current screen using existing tools; this tool does not operate a recorder or send anything. " +
        "Speaker playback does not prove microphone capture or delivery: routing, echo cancellation and app restrictions can prevent capture. " +
        "Verify the actual outcome; never claim a recording or message was sent from playback success alone."
    override fun getDescriptionCN() = getDescriptionEN()
    override fun getParameters() = listOf(
        ToolParameter("text", "string", "Exact words to speak now. No spoken status narration.", true),
    )

    override fun execute(params: Map<String, Any>): ToolResult {
        XLog.i("SpeakTool", "execute: chars=${(params["text"] as? String)?.length}")
        return try {
            require(params.keys.all { it == "text" }) { "speak accepts text only; prepare/play/release and audio_id are no longer supported." }
            val text = params["text"] as? String ?: throw IllegalArgumentException("text must be a string")
            val playback = TaskSpeech.speak(text)
            val data = JSONObject().put("status", "playback_completed").put("playback_completed", true)
                .put("provider", playback.provider).put("streaming", playback.streaming)
            ToolResult.success(data.put("recording_verified", false).put("delivery_verified", false).toString())
        } catch (e: InterruptedException) {
            XLog.i("SpeakTool", "cancelled")
            throw e
        } catch (e: Exception) {
            XLog.e("SpeakTool", "failed", e)
            val message = BhavishyaApplication.instance.getString(R.string.speak_tool_failed, e.message ?: e.javaClass.simpleName)
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(BhavishyaApplication.instance, message, Toast.LENGTH_LONG).show()
            }
            ToolResult.error(message)
        }
    }
}
