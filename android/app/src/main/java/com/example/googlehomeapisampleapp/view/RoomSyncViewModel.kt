package no.klevenberg.homeyroomsync.view

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.home.AvailableAgent
import com.google.home.HomeClient
import com.google.home.PermissionsState
import com.google.home.Structure
import com.google.home.annotation.HomeExperimentalApi
import com.google.home.createRoom
import com.google.home.moveDevicesToRoom
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import no.klevenberg.homeyroomsync.BuildConfig
import no.klevenberg.homeyroomsync.roomsync.*
import org.json.JSONArray
import org.json.JSONObject

/** Immutable, precomputed inventory. Published in one step after background matching. */
data class RoomSyncReviewSnapshot(
  val homey: List<HomeyRoomEntry>,
  val google: List<GoogleDeviceEntry>,
  val rooms: List<GoogleRoomEntry>,
  val analysis: RoomReviewAnalysis,
  val plan: SyncProposal,
  /** False when only Google could be read: list is read-only, writes are blocked. */
  val homeyAvailable: Boolean = true
)

data class MoveProgress(val done: Int, val total: Int, val current: String)

data class RoomSyncUiState(
  val home: Structure? = null,
  val homeLoading: Boolean = false,
  val homeError: String = "",
  val scanning: Boolean = false,
  val scanStep: Int = 0,
  val scanStage: String = "Venter på Google Home",
  val snapshot: RoomSyncReviewSnapshot? = null,
  val decisions: Map<String, ReviewDecision> = emptyMap(),
  val autoMode: Boolean = false,
  val busy: Boolean = false,
  val moveProgress: MoveProgress? = null,
  val message: String = "",
  val homeyAgent: AvailableAgent? = null,
  val linkStatus: String = "Undersøker Googles Homey-kobling …",
  val accountSummary: String = "Ikke lest ennå",
  val roomPreview: String = "Ikke lest ennå",
  val deliveryStatus: String = "Ingen rapport sendt",
  /** Bumped when persisted status/history changed, so the UI re-reads prefs. */
  val revision: Int = 0
) {
  val ready: Boolean get() = snapshot?.homeyAvailable == true
  val unresolvedCount: Int get() =
    snapshot?.let { RoomSyncReviewQueue.unresolved(it.analysis.batchRows, decisions).size } ?: 0
}

/**
 * All Google Home / Homey work for the room-sync screen. Compose only renders
 * [state] and forwards user intents; nothing here touches the UI thread for I/O.
 */
@OptIn(HomeExperimentalApi::class)
class RoomSyncViewModel(app: Application) : AndroidViewModel(app) {
  private val ctx: Context get() = getApplication()
  val client: HomeClient = EntryPointAccessors
    .fromApplication(app, RoomSyncEntryPoint::class.java).homeClientProvider().getClient()

  private val _state = MutableStateFlow(RoomSyncUiState(
    autoMode = RoomSyncLog.enabled(app), decisions = RoomSyncLog.googleDecisions(app)))
  val state: StateFlow<RoomSyncUiState> = _state.asStateFlow()

  private var homeJob: Job? = null
  private var scanJob: Job? = null
  private var linkPending = false

  private fun bump(change: RoomSyncUiState.() -> RoomSyncUiState = { this }) =
    _state.update { it.change().copy(revision = it.revision + 1) }

  /** Resolve the single expected Google home (pinned by id after first selection). */
  fun loadHome() {
    homeJob?.cancel()
    homeJob = viewModelScope.launch {
      _state.update { it.copy(homeLoading = true, homeError = "") }
      try {
        val structures = withContext(Dispatchers.IO) {
          withTimeout(30_000) { client.structures().first { it.isNotEmpty() } }
        }
        val named = structures.filter {
          it.name.trim().equals(BuildConfig.EXPECTED_HOME_NAME, ignoreCase = true)
        }
        val pinned = RoomSyncLog.structureId(ctx)
        val home = if (pinned.isNotBlank()) named.singleOrNull { it.id.id == pinned }
          else named.singleOrNull()?.also { RoomSyncLog.setStructureId(ctx, it.id.id) }
        val previous = _state.value.home?.id?.id
        _state.update { it.copy(home = home, homeError = if (home != null) "" else
          "Kunne ikke bekrefte Google-hjemmet ${BuildConfig.EXPECTED_HOME_NAME}. " +
          "Romsynk er sperret til riktig hjem er tilgjengelig.") }
        if (home != null) {
          RoomSyncScheduler.ensure(ctx)  // WorkManager is the only automatic scheduler.
          if (previous != home.id.id || _state.value.snapshot == null) scan()
        }
      } catch (e: CancellationException) { throw e
      } catch (e: Exception) {
        Log.w("RoomSync", "Structure selection", e)
        _state.update { it.copy(homeError = "Google Home er ikke tilgjengelig akkurat nå. Prøv igjen.") }
      } finally { _state.update { it.copy(homeLoading = false) } }
    }
  }

  private fun step(n: Int, stage: String, phase: String) {
    _state.update { it.copy(scanStep = n, scanStage = stage) }
    RoomSyncFailureReporter.setPhase(ctx, phase)
  }

  /** Read-only comparison of Google Home and Homey. Never writes rooms. */
  fun scan() {
    val home = _state.value.home ?: return
    scanJob?.cancel()
    scanJob = viewModelScope.launch {
      _state.update { it.copy(scanning = true, scanStep = 0) }
      try { runScan(home) }
      catch (e: CancellationException) {
        _state.update { it.copy(scanStage = "Kontrollen ble avbrutt, uten endringer.") }
        throw e
      } catch (e: Exception) {
        RoomSyncFailureReporter.failure(ctx, "scanUncaughtError", "v2ReadOnly.topLevel", e)
        _state.update { it.copy(scanStage = "Kontrollen stoppet: " + e.javaClass.simpleName) }
        RoomSyncLog.write(ctx, "V2_FEIL", _state.value.scanStage)
      } finally {
        RoomSyncFailureReporter.setPhase(ctx, "idle")
        bump { copy(scanning = false) }
      }
    }
  }

  private suspend fun runScan(home: Structure) {
    step(0, "Klargjør lesing", "v2ReadOnly.prepare")
    var errors = 0
    val details = JSONObject().put("scope", "HOME_PLATFORM_SCOPE_VERSION_2")
      .put("selectedHome", home.name.take(130)).put("readOnly", true).put("synthetic", false)

    try {
      step(0, "Leser Google-hjem og tilgjengelige enheter", "v2ReadOnly.account")
      val homes = withTimeout(18_000) { withContext(Dispatchers.IO) { client.structures().first { it.isNotEmpty() } } }
      val devices = withTimeout(18_000) { withContext(Dispatchers.IO) { client.devices().first() } }
      val withoutHome = devices.filter { it.structureId == null }
      val chosen = devices.count { it.structureId?.id == home.id.id }
      details.put("accessibleHomeCount", homes.size)
        .put("accessibleHomeNames", JSONArray(homes.take(60).map { it.name.take(130) }))
        .put("accountDeviceCount", devices.size)
        .put("unassignedDeviceCount", withoutHome.size)
        .put("unassignedDeviceNames", JSONArray(withoutHome.take(80).map { it.name.take(130) }))
        .put("selectedHomeDeviceCount", chosen)
      _state.update { it.copy(accountSummary = "Tilgjengelige hjem: ${homes.size} (" +
        homes.map { h -> h.name }.sorted().joinToString(", ") + "). Synlige enheter: ${devices.size}; " +
        "uten hjem: ${withoutHome.size}; i valgt hjem: $chosen.") }
    } catch (e: Exception) {
      currentCoroutineContext().ensureActive()
      errors++
      RoomSyncFailureReporter.failure(ctx, "googleReadError", "v2ReadOnly.account", e)
      val reason = e.javaClass.simpleName + ": " + (e.message?.take(160) ?: "")
      details.put("structuresError", reason.take(500))
      _state.update { it.copy(accountSummary = "Kunne ikke lese hjem/enheter: $reason") }
    }

    try {
      step(1, "Kontrollerer eksisterende Homey-kobling", "v2ReadOnly.provider")
      val agent = withTimeout(20_000) { withContext(Dispatchers.IO) { HomeyCloudLink.find(ctx, home) } }
      details.put("providerFound", true).put("providerAlreadyLinked", agent.isAlreadyLinked)
      _state.update { it.copy(homeyAgent = agent, linkStatus = "Homey funnet. Allerede koblet: " + agent.isAlreadyLinked) }
    } catch (e: Exception) {
      currentCoroutineContext().ensureActive()
      RoomSyncFailureReporter.failure(ctx, "providerReadError", "v2ReadOnly.provider", e)
      details.put("providerFound", false)
        .put("providerError", (e.javaClass.simpleName + ": " + (e.message ?: "")).take(500))
      _state.update { it.copy(linkStatus = CloudLinkDiagnostics.record(ctx, "listAvailableAgents", e)) }
    }

    var googleRooms = emptyList<GoogleRoomEntry>()
    var googleDevices = emptyList<GoogleDeviceEntry>()
    try {
      step(2, "Verifiserer Google Home-tillatelse", "v2ReadOnly.permissions")
      val permission = withTimeout(10_000) { withContext(Dispatchers.IO) {
        client.hasPermissions().first { it != PermissionsState.PERMISSIONS_STATE_UNINITIALIZED } } }
      details.put("permissionsState", permission.name)
      check(permission == PermissionsState.GRANTED) { "Google Home-tilgangen er ikke gitt" }

      step(3, "Henter rom og enheter fra Google Home", "v2ReadOnly.rooms")
      googleRooms = withTimeout(18_000) { withContext(Dispatchers.IO) { home.rooms().first() } }
        .map { GoogleRoomEntry(it.id.id, it.name) }
      googleDevices = withTimeout(18_000) { withContext(Dispatchers.IO) { home.devices().first() } }
        .map { GoogleDeviceEntry(it.id.id, it.name, it.roomId?.id) }

      step(4, "Sammenligner med romtilordningene i Homey", "v2ReadOnly.match")
      val homey = withTimeout(22_000) { RoomSyncData.fetch() }
      val rooms = googleRooms; val devices = googleDevices
      val snapshot = withTimeout(12_000) { withContext(Dispatchers.Default) {
        val plan = RoomSyncData.match(homey.devices, devices, rooms)
        val analysis = RoomSyncData.analyzeReview(homey.devices, devices, rooms, plan)
        putInventory(details, devices, rooms, plan, analysis)
        RoomSyncReviewSnapshot(homey.devices, devices, rooms, analysis, plan)
      } }
      val preview = "${rooms.size} rom, ${devices.count { it.roomId == null }} enheter uten rom, " +
        "${snapshot.plan.correct} riktig plassert, ${snapshot.plan.moves.size} foreslåtte flyttinger, " +
        "${snapshot.plan.skipped.size} hoppet over, ${snapshot.analysis.missingHomey.size} Homey-lamper/kontakter uten navnetreff."
      _state.update { it.copy(snapshot = snapshot, roomPreview = preview, decisions = RoomSyncLog.googleDecisions(ctx)) }
      RoomSyncLog.recordV2Read(ctx, preview)
    } catch (e: Exception) {
      currentCoroutineContext().ensureActive()
      errors++
      RoomSyncFailureReporter.failure(ctx, "roomPreviewError", "v2ReadOnly.rooms-or-match", e)
      val reason = (e.message ?: e.javaClass.simpleName).take(300)
      details.put("roomPreviewError", reason)
      // Show a read-only Google inventory if Homey is unreachable; never allow writes without it.
      val fallback = if (googleDevices.isEmpty()) null else withContext(Dispatchers.Default) {
        val plan = RoomSyncData.match(emptyList(), googleDevices, googleRooms)
        RoomSyncReviewSnapshot(emptyList(), googleDevices, googleRooms,
          RoomSyncData.analyzeReview(emptyList(), googleDevices, googleRooms, plan), plan, homeyAvailable = false)
      }
      _state.update { it.copy(snapshot = fallback, roomPreview =
        if (fallback != null) "Google Home lest inn, men Homey-inventar utilgjengelig. Listen er skrivebeskyttet. $reason"
        else "Romoversikt kunne ikke leses. $reason") }
    }

    // Report the full read-only result ONLY when something failed. A clean scan
    // stays on the phone; background run outcomes are reported separately.
    if (errors == 0) {
      step(6, "Kontrollen er ferdig", "idle")
      _state.update { it.copy(deliveryStatus = "Ingen feil – ingen rapport sendt") }
      return
    }
    step(5, "Sender feilrapport til LinuxServer", "v2ReadOnly.delivery")
    val report = JSONObject().put("schemaVersion", 1).put("appVersion", BuildConfig.VERSION_NAME)
      .put("operation", "v2ReadOnlyResults").put("timestamp", java.time.Instant.now().toString())
      .put("errorCode", 1).put("errorMessage", "").put("subErrors", JSONArray()).put("result", details)
    val delivered = try { withTimeout(22_000) { RoomSyncData.reportDiagnostics(report) } }
      catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        RoomSyncFailureReporter.failure(ctx, "reportDeliveryError", "v2ReadOnly.delivery", e)
        false
      }
    val status = if (delivered) "Feilrapport levert til LinuxServer" else "Feilrapport IKKE levert. Sjekk internett."
    RoomSyncLog.write(ctx, if (delivered) "V2_LEVERT" else "V2_IKKE_LEVERT", status)
    RoomSyncFailureReporter.schedule(ctx)
    step(6, "Kontrollen er ferdig – med feil", "idle")
    _state.update { it.copy(deliveryStatus = status) }
  }

  /** Private server-only diagnostics, capped at ~24 kB. Sent only with an error report. */
  private fun putInventory(details: JSONObject, devices: List<GoogleDeviceEntry>, rooms: List<GoogleRoomEntry>,
                           plan: SyncProposal, analysis: RoomReviewAnalysis) {
    val roomNames = rooms.associate { it.id to it.name }
    details.put("googleRoomCount", rooms.size)
      .put("devicesWithoutRoomCount", devices.count { it.roomId == null })
      .put("correctRoomCount", plan.correct).put("proposedMoveCount", plan.moves.size)
      .put("proposedNewRoomCount", plan.newRooms.size).put("skippedDeviceCount", plan.skipped.size)
      .put("missingHomeyLightSocketCount", analysis.missingHomey.size)
    val entries = listOf(
      "googleDeviceRooms" to devices.sortedBy { it.name }.map {
        JSONObject().put("id", it.id.take(100)).put("name", it.name.take(100))
          .put("room", roomNames[it.roomId].orEmpty().take(100)) },
      "missingHomeyDevices" to analysis.missingHomey.map {
        JSONObject().put("name", it.name.take(100)).put("room", it.room.orEmpty().take(100))
          .put("deviceClass", it.deviceClass.orEmpty().take(100)) },
      "skippedGoogleDevices" to plan.skipped.sortedBy { it.name }.map {
        JSONObject().put("name", it.name.take(100)).put("reason", it.reason.take(100)) },
      "proposedRoomMoves" to plan.moves.sortedBy { it.deviceName }.map {
        JSONObject().put("name", it.deviceName.take(100))
          .put("fromRoom", roomNames[it.previousRoomId].orEmpty().take(100)).put("toRoom", it.roomName.take(100)) },
    )
    for ((key, rows) in entries) {
      val list = JSONArray(); details.put(key, list)
      for (row in rows.take(80)) {
        list.put(row)
        if (details.toString().toByteArray(Charsets.UTF_8).size > 24_000) { list.remove(list.length() - 1); break }
      }
    }
  }

  fun syncNow() {
    val home = _state.value.home ?: return
    if (_state.value.busy) return
    _state.update { it.copy(busy = true) }
    viewModelScope.launch {
      val message = try {
        RoomSyncRunner.execute(ctx, home, force = true, client = client, manual = true)
      } catch (e: CancellationException) { throw e
      } catch (e: Exception) {
        RoomSyncFailureReporter.failure(ctx, "manualSyncError", "room-sync.manual", e)
        "Kunne ikke synkronisere. Prøv igjen senere."
      }
      bump { copy(busy = false, message = message) }
      scan()
    }
  }

  fun setAutoMode(on: Boolean) {
    RoomSyncLog.setEnabled(ctx, on)
    if (on) RoomSyncScheduler.ensure(ctx) else RoomSyncScheduler.cancel(ctx)
    RoomSyncLog.write(ctx, "AUTOMATIKK", if (on) "Trygg romsynk aktivert" else "Romsynk deaktivert")
    bump { copy(autoMode = on) }
  }

  /** KEEP/DROP are stored immediately (no Google write); null resets for review. */
  fun saveDecision(row: BatchReviewRow, decision: ReviewDecision?) {
    require(decision != ReviewDecision.MANUAL) { "MANUAL settes kun etter verifisert flytting" }
    RoomSyncLog.setGoogleDecision(ctx, row.googleId, decision)
    RoomSyncLog.write(ctx, "VURDERT", row.deviceName + ": " + when (decision) {
      ReviewDecision.KEEP -> "Behold eksisterende Google-rom"
      ReviewDecision.DROP -> "Overse i automatisk romsynk"
      else -> "Tilbakestilt for ny vurdering"
    })
    bump { copy(decisions = RoomSyncLog.googleDecisions(ctx), message = when (decision) {
      ReviewDecision.KEEP -> "«${row.deviceName}» er beholdt. Valget er lagret."
      ReviewDecision.DROP -> "«${row.deviceName}» er ignorert. Valget er lagret."
      else -> "Valget er tilbakestilt. Enheten kan vurderes på nytt."
    }) }
  }

  /** Execute user-confirmed moves one by one, verifying each before the next. */
  fun executeMoves(tasks: List<Pair<BatchReviewRow, RoomChoice>>) {
    val home = _state.value.home ?: return
    if (tasks.isEmpty() || _state.value.busy || !_state.value.ready) return
    _state.update { it.copy(busy = true, message = "", moveProgress = MoveProgress(0, tasks.size, "")) }
    viewModelScope.launch {
      var done = 0
      try {
        require(RoomSyncLog.structureId(ctx) == home.id.id &&
          home.name.trim().equals(BuildConfig.EXPECTED_HOME_NAME, true)) { "Feil Google-hjem. Ingen endringer utført." }
        for ((row, choice) in tasks) {
          _state.update { it.copy(moveProgress = MoveProgress(done, tasks.size, row.deviceName)) }
          val targetName = withContext(Dispatchers.IO) { moveOne(home, row, choice) }
          RoomSyncLog.setGoogleDecision(ctx, row.googleId, ReviewDecision.MANUAL)
          RoomSyncLog.write(ctx, "BATCH_ROM", "${row.deviceName} -> $targetName (verifisert)")
          done++
          bump { copy(decisions = RoomSyncLog.googleDecisions(ctx)) }
        }
        _state.update { it.copy(message = "Fullført: $done av ${tasks.size} romtilordninger verifisert.") }
      } catch (e: CancellationException) {
        _state.update { it.copy(message = "Avbrutt etter $done av ${tasks.size}") }
        throw e
      } catch (e: Exception) {
        RoomSyncFailureReporter.failure(ctx, "batchMoveError", "room-sync.batch", e)
        val message = "Stoppet etter $done av ${tasks.size}: " + (e.message ?: e.javaClass.simpleName).take(140)
        RoomSyncLog.write(ctx, "BATCH_FEIL", message.take(180))
        _state.update { it.copy(message = message) }
      } finally {
        bump { copy(busy = false, moveProgress = null) }
        scan()
      }
    }
  }

  private suspend fun moveOne(home: Structure, row: BatchReviewRow, choice: RoomChoice): String {
    val available = withTimeout(25_000) { home.rooms().first() }
    val target = when (choice) {
      is RoomChoice.MoveTo -> available.single { it.id.id == choice.roomId }
      is RoomChoice.Create -> {
        val name = choice.roomName.trim()
        require(name.length in 2..60)
        val normalized = RoomSyncData.normalize(name)
        available.singleOrNull { RoomSyncData.normalize(it.name) == normalized } ?: run {
          withTimeout(25_000) { home.createRoom(name) }
          withTimeout(25_000) { home.rooms().first { list -> list.any { RoomSyncData.normalize(it.name) == normalized } } }
            .single { RoomSyncData.normalize(it.name) == normalized }
        }
      }
      RoomChoice.Keep -> error("Behold er ikke en flytting")
    }
    val device = withTimeout(25_000) { home.devices().first() }.single { it.id.id == row.googleId }
    if (device.roomId != target.id) {
      withTimeout(25_000) { home.moveDevicesToRoom(target, listOf(device)) }
      withTimeout(25_000) { home.devices().first { list -> list.any { it.id.id == row.googleId && it.roomId == target.id } } }
    }
    return target.name
  }

  fun openHomeyLink() {
    val home = _state.value.home ?: return
    val agent = _state.value.homeyAgent ?: return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      try { HomeyCloudLink.open(ctx, home, agent); linkPending = true }
      catch (e: CancellationException) { throw e }
      catch (e: Exception) { _state.update { it.copy(linkStatus = CloudLinkDiagnostics.record(ctx, "initiateCloudAccountLink", e)) } }
      finally { bump { copy(busy = false) } }
    }
  }

  /** After returning from Google's linking flow: refresh linked devices, read-only. */
  fun onResume() {
    if (!linkPending) { bump { copy(autoMode = RoomSyncLog.enabled(ctx)) }; return }
    linkPending = false
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      try {
        delay(1500)
        try { withTimeout(30_000) { client.syncLinkedDevices() } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { RoomSyncLog.write(ctx, "KOBLING", "Google-oppdatering kunne ikke bekreftes; leser faktisk enhetsliste.") }
        _state.update { it.copy(linkStatus = "Etterkontroll utført. Se status og logg for faktisk resultat.") }
      } finally { bump { copy(busy = false) } }
      scan()
    }
  }
}
