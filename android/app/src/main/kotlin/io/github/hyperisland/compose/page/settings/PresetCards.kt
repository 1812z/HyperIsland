package io.github.hyperisland.compose.page.settings

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.data.ConfigPreset
import io.github.hyperisland.compose.data.HUB_STATUS_PUBLISHED
import io.github.hyperisland.compose.data.HUB_STATUS_REJECTED
import io.github.hyperisland.compose.data.isRemoteVersionNewer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.CloudFill
import top.yukonga.miuix.kmp.icon.symbol.Contacts
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Help
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.icon.symbol.Report
import top.yukonga.miuix.kmp.icon.symbol.Timer
import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 手机（窄屏）下预设卡片高度。 */
private val PresetCardHeight = 144.dp

/** 平板等宽屏下卡片更宽，正文多显示一行，高度相应加高一行（body2 单行约 20dp + 一点余量）。 */
private val PresetCardWideExtraHeight = 28.dp

/** 卡片背景水印的边长：够大才有「背景」感；它不占布局，不会挤到正文。 */
private val PresetBadgeSize = 76.dp

/** 中性水印（已上传 / 云端有新版本）的不透明度：只是背景气氛，压到近乎透明。 */
private const val PresetBadgeNeutralAlpha = 0.10f

/** 状态水印（审核中 / 已被拒）的不透明度：靠色相区分，但不能盖过压在上面的正文。 */
private const val PresetBadgeStatusAlpha = 0.22f

/**
 * 卡片背景水印的内容：图标 + 已解析的取色。
 *
 * 中性状态（已上传 / 云端有新版本）用黑白水印；审核中用警告色、被拒用错误色，
 * 色相与 App 内其余「警告 / 错误」提示保持一致。
 */
internal data class PresetCardBadge(val icon: ImageVector, val tint: Color)

/**
 * 水印的语义色调。
 *
 * 判定只产出色调、不产出颜色：具体颜色要在组合期按深浅色主题解析（见 [presetBadgeColor]），
 * 所以这一层刻意保持非组合，可以被任意列表项直接调用。
 */
internal enum class PresetBadgeTone { Neutral, Warning, Error }

/** 未解析颜色的水印描述。 */
internal data class PresetBadgeSpec(val icon: ImageVector, val tone: PresetBadgeTone)

/**
 * 卡片状态水印的判定。
 *
 * 本地预设：没上传过 → 无；审核中 → `Timer`（警告色）；被拒 → `Report`（错误色）；
 * 已发布 → `CloudFill`（黑白水印）。
 *
 * 云端预设：仅当本机缓存过的正文版本落后于列表版本时显示 `Update`（黑白水印）。
 * 从没缓存过正文的那条不显示——本机没有旧内容需要更新。
 */
internal fun ConfigPreset.presetBadgeSpec(cachedVersion: String?): PresetBadgeSpec? = when {
    local -> when {
        hubId.isBlank() -> null
        hubStatus == HUB_STATUS_REJECTED -> PresetBadgeSpec(MiuixIcons.Symbol.Report.imageVector, PresetBadgeTone.Error)
        hubStatus == HUB_STATUS_PUBLISHED -> PresetBadgeSpec(MiuixIcons.Symbol.CloudFill.imageVector, PresetBadgeTone.Neutral)
        else -> PresetBadgeSpec(MiuixIcons.Symbol.Timer.imageVector, PresetBadgeTone.Warning)
    }
    cachedVersion != null && isRemoteVersionNewer(version, cachedVersion) ->
        PresetBadgeSpec(MiuixIcons.Symbol.Update.imageVector, PresetBadgeTone.Neutral)
    else -> null
}

/** 把语义色调解析成最终颜色（含透明度），随深浅色主题变化。 */
@Composable
internal fun presetBadgeColor(tone: PresetBadgeTone): Color = when (tone) {
    PresetBadgeTone.Neutral -> presetWatermarkColor()
    PresetBadgeTone.Warning -> presetWarningColor()
    PresetBadgeTone.Error -> MiuixTheme.colorScheme.error.copy(alpha = PresetBadgeStatusAlpha)
}

/** 中性水印色：深色主题取纯白、浅色主题取纯黑，再压到几乎透明。 */
@Composable
private fun presetWatermarkColor(): Color =
    (if (isSystemInDarkTheme()) Color.White else Color.Black).copy(alpha = PresetBadgeNeutralAlpha)

/**
 * 警告色基准：Miuix 主题没有 warning 槽位，沿用 OverviewPage / OnboardingPage 的琥珀配色
 * （浅色 `#704D00` / 深色 `#FFD978`），保证 App 内「警告」始终是同一个色。
 */
@Composable
internal fun presetWarningTint(): Color =
    if (MiuixTheme.colorScheme.background.luminance() > 0.5f) Color(0xFF704D00) else Color(0xFFFFD978)

/** 警告色水印：在 [presetWarningTint] 基础上压到接近透明。 */
@Composable
private fun presetWarningColor(): Color =
    presetWarningTint().copy(alpha = PresetBadgeStatusAlpha)

/**
 * 设置页顶部的预设入口卡片。使用 Miuix 默认（信息）卡片配色，不指定颜色。
 */
@Composable
internal fun PresetEntryCard(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AppCard(
        modifier = modifier.fillMaxWidth(),
        showIndication = true,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.Help.imageVector,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MiuixTheme.textStyles.body1,
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = MiuixIcons.Symbol.Next.imageVector,
                contentDescription = null,
                modifier = Modifier.size(width = 10.dp, height = 16.dp),
            )
        }
    }
}

/**
 * 单个预设卡片：固定高度，标题、副标题、分割线、作者与下载量。
 *
 * [wide] 为 true 时（平板等宽屏，卡片比手机宽）再加高一行并让正文多显示一行。
 *
 * [badge] 非空时在**整张卡片的右下角**画一枚背景水印（[PresetCardWatermark]）：
 * 先画图标、正文压在其上，只表达状态，不参与布局。
 */
@Composable
internal fun PresetConfigCard(
    preset: ConfigPreset,
    showDownloads: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    badge: PresetCardBadge? = null,
) {
    AppCard(
        modifier = modifier
            .fillMaxWidth()
            .height(if (wide) PresetCardHeight + PresetCardWideExtraHeight else PresetCardHeight),
        showIndication = true,
        onClick = onClick,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 水印先画、正文压在其上：位置固定在整张卡片的右下角，不进布局、不挤占正文。
            // 允许与底部的作者 / 下载量一行重叠——它是很淡的背景，不会盖住文字。
            badge?.let { PresetCardWatermark(icon = it.icon, tint = it.tint) }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            ) {
                Text(
                    text = preset.title,
                    style = MiuixTheme.textStyles.headline2,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = preset.content,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = if (wide) 3 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PresetMetaItem(
                        icon = MiuixIcons.Symbol.Contacts.imageVector,
                        text = preset.author,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (showDownloads) {
                        Spacer(Modifier.width(8.dp))
                        PresetMetaItem(
                            icon = MiuixIcons.Symbol.Download.imageVector,
                            text = formatDownloadCount(preset.downloads),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 卡片背景水印：一个图标，铺在正文之下、贴在**整张卡片的右下角**。
 *
 * 刻意画得很大又很淡——它是背景而不是角标，正文压在上面必须照样清楚。
 * 复用方式就是 `PresetCardWatermark(icon = MiuixIcons.Symbol.Settings.imageVector, tint = ...)`。
 */
@Composable
private fun BoxScope.PresetCardWatermark(
    icon: ImageVector,
    tint: Color,
) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .size(PresetBadgeSize),
    )
}

@Composable
private fun PresetMetaItem(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 把 epoch 毫秒转成本地可读时间；解析失败或未设置时返回空串。 */
internal fun formatPresetTime(epochMillis: Long): String {
    if (epochMillis <= 0L) return ""
    return runCatching {
        Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }.getOrDefault("")
}

internal fun formatDownloadCount(count: Long): String =
    if (count < 1000) {
        count.toString()
    } else {
        String.format(java.util.Locale.ROOT, "%.1fk", count / 1000.0)
    }
