package no.klevenberg.homeyroomsync.roomsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomSyncDataTest {
  private val homey = listOf(
    HomeyRoomEntry("Kontor Spot", "Kontor"),
    HomeyRoomEntry("Freddy", "Loft"),
    HomeyRoomEntry("Duplikat", "Bad"),
    HomeyRoomEntry("Duplikat", "Bad Lille")
  )
  private val rooms = listOf(GoogleRoomEntry("r1", "Kontor"))

  @Test fun exactUniqueNamesCanMove() {
    val plan = RoomSyncData.match(homey,listOf(GoogleDeviceEntry("d1","kontor  spot",null)),rooms)
    assertEquals(1,plan.moves.size)
    assertEquals("Kontor",plan.moves[0].roomName)
    assertTrue(plan.skipped.isEmpty())
  }
  @Test fun idempotentWhenAlreadyInRoom() {
    val plan = RoomSyncData.match(homey,listOf(GoogleDeviceEntry("d1","Kontor Spot","r1")),rooms)
    assertEquals(0,plan.moves.size)
    assertEquals(1,plan.correct)
  }
  @Test fun duplicatesNeverMove() {
    val plan = RoomSyncData.match(homey,listOf(GoogleDeviceEntry("d1","Duplikat",null)),rooms)
    assertEquals(0,plan.moves.size)
    assertEquals(1,plan.skipped.size)
  }
  @Test fun duplicateGoogleNamesNeverMove() {
    val plan = RoomSyncData.match(homey,listOf(
      GoogleDeviceEntry("d1","Kontor Spot",null),GoogleDeviceEntry("d2","kontor spot",null)),rooms)
    assertEquals(0,plan.moves.size)
    assertEquals(2,plan.skipped.size)
  }
  @Test fun missingRoomIsProposedOnlyForMatchingDevice() {
    val plan = RoomSyncData.match(homey,listOf(GoogleDeviceEntry("d1","Freddy",null)),rooms)
    assertEquals(listOf("Loft"),plan.newRooms)
  }
  @Test fun googleOnlyDeviceIsSkipped() {
    val plan = RoomSyncData.match(homey,listOf(GoogleDeviceEntry("d1","Chromecast stue",null)),rooms)
    assertEquals(0,plan.moves.size)
    assertTrue(plan.skipped[0].reason.contains("ikke i Homey"))
  }
  @Test fun ambiguousRoomsNeverMove() {
    val plan = RoomSyncData.match(homey,listOf(GoogleDeviceEntry("d1","Kontor Spot",null)),
      rooms+GoogleRoomEntry("r2","KONTOR"))
    assertEquals(0,plan.moves.size)
  }

  @Test fun prefixAliasUsesHomeyZone() {
    val devices = listOf(HomeyRoomEntry("Loft Wallplug","Loft","socket"))
    val result = RoomSyncData.possibleHomeyMatches("Wallplug","Loft",devices)
    assertEquals(listOf("Loft Wallplug"),result.map { it.name })
    assertEquals("Loft",RoomSyncData.suggestedRoom("Wallplug","Loft",devices))
    // A suggested alias is never an automatic move.
    assertTrue(RoomSyncData.match(devices,listOf(GoogleDeviceEntry("g1","Wallplug",null)),
      listOf(GoogleRoomEntry("r1","Loft"))).moves.isEmpty())
  }
  @Test fun duplicateZonePrefixRequiresManualChoice() {
    val devices = listOf(HomeyRoomEntry("Loft Wallplug","Loft"),
      HomeyRoomEntry("Vaskerom Wallplug","Vaskerom"))
    assertEquals(2,RoomSyncData.possibleHomeyMatches("Wallplug",null,devices).size)
    assertEquals(null,RoomSyncData.suggestedRoom("Wallplug",null,devices))
  }
  @Test fun explicitNameBeatsPrefixAlias() {
    val devices = listOf(HomeyRoomEntry("Loft Wallplug","Loft"),
      HomeyRoomEntry("Wallplug","Stue"))
    assertEquals("Stue",RoomSyncData.suggestedRoom("Wallplug",null,devices))
  }
  @Test fun matchingNeverUsesPrefixAsAutoPermission() {
    val devices = listOf(HomeyRoomEntry("Loft Lamp","Loft"))
    assertEquals(0,RoomSyncData.match(devices,
      listOf(GoogleDeviceEntry("g","Lamp",null)),listOf()).moves.size)
  }

  @Test fun currentHomeyZoneOverridesStaleNamePrefix() {
    val devices = listOf(
      HomeyRoomEntry("Loft Wallplug","Kjøkken","socket"),
      HomeyRoomEntry("Loft Lampe","Loft","light"))
    val googleRooms = listOf(GoogleRoomEntry("r1","Loft"),GoogleRoomEntry("r2","Kjøkken"))
    assertEquals("Kjøkken",RoomSyncData.suggestedRoom(
      "Wallplug","Loft",devices,googleRooms))
    assertEquals(0,RoomSyncData.match(devices,
      listOf(GoogleDeviceEntry("g1","Wallplug","r1")),googleRooms).moves.size)
  }
  @Test fun noRoomIsNeverInferredFromPrefix() {
    val devices = listOf(HomeyRoomEntry("Loft Wallplug",null,"socket"),
      HomeyRoomEntry("Loft Lampe","Loft","light"))
    val rooms = listOf(GoogleRoomEntry("r1","Loft"))
    assertEquals(null,RoomSyncData.suggestedRoom("Wallplug","Loft",devices,rooms))
  }
  @Test fun ambiguousAliasesInSameZoneStillRequireUser() {
    val devices = listOf(HomeyRoomEntry("Loft Wallplug","Loft"),
      HomeyRoomEntry("Kjøkken Wallplug","Loft"))
    val rooms = listOf(GoogleRoomEntry("r1","Loft"),GoogleRoomEntry("r2","Kjøkken"))
    assertEquals(null,RoomSyncData.suggestedRoom("Wallplug","Loft",devices,rooms))
  }

  @Test fun uniquePrefixIsNotReportedAsTotallyMissing() {
    val homey = listOf(HomeyRoomEntry("Loft Wallplug","Kjøkken","socket"),
      HomeyRoomEntry("Loft lampe","Loft","light"))
    val google = listOf(GoogleDeviceEntry("g1","Wallplug","r1"))
    val rooms = listOf(GoogleRoomEntry("r1","Loft"),GoogleRoomEntry("r2","Kjøkken"))
    assertTrue(RoomSyncData.possibleGoogleNameMatch(homey[0],homey,google,rooms))
    assertTrue(!RoomSyncData.possibleGoogleNameMatch(homey[1],homey,google,rooms))
  }

  @Test fun indexedReviewResolvesMissingAndAliasesWithoutMoving() {
    val homes=listOf(HomeyRoomEntry("Loft Wallplug","Kjøkken","socket"),
      HomeyRoomEntry("Kjøkken Lys","Kjøkken","light"),
      HomeyRoomEntry("Gjest Lampe","Gjest","light"))
    val rooms=listOf(GoogleRoomEntry("r1","Loft"),
      GoogleRoomEntry("r2","Kjøkken"),GoogleRoomEntry("r3","Gjest"))
    val googles=listOf(GoogleDeviceEntry("g1","Wallplug","r1"),
      GoogleDeviceEntry("g2","Kjøkken Lys","r2"))
    val result=RoomSyncData.analyzeReview(homes,googles,rooms)
    assertEquals(1,result.missingHomey.size)
    assertEquals("Gjest Lampe",result.missingHomey.single().name)
    assertEquals("Loft Wallplug",result.matchesByGoogleId["g1"]?.single()?.name)
    assertEquals(0,RoomSyncData.match(homes,googles,rooms).moves.size)
  }
  @Test fun indexedReviewWithLargeInventoryFinishesQuickly() {
    val homes=(1..200).map {i ->
      HomeyRoomEntry("Loft kontakt $i","Loft","socket")
    }
    val rooms=listOf(GoogleRoomEntry("r1","Loft"))
    val googles=(1..60).map {i ->
      GoogleDeviceEntry("google$i","kontakt $i","r1")
    }
    val started=System.nanoTime()
    repeat(20) {
      val result=RoomSyncData.analyzeReview(homes,googles,rooms)
      assertEquals(140,result.missingHomey.size)
      assertEquals(60,result.matchesByGoogleId.size)
    }
    val milliseconds=(System.nanoTime()-started)/1_000_000
    // Generous regression guard: 20 full 200x60 reviews within 8 seconds.
    assertTrue("Indexed review too slow: $milliseconds ms",milliseconds<8000)
  }

  @Test fun bulkReviewDefaultsToHomeyRoomWithoutMutating() {
    val hs=listOf(HomeyRoomEntry("Loft Wallplug","Kjøkken","socket"),
      HomeyRoomEntry("Andre","Stue","light"))
    val rooms=listOf(GoogleRoomEntry("r1","Loft"),GoogleRoomEntry("r2","Kjøkken"))
    val gg=listOf(GoogleDeviceEntry("g1","Wallplug","r1"),
      GoogleDeviceEntry("g2","Ukjent","r1"))
    val a=RoomSyncData.analyzeReview(hs,gg,rooms)
    assertEquals(RoomChoice.MoveTo("r2"),a.batchRows.single {it.googleId=="g1"}.defaultChoice)
    assertEquals(RoomChoice.Keep,a.batchRows.single {it.googleId=="g2"}.defaultChoice)
  }
  @Test fun rowAlreadyInHomeyRoomIsSettled() {
    val a=RoomSyncData.analyzeReview(
      listOf(HomeyRoomEntry("Kontor lampe","Kontor","light")),
      listOf(GoogleDeviceEntry("g1","Kontor lampe","r1")),
      listOf(GoogleRoomEntry("r1","Kontor")))
    assertTrue(a.batchRows.single().settled)
  }
  @Test fun bulkReviewMissingRoomNeedsExplicitCreateApproval() {
    val a=RoomSyncData.analyzeReview(
      listOf(HomeyRoomEntry("Bod lys","Bod","light")),
      listOf(GoogleDeviceEntry("g","Bod lys",null)),
      listOf(GoogleRoomEntry("r1","Stue")))
    assertEquals(RoomChoice.Create("Bod"),a.batchRows.single().defaultChoice)
  }
  @Test fun bulkReviewAmbiguousNameNeverDefaultsToMove() {
    val a=RoomSyncData.analyzeReview(
      listOf(HomeyRoomEntry("Bad","Bad","light")),
      listOf(GoogleDeviceEntry("g1","Bad","x"),GoogleDeviceEntry("g2","Bad","y")),
      listOf(GoogleRoomEntry("x","Stue"),GoogleRoomEntry("y","Bad")))
    assertTrue(a.batchRows.all {it.defaultChoice==RoomChoice.Keep})
  }

  @Test fun publicProxyRequiresTrustedHttpsAndRejectsRedirectLikeOrigins() {
    assertTrue(RoomSyncData.publicHttpsEndpointIsSafe(
      "https://example.org/api/homey-room-sync/v1/inventory"))
    assertTrue(RoomSyncData.publicHttpsEndpointIsSafe(
      "https://example.org/api/homey-room-sync/v1/diagnostics"))
    assertTrue(!RoomSyncData.publicHttpsEndpointIsSafe(
      "http://example.org/api/homey-room-sync/v1/inventory"))
    assertTrue(!RoomSyncData.publicHttpsEndpointIsSafe(
      "https://example.org:8443/api/homey-room-sync/v1/inventory"))
    assertTrue(!RoomSyncData.publicHttpsEndpointIsSafe(
      "https://user:pass@example.org/api/homey-room-sync/v1/inventory"))
    assertTrue(!RoomSyncData.publicHttpsEndpointIsSafe(
      "https://example.org/api/homey-room-sync/v1/inventory#unsafe"))
  }

  @Test fun autoMatcherOnlyMovesExactLightToExistingRoom() {
    val h=listOf(HomeyRoomEntry("Kontor lampe","Kontor","light"))
    val g=listOf(GoogleDeviceEntry("id1","Kontor lampe","TV"))
    val rooms=listOf(GoogleRoomEntry("A","Kontor"),GoogleRoomEntry("TV","TV Rom"))
    val plan=RoomSyncData.safeAutoMoves(h,g,rooms,emptySet())
    assertEquals(1,plan.size)
    assertEquals("id1",plan.single().id)
    assertEquals("Kontor",plan.single().roomName)
  }
  @Test fun autoMatcherDoesNotMoveThermostatsOrUnseenDevices() {
    val h=listOf(HomeyRoomEntry("Stue Elko","Stue","thermostat"))
    val g=listOf(GoogleDeviceEntry("e1","Stue Elko","TV"))
    val rooms=listOf(GoogleRoomEntry("S","Stue"),GoogleRoomEntry("TV","TV Rom"))
    assertTrue(RoomSyncData.safeAutoMoves(h,g,rooms,emptySet()).isEmpty())
    assertTrue(RoomSyncData.safeAutoMoves(h,emptyList(),rooms,emptySet()).isEmpty())
  }
  @Test fun autoMatcherRespectsManualKeepAndMissingOrDuplicateRooms() {
    val h=listOf(HomeyRoomEntry("Kontor lampe","Kontor","light"))
    val g=listOf(GoogleDeviceEntry("l1","Kontor lampe","TV"))
    val rooms=listOf(GoogleRoomEntry("A","Kontor"),GoogleRoomEntry("TV","TV Rom"))
    assertTrue(RoomSyncData.safeAutoMoves(h,g,rooms,setOf("l1")).isEmpty())
    assertTrue(RoomSyncData.safeAutoMoves(h,g,listOf(GoogleRoomEntry("TV","TV Rom")),emptySet()).isEmpty())
    assertTrue(RoomSyncData.safeAutoMoves(h,g,
      rooms + GoogleRoomEntry("A2","Kontor"),emptySet()).isEmpty())
  }
  @Test fun autoMatcherRejectsDuplicateDeviceNamesOrAliases() {
    val h=listOf(HomeyRoomEntry("Kontor lampe","Kontor","light"))
    val g=listOf(GoogleDeviceEntry("l1","Kontor lampe","TV"),
                 GoogleDeviceEntry("l2","Kontor lampe","TV"))
    val rooms=listOf(GoogleRoomEntry("A","Kontor"),GoogleRoomEntry("TV","TV Rom"))
    assertTrue(RoomSyncData.safeAutoMoves(h,g,rooms,emptySet()).isEmpty())
    assertTrue(RoomSyncData.safeAutoMoves(
      listOf(HomeyRoomEntry("Kontor lampe","Kontor","light"),
             HomeyRoomEntry("Kontor lampe","Kontor","light")),
      listOf(g.first()),rooms,emptySet()).isEmpty())
  }
  @Test fun autoMatcherCapsThreeMovesPerRun() {
    val h=(1..7).map {HomeyRoomEntry("Lampe ${it}","Kontor","light")}
    val g=(1..7).map {GoogleDeviceEntry("id${it}","Lampe ${it}","TV")}
    val rooms=listOf(GoogleRoomEntry("A","Kontor"),GoogleRoomEntry("TV","TV Rom"))
    assertEquals(3,RoomSyncData.safeAutoMoves(h,g,rooms,emptySet()).size)
  }
  @Test fun reviewedQueueShrinksImmediatelyAfterKeepAndIgnore() {
    val rows=listOf(
      BatchReviewRow("a","Bad","Bad","bad","Bad",RoomChoice.Keep,
        "Flere Google-enheter har samme navn. Velg manuelt."),
      BatchReviewRow("b","Bad","Bad","bad","Bad",RoomChoice.Keep,
        "Flere Google-enheter har samme navn. Velg manuelt."),
      BatchReviewRow("g","Garasje","Ute","ute",null,RoomChoice.Keep,
        "Ingen entydig Homey-enhet. Beholdes som standard."))
    val decisions=mutableMapOf<String,ReviewDecision>()
    assertEquals(3,RoomSyncReviewQueue.unresolved(rows,decisions).size)
    decisions["a"]=ReviewDecision.KEEP
    assertEquals(listOf("b","g"),RoomSyncReviewQueue.unresolved(rows,decisions).map {it.googleId})
    decisions["g"]=ReviewDecision.DROP
    assertEquals(listOf("a","g"),RoomSyncReviewQueue.reviewedRows(rows,decisions).map {it.googleId})
    assertEquals(1,RoomSyncReviewQueue.unresolved(rows,decisions).size)
    decisions.remove("a")
    assertEquals(2,RoomSyncReviewQueue.unresolved(rows,decisions).size)
  }
  @Test fun defaultKeepIsNotReviewedUntilUserExplicitlyConfirms() {
    val row=BatchReviewRow("a","Garasje","Ute","ute",null,RoomChoice.Keep,
      "Ingen entydig Homey-enhet. Beholdes som standard.")
    assertTrue(RoomSyncReviewQueue.requiresReview(row,null))
    // Unknown stored values (e.g. legacy "ROOM:x") never count as a decision.
    assertTrue(RoomSyncReviewQueue.requiresReview(row,ReviewDecision.parse("ROOM:garasje")))
    ReviewDecision.entries.forEach { assertTrue(!RoomSyncReviewQueue.requiresReview(row,it)) }
    assertEquals(ReviewDecision.KEEP,ReviewDecision.parse("KEEP"))
  }
  @Test fun confirmedGoodRoomNeedsNoReviewButCanBeExplicitlyMarked() {
    val row=BatchReviewRow("lamp","Kontor lampe","Kontor","r1","Kontor",RoomChoice.Keep,
      "Allerede i riktig rom.",settled=true)
    assertTrue(!RoomSyncReviewQueue.requiresReview(row,null))
    assertTrue(RoomSyncReviewQueue.reviewedRows(listOf(row),emptyMap()).isEmpty())
    assertEquals(1,RoomSyncReviewQueue.reviewedRows(listOf(row),mapOf("lamp" to ReviewDecision.KEEP)).size)
  }
  @Test fun duplicateNamesAreTrackedByGoogleIdNotByName() {
    val rows=listOf(
      BatchReviewRow("id1","Bad","Bad","r","Bad",RoomChoice.Keep,"Samme navn"),
      BatchReviewRow("id2","Bad","Bad","r","Bad",RoomChoice.Keep,"Samme navn")
    )
    assertEquals(listOf("id2"),RoomSyncReviewQueue.unresolved(rows,mapOf("id1" to ReviewDecision.KEEP)).map {it.googleId})
  }

}
