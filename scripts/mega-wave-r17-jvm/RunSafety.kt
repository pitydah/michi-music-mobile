package org.michimusic.player

private object R17Checks {
    var n = 0
    fun yes(ok: Boolean, reason: String) {
        if (!ok) error("R17_SAFETY:$reason")
        n++
    }
}

private fun saved() = Wave2StartupRestoreFence.Snapshot(
    timelineEpoch=3, mediaItemCount=0, hasCurrentMediaItem=false,
    playWhenReady=false, playbackIdle=true, repeatMode=0, shuffleMode=false,
    ownerLocalPhone=true, ownerRevision=17, intentLocalAllowed=true,
    intentPending=false, intentGeneration=8, serviceAlive=true)

private fun tid(index: Int, name: String) = UsbHotplugRecoveryIdentity(
    index, 4, "song/$name", "occ-$name", "content://music/$name", 0L, 80_000L, 17, 8)
private fun ticket() = Wave2ErrorSkipFence.Ticket(3, tid(1, "a"), tid(2, "b"), 8)
private fun observed() = Wave2ErrorSkipFence.Observed(
    timelineEpoch=3, current=tid(1,"a"), next=tid(2,"b"),
    playWhenReady=true, ownerLocalPhone=true, intentPermitsOriginalGeneration=true,
    usbRecoveryRequired=false, speakerRecoveryPending=false, serviceAlive=true,
    currentIsCue=false)

fun main() {
    val before = saved()
    R17Checks.yes(Wave2StartupRestoreFence.mayCommit(before,before), "idle empty authorized startup")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(timelineEpoch=4)), "new queue won")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(mediaItemCount=1)), "user queue")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(hasCurrentMediaItem=true)), "user source")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(playWhenReady=true)), "user pressed play")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(playbackIdle=false)), "player already prepared")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(repeatMode=1)), "repeat changed while waiting")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(shuffleMode=true)), "shuffle changed while waiting")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(ownerLocalPhone=false)), "remote transfer")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(ownerRevision=18)), "route revision changed")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(intentLocalAllowed=false)), "MI handoff")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(intentPending=true)), "MI pending")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(intentGeneration=9)), "MI generation changed")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before,before.copy(serviceAlive=false)), "service gone")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before.copy(timelineEpoch=-1),before.copy(timelineEpoch=-1)), "invalid initial epoch")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before.copy(ownerRevision=-1),before.copy(ownerRevision=-1)), "invalid owner revision")
    R17Checks.yes(!Wave2StartupRestoreFence.mayCommit(before.copy(intentGeneration=-1),before.copy(intentGeneration=-1)), "invalid MI generation")

    val ids = listOf("song/a","song/b","song/c","song/a") // duplicate physical track occurrences allowed
    val good = { a: List<String>, b: List<String>, idx: Int, pos: Long ->
        Wave2StartupRestoreFence.completePhysicalQueue(ids,a,b,idx,pos)
    }
    R17Checks.yes(good(ids,ids,2,0L),"complete physical queue")
    R17Checks.yes(good(ids,ids,0,99999L),"stored position")
    R17Checks.yes(!good(ids.dropLast(1),ids.dropLast(1),1,0L),"missing saved row")
    R17Checks.yes(!good(ids,ids.take(2),2,0L),"partial playback resolution")
    R17Checks.yes(!good(ids.reversed(),ids,1,0L),"reordered browse result")
    R17Checks.yes(!good(ids,ids,-1,0L),"bad index negative")
    R17Checks.yes(!good(ids,ids,ids.size,0L),"bad index past end")
    R17Checks.yes(!good(ids,ids,0,-1L),"negative persisted position")
    R17Checks.yes(!Wave2StartupRestoreFence.completePhysicalQueue(emptyList(),emptyList(),emptyList(),0,0),"empty")
    R17Checks.yes(!Wave2StartupRestoreFence.completePhysicalQueue(listOf("song/cue-v1-z"),listOf("song/cue-v1-z"),listOf("song/cue-v1-z"),0,0),"CUE transient")
    R17Checks.yes(!Wave2StartupRestoreFence.completePhysicalQueue(listOf("album/1"),listOf("album/1"),listOf("album/1"),0,0),"no album browse expansion")
    R17Checks.yes(!Wave2StartupRestoreFence.completePhysicalQueue(listOf("song/a/b"),listOf("song/a/b"),listOf("song/a/b"),0,0),"malformed ID")
    R17Checks.yes(!Wave2StartupRestoreFence.completePhysicalQueue(listOf("song/"),listOf("song/"),listOf("song/"),0,0),"empty ID")
    R17Checks.yes(!Wave2StartupRestoreFence.completePhysicalQueue(List(10001){"song/z"},List(10001){"song/z"},List(10001){"song/z"},0,0),"oversized persisted queue")

    for (pair in listOf(
        "a" to "song/a", "song/a" to "song/a", "album/cover/song/a" to "song/a",
        "playlist/list/song/a" to "song/a", "artist/xyz/album/cover/song/a" to "song/a",
        "smart_last_added/song/a" to "song/a", "smart_top_tracks/song/a" to "song/a",
    )) R17Checks.yes(Wave2StartupRestoreFence.canonicalSongId(pair.first)==pair.second,
        "valid physical ID class ${pair.first}")
    for (bad in listOf("", " ", "song/", "album/x", "cue-v1-id", "song/cue-v1-id",
        "song/a/b", "other/id", "playlist/x/other/y", "artist/x/song/a", "../a",
        "song/..", "a\\b", "a\nb", "song/a\tb")) {
        R17Checks.yes(Wave2StartupRestoreFence.canonicalSongId(bad)==null,
            "invalid saved ID rejected")
    }
    R17Checks.yes(Wave2StartupRestoreFence.completePhysicalQueue(
        listOf("a","album/cover/song/b","playlist/one/song/a"),
        listOf("song/a","song/b","song/a"),listOf("song/a","song/b","song/a"),2,0L),
        "same physical occurrences restored across saved ID variants")
    val ticket=ticket(); val obs=observed()
    R17Checks.yes(Wave2ErrorSkipFence.permitsBefore(ticket,obs),"skip before valid")
    val after=obs.copy(current=tid(2,"b"),next=tid(3,"c"))
    R17Checks.yes(Wave2ErrorSkipFence.permitsAfterSeek(ticket,after),"skip destination valid")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,after),"cannot double-skip")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsAfterSeek(ticket,obs),"seek not yet committed")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(timelineEpoch=4)),"external new playlist")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(playWhenReady=false)),"user paused after error")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(ownerLocalPhone=false)),"remote destination")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(intentPermitsOriginalGeneration=false)),"handoff began")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(usbRecoveryRequired=true)),"USB unplug")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(speakerRecoveryPending=true)),"speaker needs manual Play")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(serviceAlive=false)),"service closed")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(currentIsCue=true)),"virtual CUE")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(current=tid(1,"x"))),"current track replaced")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(current=tid(1,"a").copy(queueEntryId="other"))),"same ID different occurrence")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(current=tid(1,"a").copy(uri="content://replaced"))),"same ID different physical file")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(next=tid(2,"z"))),"target shifted")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(next=null)),"target removed")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(next=tid(2,"b").copy(clippingEndMs=3000L))),"target clip changed")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket,obs.copy(next=tid(2,"b").copy(intentGeneration=9))),"target MI epoch changed")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket.copy(timelineEpoch=-1),obs.copy(timelineEpoch=-1)),"invalid original timeline")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket.copy(destination=ticket.source),obs.copy(next=ticket.source)),"no self-loop")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket.copy(destination=tid(2,"cue-v1-abc")),obs.copy(next=tid(2,"cue-v1-abc"))),"no CUE as next")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsAfterSeek(ticket,after.copy(timelineEpoch=4)),"new playlist during seek")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsAfterSeek(ticket,after.copy(playWhenReady=false)),"pause during prepare")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsAfterSeek(ticket,after.copy(usbRecoveryRequired=true)),"USB detached during prepare")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsAfterSeek(ticket,after.copy(current=tid(2,"x"))),"destination replaced during prepare")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsAfterSeek(ticket,after.copy(intentPermitsOriginalGeneration=false)),"MI handoff during play")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsAfterSeek(ticket,after.copy(serviceAlive=false)),"shutdown during play")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket.copy(originalIntentGeneration=99),obs),"forged intent ticket")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket.copy(source=ticket.source.copy(uri=null)),obs.copy(current=tid(1,"a").copy(uri=null))),"unplayable current media")
    R17Checks.yes(!Wave2ErrorSkipFence.permitsBefore(ticket.copy(destination=ticket.destination.copy(uri=null)),obs.copy(next=tid(2,"b").copy(uri=null))),"unplayable next media")
    R17Checks.yes(R17Checks.n >= 55, "substantial adversarial coverage")
    println("MEGA_WAVE_R17_RESTORE_ERROR_SAFETY=${R17Checks.n}/${R17Checks.n} PASS")
}
