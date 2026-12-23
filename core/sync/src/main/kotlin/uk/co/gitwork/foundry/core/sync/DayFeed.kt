package uk.co.gitwork.foundry.core.sync

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** [start] and [end] are ISO date-times, or plain dates when [allDay]. */
@Serializable data class DayEvent(
    val id: String, val title: String, val start: String, val end: String = "", val allDay: Boolean = false,
    val joinUrl: String? = null, val outOfOffice: Boolean = false,
)
@Serializable data class DayTask(val id: String, val title: String, val client: String? = null, val dueDate: String? = null, val url: String? = null)
@Serializable data class DayActionItem(val id: String, val title: String, val meetingId: String, val meetingTitle: String = "", val dueDate: String? = null)
@Serializable data class OsDay(
    /** "connected", "not_connected", or "unavailable": connected, but Foundry couldn't read it just now. */
    val calendar: String = "connected",
    val events: List<DayEvent> = emptyList(),
    /** The person's own open tasks: overdue, then due in the next week. */
    val tasks: List<DayTask> = emptyList(),
    val overdue: Int = 0,
    val actionItems: List<DayActionItem> = emptyList(),
)

/** The home screen's day, kept on the phone so it is there at once and with no signal. */
class DayFeed(private val load: suspend () -> OsDay, private val cache: File, private val clock: () -> Long = System::currentTimeMillis) {
    sealed interface State {
        data object Empty : State
        /** This Foundry doesn't offer the day view yet. */
        data object Unsupported : State
        data class Loaded(val day: OsDay, val fetchedAt: Long, val offline: Boolean) : State
    }

    @Serializable private data class Saved(val at: Long, val day: OsDay)

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val busy = AtomicBoolean(false)
    private val _state = MutableStateFlow<State>(State.Empty)
    val state: StateFlow<State> = _state

    suspend fun refresh(force: Boolean = false) = withContext(Dispatchers.IO) {
        if (!busy.compareAndSet(false, true)) return@withContext
        try {
            if (_state.value == State.Empty) readCache()?.let { _state.value = State.Loaded(it.day, it.at, offline = false) }
            val now = _state.value as? State.Loaded
            if (!force && now != null && !now.offline && clock() - now.fetchedAt < FRESH_MS) return@withContext
            val day = load()
            val at = clock()
            _state.value = State.Loaded(day, at, offline = false)
            runCatching { cache.writeText(json.encodeToString(Saved.serializer(), Saved(at, day))) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IngestHttpException) {
            if (e.status == 404) _state.value = State.Unsupported else markOffline()
        } catch (_: Exception) {
            markOffline()
        } finally { busy.set(false) }
    }

    /** Signed out: someone else's day must not stay on the phone. */
    fun clear() { cache.delete(); _state.value = State.Empty }

    private fun markOffline() { (_state.value as? State.Loaded)?.let { _state.value = it.copy(offline = true) } }
    private fun readCache(): Saved? = runCatching { json.decodeFromString(Saved.serializer(), cache.readText()) }.getOrNull()

    private companion object { const val FRESH_MS = 5 * 60_000L }
}

/** An [OsDay] as it stands at one moment: what is on now, what is next, what is late. Pure. */
data class DayView(val events: List<Item>, val tomorrow: Boolean, val tasks: List<Task>) {
    data class Item(val event: DayEvent, val time: String, val now: Boolean)
    data class Task(val task: DayTask, val due: String, val late: Boolean)

    companion object {
        // All-day events carry a plain date, and Google's end date is the day after the last one.
        private fun date(s: String): LocalDate? = runCatching { LocalDate.parse(s) }.getOrNull()
        private fun instant(s: String): Instant? = runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()

        /** The days ahead that have something in them, today first. */
        fun agenda(day: OsDay, now: Instant, zone: ZoneId, hours24: Boolean = true, days: Int = 14): List<Pair<LocalDate, List<Item>>> {
            val today = now.atZone(zone).toLocalDate()
            return (0L until days).map { today.plusDays(it) }.map { d -> d to eventsOn(day, d, now, zone, hours24) }.filter { it.second.isNotEmpty() }
        }

        private fun eventsOn(day: OsDay, d: LocalDate, now: Instant, zone: ZoneId, hours24: Boolean): List<Item> {
            val clock = DateTimeFormatter.ofPattern(if (hours24) "HH:mm" else "h:mm a", Locale.UK)
            val today = now.atZone(zone).toLocalDate()
            return day.events.mapNotNull { e ->
                if (e.allDay) {
                    val from = date(e.start) ?: return@mapNotNull null
                    val until = date(e.end)?.takeIf { it > from } ?: from.plusDays(1)
                    if (d < from || d >= until) null else d.atStartOfDay(zone).toInstant() to Item(e, "All day", false)
                } else {
                    val from = instant(e.start) ?: return@mapNotNull null
                    val until = instant(e.end) ?: from
                    val local = from.atZone(zone)
                    // A meeting that started before midnight still counts while it is on.
                    if (until <= now || (local.toLocalDate() != d && !(d == today && from < now))) null
                    else from to Item(e, clock.format(local), from <= now)
                }
            }.sortedBy { it.first }.map { it.second }
        }

        fun of(day: OsDay, now: Instant, zone: ZoneId, hours24: Boolean = true): DayView {
            val today = now.atZone(zone).toLocalDate()
            val left = eventsOn(day, today, now, zone, hours24)
            val tomorrow = if (left.isEmpty()) eventsOn(day, today.plusDays(1), now, zone, hours24) else emptyList()
            val tasks = day.tasks.map { t ->
                val due = t.dueDate?.take(10)?.let(::date)
                Task(t, when {
                    due == null -> ""
                    due < today -> (today.toEpochDay() - due.toEpochDay()).let { if (it == 1L) "1 day late" else "$it days late" }
                    due == today -> "Today"
                    due == today.plusDays(1) -> "Tomorrow"
                    else -> due.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }.take(3) + " ${due.dayOfMonth}"
                }, due != null && due < today)
            }
            return DayView(left.ifEmpty { tomorrow }, left.isEmpty() && tomorrow.isNotEmpty(), tasks)
        }
    }
}
