package no.klevenberg.homeyroomsync.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.home.AvailableAgent
import no.klevenberg.homeyroomsync.roomsync.HomeyCloudLink
import no.klevenberg.homeyroomsync.roomsync.CloudLinkDiagnostics
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material3.LinearProgressIndicator
import no.klevenberg.homeyroomsync.roomsync.RoomSyncFailureReporter
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import com.google.home.HomeClient
import com.google.home.PermissionsState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import no.klevenberg.homeyroomsync.roomsync.HomeyRoomEntry
import no.klevenberg.homeyroomsync.roomsync.GoogleDeviceEntry
import no.klevenberg.homeyroomsync.roomsync.GoogleRoomEntry
import no.klevenberg.homeyroomsync.roomsync.RoomReviewAnalysis
import no.klevenberg.homeyroomsync.roomsync.RoomSyncReviewQueue
import no.klevenberg.homeyroomsync.roomsync.SyncProposal
import kotlinx.coroutines.launch
import no.klevenberg.homeyroomsync.roomsync.RoomSyncLog
import no.klevenberg.homeyroomsync.roomsync.RoomSyncData
import no.klevenberg.homeyroomsync.roomsync.RoomSyncRunner
import no.klevenberg.homeyroomsync.roomsync.RoomSyncScheduler
import com.google.home.Structure
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight

class RoomSyncSelectedHome(val structure: Structure) {
  val id:String get() = structure.id.id
  val name:String get() = structure.name
}

private data class RoomSyncReviewSnapshot(
  val homey: List<HomeyRoomEntry>,
  val google: List<GoogleDeviceEntry>,
  val rooms: List<GoogleRoomEntry>,
  val analysis: RoomReviewAnalysis,
  val plan: SyncProposal,
  val homeyAvailable: Boolean = true
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, com.google.home.annotation.HomeExperimentalApi::class)
@Composable
fun HomeyRoomSyncSheet(structureVM: RoomSyncSelectedHome, homeClient: HomeClient, onClose: () -> Unit) {
  val ctx = LocalContext.current
  val scope = rememberCoroutineScope()
  var enabled by remember { mutableStateOf(RoomSyncLog.enabled(ctx)) }
  var busy by remember { mutableStateOf(false) }
  var refresh by remember { mutableStateOf(0) }
  var homeyAgent by remember { mutableStateOf<AvailableAgent?>(null) }
  var linkStatus by remember { mutableStateOf("Undersøker Googles Homey-kobling …") }
  var accountSummary by remember { mutableStateOf("V2-lesetest: venter på Google-data …") }
  var deliveryStatus by remember { mutableStateOf("Ingen V2-rapport sendt ennå") }
  var roomPreview by remember { mutableStateOf("Romoversikt venter på Google-data …") }
  var scanRevision by remember { mutableStateOf(0) }
  var scanEnabled by remember { mutableStateOf(true) }
  var scanActive by remember { mutableStateOf(false) }
  var scanStep by remember { mutableStateOf(0) }
  var scanStage by remember { mutableStateOf("Venter på Google Home") }
  // Publish one immutable ready-to-render snapshot only AFTER background matching.
  // Partial Compose state updates previously triggered expensive matching on main.
  var reviewSnapshot by remember(structureVM.id) {
    mutableStateOf<RoomSyncReviewSnapshot?>(null)
  }
  var showTechnical by remember { mutableStateOf(false) }
  var reviewRevision by remember {mutableIntStateOf(0)}
  var selectedTab by remember { mutableStateOf(0) }
  var syncMessage by remember { mutableStateOf("") }
  var linkPending by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(structureVM.id, scanRevision, scanEnabled) {
    if(!scanEnabled) return@LaunchedEffect
    scanActive=true
    scanStep=0
    scanStage="Klargjør sikker lesetest"
    RoomSyncFailureReporter.setPhase(ctx,"v2ReadOnly.prepare")
    try {
    accountSummary = "V2-lesetest pågår …"
    roomPreview = "Romoversikt pågår …"
    deliveryStatus = "Samler Google-resultater for privat rapportering …"
    var googleRoomsFallback=emptyList<GoogleRoomEntry>()
    var googleDevicesFallback=emptyList<GoogleDeviceEntry>()
    val details = JSONObject()
      .put("scope", "HOME_PLATFORM_SCOPE_VERSION_2")
      .put("selectedHome", structureVM.name.take(130))
      .put("readOnly", true)
      .put("synthetic", false)
    try {
      scanStage="Leser Google-hjem og tilgjengelige enheter"
      RoomSyncFailureReporter.setPhase(ctx,"v2ReadOnly.account")
      // Google SDK and platform flows must not block the Compose main thread.
      val accessibleHomes = withTimeout(18_000) {
        withContext(Dispatchers.IO) { homeClient.structures().first { it.isNotEmpty() } }
      }
      val accountDevices = withTimeout(18_000) {
        withContext(Dispatchers.IO) { homeClient.devices().first() }
      }
      scanStep=1
      val withoutHome = accountDevices.filter { it.structureId == null }
      val chosen = accountDevices.count { it.structureId?.id == structureVM.id }
      val names = accessibleHomes.map { it.name }.sorted().joinToString(", ")
      details.put("accessibleHomeCount", accessibleHomes.size)
        .put("accessibleHomeNames", JSONArray(accessibleHomes.take(60).map { it.name.take(130) }))
        .put("accountDeviceCount", accountDevices.size)
        .put("unassignedDeviceCount", withoutHome.size)
        .put("unassignedDeviceNames", JSONArray(withoutHome.take(80).map { it.name.take(130) }))
        .put("selectedHomeDeviceCount", chosen)
      accountSummary = "V2: Tilgjengelige hjem: " + accessibleHomes.size + " (" + names + "). Synlige enheter: " + accountDevices.size + "; uten hjem: " + withoutHome.size + "; i valgt hjem: " + chosen + ". Bare hjem med tilgang telles."
      RoomSyncLog.write(ctx, "V2_TEST", accountSummary)
    } catch(e: Exception) {
      currentCoroutineContext().ensureActive()
      RoomSyncFailureReporter.failure(ctx,"googleReadError","v2ReadOnly.account",e)
      val reason = e.javaClass.simpleName + ": " + (e.message?.take(160) ?: "")
      details.put("structuresError", reason.take(500))
      accountSummary = "V2: kunne ikke lese hjem/enheter: " + reason
      RoomSyncLog.write(ctx, "V2_TESTFEIL", accountSummary)
    }
    try {
      scanStage="Kontrollerer eksisterende Homey-kobling"
      RoomSyncFailureReporter.setPhase(ctx,"v2ReadOnly.provider")
      homeyAgent = withTimeout(20_000) {
        withContext(Dispatchers.IO) { HomeyCloudLink.find(ctx,structureVM.structure) }
      }
      scanStep=2
      linkStatus = "V2: Homey funnet. Allerede koblet: " + homeyAgent?.isAlreadyLinked
      details.put("providerFound", true)
        .put("providerAlreadyLinked", homeyAgent?.isAlreadyLinked)
    } catch(e: Exception) {
      currentCoroutineContext().ensureActive()
      RoomSyncFailureReporter.failure(ctx,"providerReadError","v2ReadOnly.provider",e)
      scanStep=2
      details.put("providerFound", false)
        .put("providerError", (e.javaClass.simpleName + ": " + (e.message ?: "")).take(500))
      linkStatus=CloudLinkDiagnostics.record(ctx,"listAvailableAgents",e)
    }
    try {
      scanStage="Verifiserer Google Home-tillatelse"
      RoomSyncFailureReporter.setPhase(ctx,"v2ReadOnly.permissions")
      val permission = withTimeout(10_000) {
        withContext(Dispatchers.IO) {
          homeClient.hasPermissions().first {
            it != PermissionsState.PERMISSIONS_STATE_UNINITIALIZED
          }
        }
      }
      scanStep=3
      details.put("permissionsState", permission.name)
      check(permission == PermissionsState.GRANTED) { "Google Home-tilgangen er ikke gitt" }
      val structure = structureVM.structure
      scanStage="Henter rom og enheter fra Google Home"
      RoomSyncFailureReporter.setPhase(ctx,"v2ReadOnly.rooms")
      val rooms = withTimeout(18_000) {
        withContext(Dispatchers.IO) { structure.rooms().first() }
      }.map { GoogleRoomEntry(it.id.id,it.name) }
      val devices = withTimeout(18_000) {
        withContext(Dispatchers.IO) { structure.devices().first() }
      }.map { GoogleDeviceEntry(it.id.id,it.name,it.roomId?.id) }
      googleRoomsFallback=rooms
      googleDevicesFallback=devices
      scanStep=4
      scanStage="Sammenligner med romtilordningene i Homey"
      RoomSyncFailureReporter.setPhase(ctx,"v2ReadOnly.match")
      val homey = withTimeout(22_000) { RoomSyncData.fetch() }
      // No UI inventory state is published until the indexed analysis is done.
      // This avoids main-thread recomposition during the heaviest task.
      val prepared = withTimeout(12_000) {
        withContext(Dispatchers.Default) {
      val plan = RoomSyncData.match(homey.devices, devices, rooms)
      val analysis = RoomSyncData.analyzeReview(homey.devices,devices,rooms,plan)
      val missing = analysis.missingHomey
      val withoutRoom = devices.count { it.roomId == null }
      details.put("googleRoomCount", rooms.size)
        .put("devicesWithoutRoomCount", withoutRoom)
        .put("correctRoomCount", plan.correct)
        .put("proposedMoveCount", plan.moves.size)
        .put("proposedNewRoomCount", plan.newRooms.size)
        .put("skippedDeviceCount", plan.skipped.size)
        .put("missingHomeyLightSocketCount", missing.size)
      val roomNames = rooms.associate { it.id to it.name }
      val entries = listOf(
        // Private server-only diagnostic: exact Google SDK visibility and room.
        // This allows remote verification of individual moves and missing devices.
        "googleDeviceRooms" to devices.sortedBy { it.name }.map {
          JSONObject().put("id", it.id.take(100)).put("name", it.name.take(100))
            .put("room", roomNames[it.roomId].orEmpty().take(100))
        },
        "missingHomeyDevices" to missing.sortedBy { it.name }.map {
          JSONObject().put("name", it.name.take(100)).put("room", it.room.orEmpty().take(100))
            .put("deviceClass", it.deviceClass.orEmpty().take(100))
        },
        "skippedGoogleDevices" to plan.skipped.sortedBy { it.name }.map { item ->
          val googleDevice = devices.firstOrNull { it.name == item.name }
          val googleRoomName = rooms.firstOrNull { it.id == googleDevice?.roomId }?.name
          val matches = googleDevice?.id?.let { analysis.matchesByGoogleId[it] }.orEmpty()
          val hint = if(matches.size == 1 && item.reason == "Navnet finnes ikke i Homey")
            "Mulig navneprefiks; Homey-rom: "+matches.single().room.orEmpty()+"; velg manuelt"
          else item.reason
          JSONObject().put("name", item.name.take(100)).put("reason", hint.take(100))
        },
        "proposedRoomMoves" to plan.moves.sortedBy { it.deviceName }.map {
          JSONObject().put("name", it.deviceName.take(100))
            .put("fromRoom", roomNames[it.previousRoomId].orEmpty().take(100))
            .put("toRoom", it.roomName.take(100))
        },
      )
      for ((key, rows) in entries) {
        val list = JSONArray()
        details.put(key, list)
        for (row in rows.take(80)) {
          list.put(row)
          if (details.toString().toByteArray(Charsets.UTF_8).size > 24_000) {
            list.remove(list.length() - 1)
            break
          }
        }
      }
      val preview = "Romoversikt: " + rooms.size + " rom, " + withoutRoom + " enheter uten rom, " +
        plan.correct + " riktig plassert, " + plan.moves.size + " foreslåtte flyttinger, " +
        plan.skipped.size + " hoppet over og " + missing.size + " Homey-lamper/kontakter uten navnetreff."
      Triple(preview,plan,analysis)
        }
      }
      // One atomic handover: Compose displays an immutable, precomputed snapshot.
      reviewSnapshot=RoomSyncReviewSnapshot(
        homey.devices,devices,rooms,prepared.third,prepared.second)
      roomPreview=prepared.first
      scanStep=5
    } catch (e: Exception) {
      currentCoroutineContext().ensureActive()
      RoomSyncFailureReporter.failure(ctx,"roomPreviewError",
        "v2ReadOnly.rooms-or-match",e)
      val reason = (e.message ?: e.javaClass.simpleName).take(300)
      reviewSnapshot=if(googleDevicesFallback.isNotEmpty()) {
        // Show safe Google-only inventory if LinuxServer cannot be reached,
        // but never allow changes without a current authoritative Homey snapshot.
        withContext(Dispatchers.Default) {
          val plan=RoomSyncData.match(emptyList(),googleDevicesFallback,googleRoomsFallback)
          val analysis=RoomSyncData.analyzeReview(
            emptyList(),googleDevicesFallback,googleRoomsFallback,plan)
          RoomSyncReviewSnapshot(emptyList(),googleDevicesFallback,googleRoomsFallback,
            analysis,plan,homeyAvailable=false)
        }
      } else null
      details.put("roomPreviewError", reason)
      roomPreview = if(reviewSnapshot!=null)
        "Google Home-data lest inn, men Homey-inventar utilgjengelig via internett. Listen er skrivebeskyttet. " + reason
      else "Romoversikt kunne ikke leses. " + reason
    }
    scanStage="Sender kontrollrapport sikkert til LinuxServer"
    RoomSyncFailureReporter.setPhase(ctx,"v2ReadOnly.delivery")
    val report=JSONObject()
      .put("schemaVersion",1)
      .put("appVersion",no.klevenberg.homeyroomsync.BuildConfig.VERSION_NAME)
      .put("operation","v2ReadOnlyResults")
      .put("timestamp",java.time.Instant.now().toString())
      .put("errorCode",0)
      .put("errorMessage","")
      .put("subErrors",JSONArray())
      .put("result",details)
    val delivered=try {withTimeout(22_000) {RoomSyncData.reportDiagnostics(report)}}
      catch(e: Exception) {
      currentCoroutineContext().ensureActive()
      RoomSyncFailureReporter.failure(ctx,"reportDeliveryError","v2ReadOnly.delivery",e)
      RoomSyncLog.write(ctx,"V2_LEVERING_FEIL",(e.javaClass.simpleName+": "+(e.message ?: "")).take(180))
      false
    }
    deliveryStatus=if(delivered)
      "V2-rapport levert til LinuxServer. ChatGPT kan lese den ved neste kontroll."
    else
      "V2-rapport IKKE levert over offentlig HTTPS. Sjekk internett og prøv igjen."
    RoomSyncLog.write(ctx,if(delivered) "V2_LEVERT" else "V2_IKKE_LEVERT",deliveryStatus)
    if (!details.has("structuresError") && !details.has("roomPreviewError") &&
        details.optString("permissionsState") == "GRANTED") {
      RoomSyncLog.recordV2Read(ctx,roomPreview)
    }
    scanStep=6
    scanStage=if(delivered) "Kontrollen er ferdig – rapport mottatt" else
      "Kontrollen er ferdig – LinuxServer kunne ikke bekrefte mottak"
    RoomSyncFailureReporter.setPhase(ctx,"idle")
    RoomSyncFailureReporter.schedule(ctx)
    refresh++
    } catch(e: CancellationException) {
      // A user pressing Avbryt does not count as an app failure.
      if(!scanEnabled) scanStage="Lesetesten ble avbrutt, uten endringer."
      else scanStage="Lesetesten ble avbrutt."
      throw e
    } catch(e: Exception) {
      scanStage="Lesetesten stoppet: "+e.javaClass.simpleName
      RoomSyncFailureReporter.failure(ctx,"scanUncaughtError","v2ReadOnly.topLevel",e)
      RoomSyncLog.write(ctx,"V2_FEIL",scanStage)
    } finally {
      scanActive=false
    }
  }
  val currentLinkPending = androidx.compose.runtime.rememberUpdatedState(linkPending)
  DisposableEffect(lifecycleOwner) {
    val observer=LifecycleEventObserver { _,event ->
      if(event == Lifecycle.Event.ON_RESUME && currentLinkPending.value) {
        linkPending=false
        scope.launch {
          busy=true
          try {
            kotlinx.coroutines.delay(1500)
            val before=RoomSyncLog.lastMissing(ctx).size
            try { kotlinx.coroutines.withTimeout(30_000) { homeClient.syncLinkedDevices() } }
            catch(_: Exception) { RoomSyncLog.write(ctx,"KOBLING","Google-oppdatering kunne ikke bekreftes; leser faktisk enhetsliste.") }
            // Link refresh is read-only; manual mode must not implicitly move devices.
            val after=RoomSyncLog.lastMissing(ctx).size
            RoomSyncLog.write(ctx,"KOBLING_KONTROLL","Utenfor valgt hjem før/etter: $before/$after. Uendret antall bekrefter ikke vellykket hjemtilordning.")
            linkStatus="Etterkontroll utført. Se status og logg for faktisk resultat."
          } finally { busy=false;refresh++ }
        }
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }
  var showMissing by remember { mutableStateOf(false) }
  var showSkipped by remember { mutableStateOf(false) }
  // Do not recompose the entire full-screen dialog every three seconds.
  // The review list is expensive; explicitly update it when the scan completes.
  val _refresh = refresh
  val status = RoomSyncLog.lastStatus(ctx)
  val skipped = RoomSyncLog.lastSkipped(ctx)
  val history = RoomSyncLog.history(ctx).take(60)
  fun formatTime(ms: Long) = if (ms > 0)
    DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss").withZone(ZoneId.systemDefault())
      .format(Instant.ofEpochMilli(ms)) else "Aldri"
  val readTime = formatTime(RoomSyncLog.lastV2Read(ctx))
  val syncTime = formatTime(RoomSyncLog.lastAutoAttempt(ctx))
  val lastSuccess = formatTime(RoomSyncLog.lastSuccess(ctx))
  val nextEstimate = formatTime(RoomSyncLog.nextEstimate(ctx))
  val lastAttempt = formatTime(RoomSyncLog.lastAttempt(ctx))
  val snapshot=reviewSnapshot
  val remainingReviewCount=remember(snapshot,reviewRevision) {
    snapshot?.analysis?.batchRows?.count {row ->
      RoomSyncReviewQueue.requiresReview(
        row,RoomSyncLog.googleDecision(ctx,row.googleId))
    } ?: 0
  }
  // A completed, signed HTTPS-reported phone test can activate safe auto sync
  // without requiring a new app start. Re-read the persisted setting after
  // scans/verified test callbacks instead of retaining an old UI value.
  LaunchedEffect(refresh,scanRevision) {
    enabled=RoomSyncLog.enabled(ctx)
  }

  Dialog(onDismissRequest=onClose,
    properties=DialogProperties(usePlatformDefaultWidth=false)) {
    Surface(modifier=Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=12.dp),
          verticalArrangement=Arrangement.spacedBy(14.dp)) {
          Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
              Text("ROOM SYNC",style=MaterialTheme.typography.headlineSmall,
                fontWeight=FontWeight.Bold)
              Text(structureVM.name,style=MaterialTheme.typography.labelMedium,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick=onClose){Text("Lukk")}
          }
          RoomSyncTabs(current=selectedTab,onSelect={selectedTab=it})
        }
        Column(Modifier.fillMaxWidth().weight(1f)
          .verticalScroll(rememberScrollState())
          .padding(horizontal=18.dp,vertical=8.dp),
          verticalArrangement=Arrangement.spacedBy(16.dp)) {
          when(selectedTab) {
            0 -> {
              RoomSyncHero(
                home=structureVM.name,
                active=enabled,
                matched=if(snapshot?.homeyAvailable==true)snapshot.plan.correct else 0,
                total=snapshot?.google?.size?:0,
                unresolved=if(snapshot?.homeyAvailable==true)remainingReviewCount else 0,
                missing=if(snapshot?.homeyAvailable==true)snapshot.analysis.missingHomey.size else 0,
                dataReady=snapshot?.homeyAvailable==true
              )
              RoomSyncSectionCard("Synkronisering",
                "Homeys rom er fasit for enheter med entydig treff.") {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
                  verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                  Column(Modifier.weight(1f)) {
                    Text(if(enabled)"Automatisk synk er på" else "Manuell synk",
                      style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                    Text(if(enabled)"Sikker bakgrunnskontroll er aktivert" else
                      "Synkroniser når du ønsker",
                      style=MaterialTheme.typography.bodySmall,
                      color=MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                  RoomSyncStatusTag(if(enabled)"Automatisk" else "Manuell",positive=enabled)
                }
                Text("Sist kontrollert: "+readTime,style=MaterialTheme.typography.bodySmall,
                  color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(scanActive) {
                  LinearProgressIndicator(progress={scanStep/6f},
                    modifier=Modifier.fillMaxWidth())
                  Text("Leser Google Home og Homey…",
                    style=MaterialTheme.typography.bodyMedium)
                }
                Button(
                  enabled=!busy && !scanActive,
                  onClick={scanEnabled=true;scanRevision++},
                  modifier=Modifier.fillMaxWidth()
                ){Text("Oppdater enhetsstatus")}
                OutlinedButton(
                  enabled=!busy && !scanActive && snapshot?.homeyAvailable==true,
                  modifier=Modifier.fillMaxWidth(),
                  onClick={
                    busy=true
                    scope.launch {
                      try {
                        syncMessage=RoomSyncRunner.execute(ctx,structureVM.structure,
                          force=true,client=homeClient,manual=true)
                      } catch(e:Exception) {
                        syncMessage="Kunne ikke synkronisere. Prøv igjen senere."
                        RoomSyncFailureReporter.failure(ctx,"manualSyncError","room-sync.manual",e)
                      } finally {
                        busy=false
                        refresh++
                        scanEnabled=true;scanRevision++
                      }
                    }
                  }
                ){Text("Synkroniser nå")}
                if(syncMessage.isNotBlank())
                  Text(syncMessage,style=MaterialTheme.typography.bodySmall)
              }
              if(snapshot!=null) {
                RoomSyncSectionCard("Enhetsoversikt",
                  "Unntakene trenger vurdering, selv når automatiske flytteforslag er null.") {
                  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    RoomSyncMetric(snapshot.google.size.toString(),"I Google",Modifier.weight(1f))
                    RoomSyncMetric(remainingReviewCount.toString(),"Til vurdering",Modifier.weight(1f))
                    RoomSyncMetric(snapshot.analysis.missingHomey.size.toString(),
                      "Uten treff",Modifier.weight(1f))
                  }
                  Text("Sikre flytteforslag: "+snapshot.plan.moves.size,
                    style=MaterialTheme.typography.bodySmall)
                  OutlinedButton(onClick={selectedTab=1},
                    modifier=Modifier.fillMaxWidth()) {Text("Se alle enheter og unntak")}
                }
              }
              RoomSyncSectionCard("Slik fungerer appen") {
                Text("Enheter med samme entydige navn i Homey og Google kan få "+
                  "rommet sitt korrigert automatisk. Uklare navn beholdes til du "+
                  "gjennomgår dem. Google-enheter uten API-tilgang kan ikke flyttes.",
                  style=MaterialTheme.typography.bodyMedium)
              }
            }
            1 -> {
              Text("Enheter",style=MaterialTheme.typography.headlineMedium,
                fontWeight=FontWeight.Bold)
              Text("Sammenlign rom, håndter unntak og gjør manuelle valg.",
                color=MaterialTheme.colorScheme.onSurfaceVariant)
              if(snapshot==null) {
                RoomSyncSectionCard("Henter oversikten") {
                  if(scanActive)LinearProgressIndicator(Modifier.fillMaxWidth())
                  Text("Google Home og Homey leses inn.")
                  OutlinedButton(onClick={scanEnabled=true;scanRevision++}) {
                    Text("Prøv igjen")
                  }
                }
              } else {
                if(!snapshot.homeyAvailable) RoomSyncSectionCard("Homey er utilgjengelig") {
                  Text("Google Home kan leses, men endringer er sperret til Homey-inventaret er tilgjengelig.")
                }
                RoomSyncBatchReviewPanel(
                  structureVM.structure,snapshot.analysis,snapshot.rooms,
                  snapshot.homey,snapshot.google,
                  allowWrites=snapshot.homeyAvailable,
                  onRefresh={scanEnabled=true;scanRevision++},
                  onDecisionChanged={reviewRevision++}
                )
              }
            }
            2 -> {
              Text("Historikk",style=MaterialTheme.typography.headlineMedium,
                fontWeight=FontWeight.Bold)
              Text("Bekreftede endringer, manuelle valg og viktige meldinger.",
                color=MaterialTheme.colorScheme.onSurfaceVariant)
              val relevant=history.filter {event->
                listOf(" · FLYTTET:"," · BATCH_ROM:"," · AUTOMATIKK:",
                  " · ROM:"," · FEIL:"," · AUTO_TEST_OK:",
                  " · UKONTROLLERT:"," · BATCH_FEIL:"," · KJØRING:")
                  .any {event.contains(it)}
              }
              RoomSyncSectionCard("Siste hendelser") {
                if(relevant.isEmpty()) Text("Ingen romendringer registrert ennå.")
                relevant.take(30).forEachIndexed {i,event->
                  val cleaned=event
                    .replace(" · FLYTTET:"," · Flyttet")
                    .replace(" · BATCH_ROM:"," · Endret rom:")
                    .replace(" · AUTOMATIKK:"," · Synk:")
                    .replace(" · AUTO_TEST_OK:"," · Synk bekreftet:")
                    .replace(" · FEIL:"," · Kunne ikke fullføre:")
                    .replace(" · UKONTROLLERT:"," · Venter på kontroll:")
                    .replace(" · BATCH_FEIL:"," · Avbrutt:")
                    .replace(" · ROM:"," · Nytt rom:")
                    .replace(" · KJØRING:"," · Oppsummering:")
                  Text(cleaned,style=MaterialTheme.typography.bodyMedium)
                  if(i<relevant.size-1)HorizontalDivider()
                }
              }
            }
            else -> {
              Text("Innstillinger",style=MaterialTheme.typography.headlineMedium,
                fontWeight=FontWeight.Bold)
              RoomSyncSectionCard("Synkroniseringsmodus",
                "Google-rom endres bare for enheter med sikkert Homey-treff.") {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
                  verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                  Column(Modifier.weight(1f)) {
                    Text(if(enabled)"Automatisk" else "Manuell",
                      style=MaterialTheme.typography.titleLarge,
                      fontWeight=FontWeight.SemiBold)
                    Text(if(enabled)"Hver time, når Android tillater det" else "Bare når du trykker Synkroniser nå",
                      style=MaterialTheme.typography.bodySmall)
                  }
                  Switch(
                    checked=enabled,
                    enabled=true,
                    onCheckedChange={desired->
                      enabled=desired
                      RoomSyncLog.setEnabled(ctx,desired)
                      if(desired) RoomSyncScheduler.ensure(ctx)
                      else RoomSyncScheduler.cancel(ctx)
                      RoomSyncLog.write(ctx,"AUTOMATIKK",
                        if(desired)"Trygg romsynk aktivert" else "Romsynk deaktivert")
                      refresh++
                    }
                  )
                }
                HorizontalDivider()
                Text("Sikkerhetsgrenser",style=MaterialTheme.typography.titleMedium)
                Text("• Kun lys og stikkontakter med entydig navn\n" +
                  "• Bare eksisterende Google-rom\n" +
                  "• Maks tre automatiske flyttinger per kjøring\n" +
                  "• Manuelle valg blir respektert",
                  style=MaterialTheme.typography.bodyMedium)
                Text("Siste vellykkede synkronisering: "+lastSuccess)
                Text("Siste forsøk: "+lastAttempt)
                Text("Siste automatiske kjøring: "+syncTime)
                Text("Neste kontroll (estimert): "+if(enabled)nextEstimate else "Ikke planlagt")
                Text("Status: "+status,style=MaterialTheme.typography.bodySmall)
              }
              RoomSyncSectionCard("Google Home-tilkobling") {
                Text(if(homeyAgent?.isAlreadyLinked==true)"Homey er koblet til Google"
                  else "Tilkobling kan ikke bekreftes akkurat nå.",
                  style=MaterialTheme.typography.bodyMedium)
                if(homeyAgent!=null && homeyAgent?.isAlreadyLinked!=true)
                  OutlinedButton(enabled=!busy,onClick={
                    scope.launch {
                      busy=true
                      try {
                        HomeyCloudLink.open(ctx,structureVM.structure,homeyAgent!!)
                        linkPending=true
                      } catch(e:Exception) {
                        linkStatus=CloudLinkDiagnostics.record(ctx,
                          "initiateCloudAccountLink",e)
                      } finally{busy=false;refresh++}
                    }
                  }){Text("Koble Homey til Google")}
              }
              RoomSyncSectionCard("Avansert",
                "Feildiagnostikk for vedlikehold. Testknapper er fjernet.") {
                TextButton(onClick={showTechnical=!showTechnical}) {
                  Text(if(showTechnical)"Skjul diagnostikk" else "Vis diagnostikk")
                }
                if(showTechnical) {
                  Text("Lesestatus: "+accountSummary,style=MaterialTheme.typography.bodySmall)
                  Text("Romsammenligning: "+roomPreview,
                    style=MaterialTheme.typography.bodySmall)
                  Text("Rapportering: "+deliveryStatus,
                    style=MaterialTheme.typography.bodySmall)
                  Text("Synkstatus: "+status,style=MaterialTheme.typography.bodySmall)
                  Text("Leverandør: "+linkStatus,
                    style=MaterialTheme.typography.bodySmall)
                }
              }
            }
          }
          Spacer(Modifier.height(18.dp))
        }
      }
    }
  }
}
