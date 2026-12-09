package no.klevenberg.homeyroomsync.roomsync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import com.google.home.PermissionsState
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import no.klevenberg.homeyroomsync.HomeClientProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RoomSyncEntryPoint { fun homeClientProvider(): HomeClientProvider }

class RoomSyncWorker(ctx: Context, parameters: WorkerParameters): CoroutineWorker(ctx,parameters) {
  override suspend fun doWork(): Result {
    if (!RoomSyncLog.enabled(applicationContext)) return Result.success()
    suspend fun failure(message: String): Result {
      RoomSyncLog.recordRun(applicationContext,"BACKGROUND","FAILED",message)
      RoomSyncRunReporter.record(applicationContext,"BACKGROUND","FAILED")
      return Result.success()
    }
    val id = RoomSyncLog.structureId(applicationContext)
    if (id.isBlank()) return failure("Google-hjem ikke valgt") // First app start must select the correct Google Home.
    return try {
      val entry = EntryPointAccessors.fromApplication(applicationContext,RoomSyncEntryPoint::class.java)
      val client = entry.homeClientProvider().getClient()
      val permission = withTimeout(20_000) { client.hasPermissions().first { it != PermissionsState.PERMISSIONS_STATE_UNINITIALIZED } }
      if (permission != PermissionsState.GRANTED) return failure("Google Home-tilgang mangler")
      val home = withTimeout(25_000) { client.structures().first { it.isNotEmpty() } }.singleOrNull { it.id.id == id }
        ?: return failure("Riktig Google-hjem utilgjengelig") // Never alter another household.
      RoomSyncRunner.execute(applicationContext,home,client=client)
      Result.success()
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
      failure("Bakgrunnssynk utsatt: tidsavbrudd")
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      failure("Bakgrunnssynk utsatt: ${e.javaClass.simpleName}")
    }
  }
}

object RoomSyncScheduler {
  fun ensure(ctx: Context) {
    if (!RoomSyncLog.enabled(ctx)) { cancel(ctx); return }
    if(RoomSyncLog.nextEstimate(ctx)==0L) RoomSyncLog.setNextEstimate(ctx,System.currentTimeMillis()+3600000L)
    val request = PeriodicWorkRequestBuilder<RoomSyncWorker>(1,TimeUnit.HOURS)
      .setInitialDelay(1,TimeUnit.HOURS)
      .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
      .build()
    WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("homey-google-room-sync",
      ExistingPeriodicWorkPolicy.KEEP,request)
  }
  fun cancel(ctx: Context) {
    RoomSyncLog.setNextEstimate(ctx,0L)
    WorkManager.getInstance(ctx).cancelUniqueWork("homey-google-room-sync")
  }
}
