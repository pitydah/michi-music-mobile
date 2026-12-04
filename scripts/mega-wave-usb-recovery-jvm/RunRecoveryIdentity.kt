package org.michimusic.player

private var checks=0
private fun verify(ok:Boolean,name:String){if(!ok)error("R15_USB_RECOVERY_IDENTITY:$name");checks++}
private fun token(index:Int=1,count:Int=3,media:String="track-b",entry:String?="occ-b",uri:String?="content://album/b",
    start:Long=0L,end:Long=123000L,owner:Long=8L,intent:Long=12L)=
    UsbHotplugRecoveryIdentity(index,count,media,entry,uri,start,end,owner,intent)
fun main() {
    val original=token()
    verify(original.remainsTheSame(token()),"stable item still authorized")
    verify(!original.remainsTheSame(token(media="track-c")),"same index cannot change track")
    verify(!original.remainsTheSame(token(entry="occ-new")),"same ID cannot change occurrence")
    verify(!original.remainsTheSame(token(uri="content://album/other")),"physical URI differs")
    verify(!original.remainsTheSame(token(start=500)),"CUE clip start changes")
    verify(!original.remainsTheSame(token(end=119000)),"CUE clip end changes")
    verify(!original.remainsTheSame(token(owner=9)),"remote handoff revision revoked")
    verify(!original.remainsTheSame(token(intent=13)),"MI transfer ticket revoked")
    verify(!original.remainsTheSame(token(index=2)),"same ID at different index")
    verify(!original.remainsTheSame(token(count=4)),"same index with different queue count")
    verify(!original.remainsTheSame(null),"missing track revokes")
    verify(!token(media="").remainsTheSame(token(media="")),"blank ID never permits")
    verify(!token(index=-1).remainsTheSame(token(index=-1)),"negative index")
    verify(!token(index=3).remainsTheSame(token(index=3)),"index out of range")
    verify(token(entry=null).remainsTheSame(token(entry=null)),"legacy queue without occurrence remains possible")
    verify(!token(entry=null).remainsTheSame(token(entry="occ-b")),"legacy and verified occurrence not interchangeable")
    verify(!token(uri=null).remainsTheSame(token(uri="content://album/b")),"new URI not same")
    verify(!token(owner=0,intent=0).remainsTheSame(token(owner=1,intent=0)),"zero generation not carte blanche")
    val next=token(index=2,media="track-c",entry="occ-c",uri="content://album/c")
    verify(original.canPrepareDifferentUsbOccurrence(next),"distinct queue occurrence can be a fresh candidate")
    verify(original.canPrepareDifferentUsbOccurrence(token(index=2,entry="occ-repeat")),"same song distinct entry")
    verify(!original.canPrepareDifferentUsbOccurrence(token()),"same occurrence uses ordinary reentry")
    verify(!original.canPrepareDifferentUsbOccurrence(next.copy(queueEntryId="occ-b")),"entry reused")
    verify(!original.canPrepareDifferentUsbOccurrence(next.copy(queueIndex=1)),"same index replacement")
    verify(!original.canPrepareDifferentUsbOccurrence(next.copy(queueIndex=3)),"out of bounds")
    verify(!original.canPrepareDifferentUsbOccurrence(next.copy(itemCount=4)),"queue shape changed")
    verify(!original.canPrepareDifferentUsbOccurrence(next.copy(ownerRevision=9)),"owner changed")
    verify(!original.canPrepareDifferentUsbOccurrence(next.copy(intentGeneration=13)),"intent changed")
    verify(!original.canPrepareDifferentUsbOccurrence(next.copy(queueEntryId=null)),"missing occurrence id")
    verify(!original.canPrepareDifferentUsbOccurrence(next.copy(uri=null)),"missing source")
    verify(!original.copy(queueEntryId=null).canPrepareDifferentUsbOccurrence(next),"old occurrence unproven")
    verify(!original.canPrepareDifferentUsbOccurrence(null),"no target")
    verify(checks==31,"prior coverage")
    val a=token(index=0,media="a",entry="a-1",uri="file:/a.flac")
    val b=token(index=1,media="b",entry="b-1",uri="content://album/b")
    val c=token(index=2,media="a",entry="a-2",uri="file:/a.flac")
    val queue=listOf(a,b,c)
    val stamp=UsbAlbumContinuation.Stamp(22,33,44)
    val entry=Any();val nextEntry=Any();val lastEntry=Any()
    fun plan()=UsbAlbumContinuation.begin(queue,a,entry,stamp)!!
    val p=plan()
    verify(p.matches(queue,stamp,true),"captured linear queue")
    verify(p.owns(entry,a),"first entry identity")
    verify(!p.owns(Any(),a),"different entry cannot claim")
    verify(!p.owns(entry,b),"different occurrence cannot claim")
    verify(p.claimEnd(entry,b)==null,"false end cannot claim")
    val first=p.claimEnd(entry,a)!!
    verify(first.target==b&&first.from==a&&first.previous===entry,"exact adjacent boundary")
    verify(p.claimEnd(entry,a)==null,"duplicate end rejected")
    verify(!p.observeSeek(0,1,0,true),"unsolicited seek before terminal proof")
    verify(!p.requestSeek(first,false),"incomplete terminal host receipt")
    verify(!p.canRebuild(first,b),"no rebuild without seek")
    verify(p.requestSeek(first,true),"terminal receipt permits one seek")
    verify(!p.requestSeek(first,true),"duplicate seek request")
    verify(!p.observeSeek(0,2,0,true),"wrong index")
    verify(!p.observeSeek(0,1,1,true),"wrong target position")
    verify(!p.observeSeek(0,1,0,false),"automatic discontinuity not explicit internal seek")
    verify(!p.observeSeekBatch(b,true),"batch before callback")
    verify(p.observeSeek(0,1,0,true),"exact seek callback")
    verify(!p.observeSeek(0,1,0,true),"duplicate seek callback")
    verify(!p.observeSeekBatch(c,true),"wrong occurrence batch")
    verify(!p.observeSeekBatch(b,false),"missing discontinuity event")
    verify(p.observeSeekBatch(b,true),"exact event batch")
    verify(!p.observeSeekBatch(b,true),"duplicate batch")
    verify(p.canRebuild(first,b),"rebuild allowed")
    verify(!p.commit(first,entry,b),"old transport cannot commit")
    verify(!p.commit(first,nextEntry,c),"wrong target cannot commit")
    verify(p.commit(first,nextEntry,b),"new entry commits")
    verify(!p.commit(first,nextEntry,b),"consumed boundary cannot commit again")
    verify(p.owns(nextEntry,b)&&!p.owns(entry,b),"new ownership")
    val second=p.claimEnd(nextEntry,b)!!
    verify(second.target==c,"repeated file with distinct occurrence")
    verify(p.requestSeek(second,true)&&p.observeSeek(1,2,0,true)&&p.observeSeekBatch(c,true)&&p.commit(second,lastEntry,c),"third item continuation")
    verify(p.claimEnd(lastEntry,c)==null,"end of queue never wraps")
    val q=plan();val t=q.claimEnd(entry,a)!!;q.cancel()
    verify(!q.requestSeek(t,true)&&!q.canRebuild(t,b)&&!q.commit(t,nextEntry,b),"cancel invalidates all stages")
    verify(!q.matches(queue,stamp,true),"cancelled plan not live")
    verify(UsbAlbumContinuation.begin(queue,c,lastEntry,stamp)==null,"cannot arm at last item")
    verify(UsbAlbumContinuation.begin(queue,b,entry,stamp)!=null,"start mid-album")
    verify(UsbAlbumContinuation.begin(queue,a,entry,stamp.copy(routeGeneration=-1))==null,"invalid route generation")
    val mutations=listOf(queue.reversed(),queue.dropLast(1),queue+token(index=3,count=4),listOf(a,b.copy(queueEntryId="a-1"),c),listOf(a,b.copy(uri="https://example.invalid/b"),c),listOf(a,b.copy(intentGeneration=99),c),listOf(a,b.copy(ownerRevision=99),c),listOf(a,b.copy(queueIndex=0),c),listOf(a,b.copy(mediaId=""),c))
    for ((i,m) in mutations.withIndex()) {
        verify(!plan().matches(m,stamp,true),"mutation $i rejected by live plan")
        verify(UsbAlbumContinuation.begin(m,a,entry,stamp)==null,"mutation $i cannot arm")
    }
    for (changed in listOf(stamp.copy(queueGeneration=23),stamp.copy(cancellation=34),stamp.copy(routeGeneration=45)))
        verify(!plan().matches(queue,changed,true),"generation change $changed")
    verify(!plan().matches(queue,stamp,false),"shuffle or repeat invalidates plan")
    val mutable=queue.toMutableList();val immutable=UsbAlbumContinuation.begin(mutable,a,entry,stamp)!!
    mutable[1]=b.copy(uri="file:/replaced.flac")
    verify(immutable.matches(queue,stamp,true)&&!immutable.matches(mutable,stamp,true),"defensive snapshot")
    val orders=listOf(listOf(0,1,2),listOf(0,2,1),listOf(1,0,2),listOf(1,2,0),listOf(2,0,1),listOf(2,1,0))
    for (permutation in orders) for (mode in UsbAlbumContinuation.Order.Repeat.entries) for (start in queue.indices) {
        val order=UsbAlbumContinuation.Order(permutation,mode,true)
        val at=permutation.indexOf(start)
        val expected=when(mode) {
            UsbAlbumContinuation.Order.Repeat.OFF -> permutation.getOrNull(at+1)
            UsbAlbumContinuation.Order.Repeat.ONE -> start
            UsbAlbumContinuation.Order.Repeat.ALL -> permutation[(at+1)%permutation.size]
        }
        val initial=Any();val candidate=UsbAlbumContinuation.begin(queue,queue[start],initial,stamp,order)
        verify((candidate==null)==(expected==null),"arm only if successor exists")
        if(candidate==null)continue
        verify(candidate.matches(queue,stamp,order),"exact shuffle snapshot")
        verify(!candidate.matches(queue,stamp,order.copy(indices=permutation.reversed())),"reorder cancels even with same queue")
        verify(!candidate.matches(queue,stamp,order.copy(repeat=if(mode==UsbAlbumContinuation.Order.Repeat.ONE) UsbAlbumContinuation.Order.Repeat.ALL else UsbAlbumContinuation.Order.Repeat.ONE)),"repeat change revokes")
        val target=queue[expected!!];val boundary=candidate.claimEnd(initial,queue[start])!!
        verify(boundary.target==target,"exact successor")
        verify(!candidate.requestSeek(boundary,false)&&!candidate.observeSeek(start,expected,0,true),"no seek before receipt")
        verify(candidate.requestSeek(boundary,true),"receipt grants single seek")
        verify(!candidate.observeSeek(start,(expected+1)%queue.size,0,true),"wrong successor rejected")
        verify(candidate.observeSeek(start,expected,0,true)&&candidate.observeSeekBatch(target,true),"exact seek including repeat-one")
        verify(!candidate.commit(boundary,initial,target),"old transport forbidden")
        val fresh=Any();verify(candidate.commit(boundary,fresh,target),"fresh transport committed")
        verify(candidate.owns(fresh,target)&&!candidate.owns(initial,target),"old owner revoked")
        val successor=order.next(expected)
        verify(candidate.claimEnd(fresh,target)?.target==successor?.let{queue[it]},"next traversal")
        verify(!candidate.commit(boundary,Any(),target),"consumed boundary cannot replay")
        candidate.cancel();verify(!candidate.matches(queue,stamp,order),"cancelled order cannot restart")
    }
    for (bad in listOf(emptyList(),listOf(0,0,2),listOf(0,1),listOf(-1,0,1),listOf(0,1,3)))
        verify(UsbAlbumContinuation.begin(queue,a,entry,stamp,UsbAlbumContinuation.Order(bad,UsbAlbumContinuation.Order.Repeat.ALL,true))==null,"invalid permutation")
    verify(UsbAlbumContinuation.begin(queue,a,entry,stamp,UsbAlbumContinuation.Order(listOf(1,0,2),UsbAlbumContinuation.Order.Repeat.OFF,false))==null,"nonlinear without shuffle rejected")
    val single=listOf(a.copy(itemCount=1));val one=UsbAlbumContinuation.Order(listOf(0),UsbAlbumContinuation.Order.Repeat.ONE,false)
    val solo=UsbAlbumContinuation.begin(single,single.single(),entry,stamp,one)!!
    val soloBoundary=solo.claimEnd(entry,single.single())!!
    verify(solo.requestSeek(soloBoundary,true)&&solo.observeSeek(0,0,0,true)&&solo.observeSeekBatch(single.single(),true)&&solo.commit(soloBoundary,nextEntry,single.single()),"single-track repeat requires new boundary")
    verify(UsbAlbumContinuation.begin(single,single.single(),entry,stamp)==null,"single-track off has no continuation")
    val permutation=mutableListOf(2,0,1);val captured=UsbAlbumContinuation.Order(permutation,UsbAlbumContinuation.Order.Repeat.ALL,true)
    val copy=UsbAlbumContinuation.begin(queue,a,entry,stamp,captured)!!
    permutation.reverse()
    verify(!copy.matches(queue,stamp,captured)&&copy.matches(queue,stamp,captured.copy(indices=listOf(2,0,1))),"shuffle snapshot defensive copy")
    // One progressive window is one period, including short CUE and repeat.
    val fence = UsbExclusiveSinglePeriodFence
    for (count in listOf(1,2,4,4096)) {
        for (index in setOf(0,count-1)) {
            verify(fence.accepts(count,count,index,index,index,index),"single period window")
            verify(!fence.accepts(count,count+1,index,index,index,index),"multi-period topology")
            verify(!fence.accepts(count,count,index,index,index+1,index),"multiple periods in window")
            verify(!fence.accepts(count,count,index,index,index,index+1),"period belongs to different window")
        }
    }
    verify(!fence.accepts(0,0,0,0,0,0),"empty timeline")
    verify(!fence.accepts(1,1,-1,0,0,0),"invalid current window")
    verify(!fence.accepts(2,2,1,0,0,1),"mismatched window range")
    verify(!fence.accepts(2,2,2,2,2,2),"out of bounds window")
    println("MEGA_WAVE_R15_USB_RECOVERY_IDENTITY=$checks/$checks PASS")
}
