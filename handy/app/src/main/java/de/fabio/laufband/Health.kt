package de.fabio.laufband

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import java.time.Instant
import java.time.ZoneId

/** Trainings in Health Connect schreiben; Samsung Health übernimmt sie von dort. */
object Health {
    private val SESSION = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
    private val DISTANCE = HealthPermission.getWritePermission(DistanceRecord::class)
    private val CALORIES = HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class)
    private val STEPS = HealthPermission.getWritePermission(StepsRecord::class)
    private val HEART = HealthPermission.getWritePermission(HeartRateRecord::class)

    val PERMISSIONS = setOf(SESSION, DISTANCE, CALORIES, STEPS, HEART)

    sealed class Result {
        object Saved : Result()
        object NoPermission : Result()
        object Unavailable : Result()
        class Failed(val message: String) : Result()
    }

    enum class State { UNAVAILABLE, INSTALL, NONE, PARTIAL, ALL }

    suspend fun state(ctx: Context): State = try {
        when (HealthConnectClient.getSdkStatus(ctx)) {
            HealthConnectClient.SDK_AVAILABLE -> {
                val granted = HealthConnectClient.getOrCreate(ctx).permissionController.getGrantedPermissions()
                when {
                    granted.containsAll(PERMISSIONS) -> State.ALL
                    granted.any { it in PERMISSIONS } -> State.PARTIAL
                    else -> State.NONE
                }
            }
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> State.INSTALL
            else -> State.UNAVAILABLE
        }
    } catch (e: Exception) {
        State.UNAVAILABLE
    }

    /**
     * Health Connect öffnen: die Berechtigungen dieser App oder die Übersicht.
     * Ab Android 14 ist Health Connect Teil des Systems und hat kein eigenes App-Symbol.
     */
    fun open(ctx: Context, appPermissions: Boolean): Boolean {
        val intents = buildList {
            if (appPermissions && Build.VERSION.SDK_INT >= 34) {
                add(Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, ctx.packageName))
            }
            if (Build.VERSION.SDK_INT >= 34) add(Intent("android.health.connect.action.HEALTH_HOME_SETTINGS"))
            add(Intent("androidx.health.ACTION_HEALTH_CONNECT_SETTINGS"))
        }
        for (i in intents) {
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (e: ActivityNotFoundException) { /* nächster Versuch */ } catch (e: SecurityException) { /* nächster Versuch */ }
        }
        return false
    }

    suspend fun save(ctx: Context, t: Training, hr: List<Pair<Long, Int>>): Result {
        if (HealthConnectClient.getSdkStatus(ctx) != HealthConnectClient.SDK_AVAILABLE) return Result.Unavailable
        return try {
            val client = HealthConnectClient.getOrCreate(ctx)
            val granted = client.permissionController.getGrantedPermissions()
            if (SESSION !in granted) return Result.NoPermission

            val start = Instant.ofEpochMilli(t.id)
            var end = Instant.ofEpochMilli(t.end)
            if (!end.isAfter(start)) end = start.plusSeconds(t.sec.coerceAtLeast(1).toLong())
            val zone = ZoneId.systemDefault().rules.getOffset(start)
            val phone = Device(type = Device.TYPE_PHONE, manufacturer = Build.MANUFACTURER, model = Build.MODEL)
            // Feste Kennungen: erneutes Speichern ersetzt statt doppelt anzulegen
            fun meta(kind: String, device: Device = phone) = Metadata.activelyRecorded(
                device = device,
                clientRecordId = "hg6-${t.id}-$kind",
                clientRecordVersion = t.end,
            )

            val records = mutableListOf<Record>()
            records += ExerciseSessionRecord(
                startTime = start, startZoneOffset = zone, endTime = end, endZoneOffset = zone,
                metadata = meta("einheit"),
                exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
                title = "HG6 Laufband",
            )
            if (t.m > 0 && DISTANCE in granted) {
                records += DistanceRecord(
                    startTime = start, startZoneOffset = zone, endTime = end, endZoneOffset = zone,
                    distance = Length.meters(t.m.toDouble()), metadata = meta("strecke"),
                )
            }
            if (t.kcal > 0 && CALORIES in granted) {
                records += TotalCaloriesBurnedRecord(
                    startTime = start, startZoneOffset = zone, endTime = end, endZoneOffset = zone,
                    energy = Energy.kilocalories(t.kcal.toDouble()), metadata = meta("kalorien"),
                )
            }
            if (t.steps in 1..1_000_000 && STEPS in granted) {
                records += StepsRecord(
                    startTime = start, startZoneOffset = zone, endTime = end, endZoneOffset = zone,
                    count = t.steps.toLong(), metadata = meta("schritte"),
                )
            }
            val samples = hr
                .filter { (at, bpm) -> at >= t.id && at <= end.toEpochMilli() && bpm in 1..300 }
                .map { (at, bpm) -> HeartRateRecord.Sample(Instant.ofEpochMilli(at), bpm.toLong()) }
            if (samples.isNotEmpty() && HEART in granted) {
                records += HeartRateRecord(
                    startTime = start, startZoneOffset = zone, endTime = end, endZoneOffset = zone,
                    samples = samples, metadata = meta("puls", Device(type = Device.TYPE_WATCH)),
                )
            }
            client.insertRecords(records)
            Result.Saved
        } catch (e: SecurityException) {
            Result.NoPermission
        } catch (e: Exception) {
            Result.Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}
