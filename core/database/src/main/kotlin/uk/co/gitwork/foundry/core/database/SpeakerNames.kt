package uk.co.gitwork.foundry.core.database

/** Who the speakers in a transcript are: number to name. One "2=Sam" per line; a name never holds a line break. */
object SpeakerNames {
    const val MAX = 60

    fun read(stored: String?): Map<Int, String> =
        stored.orEmpty().lines().mapNotNull { l -> l.substringBefore('=').toIntOrNull()?.let { it to l.substringAfter('=') } }.filter { it.second.isNotBlank() }.toMap()

    fun write(names: Map<Int, String>): String? =
        names.mapValues { clean(it.value) }.filterValues { it.isNotEmpty() }.toSortedMap().entries.joinToString("\n") { "${it.key}=${it.value}" }.ifEmpty { null }

    /** As Foundry keeps it: one line, and no colon, which ends a name in a transcript's text. */
    fun clean(name: String) = name.replace(Regex("[\\r\\n:]+"), " ").trim().take(MAX).trim()

    /** Foundry's id for the same voice. */
    fun voice(speaker: Int) = "SPEAKER_%02d".format(java.util.Locale.ROOT, speaker - 1)
    fun speaker(voice: String) = Regex("SPEAKER_(\\d{1,3})").matchEntire(voice)?.let { it.groupValues[1].toInt() + 1 }

    fun label(speaker: Int, names: Map<Int, String>) = names[speaker] ?: "Speaker $speaker"
}
