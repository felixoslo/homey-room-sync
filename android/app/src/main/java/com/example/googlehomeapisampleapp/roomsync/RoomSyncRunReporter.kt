package no.klevenberg.homeyroomsync.roomsync

import android.content.Context
import java.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import no.klevenberg.homeyroomsync.BuildConfig
import org.json.JSONArray
import org.json.JSONObject

// Bounded private outbox; no device names, identifiers or exception details.
object RoomSyncRunReporter {
  private val lock=Mutex()
  suspend fun record(ctx: Context, trigger: String, outcome: String) = lock.withLock {
    val prefs=ctx.getSharedPreferences("room_sync_run_reports_v1",Context.MODE_PRIVATE)
    val queue=try { JSONArray(prefs.getString("pending","[]")) } catch(_:Exception) { JSONArray() }
    queue.put(JSONObject().put("schemaVersion",1).put("appVersion",BuildConfig.VERSION_NAME)
      .put("operation","roomSyncRun").put("timestamp",Instant.now().toString())
      .put("errorCode",if(outcome=="FAILED" || outcome=="PARTIAL") 1 else 0)
      .put("errorMessage","").put("subErrors",JSONArray())
      .put("result",JSONObject().put("trigger",trigger).put("outcome",outcome)))
    val retained=JSONArray()
    for(i in maxOf(0,queue.length()-48) until queue.length()) retained.put(queue.getJSONObject(i))
    prefs.edit().putString("pending",retained.toString()).commit()
    while(retained.length()>0) {
      val ok=try { RoomSyncData.reportDiagnostics(retained.getJSONObject(0)) }
        catch(e:kotlinx.coroutines.CancellationException) { throw e }
        catch(_:Exception) { false }
      if(!ok) break
      retained.remove(0)
      prefs.edit().putString("pending",retained.toString()).commit()
    }
  }
}
