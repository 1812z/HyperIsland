package io.github.hyperisland.xposed.hook.SystemUI.data

import java.io.File

internal val NUMBER_PATTERN = Regex("-?\\d+(?:\\.\\d+)?")

internal fun readSysfsBatterySnapshot(needCurrent: Boolean, needVoltage: Boolean): SysfsBatterySnapshot {
    var snapshot = SysfsBatterySnapshot()
    SYSFS_POWER_SUPPLY_NAMES.forEach { name ->
        val dir = File("/sys/class/power_supply/$name")
        val fromUevent = readPowerSupplyUevent(
            dir,
            name,
            needCurrent && snapshot.currentMicroAmp == null,
            needVoltage && snapshot.voltageMilliVolt == null,
        )

        val current = if (needCurrent && snapshot.currentMicroAmp == null && fromUevent.currentMicroAmp == null) {
            readLongFile(File(dir, "current_now"))
                ?: readLongFile(File(dir, "current_avg"))
        } else {
            null
        }
        val voltage = if (needVoltage && snapshot.voltageMilliVolt == null && fromUevent.voltageMilliVolt == null) {
            readLongFile(File(dir, "voltage_now"))
        } else {
            null
        }
        snapshot = snapshot.copy(
            currentMicroAmp = snapshot.currentMicroAmp ?: fromUevent.currentMicroAmp ?: current?.toIntOrNull(),
            currentSource = snapshot.currentSource ?: fromUevent.currentSource ?: current?.let { "$name/current_now" },
            voltageMilliVolt = snapshot.voltageMilliVolt ?: fromUevent.voltageMilliVolt ?: voltage?.toMilliVoltOrNull(),
            voltageSource = snapshot.voltageSource ?: fromUevent.voltageSource ?: voltage?.let { "$name/voltage_now" },
        )
        if ((!needCurrent || snapshot.currentMicroAmp != null) &&
            (!needVoltage || snapshot.voltageMilliVolt != null)
        ) return snapshot
    }
    return snapshot
}

private fun readPowerSupplyUevent(
    dir: File,
    name: String,
    needCurrent: Boolean,
    needVoltage: Boolean,
): SysfsBatterySnapshot {
    val values = readKeyValueFile(File(dir, "uevent"))
    val current = if (needCurrent) {
        values["POWER_SUPPLY_CURRENT_NOW"]
            ?: values["POWER_SUPPLY_BATT_CURRENT_NOW"]
            ?: values["POWER_SUPPLY_CURRENT_AVG"]
            ?: values["POWER_SUPPLY_CONSTANT_CHARGE_CURRENT"]
    } else {
        null
    }
    val voltage = if (needVoltage) {
        values["POWER_SUPPLY_VOLTAGE_NOW"]
            ?: values["POWER_SUPPLY_BATT_VOLTAGE_NOW"]
    } else {
        null
    }
    return SysfsBatterySnapshot(
        currentMicroAmp = current?.toIntOrNull(),
        currentSource = current?.let { "$name/uevent" },
        voltageMilliVolt = voltage?.toLongOrNull()?.toMilliVoltOrNull(),
        voltageSource = voltage?.let { "$name/uevent" },
    )
}

internal fun readKeyValueFile(file: File): Map<String, String> = runCatching {
    if (!file.canRead()) return emptyMap()
    file.readLines().mapNotNull { line ->
        val equalIndex = line.indexOf('=')
        val colonIndex = line.indexOf(':')
        val index = when {
            equalIndex > 0 && colonIndex > 0 -> minOf(equalIndex, colonIndex)
            equalIndex > 0 -> equalIndex
            colonIndex > 0 -> colonIndex
            else -> -1
        }
        if (index <= 0) null else line.substring(0, index) to line.substring(index + 1)
    }.toMap()
}.getOrDefault(emptyMap())

internal fun readLongFile(file: File): Long? = runCatching {
    if (!file.canRead()) return null
    file.readText().trim().toLongOrNull()
}.getOrNull()

internal fun readTextFile(file: File): String? = runCatching {
    if (!file.canRead()) return null
    file.readText().trim()
}.getOrNull()

internal fun readFirstLong(paths: List<String>): Long? {
    paths.forEach { path ->
        readLongFile(File(path))?.let { return it }
    }
    return null
}

internal fun readFirstNumber(paths: List<String>): Double? {
    paths.forEach { path ->
        val text = readTextFile(File(path)) ?: return@forEach
        NUMBER_PATTERN.find(text)?.value?.toDoubleOrNull()?.let { return it }
    }
    return null
}

internal fun Long.toIntOrNull(): Int? = takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

private fun Long.toMilliVoltOrNull(): Int? {
    if (this <= 0L) return null
    val milliVolt = if (this > 100000L) this / 1000L else this
    return milliVolt.toIntOrNull()
}

internal data class SysfsBatterySnapshot(
    val currentMicroAmp: Int? = null,
    val currentSource: String? = null,
    val voltageMilliVolt: Int? = null,
    val voltageSource: String? = null,
)

private val SYSFS_POWER_SUPPLY_NAMES = listOf("bms", "battery")
