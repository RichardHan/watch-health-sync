package dev.watchhealth.sync

import android.app.Activity
import android.content.Context
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.LocalDateFilter
import com.samsung.android.sdk.health.data.request.LocalTimeFilter
import kotlinx.coroutines.runBlocking
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Reads Samsung Health through the Samsung Health Data SDK. Only compiled into preview builds that have
 * Samsung's .aar in app/libs; [SamsungHealth.reader] finds it by name, so nothing else refers to it.
 */
class SamsungSdkReader : SamsungHealth.Reader {
    private val energy = Permission.of(DataTypes.ENERGY_SCORE, AccessType.READ)
    private val skin = Permission.of(DataTypes.SKIN_TEMPERATURE, AccessType.READ)
    private val all = setOf(energy, skin)

    override fun granted(context: Context): Boolean = runBlocking {
        energy in HealthDataService.getStore(context.applicationContext).getGrantedPermissions(all)
    }

    override fun request(activity: Activity) {
        runBlocking { HealthDataService.getStore(activity.applicationContext).requestPermissions(all, activity) }
    }

    override fun daily(context: Context, from: LocalDate, to: LocalDate, zone: ZoneId): Map<LocalDate, Map<String, String>> =
        runBlocking {
            val store = HealthDataService.getStore(context.applicationContext)
            val granted = store.getGrantedPermissions(all)
            val out = HashMap<LocalDate, HashMap<String, String>>()
            fun put(date: LocalDate, key: String, value: String?) {
                if (value != null && !date.isBefore(from) && !date.isAfter(to)) out.getOrPut(date) { HashMap() }[key] = value
            }

            if (energy in granted) {
                // One score per day; Samsung keys it by the start of that day.
                val request = DataTypes.ENERGY_SCORE.readDataRequestBuilder
                    .setLocalDateFilter(LocalDateFilter.of(from, to.plusDays(1)))
                    .build()
                for (point in store.readData(request).dataList) {
                    val score = number(point.getValue(DataType.EnergyScoreType.ENERGY_SCORE)) ?: continue
                    put(date(point, point.startTime, zone), SamsungHealth.ENERGY, format(score, 0))
                }
            }

            if (skin in granted) {
                // The watch measures skin temperature while you sleep; each reading counts on the date it ended.
                val request = DataTypes.SKIN_TEMPERATURE.readDataRequestBuilder
                    .setLocalTimeFilter(LocalTimeFilter.of(from.minusDays(1).atStartOfDay(), to.plusDays(1).atStartOfDay()))
                    .build()
                val sum = HashMap<LocalDate, DoubleArray>() // sum, count, min, max
                for (point in store.readData(request).dataList) {
                    val value = number(point.getValue(DataType.SkinTemperatureType.SKIN_TEMPERATURE)) ?: continue
                    val low = number(point.getValue(DataType.SkinTemperatureType.MIN_SKIN_TEMPERATURE)) ?: value
                    val high = number(point.getValue(DataType.SkinTemperatureType.MAX_SKIN_TEMPERATURE)) ?: value
                    val d = date(point, point.endTime ?: point.startTime, zone)
                    val s = sum.getOrPut(d) { doubleArrayOf(0.0, 0.0, Double.MAX_VALUE, -Double.MAX_VALUE) }
                    s[0] += value
                    s[1] += 1.0
                    s[2] = minOf(s[2], low)
                    s[3] = maxOf(s[3], high)
                }
                for ((d, s) in sum) {
                    put(d, SamsungHealth.SKIN_AVG, format(s[0] / s[1], 2))
                    put(d, SamsungHealth.SKIN_MIN, format(s[2], 2))
                    put(d, SamsungHealth.SKIN_MAX, format(s[3], 2))
                }
            }
            out
        }

    private fun date(point: HealthDataPoint, at: Instant, zone: ZoneId): LocalDate {
        val offset: ZoneOffset = point.zoneOffset ?: zone.rules.getOffset(at)
        return at.atOffset(offset).toLocalDate()
    }

    /** Field values are numbers of a type the SDK picks (Int or Float); anything else is skipped. */
    private fun number(value: Any?): Double? = (value as? Number)?.toDouble()?.takeIf { it.isFinite() }

    private fun format(value: Double, places: Int): String =
        BigDecimal(value).setScale(places, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}
