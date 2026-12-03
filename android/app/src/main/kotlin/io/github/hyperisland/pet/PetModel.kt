package io.github.hyperisland.pet

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import org.json.JSONObject
import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt

private const val CELL_WIDTH = 192
private const val CELL_HEIGHT = 208
private const val COLUMNS = 8
private const val LOOK_FIRST_ROW = 9
internal const val PET_LOOK_DIRECTIONS = 16
internal const val MAX_PET_IMAGE_BYTES = 16 * 1024 * 1024

internal enum class PetMotion(
    val key: String,
    val legacyRow: Int?,
    vararg val durations: Int,
) {
    Idle("idle", 0, 280, 110, 110, 140, 140, 320),
    Right("running-right", 1, 120, 120, 120, 120, 120, 120, 120, 220),
    Left("running-left", 2, 120, 120, 120, 120, 120, 120, 120, 220),
    Wave("waving", 3, 140, 140, 140, 280),
    Jump("jumping", 4, 140, 140, 140, 140, 280),
    Failed("failed", 5, 140, 140, 140, 140, 140, 140, 140, 240),
    Wait("waiting", 6, 150, 150, 150, 150, 150, 260),
    Run("running", 7, 120, 120, 120, 120, 120, 220),
    Review("review", 8, 150, 150, 150, 150, 150, 280),
    WalkRight("walking-right", null, 160),
    WalkLeft("walking-left", null, 160),
    Sleep("sleeping", null, 400),
    Eat("eating", null, 170),
}

internal data class PetStrip(val row: Int, val frames: Int, val durations: List<Int> = emptyList())

internal data class PetManifest(val sourceId: String, val name: String, val description: String, val json: JSONObject) {
    fun hasLookRows(rows: Int): Boolean = json.optInt("spriteVersionNumber") == 2 && rows >= LOOK_FIRST_ROW + 2

    fun strip(motion: PetMotion, rows: Int): PetStrip? {
        val states = json.optJSONArray("states")
        if (states != null) {
            for (i in 0 until minOf(states.length(), 64)) {
                val state = states.optJSONObject(i) ?: continue
                if (!state.optString("name").equals(motion.key, ignoreCase = true)) continue
                val row = state.optInt("row", -1)
                val frames = state.optInt("frames", 0)
                if (row in 0 until rows && frames in 1..COLUMNS) {
                    val times = state.optJSONArray("durations")
                    val durations = if (times?.length() == frames) {
                        List(frames) { column -> times.optInt(column, 0).takeIf { it in 40..3_000 } ?: 0 }
                    } else emptyList()
                    return PetStrip(row, frames, durations)
                }
            }
        }
        return motion.legacyRow?.let { PetStrip(it, motion.durations.size) }
    }

    companion object {
        fun parse(text: String): PetManifest {
            val json = JSONObject(text)
            val id = (json.opt("id") as? String).orEmpty().trim()
            val name = (json.opt("displayName") as? String).orEmpty().trim()
            require(id.isNotEmpty() && id.length <= 256 && name.isNotEmpty())
            return PetManifest(id, name.take(100), (json.opt("description") as? String).orEmpty().take(600), json)
        }
    }
}

internal fun petAtlasRows(width: Int, height: Int, mimeType: String?): Int {
    require(mimeType == "image/png" || mimeType == "image/webp")
    return rowsForSize(width, height)
}

private fun rowsForSize(width: Int, height: Int): Int {
    require(width == CELL_WIDTH * COLUMNS && height % CELL_HEIGHT == 0 && height / CELL_HEIGHT in 9..16)
    return height / CELL_HEIGHT
}

// The local file and the LSPosed RemoteFile use the same bounded container.
internal const val PET_FILE_MAGIC = 0x48504554 // HPET

internal fun DataInputStream.readPetManifest(): PetManifest {
    require(readInt() == PET_FILE_MAGIC)
    return PetManifest.parse(readUTF())
}

internal class PetAtlas private constructor(
    private val bitmap: Bitmap,
    private val tracks: Map<PetMotion, PetTrack>,
    private val lookFrames: List<Rect?>,
    val aspect: Float,
) {
    private class PetTrack(val frames: List<Rect>, val durations: List<Int>) {
        val period = durations.sum()
    }

    val hasDirectionalLook = lookFrames.any { it != null }

    fun drawLook(canvas: Canvas, bounds: RectF, direction: Int, paint: Paint): Boolean {
        val frame = lookFrames.getOrNull(direction) ?: return false
        canvas.drawBitmap(bitmap, frame, bounds, paint)
        return true
    }

    fun isAnimated(motion: PetMotion): Boolean = trackFor(motion).frames.size > 1

    fun hasMotion(motion: PetMotion): Boolean = motion in tracks

    fun available(vararg motions: PetMotion): PetMotion = motions.firstOrNull(::hasMotion) ?: PetMotion.Idle

    private fun trackFor(motion: PetMotion): PetTrack = tracks[motion] ?: when (motion) {
        PetMotion.Sleep -> tracks[PetMotion.Wait]
        PetMotion.Eat -> tracks[PetMotion.Wave]
        else -> null
    } ?: tracks.getValue(PetMotion.Idle)

    fun previewBitmap(motion: PetMotion, elapsed: Long?, nudge: Boolean = false): Bitmap {
        val bitmap = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
        val maxSize = if (nudge) 88f else 106f
        val width = minOf(maxSize, maxSize * aspect)
        val height = width / aspect
        val x = (112f - width) / 2f
        val y = (112f - height) / 2f - if (nudge) 7f else 0f
        draw(Canvas(bitmap), RectF(x, y, x + width, y + height), motion, elapsed, Paint())
        return bitmap
    }

    // Returns the delay until the next frame, or null for a static pose.
    fun draw(canvas: Canvas, bounds: RectF, motion: PetMotion, elapsed: Long?, paint: Paint): Long? {
        val track = trackFor(motion)
        var remainder = (elapsed ?: 0L) % track.period
        var frame = 0
        while (remainder >= track.durations[frame]) remainder -= track.durations[frame++]
        canvas.drawBitmap(bitmap, track.frames[frame], bounds, paint)
        return if (elapsed == null || track.frames.size == 1) null else track.durations[frame] - remainder
    }

    companion object {
        fun load(input: InputStream, sample: Int): PetAtlas = DataInputStream(input.buffered()).use { data ->
            val manifest = data.readPetManifest()
            val length = data.readInt()
            require(length in 1..MAX_PET_IMAGE_BYTES)
            val bytes = ByteArray(length).also(data::readFully)
            val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, length, info)
            val rows = petAtlasRows(info.outWidth, info.outHeight, info.outMimeType)
            val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, length, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }))
            val width = CELL_WIDTH / sample
            val height = CELL_HEIGHT / sample
            require(bitmap.width == width * COLUMNS && bitmap.height == height * rows)
            val pixels = IntArray(width * height)
            val crop = Rect()
            fun visibleCell(row: Int, column: Int): Rect? {
                val x = column * width
                val y = row * height
                bitmap.getPixels(pixels, 0, width, x, y, width, height)
                val alpha = visibleBounds(pixels, width, height) ?: return null
                crop.union(alpha)
                return Rect(x, y, x + width, y + height)
            }
            val cells = PetMotion.entries.associateWith { motion ->
                val strip = manifest.strip(motion, rows) ?: return@associateWith emptyList()
                (0 until strip.frames).mapNotNull { column ->
                    val cell = visibleCell(strip.row, column) ?: return@mapNotNull null
                    val duration = strip.durations.getOrNull(column)?.takeIf { it > 0 }
                        ?: motion.durations[minOf(column, motion.durations.lastIndex)]
                    duration to cell
                }
            }
            require(cells.getValue(PetMotion.Idle).isNotEmpty())
            val lookCells = if (manifest.hasLookRows(rows)) {
                List(PET_LOOK_DIRECTIONS) { index ->
                    visibleCell(LOOK_FIRST_ROW + index / COLUMNS, index % COLUMNS)
                }
            } else emptyList()
            fun cropCell(cell: Rect): Rect = Rect(
                cell.left + crop.left, cell.top + crop.top, cell.left + crop.right, cell.top + crop.bottom,
            )
            val tracks = cells.filterValues { it.isNotEmpty() }.mapValues { (_, frames) ->
                PetTrack(
                    frames.map { (_, cell) -> cropCell(cell) },
                    frames.map { (duration, _) -> duration },
                )
            }
            PetAtlas(bitmap, tracks, lookCells.map { it?.let(::cropCell) }, crop.width().toFloat() / crop.height())
        }

        fun thumbnail(input: InputStream): Bitmap? = DataInputStream(input.buffered()).use { data ->
            val manifest = data.readPetManifest()
            require(data.readInt() in 1..MAX_PET_IMAGE_BYTES)
            val decoder = BitmapRegionDecoder.newInstance(data) ?: return null
            try {
                val strip = requireNotNull(manifest.strip(PetMotion.Idle, rowsForSize(decoder.width, decoder.height)))
                val y = strip.row * CELL_HEIGHT
                for (column in 0 until strip.frames) {
                    val x = column * CELL_WIDTH
                    val frame = decoder.decodeRegion(Rect(x, y, x + CELL_WIDTH, y + CELL_HEIGHT), BitmapFactory.Options())
                        ?: continue
                    val pixels = IntArray(frame.width * frame.height)
                    frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
                    val crop = visibleBounds(pixels, frame.width, frame.height)
                    if (crop != null) return Bitmap.createBitmap(frame, crop.left, crop.top, crop.width(), crop.height())
                        .also { if (it !== frame) frame.recycle() }
                    frame.recycle()
                }
                null
            } finally {
                decoder.recycle()
            }
        }
    }
}

/** The v2 rows start up, then advance clockwise in 22.5 degree steps in screen space. */
internal fun petLookDirection(dx: Float, dy: Float): Int =
    (atan2(dx, -dy) * (PET_LOOK_DIRECTIONS / (2 * PI))).roundToInt().mod(PET_LOOK_DIRECTIONS)

private fun visibleBounds(pixels: IntArray, width: Int, height: Int): Rect? {
    var left = width
    var top = height
    var right = 0
    var bottom = 0
    for (y in 0 until height) for (x in 0 until width) {
        if (pixels[y * width + x] ushr 24 > 16) {
            left = minOf(left, x)
            right = maxOf(right, x + 1)
            top = minOf(top, y)
            bottom = maxOf(bottom, y + 1)
        }
    }
    return if (left < right && top < bottom) Rect(left, top, right, bottom) else null
}
