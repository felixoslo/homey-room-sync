package no.klevenberg.homeyroomsync.view

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val Ink = Color(0xFF112A43)
private val Midnight = Color(0xFF172D4A)
private val DeepBlue = Color(0xFF213F66)
private val Teal = Color(0xFF73E3CC)
private val TextWhite = Color(0xFFF5F9FF)

@Composable
internal fun RoomSyncHero(
  home:String,
  active:Boolean,
  matched:Int,
  total:Int,
  unresolved:Int,
  missing:Int,
  dataReady:Boolean,
  showLoading:Boolean=true
) {
  Card(
    shape=RoundedCornerShape(28.dp),
    colors=CardDefaults.cardColors(containerColor=Midnight)
  ) {
    Column(
      Modifier.fillMaxWidth().background(
        Brush.linearGradient(listOf(Midnight,DeepBlue))
      ).padding(22.dp),
      verticalArrangement=Arrangement.spacedBy(16.dp)
    ) {
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
        verticalAlignment=Alignment.CenterVertically) {
        Text("HOMEY  /  GOOGLE HOME",color=Teal,
          style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Bold)
        Surface(color=Color.White.copy(alpha=0.12f),shape=RoundedCornerShape(50.dp)) {
          Text(if(active)"● AKTIV" else "○ AVSLÅTT",
            Modifier.padding(horizontal=12.dp,vertical=7.dp),
            color=if(active)Teal else TextWhite,
            style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold)
        }
      }
      Text("Rom på rett plass.",style=MaterialTheme.typography.headlineMedium,
        color=TextWhite,fontWeight=FontWeight.Bold)
      Text(home,color=Color(0xFFD9E5F4),
        style=MaterialTheme.typography.bodyMedium)
      if(dataReady) {
        Text("$matched av $total Google-enheter har bekreftet riktig rom",
          style=MaterialTheme.typography.titleMedium,
          color=TextWhite,fontWeight=FontWeight.SemiBold)
        LinearProgressIndicator(
          progress={if(total>0) matched.toFloat()/total else 0f},
          modifier=Modifier.fillMaxWidth().height(7.dp),
          color=Teal,trackColor=Color.White.copy(alpha=0.15f)
        )
        Text("$unresolved trenger vurdering  ·  $missing Homey-enheter uten sikkert treff",
          color=Color(0xFFE0E8F3),style=MaterialTheme.typography.bodySmall)
      } else if(showLoading) {
        Text("Henter enhetsoversikten…",color=TextWhite,
          style=MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(modifier=Modifier.fillMaxWidth(),color=Teal)
      } else {
        Text("Åpne romoversikten for en oppdatert enhetskontroll.",
          color=Color(0xFFE0E8F3),style=MaterialTheme.typography.bodyMedium)
      }
    }
  }
}

@Composable
internal fun RoomSyncSectionCard(
  title:String,
  subtitle:String?=null,
  content:@Composable ColumnScope.()->Unit
) {
  Card(shape=RoundedCornerShape(22.dp),
    colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow)) {
    Column(Modifier.fillMaxWidth().padding(18.dp),
      verticalArrangement=Arrangement.spacedBy(12.dp)) {
      Text(title,style=MaterialTheme.typography.titleLarge,
        fontWeight=FontWeight.SemiBold)
      if(!subtitle.isNullOrBlank()) Text(subtitle,
        color=MaterialTheme.colorScheme.onSurfaceVariant,
        style=MaterialTheme.typography.bodySmall)
      content()
    }
  }
}

@Composable
internal fun RoomSyncMetric(
  value:String,label:String,modifier:Modifier=Modifier
) {
  Column(modifier=modifier,verticalArrangement=Arrangement.spacedBy(4.dp)) {
    Text(value,style=MaterialTheme.typography.headlineMedium,
      fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface)
    Text(label,style=MaterialTheme.typography.labelMedium,
      color=MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
internal fun RoomSyncTabs(current:Int,onSelect:(Int)->Unit) {
  val names=listOf("Oversikt","Enheter","Historikk","Innstillinger")
  ScrollableTabRow(
    selectedTabIndex=current,
    edgePadding=0.dp,
    containerColor=Color.Transparent,
    contentColor=MaterialTheme.colorScheme.primary,
    divider={}
  ) {
    names.forEachIndexed {i,name->
      Tab(selected=current==i,onClick={onSelect(i)},
        text={Text(name,fontWeight=if(current==i)FontWeight.Bold else FontWeight.Medium)})
    }
  }
}

@Composable
internal fun RoomSyncStatusTag(label:String,warning:Boolean=false,positive:Boolean=false) {
  val bg=when {
    warning -> MaterialTheme.colorScheme.tertiaryContainer
    positive -> MaterialTheme.colorScheme.secondaryContainer
    else -> MaterialTheme.colorScheme.surfaceContainerHigh
  }
  Surface(color=bg,shape=RoundedCornerShape(50.dp)) {
    Text(label,Modifier.padding(horizontal=10.dp,vertical=5.dp),
      style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Medium,
      color=when{
        warning->MaterialTheme.colorScheme.onTertiaryContainer
        positive->MaterialTheme.colorScheme.onSecondaryContainer
        else->MaterialTheme.colorScheme.onSurfaceVariant
      })
  }
}
