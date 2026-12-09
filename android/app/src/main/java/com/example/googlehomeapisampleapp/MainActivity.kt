package no.klevenberg.homeyroomsync

import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.google.home.HomeClient
import com.google.home.Structure
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import no.klevenberg.homeyroomsync.roomsync.RoomSyncLog
import no.klevenberg.homeyroomsync.roomsync.RoomSyncRunner
import no.klevenberg.homeyroomsync.roomsync.RoomSyncScheduler
import no.klevenberg.homeyroomsync.view.HomeyRoomSyncSheet
import no.klevenberg.homeyroomsync.view.RoomSyncHero
import no.klevenberg.homeyroomsync.view.RoomSyncSectionCard
import no.klevenberg.homeyroomsync.view.RoomSyncSelectedHome

@AndroidEntryPoint
class MainActivity:ComponentActivity() {
  @Inject lateinit var homeClientProvider:HomeClientProvider
  private lateinit var permissionsManager:PermissionsManager
  companion object {
    private lateinit var logger:Logger
    fun showError(caller:Any,message:String) {
      if(::logger.isInitialized)logger.log(caller,message,Logger.LogLevel.ERROR)
    }
    fun showWarning(caller:Any,message:String) {
      if(::logger.isInitialized)logger.log(caller,message,Logger.LogLevel.WARNING)
    }
    fun showInfo(caller:Any,message:String) {
      if(::logger.isInitialized)logger.log(caller,message,Logger.LogLevel.INFO)
    }
    fun showDebug(caller:Any,message:String) {
      if(::logger.isInitialized)logger.log(caller,message,Logger.LogLevel.DEBUG)
    }
  }

  override fun onCreate(savedInstanceState:Bundle?) {
    super.onCreate(savedInstanceState)
    logger=Logger(this)
    val client=homeClientProvider.getClient()
    permissionsManager=PermissionsManager(lifecycleScope,this,client)
    RoomSyncScheduler.ensure(this)
    enableEdgeToEdge()
    setContent {
      MaterialTheme {
        RoomSyncHomeScreen(client,permissionsManager)
      }
    }
  }
}

private class Logger(private val activity:ComponentActivity) {
  enum class LogLevel {ERROR,WARNING,INFO,DEBUG}
  fun log(caller:Any,message:String,level:LogLevel) {
    when(level) {
      LogLevel.ERROR->Log.e(caller.javaClass.simpleName,message)
      LogLevel.WARNING->Log.w(caller.javaClass.simpleName,message)
      LogLevel.INFO->Log.i(caller.javaClass.simpleName,message)
      LogLevel.DEBUG->Log.d(caller.javaClass.simpleName,message)
    }
    if(level!=LogLevel.DEBUG && level!=LogLevel.WARNING)
      Toast.makeText(activity,message,Toast.LENGTH_LONG).show()
  }
}

@Composable
private fun RoomSyncHomeScreen(client:HomeClient, permissions:PermissionsManager) {
  val ctx=LocalContext.current
  val signedIn by permissions.isSignedIn.collectAsState()
  val initialized by permissions.isInitialized.collectAsState()
  var selected by remember {mutableStateOf<Structure?>(null)}
  var loadError by remember {mutableStateOf("")}
  var loading by remember {mutableStateOf(false)}
  var showSync by remember {mutableStateOf(false)}
  var refresh by remember {mutableIntStateOf(0)}
  val enabled=RoomSyncLog.enabled(ctx)

  LaunchedEffect(signedIn,refresh) {
    selected=null
    if(!signedIn)return@LaunchedEffect
    loading=true
    try {
      val structures=withContext(Dispatchers.IO) {
        withTimeout(30000) {client.structures().first {it.isNotEmpty()} }
      }
      val named=structures.filter {
        it.name.trim().equals(BuildConfig.EXPECTED_HOME_NAME,ignoreCase=true)
      }
      val pinned=RoomSyncLog.structureId(ctx)
      selected=if(pinned.isNotBlank()) {
        named.singleOrNull {it.id.id==pinned}
      } else {
        named.singleOrNull()?.also {RoomSyncLog.setStructureId(ctx,it.id.id)}
      }
      loadError=if(selected!=null) "" else
        "Kunne ikke bekrefte Google-hjemmet ${BuildConfig.EXPECTED_HOME_NAME}. "+
        "Romsynk er sperret til riktig hjem er tilgjengelig."
    } catch(e:Exception) {
      loadError="Google Home er ikke tilgjengelig akkurat nå. Prøv igjen."
      Log.w("RoomSync","Structure selection",e)
    } finally {loading=false}
  }

  LaunchedEffect(signedIn,selected?.id?.id) {
    val home=selected ?: return@LaunchedEffect
    if(!signedIn || RoomSyncLog.structureId(ctx)!=home.id.id)return@LaunchedEffect
    RoomSyncScheduler.ensure(ctx)
    // WorkManager is the sole automatic scheduler, including while the UI is open.
  }

  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    .safeDrawingPadding().padding(18.dp),
    verticalArrangement=Arrangement.spacedBy(16.dp)) {
    Text("ROOM SYNC",style=MaterialTheme.typography.labelLarge,
      color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)
    RoomSyncHero(
      home=selected?.name?:"Google Home",
      active=enabled,matched=0,total=0,unresolved=0,missing=0,
      dataReady=false,showLoading=false
    )
    if(!initialized) {
      LinearProgressIndicator(Modifier.fillMaxWidth())
      Text("Kontrollerer Google Home-tilgang…")
    } else if(!signedIn) {
      RoomSyncSectionCard("Koble til Google Home",
        "Beholder eksisterende konto og enhetsoppsett.") {
        Text("Godkjenn tilgangen for å lese Google-rom og sammenligne "+
          "dem med Homey.")
        Button(onClick={permissions.requestPermissions(isForceRefresh=true)},
          modifier=Modifier.fillMaxWidth()) {Text("Gi Google Home-tilgang")}
      }
    } else {
      if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
      if(loadError.isNotBlank()) RoomSyncSectionCard("Google Home") {
        Text(loadError)
        Button(onClick={refresh++}) {Text("Prøv igjen")}
        OutlinedButton(onClick={permissions.requestPermissions(isForceRefresh=true)}) {
          Text("Oppdater Google Home-tilgang")
        }
      }
      if(selected!=null) {
        RoomSyncSectionCard("Romoversikt",
          "Sammenlign Homey og Google, og håndter usikre treff.") {
          Text(if(enabled)"Automatisk synkronisering er aktiv." else
            "Automatisk synkronisering er avslått.")
          Button(onClick={showSync=true},modifier=Modifier.fillMaxWidth()) {
            Text("Åpne Room Sync")
          }
          Text("Sist oppdatert i appen: "+
            if(RoomSyncLog.lastV2Read(ctx)>0) "Se detaljer i oversikten"
            else "Ingen komplett romkontroll ennå",
            style=MaterialTheme.typography.bodySmall)
        }
      }
    }
  }
  val home=selected
  if(showSync && home!=null && signedIn) {
    HomeyRoomSyncSheet(
      RoomSyncSelectedHome(home),client,
      onClose={showSync=false;refresh++}
    )
  }
}
