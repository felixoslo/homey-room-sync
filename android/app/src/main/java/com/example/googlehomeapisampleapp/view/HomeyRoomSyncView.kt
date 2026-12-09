package no.klevenberg.homeyroomsync.view

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import no.klevenberg.homeyroomsync.PermissionsManager
import no.klevenberg.homeyroomsync.roomsync.RoomSyncLog

private fun formatTime(ms: Long) = if (ms > 0)
  DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault())
    .format(Instant.ofEpochMilli(ms)) else "Aldri"

/** The app's single screen: setup until the home is confirmed, then tabs. */
@Composable
fun RoomSyncScreen(vm: RoomSyncViewModel, permissions: PermissionsManager) {
  val state by vm.state.collectAsState()
  val signedIn by permissions.isSignedIn.collectAsState()
  val initialized by permissions.isInitialized.collectAsState()
  var tab by rememberSaveable { mutableIntStateOf(0) }

  LaunchedEffect(signedIn) { if (signedIn) vm.loadHome() }
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.onResume() }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text("ROOM SYNC", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
      Text(state.home?.name ?: "Google Home", style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (state.home != null && signedIn) RoomSyncTabs(current = tab, onSelect = { tab = it })
    }
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
      .padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      when {
        !initialized -> {
          LinearProgressIndicator(Modifier.fillMaxWidth())
          Text("Kontrollerer Google Home-tilgang…")
        }
        !signedIn -> RoomSyncSectionCard("Koble til Google Home",
          "Beholder eksisterende konto og enhetsoppsett.") {
          Text("Godkjenn tilgangen for å lese Google-rom og sammenligne dem med Homey.")
          Button(onClick = { permissions.requestPermissions(isForceRefresh = true) },
            modifier = Modifier.fillMaxWidth()) { Text("Gi Google Home-tilgang") }
        }
        state.home == null -> {
          if (state.homeLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
          if (state.homeError.isNotBlank()) RoomSyncSectionCard("Google Home") {
            Text(state.homeError)
            Button(onClick = vm::loadHome) { Text("Prøv igjen") }
            OutlinedButton(onClick = { permissions.requestPermissions(isForceRefresh = true) }) {
              Text("Oppdater Google Home-tilgang")
            }
          }
        }
        else -> when (tab) {
          0 -> OverviewTab(state, vm, onShowDevices = { tab = 1 })
          1 -> DevicesTab(state, vm)
          2 -> HistoryTab(state)
          else -> SettingsTab(state, vm)
        }
      }
      Spacer(Modifier.height(18.dp))
    }
  }
}

@Composable
private fun OverviewTab(state: RoomSyncUiState, vm: RoomSyncViewModel, onShowDevices: () -> Unit) {
  val snapshot = state.snapshot
  RoomSyncHero(
    home = state.home?.name.orEmpty(), active = state.autoMode,
    matched = if (state.ready) snapshot!!.plan.correct else 0,
    total = snapshot?.google?.size ?: 0,
    unresolved = if (state.ready) state.unresolvedCount else 0,
    missing = if (state.ready) snapshot!!.analysis.missingHomey.size else 0,
    dataReady = state.ready, showLoading = state.scanning
  )
  RoomSyncSectionCard("Synkronisering", "Homeys rom er fasit for enheter med entydig treff.") {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(if (state.autoMode) "Automatisk synk er på" else "Manuell synk",
          style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Sist kontrollert: " + formatTime(RoomSyncLog.lastV2Read(LocalContext.current)),
          style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      RoomSyncStatusTag(if (state.autoMode) "Automatisk" else "Manuell", positive = state.autoMode)
    }
    if (state.scanning) {
      LinearProgressIndicator(progress = { state.scanStep / 6f }, modifier = Modifier.fillMaxWidth())
      Text(state.scanStage, style = MaterialTheme.typography.bodySmall)
    }
    Button(enabled = !state.busy && state.ready, onClick = vm::syncNow,
      modifier = Modifier.fillMaxWidth()) { Text("Synkroniser nå") }
    OutlinedButton(enabled = !state.busy && !state.scanning, onClick = vm::scan,
      modifier = Modifier.fillMaxWidth()) { Text("Oppdater oversikt") }
    if (state.message.isNotBlank()) Text(state.message, style = MaterialTheme.typography.bodySmall)
  }
  if (snapshot != null && !snapshot.homeyAvailable) RoomSyncSectionCard("Homey er utilgjengelig") {
    Text("Google Home kan leses, men endringer er sperret til Homey-inventaret er tilgjengelig.")
  }
  if (state.ready) RoomSyncSectionCard("Til vurdering") {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      RoomSyncMetric(state.unresolvedCount.toString(), "Til vurdering", Modifier.weight(1f))
      RoomSyncMetric(snapshot!!.plan.moves.size.toString(), "Sikre forslag", Modifier.weight(1f))
      RoomSyncMetric(snapshot.analysis.missingHomey.size.toString(), "Uten treff", Modifier.weight(1f))
    }
    OutlinedButton(onClick = onShowDevices, modifier = Modifier.fillMaxWidth()) {
      Text(if (state.unresolvedCount > 0) "Gå gjennom ${state.unresolvedCount} enheter" else "Se alle enheter")
    }
  }
}

@Composable
private fun DevicesTab(state: RoomSyncUiState, vm: RoomSyncViewModel) {
  val snapshot = state.snapshot
  if (snapshot == null) {
    RoomSyncSectionCard("Henter oversikten") {
      if (state.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
      Text(if (state.scanning) state.scanStage else state.roomPreview)
      OutlinedButton(enabled = !state.scanning, onClick = vm::scan) { Text("Prøv igjen") }
    }
    return
  }
  if (!snapshot.homeyAvailable) RoomSyncSectionCard("Homey er utilgjengelig") {
    Text("Google Home kan leses, men endringer er sperret til Homey-inventaret er tilgjengelig.")
  }
  RoomSyncBatchReviewPanel(state, snapshot, vm)
}

private val historyLabels = linkedMapOf(
  " · FLYTTET:" to " · Flyttet", " · BATCH_ROM:" to " · Endret rom:",
  " · AUTOMATIKK:" to " · Synk:", " · AUTO_TEST_OK:" to " · Synk bekreftet:",
  " · FEIL:" to " · Kunne ikke fullføre:", " · UKONTROLLERT:" to " · Venter på kontroll:",
  " · BATCH_FEIL:" to " · Avbrutt:", " · ROM:" to " · Nytt rom:", " · KJØRING:" to " · Oppsummering:",
)

@Composable
private fun HistoryTab(state: RoomSyncUiState) {
  val ctx = LocalContext.current
  val relevant = remember(state.revision) {
    RoomSyncLog.history(ctx).filter { e -> historyLabels.keys.any { e.contains(it) } }.take(30)
  }
  RoomSyncSectionCard("Siste hendelser", "Bekreftede endringer, manuelle valg og feil.") {
    if (relevant.isEmpty()) Text("Ingen romendringer registrert ennå.")
    relevant.forEachIndexed { i, event ->
      val cleaned = historyLabels.entries.fold(event) { acc, (k, v) -> acc.replace(k, v) }
      Text(cleaned, style = MaterialTheme.typography.bodyMedium)
      if (i < relevant.size - 1) HorizontalDivider()
    }
  }
}

@Composable
private fun SettingsTab(state: RoomSyncUiState, vm: RoomSyncViewModel) {
  val ctx = LocalContext.current
  var showTechnical by remember { mutableStateOf(false) }
  RoomSyncSectionCard("Synkroniseringsmodus", "Google-rom endres bare for enheter med sikkert Homey-treff.") {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(if (state.autoMode) "Automatisk" else "Manuell",
          style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(if (state.autoMode) "Hver time, når Android tillater det" else "Bare når du trykker Synkroniser nå",
          style = MaterialTheme.typography.bodySmall)
      }
      Switch(checked = state.autoMode, onCheckedChange = vm::setAutoMode)
    }
    HorizontalDivider()
    Text("Sikkerhetsgrenser", style = MaterialTheme.typography.titleMedium)
    Text("• Kun lys og stikkontakter med entydig navn\n• Bare eksisterende Google-rom\n" +
      "• Maks tre automatiske flyttinger per kjøring\n• Manuelle valg blir respektert",
      style = MaterialTheme.typography.bodyMedium)
    key(state.revision) {
      Text("Siste vellykkede synkronisering: " + formatTime(RoomSyncLog.lastSuccess(ctx)))
      Text("Siste forsøk: " + formatTime(RoomSyncLog.lastAttempt(ctx)))
      Text("Siste automatiske kjøring: " + formatTime(RoomSyncLog.lastAutoAttempt(ctx)))
      Text("Neste kontroll (estimert): " +
        if (state.autoMode) formatTime(RoomSyncLog.nextEstimate(ctx)) else "Ikke planlagt")
      Text("Status: " + RoomSyncLog.lastStatus(ctx), style = MaterialTheme.typography.bodySmall)
    }
  }
  RoomSyncSectionCard("Google Home-tilkobling") {
    val linked = state.homeyAgent?.isAlreadyLinked == true
    Text(if (linked) "Homey er koblet til Google" else "Tilkobling kan ikke bekreftes akkurat nå.")
    if (state.homeyAgent != null && !linked)
      OutlinedButton(enabled = !state.busy, onClick = vm::openHomeyLink) { Text("Koble Homey til Google") }
  }
  RoomSyncSectionCard("Avansert", "Feildiagnostikk for vedlikehold.") {
    TextButton(onClick = { showTechnical = !showTechnical }) {
      Text(if (showTechnical) "Skjul diagnostikk" else "Vis diagnostikk")
    }
    if (showTechnical) {
      Text("Lesestatus: " + state.accountSummary, style = MaterialTheme.typography.bodySmall)
      Text("Romsammenligning: " + state.roomPreview, style = MaterialTheme.typography.bodySmall)
      Text("Rapportering: " + state.deliveryStatus, style = MaterialTheme.typography.bodySmall)
      Text("Leverandør: " + state.linkStatus, style = MaterialTheme.typography.bodySmall)
    }
  }
}
