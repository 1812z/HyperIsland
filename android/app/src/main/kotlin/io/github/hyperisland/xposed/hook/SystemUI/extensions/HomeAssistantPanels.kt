package io.github.hyperisland.xposed.hook.SystemUI.extensions

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.Icon
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.github.hyperisland.homeassistant.HaEntity
import io.github.hyperisland.homeassistant.HomeAssistantIconResolver
import io.github.hyperisland.homeassistant.HaSubscription
import io.github.hyperisland.homeassistant.HaTemplate
import io.github.hyperisland.homeassistant.HaTemplateType
import io.github.hyperisland.xposed.utils.moduleContext
import java.util.concurrent.ConcurrentHashMap
import android.view.View
import android.widget.RemoteViews
import android.app.PendingIntent

internal const val EXTRA_SUBSCRIPTION_ID = "ha_subscription_id"
internal const val ACTION_SWITCH_CHARGING_CHART = "io.github.hyperisland.action.HA_SWITCH_CHARGING_CHART"

internal fun percentText(percent: Float?): String = percent?.let { "${it.toInt()}%" } ?: "--%"

internal class HomeAssistantPanels(
    private val snapshotEntities: () -> Map<String, HaEntity>,
    private val panelLogo: (HaSubscription, Map<String, HaEntity>) -> Icon?,
    private val focusIconName: (HaSubscription, Map<String, HaEntity>) -> String?,
) {
    fun nextChargingMode(id: String) {
        val current = chargingModes[id] ?: HaChargingMode.POWER
        chargingModes[id] = HaChargingMode.entries[(current.ordinal + 1) % HaChargingMode.entries.size]
    }

    private val chargingHistory = ConcurrentHashMap<String, ArrayDeque<HaChargingSample>>()
    private val chargingModes = ConcurrentHashMap<String, HaChargingMode>()

    /**
     * 焦点面板统一入口（自定义模板没有面板时返回 null）：
     * 充电模板与设备面板模板各自返回 日间 / 夜间 / 展开 / 息屏 四份 RemoteViews。
     */
    fun panelRemoteViews(
        context: Context,
        subscription: HaSubscription,
    ): HaPanelViews? = when {
        !subscription.focusEnabled -> null
        subscription.templateType == HaTemplateType.CHARGING -> chargingRemoteViews(context, subscription)
        subscription.templateType == HaTemplateType.DEVICE -> deviceRemoteViews(context, subscription)
        else -> null
    }

    /**
     * 一套焦点面板需要的四份 RemoteViews。
     *
     * 息屏那一份必须单独给：`miui.focus.rvAod` 缺省时系统会回退用日间那份渲染 AOD，
     * 而 AOD 是黑底 —— 日间那份是给亮屏用的黑字，落到息屏就是一片黑（表现：亮屏正常、息屏变黑）。
     *
     * 各槽位会各序列化一次，所以能复用的（展开、息屏）就复用同一个实例。
     */
    data class HaPanelViews(
        /** 亮屏日间 → `miui.focus.rv`。 */
        val light: RemoteViews,
        /** 亮屏夜间 → `miui.focus.rvNight`。 */
        val night: RemoteViews,
        /** 展开态 → `miui.focus.rv.island.expand`。 */
        val expand: RemoteViews,
        /** 息屏 → `miui.focus.rvAod` / `miui.focus.rv.fullAod`。 */
        val aod: RemoteViews,
    )

    /** Home Assistant 充电模板使用与 KeepIsland 相同的 RemoteViews 布局。 */
    private fun chargingRemoteViews(
        context: Context,
        subscription: HaSubscription,
    ): HaPanelViews {
        val values = snapshotEntities()
        fun value(id: String, attribute: String): String {
            val entity = values[id] ?: return ""
            val raw = entity.valueOf(attribute)
            if (raw.isBlank()) return ""
            if (attribute.isBlank() || attribute == HaEntity.ATTRIBUTE_STATE) {
                return entity.displayValue
            }
            return raw
        }
        val power = value(subscription.chargingPowerEntityId, subscription.chargingPowerAttribute).ifBlank { "--W" }
        val current = value(subscription.chargingCurrentEntityId, subscription.chargingCurrentAttribute).ifBlank { "--A" }
        val voltage = value(subscription.chargingVoltageEntityId, subscription.chargingVoltageAttribute).ifBlank { "--V" }
        val mode = chargingModes[subscription.id] ?: HaChargingMode.POWER
        val history = chargingHistory.getOrPut(subscription.id) { ArrayDeque() }
        val samples = synchronized(history) {
            val now = android.os.SystemClock.elapsedRealtime()
            history.addLast(
                HaChargingSample(
                    now,
                    parseMeasurement(power),
                    parseMeasurement(current),
                    parseMeasurement(voltage),
                ),
            )
            while (history.size > 120) history.removeFirst()
            history.toList()
        }
        val switchIntent = PendingIntent.getBroadcast(context, subscription.notifId, Intent(ACTION_SWITCH_CHARGING_CHART).setPackage(context.packageName).putExtra(EXTRA_SUBSCRIPTION_ID, subscription.id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val primary = when (mode) {
            HaChargingMode.POWER -> power
            HaChargingMode.CURRENT -> current
            HaChargingMode.VOLTAGE -> voltage
        }
        val moduleContext = context.moduleContext()
        val modeLabel = moduleContext.getString(when (mode) {
            HaChargingMode.POWER -> io.github.hyperisland.R.string.island_panel_power
            HaChargingMode.CURRENT -> io.github.hyperisland.R.string.island_panel_current
            HaChargingMode.VOLTAGE -> io.github.hyperisland.R.string.island_panel_voltage
        })
        val iconName = focusIconName(subscription, values)
        // 曲线位图只画两张（日/夜），夜间那张给夜间/展开/息屏三份复用 —— 同一个 Bitmap 实例
        // 在同一 Binder 事务里只会序列化一次，能省掉三分之二体积。
        val lightChart = chargingChart(samples, dark = false, mode = mode)
        val darkChart = chargingChart(samples, dark = true, mode = mode)
        fun build(primaryColor: Int, secondaryColor: Int, chart: Bitmap, dark: Boolean, interactive: Boolean = true): RemoteViews = RemoteViews(moduleContext.packageName, io.github.hyperisland.R.layout.focus_notification_charging).apply {
            setTextViewText(io.github.hyperisland.R.id.charging_primary, primary)
            setTextViewText(io.github.hyperisland.R.id.charging_details, "$current · $voltage")
            setTextViewText(io.github.hyperisland.R.id.charging_mode, modeLabel)
            setTextColor(io.github.hyperisland.R.id.charging_primary, primaryColor)
            setTextColor(io.github.hyperisland.R.id.charging_details, secondaryColor)
            setTextColor(io.github.hyperisland.R.id.charging_mode, secondaryColor)
            setImageViewBitmap(io.github.hyperisland.R.id.charging_chart, chart)
            // 焦点通知面板同样调用 MDI 图标：直接拿数据源实体的 `mdi:*` 渲染成位图。
            val glyph = iconName?.let {
                HomeAssistantIconResolver.renderBitmap(it, context, if (dark) Color.WHITE else Color.BLACK)
            }
            if (glyph != null) {
                setImageViewBitmap(io.github.hyperisland.R.id.charging_icon, glyph)
                setViewVisibility(io.github.hyperisland.R.id.charging_icon, View.VISIBLE)
            } else {
                setViewVisibility(io.github.hyperisland.R.id.charging_icon, View.GONE)
            }
            if (interactive) {
                setOnClickPendingIntent(io.github.hyperisland.R.id.charging_mode, switchIntent)
                setOnClickPendingIntent(io.github.hyperisland.R.id.charging_chart_container, switchIntent)
            } else {
                // 息屏（AOD）没有触摸，按 KeepIsland 同口径把模式按钮收起来。
                setViewVisibility(io.github.hyperisland.R.id.charging_mode, View.GONE)
            }
        }
        // 日间 / 夜间两份 + 息屏一份（展开复用夜间）：系统按 rv / rvNight / rv.island.expand / rvAod 取。
        val light = build(Color.BLACK, Color.DKGRAY, lightChart, dark = false)
        val dark = build(Color.WHITE, Color.LTGRAY, darkChart, dark = true)
        // 息屏单独一份：AOD 不接受触摸，模式按钮收起（与 KeepIsland 充电面板同口径）。
        val aod = build(Color.WHITE, Color.LTGRAY, darkChart, dark = true, interactive = false)
        return HaPanelViews(light = light, night = dark, expand = dark, aod = aod)
    }
    private fun chargingChart(samples: List<HaChargingSample>, dark: Boolean, mode: HaChargingMode): Bitmap {
        // 位图会随通知 extras 走 Binder（nm.notify）：原设计 660x168 单张就 443KB，
        // 日间 + 夜间两张几乎顶满 1MB 事务上限，所以整体等比缩到 500x128。
        val width = 500f
        val height = 128f
        val k = width / 660f
        val bitmap = Bitmap.createBitmap(width.toInt(), height.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val left = 78f * k
        val right = width - 10f * k
        val bottom = height - 25f * k
        val top = 24f * k
        val lineColor = when (mode) {
            HaChargingMode.POWER -> if (dark) Color.rgb(93, 220, 145) else Color.rgb(20, 125, 68)
            HaChargingMode.CURRENT -> if (dark) Color.rgb(100, 190, 255) else Color.rgb(0, 103, 170)
            HaChargingMode.VOLTAGE -> if (dark) Color.rgb(255, 176, 90) else Color.rgb(174, 78, 0)
        }
        val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.argb(25, 255, 255, 255) else Color.argb(30, 0, 0, 0)
            strokeWidth = 1f
        }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor; strokeWidth = 2f; style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(if (dark) 38 else 48, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor))
            style = Paint.Style.FILL
        }
        val labels = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.argb(145, 255, 255, 255) else Color.argb(160, 0, 0, 0)
            textSize = 18f * k
        }
        val values = samples.mapNotNull { sample ->
            val value = when (mode) {
                HaChargingMode.POWER -> sample.power
                HaChargingMode.CURRENT -> sample.current
                HaChargingMode.VOLTAGE -> sample.voltage
            }
            value?.let { sample.elapsed to it }
        }
        val max = when (mode) {
            HaChargingMode.POWER -> ((values.maxOfOrNull { it.second } ?: 5.0).coerceAtLeast(5.0) / 5.0).toInt().plus(1) * 5.0
            HaChargingMode.CURRENT -> ((values.maxOfOrNull { it.second } ?: 1.0).coerceAtLeast(1.0) / 1.0).toInt().plus(1).toDouble()
            HaChargingMode.VOLTAGE -> ((values.maxOfOrNull { it.second } ?: 5.0).coerceAtLeast(5.0) / 5.0).toInt().plus(1) * 5.0
        }
        for (row in 0..2) {
            val y = top + (bottom - top) * row / 2f
            canvas.drawLine(left, y, right, y, grid)
            val suffix = when (mode) { HaChargingMode.POWER -> "W"; HaChargingMode.CURRENT -> "A"; HaChargingMode.VOLTAGE -> "V" }
            canvas.drawText("${(max * (2 - row) / 2.0).toInt()}$suffix", 4f, y + 6f * k, labels)
        }
        canvas.drawText("0", left, height - 4f * k, labels)
        if (values.size >= 2) {
            val first = values.first().first
            val elapsed = (values.last().first - first).coerceAtLeast(1L).toFloat()
            val path = android.graphics.Path()
            var firstX = left
            var lastX = left
            values.forEachIndexed { index, (time, value) ->
                val x = left + (right - left) * (time - first) / elapsed
                val y = bottom - (bottom - top) * (value / max).coerceIn(0.0, 1.0).toFloat()
                if (index == 0) { path.moveTo(x, y); firstX = x } else path.lineTo(x, y)
                lastX = x
            }
            val fillPath = android.graphics.Path(path).apply { lineTo(lastX, bottom); lineTo(firstX, bottom); close() }
            canvas.drawPath(fillPath, fill)
            canvas.drawPath(path, line)
        }
        return bitmap
    }

    /**
     * 设备面板模板：复用 KeepIsland 的设备布局（左侧图标 + 3 行文本 + 1~2 条百分比进度）。
     *
     * 与 KeepIsland 不同的是，这里所有文本都来自订阅里的自定义模板，进度来自用户选择的百分比实体，
     * 左侧图标可以是本地图片，也可以是某个 image / camera 实体的图片（异步下载，见 [panelLogo]）。
     */
    private fun deviceRemoteViews(
        context: Context,
        subscription: HaSubscription,
    ): HaPanelViews {
        val values = snapshotEntities()
        val lines = HaTemplate.deviceLines(subscription, values)
        val left = values[subscription.deviceLeftEntityId]?.let(HaTemplate::percentOf)
        val metricCount = subscription.deviceMetricCount.coerceIn(1, 2)
        val right = if (metricCount >= 2) {
            values[subscription.deviceRightEntityId]?.let(HaTemplate::percentOf)
        } else {
            null
        }
        val logo = panelLogo(subscription, values)
        // 颜色必须显式下发：RemoteViews 是在 SystemUI/超级岛插件进程里膨胀的，布局里的
        // `@color/focus_panel_text_*` 取不到本应用的夜间限定符，只引用资源的话恒为日间黑字。
        // 口径与 KeepIsland 的 PanelPalette、以及本文件的充电面板完全一致。
        fun build(palette: HaPanelPalette): RemoteViews = RemoteViews(
            context.moduleContext().packageName,
            io.github.hyperisland.R.layout.focus_notification_device,
        ).apply {
            setTextViewText(io.github.hyperisland.R.id.device_name, lines[0])
            setTextViewText(io.github.hyperisland.R.id.device_chipset, lines[1])
            setTextViewText(io.github.hyperisland.R.id.device_uptime, lines[2])
            setTextViewText(io.github.hyperisland.R.id.device_cpu_label, entityTitleOf(subscription.deviceLeftEntityId, values))
            setTextViewText(io.github.hyperisland.R.id.device_memory_label, entityTitleOf(subscription.deviceRightEntityId, values))
            setTextViewText(io.github.hyperisland.R.id.device_cpu_value, percentText(left))
            setTextViewText(io.github.hyperisland.R.id.device_memory_value, percentText(right))
            setProgressBar(io.github.hyperisland.R.id.device_cpu_progress, 100, (left ?: 0f).toInt(), false)
            setProgressBar(io.github.hyperisland.R.id.device_memory_progress, 100, (right ?: 0f).toInt(), false)
            setTextColor(io.github.hyperisland.R.id.device_name, palette.primary)
            setTextColor(io.github.hyperisland.R.id.device_chipset, palette.secondary)
            setTextColor(io.github.hyperisland.R.id.device_uptime, palette.tertiary)
            setTextColor(io.github.hyperisland.R.id.device_cpu_label, palette.secondary)
            setTextColor(io.github.hyperisland.R.id.device_memory_label, palette.secondary)
            setTextColor(io.github.hyperisland.R.id.device_cpu_value, palette.primary)
            setTextColor(io.github.hyperisland.R.id.device_memory_value, palette.primary)
            setColorStateList(
                io.github.hyperisland.R.id.device_cpu_progress,
                "setProgressTintList",
                ColorStateList.valueOf(palette.primary),
            )
            setColorStateList(
                io.github.hyperisland.R.id.device_cpu_progress,
                "setProgressBackgroundTintList",
                ColorStateList.valueOf(palette.track),
            )
            setColorStateList(
                io.github.hyperisland.R.id.device_memory_progress,
                "setProgressTintList",
                ColorStateList.valueOf(palette.primary),
            )
            setColorStateList(
                io.github.hyperisland.R.id.device_memory_progress,
                "setProgressBackgroundTintList",
                ColorStateList.valueOf(palette.track),
            )
            // 每帧都必须显式写可见性：RemoteViews 的更新会落在同一个已膨胀的视图上，
            // 少写一次就会沿用上一帧的状态（数量从 2 改成 1 后右列不会消失）。
            setViewVisibility(
                io.github.hyperisland.R.id.device_metric_right,
                if (metricCount >= 2) View.VISIBLE else View.GONE,
            )
            if (logo != null) {
                setImageViewIcon(io.github.hyperisland.R.id.device_logo, logo)
                setViewVisibility(io.github.hyperisland.R.id.device_logo, View.VISIBLE)
            } else {
                // 实体图片是异步下载的：没就绪时先留空（保留左侧空位，避免文字左右跳动）。
                setViewVisibility(io.github.hyperisland.R.id.device_logo, View.INVISIBLE)
            }
        }
        // 日间 / 夜间两份（展开与息屏复用夜间）：系统按 rv / rvNight / rvAod 选，翻夜与息屏都不用重建。
        val light = build(HaPanelPalette.LIGHT)
        val dark = build(HaPanelPalette.DARK)
        return HaPanelViews(light = light, night = dark, expand = dark, aod = dark)
    }

    /**
     * 设备面板的深浅色字色。
     *
     * 为什么不能只靠 `values-night`：RemoteViews 的布局是在 SystemUI（超级岛插件）进程里膨胀的，
     * 那一侧解析本应用资源时拿不到夜间限定符，`@color/focus_panel_text_*` 会恒定取到日间黑字，
     * 表现就是夜间设备面板一片黑。所以必须按日/夜各构建一份 RemoteViews 并显式设色。
     *
     * 数值与 `values/colors.xml` / `values-night/colors.xml` 及 KeepIsland 的 `PanelPalette` 对齐。
     */
    private data class HaPanelPalette(
        val primary: Int,
        val secondary: Int,
        val tertiary: Int,
        val track: Int,
    ) {
        companion object {
            val LIGHT = HaPanelPalette(
                primary = Color.argb(230, 0, 0, 0),
                secondary = Color.argb(166, 0, 0, 0),
                tertiary = Color.argb(115, 0, 0, 0),
                track = Color.argb(31, 0, 0, 0),
            )
            val DARK = HaPanelPalette(
                primary = Color.WHITE,
                secondary = Color.argb(191, 255, 255, 255),
                tertiary = Color.argb(143, 255, 255, 255),
                track = Color.argb(40, 255, 255, 255),
            )
        }
    }

    private fun entityTitleOf(entityId: String, values: Map<String, HaEntity>): String =
        values[entityId]?.title.orEmpty()

    private fun parseMeasurement(value: String): Double? =
        Regex("[-+]?\\d+(?:[.,]\\d+)?").find(value)?.value?.replace(',', '.')?.toDoubleOrNull()

    private data class HaChargingSample(val elapsed: Long, val power: Double?, val current: Double?, val voltage: Double?)
    private enum class HaChargingMode { POWER, CURRENT, VOLTAGE }
}
