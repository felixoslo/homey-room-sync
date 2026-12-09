package no.klevenberg.homeyroomsync.view

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.home.Structure
import com.google.home.annotation.HomeExperimentalApi
import com.google.home.createRoom
import com.google.home.moveDevicesToRoom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import no.klevenberg.homeyroomsync.roomsync.*

private fun moveChoice(choice:String) = choice.startsWith("ROOM:") || choice.startsWith("CREATE:")
private fun optionLabel(choice:String, rooms:List<GoogleRoomEntry>):String=when {
  choice=="KEEP" -> "Behold"
  choice=="IGNORE" -> "Overse"
  choice.startsWith("ROOM:") -> rooms.firstOrNull {it.id==choice.removePrefix("ROOM:")}?.name ?: "Ukjent"
  choice.startsWith("CREATE:") -> "Nytt: "+choice.removePrefix("CREATE:")
  else -> "Behold"
}

@OptIn(HomeExperimentalApi::class)
@Composable
internal fun RoomSyncBatchReviewPanel(
  structure:Structure, analysis:RoomReviewAnalysis, rooms:List<GoogleRoomEntry>,
  homey:List<HomeyRoomEntry>,google:List<GoogleDeviceEntry>,
  allowWrites:Boolean=true, onRefresh:()->Unit, onDecisionChanged:()->Unit={}
) {
  val context=LocalContext.current
  val scope=rememberCoroutineScope()
  val rows=analysis.batchRows
  // Choices are pending, not persisted. Explicit Keep/Ignore is saved
  // immediately and removed from the review queue without a Google write.
  val choices=remember(analysis) {mutableStateMapOf<String,String>()}
  val decisions=remember(analysis) {
    mutableStateMapOf<String,String>().apply {
      rows.forEach {row->
        RoomSyncLog.googleDecision(context,row.googleId).takeIf(String::isNotBlank)
          ?.let {put(row.googleId,it)}
      }
    }
  }
  var selection by remember(analysis) {mutableIntStateOf(0)}
  var search by remember(analysis) {mutableStateOf("")}
  var limit by remember(analysis) {mutableIntStateOf(12)}
  var confirm by remember {mutableStateOf(false)}
  var busy by remember {mutableStateOf(false)}
  var progress by remember {mutableIntStateOf(0)}
  var total by remember {mutableIntStateOf(0)}
  var current by remember {mutableStateOf("")}
  var message by remember {mutableStateOf("")}

  fun saveDecision(row:BatchReviewRow,decision:String) {
    check(decision=="KEEP" || decision=="DROP" || decision.isBlank())
    RoomSyncLog.setGoogleDecision(context,row.googleId,decision)
    if(decision.isBlank()) decisions.remove(row.googleId)
    else decisions[row.googleId]=decision
    choices.remove(row.googleId)
    onDecisionChanged()
    RoomSyncLog.write(context,"VURDERT",row.deviceName+": "+when(decision) {
      "KEEP" -> "Behold eksisterende Google-rom"
      "DROP" -> "Overse i automatisk romsynk"
      else -> "Tilbakestilt for ny vurdering"
    })
    message=when(decision) {
      "KEEP" -> "«"+row.deviceName+"» er beholdt. Valget er lagret."
      "DROP" -> "«"+row.deviceName+"» er ignorert. Valget er lagret."
      else -> "Valget er tilbakestilt. Enheten kan vurderes på nytt."
    }
  }

  // Only an explicitly selected new room may enter the confirmation queue.
  // The default choice for an unresolved device must never count as a move.
  val pending=rows.mapNotNull {r->
    val c=choices[r.googleId] ?: return@mapNotNull null
    if(moveChoice(c) && !(c.startsWith("ROOM:") &&
      c.removePrefix("ROOM:")==r.currentRoomId)) r to c else null
  }
  val newRooms=pending.mapNotNull {(_,c)->c.takeIf {it.startsWith("CREATE:")}
    ?.removePrefix("CREATE:")}.distinctBy(RoomSyncData::normalize)
  val remaining=RoomSyncReviewQueue.unresolved(rows,decisions)
  val reviewed=RoomSyncReviewQueue.reviewedRows(rows,decisions)
  val totalReviewable=rows.count {
    it.reason!="Allerede i riktig rom eller beholdes."
  }
  val duplicates=rows.groupBy {RoomSyncData.normalize(it.deviceName) }
  val shown=when(selection) {
    0 -> remaining
    1 -> reviewed
    2 -> rows
    else -> emptyList()
  }.filter {row ->
    search.isBlank() || RoomSyncData.normalize(row.deviceName)
      .contains(RoomSyncData.normalize(search))
  }

  RoomSyncSectionCard("Enheter og rom",
    "«Behold» og «Overse» lagres straks. Bare faktiske flyttinger krever bekreftelse.") {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
      RoomSyncMetric(remaining.size.toString(),"Til vurdering",Modifier.weight(1f))
      RoomSyncMetric(reviewed.size.toString(),"Gjennomgått",Modifier.weight(1f))
      RoomSyncMetric(analysis.missingHomey.size.toString(),"Uten treff",Modifier.weight(1f))
    }
    Text((totalReviewable-remaining.size).toString()+" av "+totalReviewable+
      " opprinnelig uavklarte enheter er gjennomgått eller avklart.",
      style=MaterialTheme.typography.bodySmall,
      color=MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement=Arrangement.spacedBy(6.dp)) {
      FilterChip(selected=selection==0,onClick={selection=0;limit=12},
        label={Text("Vurder ("+remaining.size+")")})
      FilterChip(selected=selection==1,onClick={selection=1;limit=12},
        label={Text("Gjennomgått ("+reviewed.size+")")})
      FilterChip(selected=selection==2,onClick={selection=2;limit=12},
        label={Text("Alle ("+rows.size+")")})
      FilterChip(selected=selection==3,onClick={selection=3;limit=12},
        label={Text("Mangler ("+analysis.missingHomey.size+")")})
    }
    if(selection!=3) {
      OutlinedTextField(
        value=search,onValueChange={search=it;limit=12},
        modifier=Modifier.fillMaxWidth(),singleLine=true,
        placeholder={Text("Søk etter enhet")},label={Text("Finn enhet")},
        shape=RoundedCornerShape(16.dp)
      )
    }

    if(selection==3) {
      Text("Disse Homey-enhetene er ikke entydig synlige i Google Home. "+
        "Appen kan ikke plassere enheter Google ikke eksponerer.",
        style=MaterialTheme.typography.bodyMedium,
        color=MaterialTheme.colorScheme.onSurfaceVariant)
      analysis.missingHomey.take(limit).forEach {r->
        Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh,
          shape=RoundedCornerShape(14.dp)) {
          Row(Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement=Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
              Text(r.name,fontWeight=FontWeight.SemiBold,
                style=MaterialTheme.typography.bodyMedium)
              Text("Homey: "+r.room.orEmpty(),style=MaterialTheme.typography.bodySmall)
            }
            RoomSyncStatusTag("Ikke synlig",warning=true)
          }
        }
      }
      if(analysis.missingHomey.size>limit)
        OutlinedButton(onClick={limit+=12},modifier=Modifier.fillMaxWidth()) {
          Text("Vis flere ("+(analysis.missingHomey.size-limit)+")")
        }
    } else {
      if(shown.isEmpty()) Text(when {
        selection==0 && remaining.isEmpty() -> "Ingen enheter gjenstår til vurdering."
        selection==1 -> "Ingen manuelt gjennomgåtte enheter ennå."
        else -> "Ingen enheter i dette utvalget."
      },color=MaterialTheme.colorScheme.onSurfaceVariant)

      shown.take(limit).forEach {r->
        key(r.googleId) {
          var dropdown by remember {mutableStateOf(false)}
          val decision=decisions[r.googleId].orEmpty()
          val reviewedAlready=RoomSyncReviewQueue.reviewed(decision)
          val unclear=RoomSyncReviewQueue.requiresReview(r,decision)
          val choice=choices[r.googleId]
          val duplicateName=(duplicates[RoomSyncData.normalize(r.deviceName)]?.size?:0)>1
          Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh,
            shape=RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(13.dp),
              verticalArrangement=Arrangement.spacedBy(10.dp)) {
              Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(r.deviceName,style=MaterialTheme.typography.titleMedium,
                  fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f),
                  maxLines=2,overflow=TextOverflow.Ellipsis)
                RoomSyncStatusTag(
                  when {
                    decision=="KEEP" -> "Beholdt"
                    decision=="DROP" -> "Ignorert"
                    decision=="MANUAL" -> "Gjennomgått"
                    choice!=null -> "Flytting valgt"
                    unclear -> "Til vurdering"
                    else -> "Bekreftet"
                  },warning=unclear,positive=reviewedAlready || !unclear)
              }
              if(duplicateName) Text(
                "Flere Google-enheter har samme navn · ID "+r.googleId.takeLast(8),
                style=MaterialTheme.typography.labelSmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
              Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                  Text("HOMEY",style=MaterialTheme.typography.labelSmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                  Text(r.homeyRoom?:"Ikke funnet",style=MaterialTheme.typography.bodyMedium)
                }
                Column(Modifier.weight(1f)) {
                  Text("GOOGLE HOME",style=MaterialTheme.typography.labelSmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                  Text(r.currentRoomName,style=MaterialTheme.typography.bodyMedium)
                }
              }
              Text(r.reason,style=MaterialTheme.typography.bodySmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
              if(reviewedAlready) {
                Text(when(decision) {
                  "KEEP" -> "Gjennomgått: Google-rommet beholdes."
                  "DROP" -> "Gjennomgått: Enheten er unntatt fra automatisk romsynk."
                  else -> "Gjennomgått: Rommet ble valgt manuelt."
                },style=MaterialTheme.typography.bodySmall)
                TextButton(enabled=!busy,onClick={saveDecision(r,"")}) {
                  Text("Angre valg – tilbake til Vurder")
                }
              } else {
                if(unclear) {
                  Row(Modifier.fillMaxWidth(),
                    horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                      enabled=!busy,modifier=Modifier.weight(1f),
                      onClick={saveDecision(r,"KEEP")}
                    ) {Text("Behold")}
                    OutlinedButton(
                      enabled=!busy,modifier=Modifier.weight(1f),
                      onClick={saveDecision(r,"DROP")}
                    ) {Text("Overse")}
                  }
                }
                Box(Modifier.fillMaxWidth()) {
                  OutlinedButton(
                    enabled=allowWrites && !busy,
                    onClick={dropdown=true},modifier=Modifier.fillMaxWidth()
                  ) {
                    Text(if(choice!=null)
                      "Valgt: "+optionLabel(choice,rooms)+" · endre"
                      else "Flytt til annet rom…")
                  }
                  DropdownMenu(expanded=dropdown,onDismissRequest={dropdown=false}) {
                    rooms.sortedBy {it.name}.forEach {room->
                      DropdownMenuItem(text={Text("Flytt til "+room.name)},onClick={
                        dropdown=false
                        if(room.id==r.currentRoomId) saveDecision(r,"KEEP")
                        else {
                          choices[r.googleId]="ROOM:"+room.id
                          message="Flytting av «"+r.deviceName+"» er valgt, men ikke utført."
                        }
                      })
                    }
                    if(r.defaultChoice.startsWith("CREATE:")) {
                      DropdownMenuItem(text={Text("Opprett "+r.homeyRoom)},onClick={
                        dropdown=false
                        choices[r.googleId]=r.defaultChoice
                        message="Opprettelse av rom og flytting må bekreftes."
                      })
                    }
                    if(choice!=null) DropdownMenuItem(
                      text={Text("Avbryt planlagt flytting")},onClick={
                        choices.remove(r.googleId);dropdown=false
                        message="Planlagt flytting er avbrutt."
                      })
                  }
                }
              }
            }
          }
        }
      }
      if(shown.size>limit) OutlinedButton(
        enabled=!busy,modifier=Modifier.fillMaxWidth(),onClick={limit+=12}
      ) {Text("Vis 12 flere ("+(shown.size-limit)+" gjenstår)")}
    }

    if(busy) {
      LinearProgressIndicator(progress={if(total>0) progress.toFloat()/total else 0f},
        modifier=Modifier.fillMaxWidth())
      Text(progress.toString()+" av "+total+" · "+current,
        style=MaterialTheme.typography.bodySmall)
    }
    if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodySmall)
    if(pending.isNotEmpty()) {
      Text(pending.size.toString()+" flyttinger valgt · "+newRooms.size+
        " nye rom. Ingen endring utføres før bekreftelse.",
        style=MaterialTheme.typography.bodySmall)
      Button(enabled=allowWrites && !busy,modifier=Modifier.fillMaxWidth(),
        onClick={confirm=true}) {
        Text("Bekreft og utfør "+pending.size+" romflytting"+
          (if(pending.size==1)"" else "er"))
      }
    } else {
      Text("«Behold» og «Overse» krever ingen utfør-knapp. "+
        "De lagres umiddelbart og kan angres under «Gjennomgått».",
        style=MaterialTheme.typography.bodySmall,
        color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
  if(confirm) AlertDialog(onDismissRequest={if(!busy)confirm=false},
    title={Text("Bekreft romflytting")},
    text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
      Text("Flytt "+pending.size+" Google-enheter til valgte rom.")
      Text("Nye rom: "+(if(newRooms.isEmpty())"Ingen" else newRooms.joinToString(", ")))
      Text("Behold/Overse blir ikke flyttet. Lysstatus og Homey Flows endres aldri.")
    }},
    confirmButton={Button(onClick={
      val tasks=pending.toList()
      confirm=false
      busy=true;progress=0;total=tasks.size;message=""
      scope.launch {
        try {
          require(RoomSyncLog.structureId(context)==structure.id.id &&
            structure.name.trim().equals(no.klevenberg.homeyroomsync.BuildConfig.EXPECTED_HOME_NAME,true)) {
            "Feil Google-hjem. Ingen endringer utført."
          }
          withContext(Dispatchers.IO) {
            for((r,c) in tasks) {
              current=r.deviceName
              val available=withTimeout(25000) {structure.rooms().first()}
              val target=if(c.startsWith("ROOM:")) {
                available.single {it.id.id==c.removePrefix("ROOM:")}
              } else {
                val name=c.removePrefix("CREATE:").trim()
                require(name.length in 2..60)
                val normalized=RoomSyncData.normalize(name)
                available.singleOrNull {RoomSyncData.normalize(it.name)==normalized}
                  ?:run {
                    withTimeout(25000) {structure.createRoom(name)}
                    withTimeout(25000) {structure.rooms().first {list->
                      list.any {RoomSyncData.normalize(it.name)==normalized}
                    }.single {RoomSyncData.normalize(it.name)==normalized}}
                  }
              }
              val device=withTimeout(25000) {structure.devices().first()}
                .single {it.id.id==r.googleId}
              if(device.roomId!=target.id) {
                withTimeout(25000) {structure.moveDevicesToRoom(target,listOf(device))}
                withTimeout(25000) {structure.devices().first {list->
                  list.any {it.id.id==r.googleId && it.roomId==target.id}
                }}
              }
              RoomSyncLog.setGoogleDecision(context,r.googleId,"MANUAL")
              RoomSyncLog.write(context,"BATCH_ROM",
                r.deviceName+" -> "+target.name+" (verifisert)")
              withContext(Dispatchers.Main) {
                choices.remove(r.googleId)
                decisions[r.googleId]="MANUAL"
                onDecisionChanged()
                progress++
              }
            }
          }
          message="Fullført: "+progress+" av "+total+" romtilordninger verifisert."
          onRefresh()
        } catch(e:CancellationException) {
          message="Avbrutt etter "+progress+" av "+total
          throw e
        } catch(e:Exception) {
          RoomSyncFailureReporter.failure(context,"batchMoveError","room-sync.batch",e)
          message="Stoppet etter "+progress+" av "+total+": "+
            (e.message?:e.javaClass.simpleName).take(140)
          RoomSyncLog.write(context,"BATCH_FEIL",message.take(180))
          onRefresh()
        } finally {busy=false}
      }
    }) {Text("Bekreft og utfør")}},
    dismissButton={TextButton(onClick={confirm=false}) {Text("Avbryt")}}
  )
}

