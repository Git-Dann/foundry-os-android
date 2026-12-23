package uk.co.gitwork.foundry.os.speech

import uk.co.gitwork.foundry.core.model.capture.CaptureMode

/** Something the phone does itself, with no connection and nothing sent anywhere. */
sealed interface Command {
    data class Record(val mode: CaptureMode) : Command
    data object StopRecording : Command
    data object Bookmark : Command
    data class OpenApp(val name: String) : Command
    data class Timer(val seconds: Int) : Command
    data class Alarm(val hour: Int, val minute: Int) : Command

    companion object {
        /**
         * Reads a command, or null when it is a question for Foundry. Strict on purpose: only a
         * whole sentence that is plainly one of these counts, so "record a decision for Acme" or
         * "open the Acme proposal" still goes to Foundry ([OpenApp] is only acted on if the app exists).
         */
        fun parse(said: String): Command? {
            val s = said.lowercase().replace('-', ' ').replace(Regex("[^a-z0-9:. ]"), "").replace(Regex("\\.(?!\\d)"), "").replace(Regex("\\s+"), " ").trim()
                .replace(Regex("^(hey |ok |okay )?(foundry )?(please |can you |could you )*"), "").removeSuffix(" please").trim()
            if (Regex("(stop|end|finish)( the| this)? (recording|meeting)|stop").matches(s)) return StopRecording
            if (Regex("(add a |add )?bookmark( this| that| it)?").matches(s)) return Bookmark
            Regex("(?:start |begin )?(?:recording|record)(?: (?:a|an|this|the|my))?(?: new)?(?: (.+))?").matchEntire(s)?.let { m ->
                val what = m.groupValues[1]
                return if (what.isEmpty()) Record(CaptureMode.VOICE_NOTE) else MODES[what]?.let(::Record)
            }
            Regex("(?:take|start|make) (?:a |an |new )*(.+)").matchEntire(s)?.let { m -> if (m.groupValues[1] in STARTABLE) return Record(MODES.getValue(m.groupValues[1])) }
            Regex("(?:set |start )?(?:a |an )?timer (?:for |of )?(.+)|(?:set |start )?(?:a |an )?(.+?) timer").matchEntire(s)?.let { m ->
                duration(m.groupValues[1].ifEmpty { m.groupValues[2] })?.let { return Timer(it) }
            }
            Regex("(?:set (?:an |my )?alarm (?:for |at )?|wake me (?:up )?(?:at )?)(.+)").matchEntire(s)?.let { m -> time(m.groupValues[1])?.let { return it } }
            Regex("(?:open|launch) (?:the |my )?(.+?)(?: app)?").matchEntire(s)?.let { return OpenApp(it.groupValues[1]) }
            return null
        }

        private val MODES = mapOf(
            "meeting" to CaptureMode.MEETING, "call" to CaptureMode.MEETING, "conversation" to CaptureMode.MEETING,
            "interview" to CaptureMode.INTERVIEW, "voice note" to CaptureMode.VOICE_NOTE, "note" to CaptureMode.VOICE_NOTE,
            "brain dump" to CaptureMode.BRAIN_DUMP, "idea" to CaptureMode.PRODUCT_IDEA, "product idea" to CaptureMode.PRODUCT_IDEA,
            "journal" to CaptureMode.JOURNAL, "journal entry" to CaptureMode.JOURNAL,
        )
        private val STARTABLE = setOf("voice note", "note", "brain dump")

        private val UNITS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen",
            "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
        private val TENS = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50)

        private fun number(s: String): Int? = when {
            s == "a" || s == "an" -> 1
            s.toIntOrNull() != null -> s.toInt()
            s in UNITS -> UNITS.indexOf(s)
            s in TENS -> TENS[s]
            else -> s.split(' ', '-').takeIf { it.size == 2 }?.let { (t, u) -> TENS[t]?.let { n -> UNITS.indexOf(u).takeIf { it in 1..9 }?.plus(n) } }
        }

        private fun duration(s: String): Int? {
            if (s == "half an hour") return 1800
            var total = 0
            for (part in s.split(" and ")) {
                if (part == "a half" && total > 0) { total += if (total % 3600 == 0) 1800 else 30; continue }
                val m = Regex("(.+?) ?(hour|minute|min|second|sec)s?").matchEntire(part.trim()) ?: return null
                val n = number(m.groupValues[1]) ?: return null
                total += n * when (m.groupValues[2]) { "hour" -> 3600; "minute", "min" -> 60; else -> 1 }
            }
            return total.takeIf { it in 1..86_400 }
        }

        private fun time(s: String): Alarm? {
            // "7:30", "7.30 am", "seven thirty", "7 pm", "half past six"
            Regex("half past (.+?)( ?am| ?pm)?").matchEntire(s)?.let { m -> return alarm(number(m.groupValues[1]), 30, m.groupValues[2]) }
            Regex("(\\d{1,2})[:.](\\d{2})( ?am| ?pm)?").matchEntire(s)?.let { m -> return alarm(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3]) }
            Regex("(.+?)(?: oclock)?( ?am| ?pm)?").matchEntire(s)?.let { m ->
                val words = m.groupValues[1].split(' ')
                val hour = number(words[0])
                val minute = if (words.size == 1) 0 else number(words.drop(1).joinToString(" "))
                return alarm(hour, minute, m.groupValues[2])
            }
            return null
        }

        /** Without am or pm, an alarm means the hour as said: 7 is seven in the morning. */
        private fun alarm(hour: Int?, minute: Int?, half: String): Alarm? {
            if (hour == null || minute == null || minute !in 0..59) return null
            val h = when (half.trim()) { "am" -> if (hour in 1..12) hour % 12 else return null; "pm" -> if (hour in 1..12) hour % 12 + 12 else return null; else -> hour }
            return if (h in 0..23) Alarm(h, minute) else null
        }
    }
}
