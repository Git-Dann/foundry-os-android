package uk.co.gitwork.foundry.os.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val whenFmt = DateTimeFormatter.ofPattern("d MMM, HH:mm")
fun formatWhen(epochMs: Long): String = whenFmt.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.1f MB".format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> "%d KB".format(b / (1L shl 10))
    else -> "$b B"
}
