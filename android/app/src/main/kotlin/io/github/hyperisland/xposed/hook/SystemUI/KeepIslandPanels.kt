package io.github.hyperisland.xposed.hook

import java.util.concurrent.Executors
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import io.github.hyperisland.R
import io.github.hyperisland.xposed.hook.SystemUI.data.IslandDataManager
import io.github.hyperisland.xposed.utils.moduleContext
import io.github.hyperisland.xposed.utils.toRounded
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

internal data class FocusContent(
    val title: String,
    val content: String,
    val remoteViews: RemoteViews?,
    val nightRemoteViews: RemoteViews?,
    val islandExpandRemoteViews: RemoteViews?,
    val aodRemoteViews: RemoteViews?,
    val signature: String,
)

internal const val FOCUS_CONTENT_NOTIFICATION = "notification"
internal const val FOCUS_CONTENT_PERFORMANCE = "performance"
internal const val FOCUS_CONTENT_DEVICE = "device"
internal const val FOCUS_CONTENT_CHARGING = "charging"

internal class KeepIslandPanels(
    private val mainHandler: Handler,
    private val sampleIntervalMillis: Long,
    private val focusType: () -> String,
    private val iconPath: () -> String,
    private val expandTextColor: () -> Int,
    private val onChartReady: () -> Unit,
    private val onIconReady: () -> Unit,
) {
    fun clearContent() {
        cachedPanelFocusContent = null
    }

    fun nextChargingMode() {
        chargingChartMode = chargingChartMode.next()
    }

    private var cachedPanelFocusContent: FocusContent? = null

    private val cpuTrend = ArrayDeque<Float>()

    private val gpuTrend = ArrayDeque<Float>()

    private val memoryTrend = ArrayDeque<Float>()

    private var lastPerformanceSampleAt = 0L

    private val chargingTrend = ArrayDeque<ChargingSample>()

    private var chargingSessionStartedAt = 0L

    private var lastChargingSampleAt = 0L

    private var chargingSampleIntervalMs = CHARGING_SAMPLE_INTERVAL_MS

    private var chargingChartMode = ChargingChartMode.POWER

    private var chargingSessionIsCharging: Boolean? = null

    private data class PerformanceChartInput(
        val density: Float,
        val cpu: List<Float>,
        val gpu: List<Float>,
        val memory: List<Float>,
    )

    private data class ChargingChartInput(
        val density: Float,
        val mode: ChargingChartMode,
        val session: Long,
        val samples: List<ChargingSample>,
    )

    private data class ChartBitmaps(val light: Bitmap, val dark: Bitmap, val revision: Long)

    private val panelWorker = Executors.newSingleThreadExecutor()
    private val performanceCharts = ChartCache<PerformanceChartInput>()
    private val chargingCharts = ChartCache<ChargingChartInput>()

    /** Each panel has at most one outstanding render. Inputs are snapshots of main-thread state. */
    private inner class ChartCache<Input> {
        private var input: Input? = null
        private var bitmaps: ChartBitmaps? = null
        private var rendering = false
        private var revision = 0L

        fun request(next: Input, type: String, draw: (Boolean) -> Bitmap): ChartBitmaps? {
            if (next != input && !rendering) {
                rendering = true
                val nextRevision = ++revision
                panelWorker.execute {
                    val result = runCatching {
                        ChartBitmaps(draw(false), draw(true), nextRevision)
                    }.getOrNull()
                    mainHandler.post {
                        rendering = false
                        if (result == null) return@post
                        input = next
                        bitmaps = result
                        if (focusType() == type) {
                            onChartReady()
                        }
                    }
                }
            }
            return bitmaps
        }

        fun currentInput(): Input? = input
    }

    fun resolvePerformanceFocusContent(context: Context): FocusContent {
        val snapshot = IslandDataManager.performanceSnapshot()
        samplePerformanceTrend(snapshot)
        val cpuText = formatPercent(snapshot.cpuUsagePercent)
        val gpuText = formatPercent(snapshot.gpuUsagePercent)
        val memoryText = formatPercent(snapshot.memoryUsagePercent)
        val cpuTemperature = snapshot.cpuTemperatureCelsius?.let {
            String.format(Locale.US, "%.0f", it)
        } ?: "--"
        val batteryTemperature = snapshot.batteryTemperatureCelsius?.let {
            String.format(Locale.US, "%.0f", it)
        } ?: "--"
        val batteryPower = snapshot.batteryPowerWatt?.let {
            String.format(Locale.US, "%.1fW", it)
        } ?: "--W"
        val temperatureText =
            "CPU $cpuTemperature°C · BATTERY $batteryTemperature°C · $batteryPower"
        val networkText =
            "↓ ${formatRate(snapshot.downloadBytesPerSecond)}  ↑ ${formatRate(snapshot.uploadBytesPerSecond)}"
        val expandPalette = PanelPalette.fromPrimary(expandTextColor())
        val chartInput = PerformanceChartInput(
            context.resources.displayMetrics.density.coerceAtMost(2f),
            cpuTrend.toList(), gpuTrend.toList(), memoryTrend.toList(),
        )
        val charts = performanceCharts.request(chartInput, FOCUS_CONTENT_PERFORMANCE) { dark ->
            drawPerformanceChart(chartInput, dark)
        }
        val signature = buildString {
            append("performance\u0000")
            append(cpuText).append('\u0000')
            append(gpuText).append('\u0000')
            append(memoryText).append('\u0000')
            append(temperatureText).append('\u0000')
            append(networkText).append('\u0000')
            append(charts?.revision).append('\u0000')
            append(expandPalette.primary)
        }
        cachedPanelFocusContent?.takeIf { it.signature == signature }?.let { return it }
        val moduleContext = context.moduleContext()
        val lightChart = charts?.light
        val darkChart = charts?.dark
        fun buildRemoteViews(palette: PanelPalette, chart: Bitmap?) = RemoteViews(
            moduleContext.packageName,
            R.layout.focus_notification_performance,
        ).apply {
            setTextViewText(R.id.performance_cpu, cpuText)
            setTextViewText(R.id.performance_gpu, gpuText)
            setTextViewText(R.id.performance_memory, memoryText)
            setTextViewText(R.id.performance_temperature, temperatureText)
            setTextViewText(R.id.performance_network, networkText)
            setTextColor(R.id.performance_cpu_label, palette.secondary)
            setTextColor(R.id.performance_gpu_label, palette.secondary)
            setTextColor(R.id.performance_memory_label, palette.secondary)
            setTextColor(R.id.performance_cpu, palette.cpu)
            setTextColor(R.id.performance_gpu, palette.gpu)
            setTextColor(R.id.performance_memory, palette.memory)
            setTextColor(R.id.performance_temperature, palette.secondary)
            setTextColor(R.id.performance_network, palette.secondary)
            setImageViewBitmap(
                R.id.performance_chart,
                chart,
            )
        }
        val lightRemoteViews = buildRemoteViews(PanelPalette.LIGHT, lightChart)
        val darkRemoteViews = buildRemoteViews(PanelPalette.DARK, darkChart)
        val expandRemoteViews = buildRemoteViews(
            expandPalette,
            if (expandPalette.dark) darkChart else lightChart,
        )
        val aodRemoteViews = buildRemoteViews(PanelPalette.AOD, darkChart)
        return FocusContent(
            title = moduleContext.getString(R.string.keep_panel_performance_title),
            content = "$cpuText · $memoryText",
            remoteViews = lightRemoteViews,
            nightRemoteViews = darkRemoteViews,
            islandExpandRemoteViews = expandRemoteViews,
            aodRemoteViews = aodRemoteViews,
            signature = signature,
        ).also { cachedPanelFocusContent = it }
    }

    fun resolveDeviceFocusContent(context: Context): FocusContent {
        val snapshot = IslandDataManager.devicePanelSnapshot()
        val cpuPercent = snapshot.cpuUsagePercent?.roundToInt()?.coerceIn(0, 100) ?: 0
        val memoryPercent = snapshot.memoryUsagePercent?.roundToInt()?.coerceIn(0, 100) ?: 0
        val cpuText = snapshot.cpuUsagePercent?.let { "$cpuPercent%" } ?: "--%"
        val memoryText = snapshot.memoryUsagePercent?.let { "$memoryPercent%" } ?: "--%"
        val customIconPath = iconPath()
        val expandPalette = PanelPalette.fromPrimary(expandTextColor())
        val signature = listOf(
            "device",
            snapshot.manufacturer,
            snapshot.model,
            snapshot.chipset,
            snapshot.uptime,
            cpuText,
            memoryText,
            customIconPath,
            expandPalette.primary,
        ).joinToString("\u0000")
        cachedPanelFocusContent?.takeIf { it.signature == signature }?.let { return it }
        val moduleContext = context.moduleContext()
        val logo = (
            loadCustomIcon(customIconPath)
                ?: Icon.createWithResource(moduleContext, R.drawable.ic_launcher)
            ).toRounded(context)
        fun buildRemoteViews(palette: PanelPalette) = RemoteViews(
            moduleContext.packageName,
            R.layout.focus_notification_device,
        ).apply {
            setImageViewIcon(R.id.device_logo, logo)
            setTextViewText(
                R.id.device_name,
                listOf(snapshot.manufacturer, snapshot.model)
                    .filter { it.isNotBlank() }
                    .joinToString(" "),
            )
            setTextViewText(R.id.device_chipset, snapshot.chipset)
            setTextViewText(R.id.device_uptime, moduleContext.getString(R.string.keep_panel_uptime, snapshot.uptime))
            setTextViewText(R.id.device_cpu_value, cpuText)
            setTextViewText(R.id.device_memory_value, memoryText)
            setProgressBar(R.id.device_cpu_progress, 100, cpuPercent, false)
            setProgressBar(R.id.device_memory_progress, 100, memoryPercent, false)
            setColorStateList(
                R.id.device_cpu_progress,
                "setProgressTintList",
                ColorStateList.valueOf(palette.primary),
            )
            setColorStateList(
                R.id.device_cpu_progress,
                "setProgressBackgroundTintList",
                ColorStateList.valueOf(palette.progressTrack),
            )
            setColorStateList(
                R.id.device_memory_progress,
                "setProgressTintList",
                ColorStateList.valueOf(palette.primary),
            )
            setColorStateList(
                R.id.device_memory_progress,
                "setProgressBackgroundTintList",
                ColorStateList.valueOf(palette.progressTrack),
            )
            setTextColor(R.id.device_name, palette.primary)
            setTextColor(R.id.device_chipset, palette.secondary)
            setTextColor(R.id.device_uptime, palette.tertiary)
            setTextColor(R.id.device_cpu_label, palette.secondary)
            setTextColor(R.id.device_memory_label, palette.secondary)
            setTextColor(R.id.device_cpu_value, palette.primary)
            setTextColor(R.id.device_memory_value, palette.primary)
        }
        val lightRemoteViews = buildRemoteViews(PanelPalette.LIGHT)
        val darkRemoteViews = buildRemoteViews(PanelPalette.DARK)
        val expandRemoteViews = buildRemoteViews(expandPalette)
        val aodRemoteViews = buildRemoteViews(PanelPalette.AOD)
        return FocusContent(
            title = snapshot.manufacturer,
            content = snapshot.model,
            remoteViews = lightRemoteViews,
            nightRemoteViews = darkRemoteViews,
            islandExpandRemoteViews = expandRemoteViews,
            aodRemoteViews = aodRemoteViews,
            signature = signature,
        ).also { cachedPanelFocusContent = it }
    }

    fun resolveChargingFocusContent(context: Context): FocusContent {
        val snapshot = IslandDataManager.chargingPanelSnapshot()
        updateChargingSession(snapshot)
        val powerText = snapshot.powerWatt?.let { String.format(Locale.US, "%.1fW", it) } ?: "--W"
        val primaryText = if (snapshot.isCharging || snapshot.powerWatt == null) powerText else "-$powerText"
        val currentText = snapshot.currentAmp?.let { String.format(Locale.US, "%.2fA", it) } ?: "--A"
        val voltageText = snapshot.voltageVolt?.let { String.format(Locale.US, "%.2fV", it) } ?: "--V"
        val temperatureText = snapshot.temperatureCelsius?.let {
            String.format(Locale.US, "%.1f°C", it)
        } ?: "--°C"
        val expandPalette = PanelPalette.fromPrimary(expandTextColor())
        val chartInput = ChargingChartInput(
            context.resources.displayMetrics.density.coerceAtMost(2f),
            chargingChartMode, chargingSessionStartedAt, chargingTrend.toList(),
        )
        val charts = chargingCharts.request(chartInput, FOCUS_CONTENT_CHARGING) { dark ->
            drawChargingChart(chartInput, dark)
        }?.takeIf {
            chargingCharts.currentInput()?.let { input ->
                input.mode == chartInput.mode && input.session == chartInput.session
            } == true
        }
        val signature = buildString {
            append("charging\u0000")
            append(snapshot.isCharging).append('\u0000')
            append(primaryText).append('\u0000')
            append(currentText).append('\u0000')
            append(voltageText).append('\u0000')
            append(temperatureText).append('\u0000')
            append(chargingChartMode.name).append('\u0000')
            append(charts?.revision)
            append('\u0000').append(expandPalette.primary)
        }
        cachedPanelFocusContent?.takeIf { it.signature == signature }?.let { return it }
        val moduleContext = context.moduleContext()
        val switchIntent = PendingIntent.getBroadcast(
            context,
            CHARGING_MODE_REQUEST_CODE,
            Intent(ACTION_SWITCH_CHARGING_CHART).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val lightChart = charts?.light
        val darkChart = charts?.dark
        fun buildRemoteViews(
            palette: PanelPalette,
            chart: Bitmap?,
            interactive: Boolean = true,
        ) = RemoteViews(
            moduleContext.packageName,
            R.layout.focus_notification_charging,
        ).apply {
            setTextViewText(R.id.charging_primary, primaryText)
            setTextViewText(
                R.id.charging_mode,
                if (!snapshot.isCharging && chargingChartMode == ChargingChartMode.POWER) {
                    moduleContext.getString(R.string.island_panel_discharging)
                } else {
                    moduleContext.getString(chargingChartMode.labelRes)
                },
            )
            setTextViewText(
                R.id.charging_details,
                "$currentText · $voltageText · $temperatureText",
            )
            setTextColor(R.id.charging_primary, palette.primary)
            setTextColor(R.id.charging_details, palette.secondary)
            setTextColor(R.id.charging_mode, palette.secondary)
            setImageViewBitmap(R.id.charging_chart, chart)
            if (interactive) {
                setOnClickPendingIntent(R.id.charging_mode, switchIntent)
                setOnClickPendingIntent(R.id.charging_chart_container, switchIntent)
            } else {
                setViewVisibility(R.id.charging_mode, View.GONE)
            }
        }
        val lightRemoteViews = buildRemoteViews(PanelPalette.LIGHT, lightChart)
        val darkRemoteViews = buildRemoteViews(PanelPalette.DARK, darkChart)
        val expandRemoteViews = buildRemoteViews(
            expandPalette,
            if (expandPalette.dark) darkChart else lightChart,
        )
        val aodRemoteViews = buildRemoteViews(
            PanelPalette.AOD,
            darkChart,
            interactive = false,
        )
        return FocusContent(
            title = moduleContext.getString(
                if (snapshot.isCharging) R.string.island_panel_charging else R.string.island_panel_discharging,
            ),
            content = primaryText,
            remoteViews = lightRemoteViews,
            nightRemoteViews = darkRemoteViews,
            islandExpandRemoteViews = expandRemoteViews,
            aodRemoteViews = aodRemoteViews,
            signature = signature,
        ).also { cachedPanelFocusContent = it }
    }

    private fun updateChargingSession(snapshot: IslandDataManager.ChargingPanelSnapshot) {
        val now = SystemClock.elapsedRealtime()
        if (chargingSessionStartedAt == 0L || chargingSessionIsCharging != snapshot.isCharging) {
            chargingTrend.clear()
            chargingSessionStartedAt = now
            lastChargingSampleAt = 0L
            chargingSampleIntervalMs = CHARGING_SAMPLE_INTERVAL_MS
            chargingChartMode = ChargingChartMode.POWER
            chargingSessionIsCharging = snapshot.isCharging
        }
        if (lastChargingSampleAt != 0L && now - lastChargingSampleAt < chargingSampleIntervalMs) return
        lastChargingSampleAt = now
        chargingTrend.addLast(
            ChargingSample(
                elapsedMillis = now - chargingSessionStartedAt,
                powerWatt = snapshot.powerWatt,
                levelPercent = snapshot.levelPercent,
                temperatureCelsius = snapshot.temperatureCelsius,
            ),
        )
        if (chargingTrend.size > CHARGING_MAX_SAMPLES) {
            if (snapshot.isCharging) {
                compactChargingTrend()
            } else {
                chargingTrend.removeFirst()
            }
        }
    }

    fun resetChargingSession() {
        chargingTrend.clear()
        chargingSessionStartedAt = 0L
        lastChargingSampleAt = 0L
        chargingSampleIntervalMs = CHARGING_SAMPLE_INTERVAL_MS
        chargingChartMode = ChargingChartMode.POWER
        chargingSessionIsCharging = null
    }

    private fun compactChargingTrend() {
        if (chargingTrend.size < 3) return
        val values = chargingTrend.toList()
        chargingTrend.clear()
        chargingTrend.addLast(values.first())
        var index = 1
        while (index < values.lastIndex) {
            val first = values[index]
            val second = values.getOrNull(index + 1) ?: first
            chargingTrend.addLast(
                ChargingSample(
                    elapsedMillis = second.elapsedMillis,
                    powerWatt = averageNullable(first.powerWatt, second.powerWatt),
                    levelPercent = averageNullable(first.levelPercent, second.levelPercent),
                    temperatureCelsius = averageNullable(
                        first.temperatureCelsius,
                        second.temperatureCelsius,
                    ),
                ),
            )
            index += 2
        }
        if (chargingTrend.last().elapsedMillis != values.last().elapsedMillis) {
            chargingTrend.addLast(values.last())
        }
        chargingSampleIntervalMs *= 2L
    }

    private fun averageNullable(first: Double?, second: Double?): Double? = when {
        first != null && second != null -> (first + second) / 2.0
        first != null -> first
        else -> second
    }

    private fun drawChargingChart(input: ChargingChartInput, darkMode: Boolean): Bitmap {
        val density = input.density
        val width = 660
        val height = 168
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val left = 78f
        val right = width - 10f
        val bottom = height - 25f
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkMode) Color.argb(145, 255, 255, 255) else Color.argb(160, 0, 0, 0)
            textSize = 18f * density.coerceAtMost(1.4f)
        }
        val axisLabelPaint = Paint(labelPaint).apply {
            textAlign = Paint.Align.RIGHT
        }
        val top = 3f - axisLabelPaint.fontMetrics.ascent
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkMode) Color.argb(25, 255, 255, 255) else Color.argb(30, 0, 0, 0)
            strokeWidth = density
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = input.mode.color(darkMode)
            strokeWidth = 2f * density
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            val lineColor = input.mode.color(darkMode)
            color = Color.argb(
                if (darkMode) 38 else 48,
                Color.red(lineColor),
                Color.green(lineColor),
                Color.blue(lineColor),
            )
            style = Paint.Style.FILL
        }
        val samples = input.samples
        val values = samples.mapNotNull { sample ->
            input.mode.value(sample)?.let { sample.elapsedMillis to it }
        }
        val rawMax = values.maxOfOrNull { it.second } ?: input.mode.defaultMax
        val maxValue = input.mode.axisMax(rawMax)
        for (row in 0..2) {
            val y = top + (bottom - top) * row / 2f
            canvas.drawLine(left, y, right, y, gridPaint)
            val value = maxValue * (2 - row) / 2.0
            val baseline = if (row == 0) top else y - axisLabelPaint.fontMetrics.ascent / 2f -
                    axisLabelPaint.fontMetrics.descent / 2f
            canvas.drawText(
                input.mode.formatAxis(value),
                left - 10f,
                baseline,
                axisLabelPaint,
            )
        }
        val firstElapsed = samples.firstOrNull()?.elapsedMillis ?: 0L
        val maxElapsed = samples.lastOrNull()?.elapsedMillis?.coerceAtLeast(firstElapsed + 1L)
            ?: (firstElapsed + 1L)
        val visibleElapsed = (maxElapsed - firstElapsed).coerceAtLeast(1L)
        canvas.drawText("0", left, height - 4f, labelPaint)
        val middleElapsedLabel = formatChargingElapsed(visibleElapsed / 2L)
        canvas.drawText(
            middleElapsedLabel,
            (left + right) / 2f - labelPaint.measureText(middleElapsedLabel) / 2f,
            height - 4f,
            labelPaint,
        )
        val elapsedLabel = formatChargingElapsed(visibleElapsed)
        canvas.drawText(
            elapsedLabel,
            right - labelPaint.measureText(elapsedLabel),
            height - 4f,
            labelPaint,
        )
        if (values.size >= 2) {
            val linePath = Path()
            var firstX = left
            var lastX = left
            values.forEachIndexed { index, (elapsed, value) ->
                val x = left + (right - left) * (elapsed - firstElapsed) / visibleElapsed.toFloat()
                val y = bottom - (bottom - top) * (value / maxValue).coerceIn(0.0, 1.0).toFloat()
                if (index == 0) {
                    firstX = x
                    linePath.moveTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                }
                lastX = x
            }
            val fillPath = Path(linePath).apply {
                lineTo(lastX, bottom)
                lineTo(firstX, bottom)
                close()
            }
            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(linePath, linePaint)
        }
        return bitmap
    }

    private fun formatChargingElapsed(elapsedMillis: Long): String {
        if (elapsedMillis < 60000L) return "${elapsedMillis / 1000L}s"
        val minutes = elapsedMillis / 60000L
        return if (minutes >= 60L) "${minutes / 60L}h${minutes % 60L}m" else "${minutes}m"
    }

    private fun samplePerformanceTrend(snapshot: IslandDataManager.PerformanceSnapshot) {
        val now = System.currentTimeMillis()
        if (now - lastPerformanceSampleAt < sampleIntervalMillis) return
        lastPerformanceSampleAt = now
        appendTrend(cpuTrend, snapshot.cpuUsagePercent?.toFloat() ?: 0f)
        appendTrend(gpuTrend, snapshot.gpuUsagePercent?.toFloat() ?: 0f)
        appendTrend(memoryTrend, snapshot.memoryUsagePercent?.toFloat() ?: 0f)
    }

    private fun appendTrend(trend: ArrayDeque<Float>, value: Float) {
        trend.addLast(value.coerceIn(0f, 100f))
        while (trend.size > PERFORMANCE_TREND_POINTS) trend.removeFirst()
    }

    private fun drawPerformanceChart(input: PerformanceChartInput, darkMode: Boolean): Bitmap {
        val density = input.density
        val width = 660
        val height = 128
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val horizontalPadding = 3f * density
        val verticalPadding = 4f * density
        val chartWidth = width - horizontalPadding * 2f
        val chartHeight = height - verticalPadding * 2f
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkMode) Color.argb(24, 255, 255, 255) else Color.argb(28, 0, 0, 0)
            strokeWidth = density
        }
        val cpuLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkMode) Color.rgb(70, 190, 240) else Color.rgb(0, 118, 158)
            strokeWidth = 2f * density
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val ramLinePaint = Paint(cpuLinePaint).apply {
            color = if (darkMode) Color.rgb(117, 212, 130) else Color.rgb(40, 122, 48)
        }
        val gpuLinePaint = Paint(cpuLinePaint).apply {
            color = if (darkMode) Color.rgb(255, 184, 107) else Color.rgb(168, 82, 0)
        }
        val cpuFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(cpuLinePaint.color, if (darkMode) 42 else 50)
            style = Paint.Style.FILL
        }
        val ramFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(ramLinePaint.color, if (darkMode) 30 else 42)
            style = Paint.Style.FILL
        }
        val gpuFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(gpuLinePaint.color, if (darkMode) 24 else 38)
            style = Paint.Style.FILL
        }
        for (row in 0..4) {
            val y = verticalPadding + chartHeight * row / 4f
            canvas.drawLine(horizontalPadding, y, width - horizontalPadding, y, gridPaint)
        }
        for (column in 0..6) {
            val x = horizontalPadding + chartWidth * column / 6f
            canvas.drawLine(x, verticalPadding, x, height - verticalPadding, gridPaint)
        }
        drawTrend(
            canvas = canvas,
            values = input.memory,
            width = chartWidth,
            height = chartHeight,
            offsetX = horizontalPadding,
            offsetY = verticalPadding,
            linePaint = ramLinePaint,
            fillPaint = ramFillPaint,
        )
        drawTrend(
            canvas = canvas,
            values = input.gpu,
            width = chartWidth,
            height = chartHeight,
            offsetX = horizontalPadding,
            offsetY = verticalPadding,
            linePaint = gpuLinePaint,
            fillPaint = gpuFillPaint,
        )
        drawTrend(
            canvas = canvas,
            values = input.cpu,
            width = chartWidth,
            height = chartHeight,
            offsetX = horizontalPadding,
            offsetY = verticalPadding,
            linePaint = cpuLinePaint,
            fillPaint = cpuFillPaint,
        )
        return bitmap
    }

    private fun withAlpha(color: Int, alpha: Int): Int = Color.argb(
        alpha,
        Color.red(color),
        Color.green(color),
        Color.blue(color),
    )

    private fun drawTrend(
        canvas: Canvas,
        values: List<Float>,
        width: Float,
        height: Float,
        offsetX: Float,
        offsetY: Float,
        linePaint: Paint,
        fillPaint: Paint,
    ) {
        if (values.size < 2) return
        val step = width / (PERFORMANCE_TREND_POINTS - 1)
        val start = PERFORMANCE_TREND_POINTS - values.size
        val linePath = Path()
        var firstX = 0f
        var lastX = 0f
        values.forEachIndexed { index, value ->
            val x = offsetX + (start + index) * step
            val y = offsetY + height * (1f - value / 100f)
            if (index == 0) {
                firstX = x
                linePath.moveTo(x, y)
            } else {
                linePath.lineTo(x, y)
            }
            lastX = x
        }
        val fillPath = Path(linePath).apply {
            lineTo(lastX, offsetY + height)
            lineTo(firstX, offsetY + height)
            close()
        }
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, linePaint)
    }

    private fun formatPercent(value: Double?): String =
        value?.let { "${it.roundToInt().coerceIn(0, 100)}%" } ?: "--%"

    private fun formatRate(bytesPerSecond: Double): String {
        val value = bytesPerSecond.coerceAtLeast(0.0)
        return when {
            value >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1fM", value / 1024.0 / 1024.0)
            value >= 1024.0 -> String.format(Locale.US, "%.0fK", value / 1024.0)
            else -> "${value.roundToInt()}B"
        }
    }

    private var requestedIconPath = ""
    private var loadedIconPath = ""
    private var cachedCustomIcon: Icon? = null
    private var iconDecodePending = false

    fun loadCustomIcon(path: String): Icon? {
        requestedIconPath = path
        if (path.isBlank()) return null
        if (loadedIconPath == path) return cachedCustomIcon
        if (!iconDecodePending) scheduleIconDecode(path)
        return null
    }

    private fun scheduleIconDecode(path: String) {
        iconDecodePending = true
        panelWorker.execute {
            val icon = decodeCustomIcon(path)
            mainHandler.post {
                iconDecodePending = false
                val requested = requestedIconPath
                if (requested != path) {
                    if (requested.isNotBlank() && requested != loadedIconPath) scheduleIconDecode(requested)
                    return@post
                }
                loadedIconPath = path
                cachedCustomIcon = icon
                if (icon != null && iconPath() == path) {
                    cachedPanelFocusContent = null
                    onIconReady()
                }
            }
        }
    }

    private fun decodeCustomIcon(path: String): Icon? {
        return runCatching {
            val file = File(path)
            if (!file.isFile || !file.canRead()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > 512 || bounds.outHeight / sampleSize > 512) {
                sampleSize *= 2
            }
            val bitmap = BitmapFactory.decodeFile(
                path,
                BitmapFactory.Options().apply { inSampleSize = sampleSize },
            ) ?: return null
            Icon.createWithBitmap(bitmap)
        }.getOrNull()
    }

    private data class PanelPalette(
        val primary: Int,
        val secondary: Int,
        val tertiary: Int,
        val cpu: Int,
        val gpu: Int,
        val memory: Int,
        val dark: Boolean,
    ) {
        val progressTrack: Int
            get() = Color.argb(
                if (dark) 40 else 31,
                Color.red(primary),
                Color.green(primary),
                Color.blue(primary),
            )

        companion object {
            val LIGHT = PanelPalette(
                primary = Color.argb(230, 0, 0, 0),
                secondary = Color.argb(166, 0, 0, 0),
                tertiary = Color.argb(115, 0, 0, 0),
                cpu = Color.rgb(0, 118, 158),
                gpu = Color.rgb(168, 82, 0),
                memory = Color.rgb(40, 122, 48),
                dark = false,
            )
            val DARK = PanelPalette(
                primary = Color.WHITE,
                secondary = Color.argb(191, 255, 255, 255),
                tertiary = Color.argb(143, 255, 255, 255),
                cpu = Color.rgb(114, 214, 255),
                gpu = Color.rgb(255, 184, 107),
                memory = Color.rgb(158, 228, 147),
                dark = true,
            )
            val AOD = DARK

            fun fromPrimary(primary: Int): PanelPalette {
                val useLightForeground = isLightColor(primary)
                return if (useLightForeground) {
                    DARK.copy(
                        primary = primary,
                        secondary = withAlpha(primary, 191),
                        tertiary = withAlpha(primary, 143),
                    )
                } else {
                    LIGHT.copy(
                        primary = primary,
                        secondary = withAlpha(primary, 166),
                        tertiary = withAlpha(primary, 115),
                    )
                }
            }

            private fun withAlpha(color: Int, alpha: Int): Int = Color.argb(
                alpha,
                Color.red(color),
                Color.green(color),
                Color.blue(color),
            )

            private fun isLightColor(color: Int): Boolean =
                Color.red(color) * 299 + Color.green(color) * 587 +
                        Color.blue(color) * 114 >= 128000
        }
    }

    private data class ChargingSample(
        val elapsedMillis: Long,
        val powerWatt: Double?,
        val levelPercent: Double?,
        val temperatureCelsius: Double?,
    )

    private enum class ChargingChartMode(
        val labelRes: Int,
        val darkColor: Int,
        val lightColor: Int,
        val defaultMax: Double,
    ) {
        POWER(R.string.island_panel_power, Color.rgb(93, 220, 145), Color.rgb(20, 125, 68), 20.0),
        LEVEL(R.string.island_panel_battery_level, Color.rgb(100, 190, 255), Color.rgb(0, 103, 170), 100.0),
        TEMPERATURE(R.string.island_panel_temperature, Color.rgb(255, 176, 90), Color.rgb(174, 78, 0), 45.0);

        fun color(darkMode: Boolean): Int = if (darkMode) darkColor else lightColor

        fun next(): ChargingChartMode = entries[(ordinal + 1) % entries.size]

        fun value(sample: ChargingSample): Double? = when (this) {
            POWER -> sample.powerWatt
            LEVEL -> sample.levelPercent
            TEMPERATURE -> sample.temperatureCelsius
        }

        fun axisMax(rawMax: Double): Double = when (this) {
            POWER -> ((rawMax.coerceAtLeast(5.0) / 5.0).toInt() + 1) * 5.0
            LEVEL -> 100.0
            TEMPERATURE -> ((rawMax.coerceAtLeast(30.0) / 5.0).toInt() + 1) * 5.0
        }

        fun formatAxis(value: Double): String = when (this) {
            POWER -> "${value.roundToInt()}W"
            LEVEL -> "${value.roundToInt()}%"
            TEMPERATURE -> "${value.roundToInt()}°"
        }
    }

    private companion object {
        private const val PERFORMANCE_TREND_POINTS = 24
        private const val CHARGING_MAX_SAMPLES = 120
        private const val CHARGING_SAMPLE_INTERVAL_MS = 5000L
        private const val CHARGING_MODE_REQUEST_CODE = 0x434847
    }
}

internal const val ACTION_SWITCH_CHARGING_CHART = "io.github.hyperisland.action.SWITCH_CHARGING_CHART"
