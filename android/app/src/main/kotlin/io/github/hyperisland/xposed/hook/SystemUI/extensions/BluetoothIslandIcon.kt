package io.github.hyperisland.xposed.hook.SystemUI.extensions

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.graphics.drawable.Icon
import android.os.ParcelUuid
import androidx.core.graphics.createBitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Bluetooth
import top.yukonga.miuix.kmp.icon.symbol.Car
import top.yukonga.miuix.kmp.icon.symbol.Earphones
import top.yukonga.miuix.kmp.icon.symbol.HearingAid
import top.yukonga.miuix.kmp.icon.symbol.StereoSpeaker
import top.yukonga.miuix.kmp.icon.symbol.XiaomiWatchSquare
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.VariableSymbolPainter

internal enum class BluetoothIslandIcon(private val symbol: VariableSymbol) {
    BLUETOOTH(MiuixIcons.Symbol.Bluetooth),
    WATCH(MiuixIcons.Symbol.XiaomiWatchSquare),
    HEADPHONES(MiuixIcons.Symbol.Earphones),
    CAR(MiuixIcons.Symbol.Car),
    HEARING_AID(MiuixIcons.Symbol.HearingAid),
    SPEAKER(MiuixIcons.Symbol.StereoSpeaker),
    ;

    val icon: Icon by lazy {
        val bitmap = createBitmap(96, 96)
        val size = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
        val painter = VariableSymbolPainter(symbol, defaultSizePx = size.height)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), size) {
            with(painter) { draw(size, colorFilter = ColorFilter.tint(Color.White)) }
        }
        Icon.createWithBitmap(bitmap)
    }

    companion object {
        // Android BluetoothDevice.METADATA_DEVICE_TYPE is a system API.
        private const val METADATA_DEVICE_TYPE = 17
        private const val MIUI_HEARING_AID_MAJOR_CLASS = 0x1500
        private val ashaService = ParcelUuid.fromString("0000fdf0-0000-1000-8000-00805f9b34fb")
        private val hearingAccessService = ParcelUuid.fromString("00001854-0000-1000-8000-00805f9b34fb")
        private val watchName = Regex(
            """^(?:(?:Mi|Xiaomi|Redmi) (?:Color|Watch|(?:Smart )?Band)|(?:HUAWEI|HONOR|Galaxy|Pixel) (?:Watch|Band))\b""",
            RegexOption.IGNORE_CASE,
        )
        private val getMetadata by lazy {
            runCatching {
                BluetoothDevice::class.java.getMethod("getMetadata", Int::class.javaPrimitiveType)
            }.getOrNull()
        }

        fun forDevice(device: BluetoothDevice?, deviceName: String): BluetoothIslandIcon {
            if (device == null) return BLUETOOTH
            val metadata = runCatching {
                (getMetadata?.invoke(device, METADATA_DEVICE_TYPE) as? ByteArray)?.decodeToString()
            }.getOrNull()
            when (metadata) {
                "Watch" -> return WATCH
                "Headset", "Untethered Headset" -> return HEADPHONES
                "Carkit" -> return CAR
                "HearingAid" -> return HEARING_AID
                "Speaker" -> return SPEAKER
            }

            val bluetoothClass = runCatching { device.bluetoothClass }.getOrNull()
            if (bluetoothClass?.majorDeviceClass == MIUI_HEARING_AID_MAJOR_CLASS) return HEARING_AID
            val deviceClass = bluetoothClass?.deviceClass
            when (deviceClass) {
                BluetoothClass.Device.WEARABLE_WRIST_WATCH -> return WATCH
                BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> return CAR
                BluetoothClass.Device.AUDIO_VIDEO_HEARING_AID -> return HEARING_AID
                BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER,
                BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO,
                BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER -> return SPEAKER
            }

            val uuids = runCatching { device.uuids }.getOrNull()
            if (uuids?.any { it == ashaService || it == hearingAccessService } == true) return HEARING_AID
            // Some watches and bands advertise a generic class.
            if (watchName.containsMatchIn(deviceName)) return WATCH
            return when (deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
                BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE,
                BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> HEADPHONES
                else -> BLUETOOTH
            }
        }
    }
}
