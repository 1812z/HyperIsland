package io.github.hyperisland.xposed.hook.ScreenRecorder

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.WindowManager
import androidx.core.content.edit
import io.github.hyperisland.R
import io.github.hyperisland.screenrecorder.RecorderSnapshot
import io.github.hyperisland.screenrecorder.ScreenRecorderContract

internal const val MODULE_PACKAGE = "io.github.hyperisland"
private const val SETTINGS_ACTION =
    "android.service.quicksettings.action.QS_TILE_PREFERENCES"

internal fun showRecorderDialog(
    context: Context,
    settingsActivity: String,
    recorderSnapshot: RecorderSnapshot,
    onDismiss: () -> Unit,
    requestRecorderStart: (Context) -> Unit,
) {
    val contentContext = screenRecorderContentContext(context)
    val text = screenRecorderUiText(contentContext)
    if (recorderSnapshot.isSessionActive) {
        ScreenRecorderDialogInjector.show(
            context = context,
            contentContext = contentContext,
            text = text,
            resolutions = emptyList(),
            sounds = emptyList(),
            initialResolution = "",
            initialSound = 0,
            recordingSnapshot = recorderSnapshot,
            onCancel = {
                onDismiss()
            },
            onOpenSettings = {},
            onStart = { _, _, _ -> },
            onPause = {
                ScreenRecorderControlClient.pause()
            },
            onResume = {
                ScreenRecorderControlClient.resume()
            },
            onStop = {
                onDismiss()
                ScreenRecorderControlClient.stop()
            },
        )
        return
    }

    val prefs = recorderPreferences(context)
    val currentResolution = prefs.getString(
        ScreenRecorderContract.PREF_RESOLUTION,
        "",
    ).orEmpty()
    val discoveredResolutions = readRecorderResolutions(context)
    val resolutions = if (
        currentResolution.isNotBlank() &&
        discoveredResolutions.none { it.second == currentResolution }
    ) {
        listOf(text.currentSettingValue(formatResolution(currentResolution)) to currentResolution) +
            discoveredResolutions
    } else {
        discoveredResolutions
    }
    val currentSound = prefs.getString(ScreenRecorderContract.PREF_SOUND, "0")
        ?.toIntOrNull() ?: 0
    val discoveredSounds = readRecorderSounds(context, currentSound, text)
    val sounds = if (discoveredSounds.none { it.second == currentSound }) {
        listOf(text.currentSetting to currentSound) + discoveredSounds
    } else {
        discoveredSounds
    }
    ScreenRecorderDialogInjector.show(
        context = context,
        contentContext = contentContext,
        text = text,
        resolutions = resolutions,
        sounds = sounds,
        initialResolution = currentResolution,
        initialSound = currentSound,
        recordingSnapshot = null,
        onCancel = {
            onDismiss()
        },
        onOpenSettings = {
            onDismiss()
            openRecorderSettings(context, settingsActivity)
        },
        onStart = { resolution, sound, motionPhoto ->
            onDismiss()
            recorderPreferences(context).edit {
                if (resolution.isNotBlank()) {
                    putString(ScreenRecorderContract.PREF_RESOLUTION, resolution)
                }
                putString(ScreenRecorderContract.PREF_SOUND, sound.toString())
            }
            MotionPhotoSession.arm(context, motionPhoto)
            ScreenRecorderControlClient.reportStarting()
            requestRecorderStart(context)
        },
        onPause = {},
        onResume = {},
        onStop = {},
    )
}

internal fun resolveSettingsActivity(context: Context): String? {
    return context.packageManager.resolveActivity(
        Intent(SETTINGS_ACTION).setPackage(ScreenRecorderContract.TARGET_PACKAGE),
        0,
    )?.activityInfo?.name
}

private fun openRecorderSettings(context: Context, settingsActivity: String) {
    val intent = Intent(SETTINGS_ACTION).apply {
        setClassName(ScreenRecorderContract.TARGET_PACKAGE, settingsActivity)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    PendingIntent.getActivity(
        context,
        0x4853,
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    ).send()
}

@Suppress("DEPRECATION")
private fun readRecorderResolutions(
    context: Context,
): List<Pair<String, String>> {
    val suffix = when (Build.DEVICE) {
        "cappu" -> "_c9"
        "lotus" -> "_f9"
        else -> ""
    }
    val thresholds = readStringArray(
        context,
        "screenrecorder_settings_resolution${suffix}_values",
    ).mapNotNull(String::toIntOrNull)
    val fullValues = readStringArray(
        context,
        "screenrecorder_settings_resolution${suffix}_full_values",
    )
    val metrics = android.util.DisplayMetrics()
    (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
        ?.defaultDisplay
        ?.getRealMetrics(metrics)
    val longEdge = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(2) and -2
    val shortEdge = minOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(2) and -2
    val values = linkedSetOf("$longEdge*$shortEdge")
    if (thresholds.size >= 3 && fullValues.size >= 3) {
        if (shortEdge > thresholds[1]) values += fullValues[1]
        if (shortEdge > thresholds[2]) values += fullValues[2]
    } else {
        if (shortEdge > 1080) values += "1920*1080"
        if (shortEdge > 720) values += "1280*720"
    }
    return values.map { value -> formatResolution(value) to value }
}

private fun readStringArray(context: Context, name: String): List<String> {
    val resourceId = context.resources.getIdentifier(
        name,
        "array",
        ScreenRecorderContract.TARGET_PACKAGE,
    )
    return if (resourceId == 0) {
        emptyList()
    } else {
        runCatching { context.resources.getStringArray(resourceId).toList() }
            .getOrDefault(emptyList())
    }
}

private fun readRecorderSounds(
    context: Context,
    currentSound: Int,
    text: ScreenRecorderUiText,
): List<Pair<String, Int>> {
    val labels = readStringArray(context, "screenrecorder_settings_sound")
    val values = readStringArray(context, "screenrecorder_settings_sound_values")
    val resourceOptions = labels.zip(values).mapNotNull { (label, value) ->
        value.toIntOrNull()?.let { label to it }
    }
    val supportsCombinedSound =
        currentSound == 3 ||
            readSystemPropertyInt("ro.vendor.audio.screenrecorder.bothrecord") > 0
    if (resourceOptions.isNotEmpty()) {
        val options = resourceOptions.toMutableList()
        if (supportsCombinedSound && options.none { it.second == 3 }) {
            options += text.soundDeviceAndMicrophone to 3
        }
        return options
    }

    val fallback = mutableListOf(
        text.soundNone to 0,
        text.soundMicrophone to 1,
        text.soundDevice to 2,
    )
    if (supportsCombinedSound) {
        fallback += text.soundDeviceAndMicrophone to 3
    }
    return fallback
}

private fun readSystemPropertyInt(key: String): Int = runCatching {
    val systemProperties = Class.forName("android.os.SystemProperties")
    val getInt = systemProperties.getDeclaredMethod(
        "getInt",
        String::class.java,
        Integer.TYPE,
    )
    (getInt.invoke(null, key, 0) as? Int) ?: 0
}.getOrDefault(0)

private fun formatResolution(value: String): String = value.replace("*", " × ")

internal fun screenRecorderContentContext(context: Context): Context {
    val moduleContext = context.createPackageContext(
        MODULE_PACKAGE,
        Context.CONTEXT_IGNORE_SECURITY,
    )
    return InjectedResourceContext(context, moduleContext)
}

internal fun screenRecorderUiText(context: Context): ScreenRecorderUiText {
    fun string(resourceId: Int, fallback: String): String =
        runCatching { context.getString(resourceId) }
            .getOrNull()
            .orEmpty()
            .ifBlank { fallback }

    return ScreenRecorderUiText(
        dialogTitle = string(R.string.screen_recording, "屏幕录制"),
        resolution = string(R.string.screen_recorder_resolution, "分辨率"),
        soundSource = string(R.string.screen_recorder_sound_source, "声音来源"),
        motionPhoto = string(R.string.screen_recorder_motion_photo, "动态照片"),
        motionPhotoSummary = string(
            R.string.screen_recorder_motion_photo_summary,
            "录制完成后保存为动态照片",
        ),
        soundNone = string(R.string.screen_recorder_sound_none, "无声音"),
        soundMicrophone = string(R.string.screen_recorder_sound_microphone, "麦克风"),
        soundDevice = string(R.string.screen_recorder_sound_device, "设备声音"),
        soundDeviceAndMicrophone = string(
            R.string.screen_recorder_sound_device_and_microphone,
            "设备声音+麦克风",
        ),
        moreSettings = string(R.string.screen_recorder_more_settings, "更多设置"),
        moreSettingsSummary = string(
            R.string.screen_recorder_more_settings_summary,
            "打开小米屏幕录制设置",
        ),
        start = string(R.string.screen_recorder_start, "开始录制"),
        currentSetting = string(R.string.screen_recorder_current_setting, "当前设置"),
        currentSettingValueFormat = string(
            R.string.screen_recorder_current_setting_value,
            "当前设置（%1\$s）",
        ),
        preparingTitle = string(R.string.screen_recorder_preparing_title, "准备录制"),
        recordingTitle = string(R.string.screen_recorder_recording_title, "录制中"),
        pausedTitle = string(R.string.screen_recorder_paused_title, "已暂停"),
        recordedDurationFormat = string(
            R.string.screen_recorder_recorded_duration,
            "已录制 %1\$s",
        ),
        preparing = string(R.string.screen_recorder_preparing, "准备中"),
        pause = string(R.string.screen_recorder_pause, "暂停"),
        resume = string(R.string.screen_recorder_resume, "继续"),
        stop = string(R.string.screen_recorder_stop, "结束"),
        cancel = string(R.string.cancel, "取消"),
        notificationRecordingTitle = string(
            R.string.screen_recorder_notification_recording_title,
            "正在录制屏幕",
        ),
        notificationPausedTitle = string(
            R.string.screen_recorder_notification_paused_title,
            "录制已暂停",
        ),
        notificationRecordingText = string(
            R.string.screen_recorder_notification_recording_text,
            "可暂停或停止并保存录制",
        ),
        notificationPausedText = string(
            R.string.screen_recorder_notification_paused_text,
            "点击继续录制",
        ),
        notificationStop = string(R.string.screen_recorder_notification_stop, "停止"),
    )
}

internal fun recorderPreferences(context: Context) = context.getSharedPreferences(
    "${ScreenRecorderContract.TARGET_PACKAGE}_preferences",
    Context.MODE_PRIVATE,
)
