package dev.watchhealth.sync

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.runBlocking
import java.lang.reflect.Modifier
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.reflect.KClass

/** Daily, hourly and event rows for one date range, ready for [HealthTables.tabs]. */
class HealthBatch(
    @JvmField val daily: List<List<String>>,
    @JvmField val hourly: List<List<String>>,
    @JvmField val events: List<List<String>>,
)

/**
 * Reads Health Connect. Real sync and the home screen's body cards read every type below from
 * every app, letting Health Connect's app priority remove duplicates in totals.
 */
object WatchHealth {
    private val FLOOR: LocalDate = LocalDate.of(2010, 1, 1)
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
    private val base = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
    )

    /**
     * Every type real sync reads. Left out on purpose: reproductive and sexual health, and
     * exercise routes (GPS location).
     */
    private val types: List<Pair<KClass<out Record>, Int>> = listOf(
        StepsRecord::class to R.string.hc_steps,
        DistanceRecord::class to R.string.hc_distance,
        FloorsClimbedRecord::class to R.string.hc_floors,
        ElevationGainedRecord::class to R.string.hc_elevation,
        ActiveCaloriesBurnedRecord::class to R.string.hc_active_kcal,
        TotalCaloriesBurnedRecord::class to R.string.hc_total_kcal,
        BasalMetabolicRateRecord::class to R.string.hc_basal,
        HeartRateRecord::class to R.string.hc_heart_rate,
        RestingHeartRateRecord::class to R.string.hc_resting_hr,
        HeartRateVariabilityRmssdRecord::class to R.string.hc_hrv,
        OxygenSaturationRecord::class to R.string.hc_spo2,
        RespiratoryRateRecord::class to R.string.hc_respiratory,
        SleepSessionRecord::class to R.string.hc_sleep,
        ExerciseSessionRecord::class to R.string.hc_exercise,
        SpeedRecord::class to R.string.hc_speed,
        PowerRecord::class to R.string.hc_power,
        StepsCadenceRecord::class to R.string.hc_steps_cadence,
        CyclingPedalingCadenceRecord::class to R.string.hc_cycling_cadence,
        WheelchairPushesRecord::class to R.string.hc_wheelchair,
        HydrationRecord::class to R.string.hc_hydration,
        NutritionRecord::class to R.string.hc_nutrition,
        WeightRecord::class to R.string.hc_weight,
        HeightRecord::class to R.string.hc_height,
        BodyFatRecord::class to R.string.hc_body_fat,
        LeanBodyMassRecord::class to R.string.hc_lean_mass,
        BoneMassRecord::class to R.string.hc_bone_mass,
        BodyWaterMassRecord::class to R.string.hc_body_water,
        BloodPressureRecord::class to R.string.hc_blood_pressure,
        BloodGlucoseRecord::class to R.string.hc_glucose,
        BodyTemperatureRecord::class to R.string.hc_body_temp,
        BasalBodyTemperatureRecord::class to R.string.hc_basal_temp,
        Vo2MaxRecord::class to R.string.hc_vo2max,
    )

    private fun read(type: KClass<out Record>) = HealthPermission.getReadPermission(type)

    private fun featureOn(client: HealthConnectClient, feature: Int) =
        client.features.getFeatureStatus(feature) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    private fun typesOn(client: HealthConnectClient): List<Pair<KClass<out Record>, Int>> =
        if (featureOn(client, HealthConnectFeatures.FEATURE_SKIN_TEMPERATURE))
            types + (SkinTemperatureRecord::class to R.string.hc_skin_temp) else types

    /** All reads, background reads, and reads older than 30 days where the phone supports it. */
    private fun everything(context: Context): Set<String> {
        val client = HealthConnectClient.getOrCreate(context)
        val wanted = typesOn(client).map { read(it.first) }.toMutableSet()
        wanted += HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
        if (featureOn(client, HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY))
            wanted += HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        return wanted
    }

    @JvmStatic
    fun register(activity: ComponentActivity, background: Boolean, result: Runnable): Runnable {
        val launcher = activity.registerForActivityResult(
            PermissionController.createRequestPermissionResultContract()
        ) { result.run() }
        return Runnable { launcher.launch(if (background) everything(activity) else base) }
    }

    @JvmStatic
    fun available(context: Context): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    /** Background real sync needs background reads plus at least one data type. */
    @JvmStatic
    fun checkPermission(context: Context) = runBlocking {
        check(available(context)) { "Health Connect is unavailable" }
        val client = HealthConnectClient.getOrCreate(context)
        check(featureOn(client, HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)) {
            "Health Connect background reading is unavailable on this phone"
        }
        val granted = client.permissionController.getGrantedPermissions()
        check(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted
                && typesOn(client).any { read(it.first) in granted }) {
            "Allow background reads and at least one data type in Health Connect"
        }
    }

    @JvmStatic
    fun historyGranted(context: Context): Boolean = runBlocking {
        HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in
                HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
    }

    @Suppress("UNCHECKED_CAST")
    /** Simple names of the record types real sync may read now, for the Schema tab. */
    @JvmStatic
    fun grantedTypes(context: Context): Set<String> = runBlocking {
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        typesOn(client).filter { read(it.first) in granted }.mapNotNull { it.first.simpleName }.toSet()
    }

    private fun request(type: KClass<out Record>, range: TimeRangeFilter, pageSize: Int, token: String? = null) =
        ReadRecordsRequest(
            recordType = type as KClass<Record>, timeRangeFilter = range,
            ascendingOrder = true, pageSize = pageSize, pageToken = token
        )

    // Interval and instant record interfaces are internal to the library; every record has one getter.
    private fun startOf(record: Record): Instant? {
        val methods = record.javaClass.methods
        val getter = methods.firstOrNull { it.name == "getStartTime" && it.parameterCount == 0 }
            ?: methods.firstOrNull { it.name == "getTime" && it.parameterCount == 0 }
        return try {
            getter?.invoke(record) as? Instant
        } catch (e: ReflectiveOperationException) {
            null
        }
    }

    private fun day(instant: Instant): LocalDate = instant.atZone(SyncWorker.zone()).toLocalDate()
    private fun time(instant: Instant): String = TIME.format(instant.atZone(SyncWorker.zone()))
    private fun startOfDay(date: LocalDate): Instant = date.atStartOfDay(SyncWorker.zone()).toInstant()
    /** Start of the local clock hour, so zones like +05:30 and +05:45 get their own hours. */
    private fun hourOf(instant: Instant): Instant =
        instant.atZone(SyncWorker.zone()).truncatedTo(ChronoUnit.HOURS).toInstant()

    private fun num(value: Double, places: Int): String? =
        if (!value.isFinite()) null
        else BigDecimal(value).setScale(places, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    /** Oldest local day that any granted type has a record for, or null when nothing is readable. */
    @JvmStatic
    fun earliestDay(context: Context): LocalDate? = runBlocking {
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        val range = TimeRangeFilter.between(startOfDay(FLOOR), Instant.now())
        var oldest: Instant? = null
        for ((type, _) in typesOn(client)) {
            if (read(type) !in granted) continue
            try {
                val first = client.readRecords(request(type, range, 1)).records.firstOrNull() ?: continue
                val start = startOf(first) ?: continue
                val current = oldest
                if (current == null || start < current) oldest = start
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                continue
            }
        }
        oldest?.let { maxOf(day(it), FLOOR) }
    }

    private class Stat {
        var sum = 0.0
        var count = 0
        var min = Double.MAX_VALUE
        var lastAt: Instant = Instant.MIN
        var last = 0.0
        fun add(value: Double, at: Instant) {
            sum += value
            count++
            if (value < min) min = value
            if (at >= lastAt) { lastAt = at; last = value }
        }
        fun avg(): Double = sum / count
    }

    /** Hourly keys that do not create a row alone: Health Connect fills basal energy into every hour. */
    private val FILLER = setOf("total_kcal", "basal_kcal")

    /** Readings without an aggregate that also get an hourly average. */
    private val HOURLY_STATS = setOf("hrv_rmssd_avg_ms", "spo2", "respiratory_rate_avg_brpm", "skin_temp_delta_avg_c")

    /** Daily summaries, hourly rows and events for local days [from, to]; keep a range to about a month. */
    @JvmStatic
    fun collect(context: Context, from: LocalDate, to: LocalDate, today: LocalDate): HealthBatch = runBlocking {
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        fun has(type: KClass<out Record>) = read(type) in granted
        val start = startOfDay(from)
        val end = startOfDay(to.plusDays(1))
        val values = sortedMapOf<LocalDate, MutableMap<String, String>>()
        val stats = HashMap<Pair<LocalDate, String>, Stat>()
        val hours = sortedMapOf<Instant, MutableMap<String, String>>()
        val hourStats = HashMap<Pair<Instant, String>, Stat>()
        val clock = HashMap<Pair<Instant, String>, Double>()
        val events = ArrayList<List<String>>()

        fun put(date: LocalDate, key: String, value: String?) {
            if (value != null && !date.isBefore(from) && !date.isAfter(to))
                values.getOrPut(date) { mutableMapOf() }[key] = value
        }
        fun hput(hour: Instant, key: String, value: String?) {
            if (value != null && hour >= start && hour < end) hours.getOrPut(hour) { mutableMapOf() }[key] = value
        }
        fun stat(at: Instant, key: String, value: Double) {
            if (!value.isFinite()) return
            stats.getOrPut(day(at) to key) { Stat() }.add(value, at)
            if (key in HOURLY_STATS && at >= start && at < end)
                hourStats.getOrPut(hourOf(at) to key) { Stat() }.add(value, at)
        }
        // Minutes per local clock hour.
        fun spread(begin: Instant, until: Instant, key: String) {
            var t = maxOf(begin, start)
            val stop = minOf(until, end)
            while (t < stop) {
                val hour = hourOf(t)
                val next = minOf(hour.plus(Duration.ofHours(1)), stop)
                clock.merge(hour to key, Duration.between(t, next).seconds / 60.0) { a, b -> a + b }
                t = next
            }
        }
        fun event(record: Record, type: String, s: Instant, e: Instant, minutes: String, value: String?, unit: String,
                  value2: String?, unit2: String, detail: String) {
            if (s < start || s >= end) return
            events += listOf(record.metadata.id, type, time(s), time(e), minutes,
                value ?: "", if (value == null) "" else unit, value2 ?: "", if (value2 == null) "" else unit2,
                detail, record.metadata.dataOrigin.packageName)
        }
        suspend fun eachIn(type: KClass<out Record>, since: Instant, until: Instant, block: (Record) -> Unit) {
            if (!has(type)) return
            val filter = TimeRangeFilter.between(since, until)
            var token: String? = null
            do {
                val page = client.readRecords(request(type, filter, 1000, token))
                page.records.forEach(block)
                token = page.pageToken
            } while (token != null)
        }
        suspend fun each(type: KClass<out Record>, since: Instant, block: (Record) -> Unit) = eachIn(type, since, end, block)

        // Totals and averages that Health Connect computes per local calendar day (DST days included).
        val metrics = mutableSetOf<AggregateMetric<*>>()
        if (has(StepsRecord::class)) metrics.add(StepsRecord.COUNT_TOTAL)
        if (has(DistanceRecord::class)) metrics.add(DistanceRecord.DISTANCE_TOTAL)
        if (has(FloorsClimbedRecord::class)) metrics.add(FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL)
        if (has(ElevationGainedRecord::class)) metrics.add(ElevationGainedRecord.ELEVATION_GAINED_TOTAL)
        if (has(ActiveCaloriesBurnedRecord::class)) metrics.add(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)
        if (has(TotalCaloriesBurnedRecord::class)) metrics.add(TotalCaloriesBurnedRecord.ENERGY_TOTAL)
        if (has(BasalMetabolicRateRecord::class)) metrics.add(BasalMetabolicRateRecord.BASAL_CALORIES_TOTAL)
        if (has(HeartRateRecord::class)) {
            metrics.add(HeartRateRecord.BPM_AVG)
            metrics.add(HeartRateRecord.BPM_MIN)
            metrics.add(HeartRateRecord.BPM_MAX)
            metrics.add(HeartRateRecord.MEASUREMENTS_COUNT)
        }
        if (has(RestingHeartRateRecord::class)) metrics.add(RestingHeartRateRecord.BPM_AVG)
        if (has(HydrationRecord::class)) metrics.add(HydrationRecord.VOLUME_TOTAL)
        if (has(NutritionRecord::class)) {
            metrics.add(NutritionRecord.ENERGY_TOTAL)
            metrics.add(NutritionRecord.PROTEIN_TOTAL)
            metrics.add(NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL)
            metrics.add(NutritionRecord.TOTAL_FAT_TOTAL)
        }
        if (metrics.isNotEmpty()) {
            val groups = client.aggregateGroupByPeriod(
                AggregateGroupByPeriodRequest(metrics = metrics,
                    timeRangeFilter = TimeRangeFilter.between(from.atStartOfDay(), to.plusDays(1).atStartOfDay()),
                    timeRangeSlicer = Period.ofDays(1))
            )
            for (group in groups) {
                val d = group.startTime.toLocalDate()
                val r = group.result
                put(d, "steps", r[StepsRecord.COUNT_TOTAL]?.toString())
                put(d, "distance_m", r[DistanceRecord.DISTANCE_TOTAL]?.let { num(it.inMeters, 1) })
                put(d, "floors", r[FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL]?.let { num(it, 1) })
                put(d, "elevation_gained_m", r[ElevationGainedRecord.ELEVATION_GAINED_TOTAL]?.let { num(it.inMeters, 1) })
                put(d, "active_kcal", r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.let { num(it.inKilocalories, 1) })
                put(d, "total_kcal", r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.let { num(it.inKilocalories, 1) })
                put(d, "basal_kcal", r[BasalMetabolicRateRecord.BASAL_CALORIES_TOTAL]?.let { num(it.inKilocalories, 1) })
                put(d, "hr_avg_bpm", r[HeartRateRecord.BPM_AVG]?.toString())
                put(d, "hr_min_bpm", r[HeartRateRecord.BPM_MIN]?.toString())
                put(d, "hr_max_bpm", r[HeartRateRecord.BPM_MAX]?.toString())
                put(d, "hr_samples", r[HeartRateRecord.MEASUREMENTS_COUNT]?.toString())
                put(d, "resting_hr_bpm", r[RestingHeartRateRecord.BPM_AVG]?.toString())
                put(d, "hydration_l", r[HydrationRecord.VOLUME_TOTAL]?.let { num(it.inLiters, 2) })
                put(d, "nutrition_kcal", r[NutritionRecord.ENERGY_TOTAL]?.let { num(it.inKilocalories, 1) })
                put(d, "protein_g", r[NutritionRecord.PROTEIN_TOTAL]?.let { num(it.inGrams, 1) })
                put(d, "carbs_g", r[NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL]?.let { num(it.inGrams, 1) })
                put(d, "fat_g", r[NutritionRecord.TOTAL_FAT_TOTAL]?.let { num(it.inGrams, 1) })
            }
        }

        // The same totals per clock hour.
        val hourMetrics = metrics.filterTo(mutableSetOf<AggregateMetric<*>>()) {
            it != RestingHeartRateRecord.BPM_AVG && it != NutritionRecord.PROTEIN_TOTAL
                    && it != NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL && it != NutritionRecord.TOTAL_FAT_TOTAL
        }
        // A week of hours per request keeps each request to 168 slices.
        var week = start
        while (hourMetrics.isNotEmpty() && week < end) {
            val weekEnd = minOf(week.plus(Duration.ofDays(7)), end)
            val groups = client.aggregateGroupByDuration(
                AggregateGroupByDurationRequest(metrics = hourMetrics, timeRangeFilter = TimeRangeFilter.between(week, weekEnd),
                    timeRangeSlicer = Duration.ofHours(1))
            )
            week = weekEnd
            for (group in groups) {
                val h = hourOf(group.startTime)
                val r = group.result
                hput(h, "steps", r[StepsRecord.COUNT_TOTAL]?.takeIf { it > 0 }?.toString())
                hput(h, "distance_m", r[DistanceRecord.DISTANCE_TOTAL]?.takeIf { it.inMeters > 0 }?.let { num(it.inMeters, 1) })
                hput(h, "floors", r[FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL]?.takeIf { it > 0 }?.let { num(it, 1) })
                hput(h, "elevation_gained_m", r[ElevationGainedRecord.ELEVATION_GAINED_TOTAL]?.takeIf { it.inMeters > 0 }?.let { num(it.inMeters, 1) })
                hput(h, "active_kcal", r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.takeIf { it.inKilocalories > 0 }?.let { num(it.inKilocalories, 1) })
                hput(h, "total_kcal", r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.let { num(it.inKilocalories, 1) })
                hput(h, "basal_kcal", r[BasalMetabolicRateRecord.BASAL_CALORIES_TOTAL]?.let { num(it.inKilocalories, 1) })
                hput(h, "hr_avg_bpm", r[HeartRateRecord.BPM_AVG]?.toString())
                hput(h, "hr_min_bpm", r[HeartRateRecord.BPM_MIN]?.toString())
                hput(h, "hr_max_bpm", r[HeartRateRecord.BPM_MAX]?.toString())
                hput(h, "hr_samples", r[HeartRateRecord.MEASUREMENTS_COUNT]?.takeIf { it > 0 }?.toString())
                hput(h, "hydration_l", r[HydrationRecord.VOLUME_TOTAL]?.takeIf { it.inLiters > 0 }?.let { num(it.inLiters, 2) })
                hput(h, "nutrition_kcal", r[NutritionRecord.ENERGY_TOTAL]?.takeIf { it.inKilocalories > 0 }?.let { num(it.inKilocalories, 1) })
            }
        }

        // Readings without a Health Connect aggregate.
        each(HeartRateVariabilityRmssdRecord::class, start) {
            val r = it as HeartRateVariabilityRmssdRecord
            stat(r.time, "hrv_rmssd_avg_ms", r.heartRateVariabilityMillis)
        }
        each(OxygenSaturationRecord::class, start) {
            val r = it as OxygenSaturationRecord
            stat(r.time, "spo2", r.percentage.value)
        }
        each(RespiratoryRateRecord::class, start) {
            val r = it as RespiratoryRateRecord
            stat(r.time, "respiratory_rate_avg_brpm", r.rate)
        }
        each(LeanBodyMassRecord::class, start) {
            val r = it as LeanBodyMassRecord
            stat(r.time, "lean_mass_kg", r.mass.inKilograms)
        }
        each(BoneMassRecord::class, start) {
            val r = it as BoneMassRecord
            stat(r.time, "bone_mass_kg", r.mass.inKilograms)
        }
        each(BodyWaterMassRecord::class, start) {
            val r = it as BodyWaterMassRecord
            stat(r.time, "body_water_mass_kg", r.mass.inKilograms)
        }
        each(HeightRecord::class, start) {
            val r = it as HeightRecord
            stat(r.time, "height_m", r.height.inMeters)
        }
        each(BasalBodyTemperatureRecord::class, start) {
            val r = it as BasalBodyTemperatureRecord
            stat(r.time, "basal_body_temp_avg_c", r.temperature.inCelsius)
        }
        if (featureOn(client, HealthConnectFeatures.FEATURE_SKIN_TEMPERATURE)) {
            each(SkinTemperatureRecord::class, start) {
                val r = it as SkinTemperatureRecord
                for (delta in r.deltas) stat(delta.time, "skin_temp_delta_avg_c", delta.delta.inCelsius)
            }
        }
        each(WeightRecord::class, start) {
            val r = it as WeightRecord
            stat(r.time, "weight_kg", r.weight.inKilograms)
            event(r, "weight", r.time, r.time, "", num(r.weight.inKilograms, 2), "kg", null, "", "")
        }
        each(BodyFatRecord::class, start) {
            val r = it as BodyFatRecord
            stat(r.time, "body_fat_pct", r.percentage.value)
            event(r, "body_fat", r.time, r.time, "", num(r.percentage.value, 1), "%", null, "", "")
        }
        each(BloodPressureRecord::class, start) {
            val r = it as BloodPressureRecord
            stat(r.time, "bp_systolic_avg_mmhg", r.systolic.inMillimetersOfMercury)
            stat(r.time, "bp_diastolic_avg_mmhg", r.diastolic.inMillimetersOfMercury)
            event(r, "blood_pressure", r.time, r.time, "", num(r.systolic.inMillimetersOfMercury, 0), "mmHg",
                num(r.diastolic.inMillimetersOfMercury, 0), "mmHg", "")
        }
        each(BloodGlucoseRecord::class, start) {
            val r = it as BloodGlucoseRecord
            stat(r.time, "glucose_avg_mmol_l", r.level.inMillimolesPerLiter)
            event(r, "blood_glucose", r.time, r.time, "", num(r.level.inMillimolesPerLiter, 2), "mmol/L", null, "", "")
        }
        each(BodyTemperatureRecord::class, start) {
            val r = it as BodyTemperatureRecord
            stat(r.time, "body_temp_avg_c", r.temperature.inCelsius)
            event(r, "body_temperature", r.time, r.time, "", num(r.temperature.inCelsius, 2), "°C", null, "", "")
        }
        each(Vo2MaxRecord::class, start) {
            val r = it as Vo2MaxRecord
            stat(r.time, "vo2max_ml_kg_min", r.vo2MillilitersPerMinuteKilogram)
            event(r, "vo2max", r.time, r.time, "", num(r.vo2MillilitersPerMinuteKilogram, 1), "mL/kg/min", null, "", "")
        }

        // Sleep counts on the day you woke up; read a day earlier to catch sessions that cross midnight.
        val sleep = HashMap<LocalDate, DoubleArray>() // session, asleep, awake, light, deep, rem
        val sleepWindows = ArrayList<Triple<LocalDate, Instant, Instant>>() // wake day, start, end
        eachIn(SleepSessionRecord::class, start.minus(Duration.ofDays(1)), end.plus(Duration.ofDays(1))) {
            val r = it as SleepSessionRecord
            // Hourly sleep is by clock time, clipped to this range so nothing is counted twice.
            if (r.stages.isEmpty()) spread(r.startTime, r.endTime, "sleep_asleep_min")
            for (stage in r.stages) {
                val keys = when (stage.stage) {
                    SleepSessionRecord.STAGE_TYPE_LIGHT -> listOf("sleep_light_min", "sleep_asleep_min")
                    SleepSessionRecord.STAGE_TYPE_DEEP -> listOf("sleep_deep_min", "sleep_asleep_min")
                    SleepSessionRecord.STAGE_TYPE_REM -> listOf("sleep_rem_min", "sleep_asleep_min")
                    SleepSessionRecord.STAGE_TYPE_SLEEPING -> listOf("sleep_asleep_min")
                    SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                    SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> listOf("sleep_awake_min")
                    else -> emptyList()
                }
                for (key in keys) spread(stage.startTime, stage.endTime, key)
            }
            if (r.endTime >= start && r.endTime < end) {
                sleepWindows += Triple(day(r.endTime), r.startTime, r.endTime)
                val m = DoubleArray(6)
                m[0] = Duration.between(r.startTime, r.endTime).seconds / 60.0
                for (stage in r.stages) {
                    val length = Duration.between(stage.startTime, stage.endTime).seconds / 60.0
                    when (stage.stage) {
                        SleepSessionRecord.STAGE_TYPE_LIGHT -> { m[3] += length; m[1] += length }
                        SleepSessionRecord.STAGE_TYPE_DEEP -> { m[4] += length; m[1] += length }
                        SleepSessionRecord.STAGE_TYPE_REM -> { m[5] += length; m[1] += length }
                        SleepSessionRecord.STAGE_TYPE_SLEEPING -> m[1] += length
                        SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                        SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> m[2] += length
                        else -> {}
                    }
                }
                if (r.stages.isEmpty()) m[1] = m[0]
                val total = sleep.getOrPut(day(r.endTime)) { DoubleArray(6) }
                for (i in 0 until 6) total[i] += m[i]
                val detail = if (r.stages.isEmpty()) "" else
                    "awake=${num(m[2], 0)};light=${num(m[3], 0)};deep=${num(m[4], 0)};rem=${num(m[5], 0)}"
                events += listOf(r.metadata.id, "sleep", time(r.startTime), time(r.endTime),
                    num(m[0], 0) ?: "", num(m[1], 0) ?: "", "min", "", "", detail, r.metadata.dataOrigin.packageName)
            }
        }
        for ((d, m) in sleep) {
            put(d, "sleep_session_min", num(m[0], 0))
            put(d, "sleep_asleep_min", num(m[1], 0))
            if (m[2] + m[3] + m[4] + m[5] > 0) {
                put(d, "sleep_awake_min", num(m[2], 0))
                put(d, "sleep_light_min", num(m[3], 0))
                put(d, "sleep_deep_min", num(m[4], 0))
                put(d, "sleep_rem_min", num(m[5], 0))
            }
        }

        // Heart rate while asleep, on the wake date. Samsung Health writes no RestingHeartRateRecord or
        // HeartRateVariabilityRmssdRecord, so the lowest sustained sleeping heart rate stands in for resting.
        val sleepHr = HashMap<LocalDate, java.util.TreeMap<Long, MutableSet<Long>>>()
        for ((wake, s, e) in sleepWindows) {
            val byTime = sleepHr.getOrPut(wake) { java.util.TreeMap() }
            eachIn(HeartRateRecord::class, s, e) {
                val r = it as HeartRateRecord
                for (sample in r.samples) {
                    if (sample.time >= s && sample.time < e)
                        byTime.getOrPut(sample.time.epochSecond) { linkedSetOf() }.add(sample.beatsPerMinute)
                }
            }
        }
        for ((d, byTime) in sleepHr) {
            // If two records disagree at one timestamp, do not count it.
            val readings = java.util.TreeMap<Long, Long>()
            for ((t, v) in byTime) v.singleOrNull()?.let { readings[t] = it }
            val h = SleepHeart.of(readings) ?: continue
            put(d, "sleep_hr_avg_bpm", num(h.average, 1))
            put(d, "sleep_hr_min_bpm", num(h.lowest, 0))
            put(d, "resting_hr_est_bpm", h.restingEstimate?.let { num(it, 1) })
        }

        val exercise = HashMap<LocalDate, DoubleArray>() // count, minutes
        eachIn(ExerciseSessionRecord::class, start.minus(Duration.ofDays(1)), end.plus(Duration.ofDays(1))) {
            val r = it as ExerciseSessionRecord
            spread(r.startTime, r.endTime, "exercise_min")
            if (r.startTime < start || r.startTime >= end) return@eachIn
            val minutes = Duration.between(r.startTime, r.endTime).seconds / 60.0
            val total = exercise.getOrPut(day(r.startTime)) { DoubleArray(2) }
            total[0] += 1.0
            total[1] += minutes
            val name = exerciseNames[r.exerciseType] ?: "type_${r.exerciseType}"
            val title = r.title?.trim().orEmpty()
            event(r, "exercise", r.startTime, r.endTime, num(minutes, 0) ?: "", null, "", null, "",
                if (title.isEmpty()) name else "$name · $title")
        }
        for ((d, m) in exercise) {
            put(d, "exercise_sessions", num(m[0], 0))
            put(d, "exercise_min", num(m[1], 0))
        }

        for ((key, s) in stats) {
            val (d, name) = key
            when (name) {
                "spo2" -> {
                    put(d, "spo2_avg_pct", num(s.avg(), 1))
                    put(d, "spo2_min_pct", num(s.min, 1))
                }
                "weight_kg", "body_fat_pct", "lean_mass_kg", "bone_mass_kg", "body_water_mass_kg", "vo2max_ml_kg_min" ->
                    put(d, name, num(s.last, 2))
                "height_m" -> put(d, name, num(s.last, 3))
                "bp_systolic_avg_mmhg", "bp_diastolic_avg_mmhg" -> put(d, name, num(s.avg(), 0))
                else -> put(d, name, num(s.avg(), 2))
            }
        }

        for ((key, s) in hourStats) {
            val (h, name) = key
            if (name == "spo2") {
                hput(h, "spo2_avg_pct", num(s.avg(), 1))
                hput(h, "spo2_min_pct", num(s.min, 1))
            } else hput(h, name, num(s.avg(), 2))
        }
        for ((key, m) in clock) {
            val (h, name) = key
            if (m >= 0.5) hput(h, name, num(m, 0))
        }

        val now = Instant.now()
        val updatedAt = time(now)
        // Every day in the range gets a row, even one with no data at all, so a day the watch recorded
        // nothing is listed (missing_data, filled in by the sync) instead of silently absent.
        val daily = ArrayList<List<String>>()
        var date = from
        while (!date.isAfter(to)) {
            daily += HealthTables.dailyRow(date.toString(), date.isBefore(today), updatedAt, values[date] ?: emptyMap())
            date = date.plusDays(1)
        }
        val hourly = hours.filterValues { v -> v.keys.any { it !in FILLER } }
            .map { (h, v) -> HealthTables.hourlyRow(time(h), !h.plus(Duration.ofHours(1)).isAfter(now), updatedAt, v) }
        HealthBatch(daily, hourly, events)
    }

    private val exerciseNames: Map<Int, String> by lazy {
        ExerciseSessionRecord::class.java.fields
            .filter { it.name.startsWith("EXERCISE_TYPE_") && Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
            .associate { it.getInt(null) to it.name.removePrefix("EXERCISE_TYPE_").lowercase() }
    }

    /** Record counts per type for the on-phone inventory. Shows counts and dates only, never values. */
    @JvmStatic
    fun inventory(context: Context): String = runBlocking {
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        val now = Instant.now()
        val recent = TimeRangeFilter.between(now.minus(Duration.ofDays(30)), now)
        val all = TimeRangeFilter.between(startOfDay(FLOOR), now)
        val text = StringBuilder(context.getString(R.string.inventory_header)).append("\n")
        text.append(context.getString(if (HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in granted)
            R.string.inventory_history_on else R.string.inventory_history_off))
        for ((type, label) in typesOn(client)) {
            text.append("\n")
            if (read(type) !in granted) {
                text.append(context.getString(R.string.inventory_line, context.getString(label),
                    context.getString(R.string.inventory_not_allowed)))
                continue
            }
            try {
                var count = 0
                var token: String? = null
                do {
                    val page = client.readRecords(request(type, recent, 1000, token))
                    count += page.records.size
                    token = page.pageToken
                } while (token != null && count < 20000)
                val first = client.readRecords(request(type, all, 1)).records.firstOrNull()?.let { startOf(it) }
                val shownCount = if (token != null) "$count+" else count.toString()
                val oldest = first?.let { day(it).toString() } ?: context.getString(R.string.inventory_none)
                text.append(context.getString(R.string.inventory_line, context.getString(label),
                    context.getString(R.string.inventory_counts, shownCount, oldest)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                text.append(context.getString(R.string.inventory_line, context.getString(label),
                    context.getString(R.string.inventory_failed)))
            }
        }
        text.toString()
    }

    /** Whether the home screen may read steps, heart rate or sleep (any of them). */
    @JvmStatic
    fun bodyAllowed(context: Context): Boolean = runBlocking {
        available(context) && HealthConnectClient.getOrCreate(context).permissionController
            .getGrantedPermissions().any { it in base }
    }

    /**
     * The home screen's body cards, read on the phone from every app (like real sync): steps for
     * the 7 days ending today, today's heart rate by hour and the latest reading, and the sleep that
     * ended today with its stages, the lowest 30-minute sleeping heart rate, and the usual sleep of
     * the 14 nights before. Nothing is uploaded.
     */
    @JvmStatic
    fun body(context: Context, today: LocalDate): BodyToday = runBlocking {
        check(available(context)) { "Health Connect is unavailable" }
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        check(granted.any { it in base }) { "Allow steps, heart rate or sleep in Health Connect" }
        fun has(type: KClass<out Record>) = read(type) in granted
        val dayStart = startOfDay(today)
        val dayEnd = startOfDay(today.plusDays(1))
        val now = Instant.now()

        val steps = LongArray(7) { -1L }
        if (has(StepsRecord::class)) {
            val groups = client.aggregateGroupByPeriod(
                AggregateGroupByPeriodRequest(
                    metrics = setOf(StepsRecord.COUNT_TOTAL),
                    timeRangeFilter = TimeRangeFilter.between(
                        today.minusDays(6).atStartOfDay(), today.plusDays(1).atStartOfDay()
                    ),
                    timeRangeSlicer = Period.ofDays(1)
                )
            )
            for (g in groups) {
                val i = 6 - ChronoUnit.DAYS.between(g.startTime.toLocalDate(), today).toInt()
                val v = g.result[StepsRecord.COUNT_TOTAL]
                if (i in 0..6 && v != null) steps[i] = v
            }
        }

        val hourMin = IntArray(24)
        val hourMax = IntArray(24)
        var latest = 0
        var latestAt = 0L
        if (has(HeartRateRecord::class)) {
            val groups = client.aggregateGroupByDuration(
                AggregateGroupByDurationRequest(
                    metrics = setOf(HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX),
                    timeRangeFilter = TimeRangeFilter.between(dayStart, minOf(dayEnd, now)),
                    timeRangeSlicer = Duration.ofHours(1)
                )
            )
            for (g in groups) {
                val i = Duration.between(dayStart, hourOf(g.startTime)).toHours().toInt()
                if (i !in 0..23) continue
                val lo = g.result[HeartRateRecord.BPM_MIN] ?: continue
                val hi = g.result[HeartRateRecord.BPM_MAX] ?: continue
                hourMin[i] = if (hourMin[i] == 0) lo.toInt() else minOf(hourMin[i], lo.toInt())
                hourMax[i] = maxOf(hourMax[i], hi.toInt())
            }
            val last = client.readRecords(
                ReadRecordsRequest(
                    recordType = HeartRateRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(dayStart, now),
                    ascendingOrder = false, pageSize = 5
                )
            )
            for (record in last.records) for (sample in record.samples) {
                val at = sample.time.toEpochMilli()
                if (sample.time < now && at > latestAt) {
                    latestAt = at
                    latest = sample.beatsPerMinute.toInt()
                }
            }
        }

        val spans = ArrayList<LongArray>()
        val stages = ArrayList<BodyToday.Stage>()
        val nights = HashMap<LocalDate, Int>()
        var sleepStart = 0L
        var sleepEnd = 0L
        val lastNight = ArrayList<Pair<Instant, Instant>>()
        if (has(SleepSessionRecord::class)) {
            var token: String? = null
            do {
                val page = client.readRecords(
                    request(SleepSessionRecord::class, TimeRangeFilter.between(
                        startOfDay(today.minusDays(15)), dayEnd), 1000, token)
                )
                for (rec in page.records) {
                    val r = rec as SleepSessionRecord
                    if (r.endTime > dayStart && r.startTime < dayEnd)
                        spans += longArrayOf(r.startTime.toEpochMilli(), r.endTime.toEpochMilli())
                    val own = r.stages.mapNotNull { st ->
                        val level = BodyToday.level(st.stage)
                        if (level < 0) null
                        else BodyToday.Stage(st.startTime.toEpochMilli(), st.endTime.toEpochMilli(), level)
                    }
                    val s = r.startTime.toEpochMilli()
                    val e = r.endTime.toEpochMilli()
                    val wake = day(r.endTime)
                    nights.merge(wake, BodyToday.asleepMinutes(own, s, e)) { a, b -> a + b }
                    if (wake == today) {
                        stages += own
                        lastNight += r.startTime to r.endTime
                        sleepStart = if (sleepStart == 0L) s else minOf(sleepStart, s)
                        sleepEnd = maxOf(sleepEnd, e)
                    }
                }
                token = page.pageToken
            } while (token != null)
        }
        stages.sortBy { it.start }

        var resting: Double? = null
        if (lastNight.isNotEmpty() && has(HeartRateRecord::class)) {
            val byTime = java.util.TreeMap<Long, MutableSet<Long>>()
            for ((s, e) in lastNight) {
                var token: String? = null
                do {
                    val page = client.readRecords(request(HeartRateRecord::class, TimeRangeFilter.between(s, e), 1000, token))
                    for (rec in page.records) for (sample in (rec as HeartRateRecord).samples) {
                        if (sample.time >= s && sample.time < e)
                            byTime.getOrPut(sample.time.epochSecond) { linkedSetOf() }.add(sample.beatsPerMinute)
                    }
                    token = page.pageToken
                } while (token != null)
            }
            val readings = java.util.TreeMap<Long, Long>()
            for ((t, v) in byTime) v.singleOrNull()?.let { readings[t] = it }
            resting = SleepHeart.of(readings)?.restingEstimate
        }

        val earlier = (1..14).map { nights[today.minusDays(it.toLong())] }
        BodyToday(today, dayStart.toEpochMilli(), steps, hourMin, hourMax, latest, latestAt, spans,
            sleepStart, sleepEnd, stages, nights[today] ?: -1, resting, BodyToday.usual(earlier))
    }
}
