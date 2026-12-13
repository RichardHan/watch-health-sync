package dev.watchhealth.sync

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.runBlocking
import java.time.LocalDate

/** Read Samsung Health content only, and keep raw samples on the device. */
object WatchHealth {
    private const val SAMSUNG = "com.sec.android.app.shealth"
    private val origin = setOf(DataOrigin(SAMSUNG))
    private val base = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
    )
    private val permissions = base + HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

    @JvmStatic
    fun register(activity: ComponentActivity, background: Boolean, result: Runnable): Runnable {
        val launcher = activity.registerForActivityResult(
            PermissionController.createRequestPermissionResultContract()
        ) { result.run() }
        return Runnable { launcher.launch(if (background) permissions else base) }
    }

    @JvmStatic
    fun available(context: Context): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    private suspend fun checkPermission(client: HealthConnectClient) {
        check(client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)
            == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) {
            "Health Connect background reading is unavailable on this phone"
        }
        check(client.permissionController.getGrantedPermissions().containsAll(permissions)) {
            "Allow steps, heart rate, sleep and background reads in Health Connect"
        }
    }

    @JvmStatic
    fun checkPermission(context: Context) = runBlocking {
        check(available(context)) { "Health Connect is unavailable" }
        checkPermission(HealthConnectClient.getOrCreate(context))
    }

    @JvmStatic
    fun completedDays(context: Context, today: LocalDate, background: Boolean): List<List<String>> = runBlocking {
        check(available(context)) { "Health Connect is unavailable" }
        val client = HealthConnectClient.getOrCreate(context)
        if (background) checkPermission(client)
        else check(client.permissionController.getGrantedPermissions().containsAll(base)) {
            "Allow steps, heart rate and sleep in Health Connect to preview"
        }
        (3 downTo 1).mapNotNull { age ->
            val day = today.minusDays(age.toLong())
            val start = day.atStartOfDay(SyncWorker.TAIPEI).toInstant()
            val end = day.plusDays(1).atStartOfDay(SyncWorker.TAIPEI).toInstant()
            val range = TimeRangeFilter.between(start, end)
            val aggregates = client.aggregate(
                AggregateRequest(
                    metrics = setOf(StepsRecord.COUNT_TOTAL, SleepSessionRecord.SLEEP_DURATION_TOTAL),
                    timeRangeFilter = range,
                    dataOriginFilter = origin
                )
            )
            val hr = linkedMapOf<java.time.Instant, MutableSet<Long>>()
            var next: String? = null
            do {
                val page = client.readRecords(
                    ReadRecordsRequest(
                        recordType = HeartRateRecord::class,
                        timeRangeFilter = range,
                        dataOriginFilter = origin,
                        pageToken = next
                    )
                )
                for (record in page.records) for (sample in record.samples) {
                    if (sample.time >= start && sample.time < end) {
                        hr.getOrPut(sample.time) { linkedSetOf() }.add(sample.beatsPerMinute)
                    }
                }
                next = page.pageToken
            } while (next != null)
            // If two watch records disagree at one timestamp, do not count it twice.
            val readings = hr.values.mapNotNull { it.singleOrNull() }
            LiveRows.daily(day, aggregates[StepsRecord.COUNT_TOTAL], readings,
                aggregates[SleepSessionRecord.SLEEP_DURATION_TOTAL]?.toMinutes())
        }
    }
}
