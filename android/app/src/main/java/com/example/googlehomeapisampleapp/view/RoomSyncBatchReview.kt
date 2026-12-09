package no.klevenberg.homeyroomsync.view

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import no.klevenberg.homeyroomsync.roomsync.*

private fun optionLabel(choice:RoomChoice, rooms:List<GoogleRoomEntry>):String=when(choice) {
  RoomChoice.Keep -> "Behold"
  is RoomChoice.MoveTo -> rooms.firstOrNull {it.id==choice.roomId}?.name ?: "Ukjent"
  is RoomChoice.Create -> "Nytt: "+choice.roomName
}

@Composable
internal fun RoomSyncBatchReviewPanel(
  state:RoomSyncUiState, snapshot:RoomSyncReviewSnapshot, vm:RoomSyncViewModel
) {
  val analysis=snapshot.analysis
  val rooms=snapshot.rooms
  val allowWrites=snapshot.homeyAvailable
  val rows=analysis.batchRows
  val decisions=state.decisions
  val busy=state.busy
  // Pending moves are local until confirmed; Keep/Ignore are saved immediately.
  val choices=remember(analysis) {mutableStateMapOf<String,RoomChoice>()}
  var selection by remember(analysis) {mutableIntStateOf(0)}
  var search by remember(analysis) {mutableStateOf("")}
  var limit by remember(analysis) {mutableIntStateOf(12)}
  var confirm by remember {mutableStateOf(false)}
  var message by remember {mutableStateOf("")}
  fun saveDecision(row:BatchReviewRow,decision:ReviewDecision?) {
    choices.remove(row.googleId)
    message=""
    vm.saveDecision(row,decision)
  }

  // Only an explicitly selected new room may enter the confirmation queue.
  // The default choice for an unresolved device must never count as a move.
  val pending=rows.mapNotNull {r->
    when(val c=choices[r.googleId]) {
      null, RoomChoice.Keep -> null
      is RoomChoice.MoveTo -> if(c.roomId==r.currentRoomId) null else r to c
      is RoomChoice.Create -> r to c
    }
  }
  val newRooms=pending.mapNotNull {(_,c)->(c as? RoomChoice.Create)?.roomName}
    .distinctBy(RoomSyncData::normalize)
  val remaining=RoomSyncReviewQueue.unresolved(rows,decisions)
  val reviewed=RoomSyncReviewQueue.reviewedRows(rows,decisions)
  val totalReviewable=rows.count {!it.settled}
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
          val decision=decisions[r.googleId]
          val reviewedAlready=decision!=null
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
                    decision==ReviewDecision.KEEP -> "Beholdt"
                    decision==ReviewDecision.DROP -> "Ignorert"
                    decision==ReviewDecision.MANUAL -> "Gjennomgått"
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
                  ReviewDecision.KEEP -> "Gjennomgått: Google-rommet beholdes."
                  ReviewDecision.DROP -> "Gjennomgått: Enheten er unntatt fra automatisk romsynk."
                  else -> "Gjennomgått: Rommet ble valgt manuelt."
                },style=MaterialTheme.typography.bodySmall)
                TextButton(enabled=!busy,onClick={saveDecision(r,null)}) {
                  Text("Angre valg – tilbake til Vurder")
                }
              } else {
                if(unclear) {
                  Row(Modifier.fillMaxWidth(),
                    horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                      enabled=!busy,modifier=Modifier.weight(1f),
                      onClick={saveDecision(r,ReviewDecision.KEEP)}
                    ) {Text("Behold")}
                    OutlinedButton(
                      enabled=!busy,modifier=Modifier.weight(1f),
                      onClick={saveDecision(r,ReviewDecision.DROP)}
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
                        if(room.id==r.currentRoomId) saveDecision(r,ReviewDecision.KEEP)
                        else {
                          choices[r.googleId]=RoomChoice.MoveTo(room.id)
                          message="Flytting av «"+r.deviceName+"» er valgt, men ikke utført."
                        }
                      })
                    }
                    if(r.defaultChoice is RoomChoice.Create) {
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

    state.moveProgress?.let {p->
      LinearProgressIndicator(progress={if(p.total>0) p.done.toFloat()/p.total else 0f},
        modifier=Modifier.fillMaxWidth())
      Text(p.done.toString()+" av "+p.total+" · "+p.current,
        style=MaterialTheme.typography.bodySmall)
    }
    (message.ifBlank {state.message}).takeIf(String::isNotBlank)?.let {
      Text(it,style=MaterialTheme.typography.bodySmall)
    }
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
      confirm=false
      message=""
      vm.executeMoves(pending)
      choices.clear()
    }) {Text("Bekreft og utfør")}},
    dismissButton={TextButton(onClick={confirm=false}) {Text("Avbryt")}}
  )
}

