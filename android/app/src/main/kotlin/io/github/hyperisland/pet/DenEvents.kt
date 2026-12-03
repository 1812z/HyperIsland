package io.github.hyperisland.pet

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import io.github.hyperisland.R
import java.time.LocalDate
import kotlin.random.Random
import kotlinx.coroutines.channels.Channel

internal enum class DenRoom(val label: Int) {
    Window(R.string.den_room_window),
    Living(R.string.den_room_living),
    Dining(R.string.den_room_dining),
    Entry(R.string.den_room_entry),
}

internal enum class DenFurniture(val room: DenRoom, val x: Float, val y: Float) {
    Curtain(DenRoom.Window, 0.87f, 0.48f),
    Box(DenRoom.Living, 0.28f, 0.93f),
    Door(DenRoom.Entry, 0.73f, 0.53f),
    Mat(DenRoom.Entry, 0.74f, 0.81f),
    Sofa(DenRoom.Living, 0.62f, 0.52f),
    Table(DenRoom.Dining, 0.67f, 0.48f),
    Bowl(DenRoom.Dining, 0.78f, 0.83f);

    val perch: Boolean get() = this == Sofa || this == Table

    fun contains(point: androidx.compose.ui.geometry.Offset, width: Float, height: Float): Boolean {
        val x = point.x / width
        val y = point.y / height
        // 窗帘是左右两片，点哪一片都应该能掀开看；中间是窗玻璃，不接管。
        if (this == Curtain) {
            val onLeaf = x in 0.55f..0.68f || x in 0.80f..0.95f
            return onLeaf && y in 0.21f..0.63f
        }
        return kotlin.math.abs(x - this.x) < (if (perch) 0.18f else 0.12f) &&
            kotlin.math.abs(y - this.y) < 0.11f
    }
}

internal class DenFurnitureOpening {
    var furniture by mutableStateOf<DenFurniture?>(null)
    var fraction by mutableFloatStateOf(0f)
    /** 窗帘掀的是左边那片。 */
    var leftSide by mutableStateOf(false)
    /** 两片窗帘合拢盖住窗户的程度：0 = 敞开，1 = 完全合上。 */
    var curtainClosed by mutableFloatStateOf(0f)

    fun amount(forFurniture: DenFurniture): Float = if (furniture == forFurniture) fraction else 0f
}

internal enum class DenEvent(val room: DenRoom, val title: Int, val badge: Int, val details: Int, val clue: Int) {
    Curtain(DenRoom.Window, R.string.den_event_curtain, R.string.den_badge_curtain, R.string.den_badge_curtain_details, R.string.den_clue_curtain),
    Moth(DenRoom.Window, R.string.den_event_moth, R.string.den_badge_moth, R.string.den_badge_moth_details, R.string.den_clue_moth),
    Thunder(DenRoom.Window, R.string.den_event_thunder, R.string.den_badge_thunder, R.string.den_badge_thunder_details, R.string.den_clue_thunder),
    Sofa(DenRoom.Living, R.string.den_event_sofa, R.string.den_badge_sofa, R.string.den_badge_sofa_details, R.string.den_clue_sofa),
    Box(DenRoom.Living, R.string.den_event_box, R.string.den_badge_box, R.string.den_badge_box_details, R.string.den_clue_box),
    Sun(DenRoom.Window, R.string.den_event_sun, R.string.den_badge_sun, R.string.den_badge_sun_details, R.string.den_clue_sun),
    Bowl(DenRoom.Dining, R.string.den_event_bowl, R.string.den_badge_bowl, R.string.den_badge_bowl_details, R.string.den_clue_bowl),
    Spill(DenRoom.Dining, R.string.den_event_spill, R.string.den_badge_spill, R.string.den_badge_spill_details, R.string.den_clue_spill),
    Door(DenRoom.Entry, R.string.den_event_door, R.string.den_badge_door, R.string.den_badge_door_details, R.string.den_clue_door),
    Mat(DenRoom.Entry, R.string.den_event_mat, R.string.den_badge_mat, R.string.den_badge_mat_details, R.string.den_clue_mat),
}

internal enum class DenTreasure { Ball, Cap }

internal class DenEncounter(
    val event: DenEvent,
    val petId: String,
    val treasure: DenTreasure?,
    val knowsThunder: Boolean,
    val variant: Boolean = Random.nextBoolean(),
    val dailyDate: Long? = null,
    val debugState: Int? = null,
) {
    val input = Channel<DenEventInput>(Channel.CONFLATED)
    private val initialX = when (event) {
        DenEvent.Curtain -> DenFurniture.Curtain.x
        DenEvent.Box -> DenFurniture.Box.x
        DenEvent.Door -> DenFurniture.Door.x
        DenEvent.Bowl -> DenFurniture.Bowl.x
        DenEvent.Mat -> DenFurniture.Mat.x
        DenEvent.Sofa -> DenFurniture.Sofa.x
        DenEvent.Spill -> 0.54f
        DenEvent.Sun -> 0.72f
        DenEvent.Thunder -> 0.74f
        DenEvent.Moth -> 0.76f
    }
    var x by mutableFloatStateOf(initialX)
    var phase by mutableIntStateOf(0)
    var progress by mutableFloatStateOf(0f)
    var accent by mutableFloatStateOf(0f)
    var footprintCount by mutableIntStateOf(0)
    var wipedSections by mutableLongStateOf(0L)
    var previousWipeSection = -1
    var wipeDistance = 0f
    var visible by mutableStateOf(true)
    var acceptingInput by mutableStateOf(false)
    /** 飞蛾现在的高度：飞行时沿曲线上下起伏，不再瞬移。 */
    var mothY by mutableFloatStateOf(0.41f)
    fun resetVisuals() {
        x = initialX
        mothY = 0.41f
        progress = 0f
        accent = 0f
        footprintCount = 0
        wipedSections = 0L
        previousWipeSection = -1
        wipeDistance = 0f
        input.tryReceive()
    }

    val y: Float get() = when (event) {
        DenEvent.Moth -> mothY
        DenEvent.Door -> DenFurniture.Door.y
        DenEvent.Mat -> DenFurniture.Mat.y
        DenEvent.Bowl -> DenFurniture.Bowl.y
        DenEvent.Spill -> 0.86f
        DenEvent.Sun -> 0.83f
        DenEvent.Sofa -> 0.73f
        else -> 0.78f
    }
}

internal enum class DenEventInput { Tap, Swipe, Pet }

internal class DenEventStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("HyperIslandDenEvents", Context.MODE_PRIVATE)

    fun roll(state: CatState, petId: String, hasDaylight: Boolean): DenEncounter? = synchronized(lock) {
        val today = LocalDate.now().toEpochDay()
        if (prefs.getLong("last_day", Long.MIN_VALUE) >= today) {
            val pending = prefs.getString("pending_event", null)
            val event = DenEvent.entries.firstOrNull { it.name == pending }
            return@synchronized if (event != null && prefs.getString("pending_pet", null) == petId) {
                encounter(event, petId, prefs.getBoolean("pending_variant", false), today)
            } else null
        }
        if (Random.nextInt(100) >= 7) return@synchronized null
        val last = prefs.getString("last_event", null)
        val candidates = DenEvent.entries.filter {
            when (it) {
                DenEvent.Sun -> hasDaylight
                DenEvent.Moth -> state.energy >= 20
                DenEvent.Spill -> state.energy >= 30
                else -> true
            }
        }
        val weighted = candidates.flatMap { event ->
            List(when {
                event.name == last -> 1
                event == DenEvent.Bowl && state.fullness < 40 -> 6
                else -> 3
            }) { event }
        }
        val event = weighted.random()
        val run = encounter(event, petId, dailyDate = today)
        prefs.edit().putLong("last_day", today).putString("last_event", event.name)
            .putString("pending_event", event.name).putString("pending_pet", petId)
            .putBoolean("pending_variant", run.variant).apply()
        run
    }

    fun encounter(
        event: DenEvent,
        petId: String,
        variant: Boolean = Random.nextBoolean(),
        dailyDate: Long? = null,
        debugState: Int? = null,
    ): DenEncounter {
        val stored = prefs.getString("treasure_$petId", null)
        val treasure = if (event == DenEvent.Mat) DenTreasure.entries.firstOrNull { it.name == stored } else null
        return DenEncounter(event, petId, treasure, prefs.getBoolean("thunder_$petId", false), variant, dailyDate, debugState)
    }

    fun finish(run: DenEncounter, discovered: Boolean) = synchronized(lock) {
        val edits = prefs.edit()
        if (run.dailyDate != null && prefs.getLong("last_day", Long.MIN_VALUE) == run.dailyDate &&
            prefs.getString("pending_pet", null) == run.petId &&
            prefs.getString("pending_event", null) == run.event.name
        ) edits.remove("pending_event").remove("pending_pet").remove("pending_variant")
        if (discovered && run.dailyDate != null) when (run.event) {
            DenEvent.Sofa -> {
                val treasure = if (run.variant) DenTreasure.Ball else DenTreasure.Cap
                edits.putString("treasure_${run.petId}", treasure.name)
            }
            DenEvent.Thunder -> edits.putBoolean("thunder_${run.petId}", true)
            DenEvent.Mat -> if (run.treasure != null) edits.remove("treasure_${run.petId}")
            else -> Unit
        }
        edits.apply()
    }

    private companion object {
        val lock = Any()
    }
}
