package org.michimusic.player.wave2

import java.io.DataInputStream
import java.io.InputStream

/** Historical evidence only. Reads a user-selected, uncompressed BTSnoop H4 capture;
 * does not collect traffic, retain packet bodies, or claim the current codec. */
object Wave2A2dpCaptureReader {
    enum class Status { ACCEPTED, NO_MATCH, INCOMPLETE_OR_UNSUPPORTED }
    data class Negotiation(val codec: String, val sampleRateHz: Int?, val reconfigure: Boolean, val record: Int)
    data class Result(val status: Status, val negotiations: List<Negotiation> = emptyList())
    private const val MAX_BYTES = 16L * 1024 * 1024
    private const val MAX_RECORDS = 100_000
    private const val MAX_PDU = 65539
    private fun ByteArray.u(i: Int) = this[i].toInt() and 255
    private fun ByteArray.le16(i: Int) = u(i) or (u(i+1) shl 8)
    private data class Channel(val localCid: Int, val remoteCid: Int) {
        fun receives(direction: Int, cid: Int) = cid == if (direction == 0) remoteCid else localCid
    }
    private data class Connect(val direction: Int, val identifier: Int, val sourceCid: Int)
    private data class Pending(val direction: Int, val label: Int, val signal: Int, val codec: String, val rate: Int?)
    private data class Fragment(val bytes: ByteArray, var used: Int)
    private fun oneRate(mask: Int, rates: Map<Int, Int>) = rates[mask]
    /** Parse only a selected codec service capability, not GetCapabilities. Unknown
     * vendor IDs remain unknown; never infer bits, instantaneous bitrate or losslessness. */
    private fun codec(p: ByteArray, start: Int): Pair<String, Int?>? {
        var i = start
        var result: Pair<String, Int?>? = null
        while (i < p.size) {
            require(i+2 <= p.size)
            val category = p.u(i); val n = p.u(i+1); i += 2
            require(i+n <= p.size)
            if (category == 7) {
                require(result == null && n >= 2 && p.u(i) == 0) // audio, reserved bits zero
                result = when (p.u(i+1)) {
                    0 -> {
                        require(n == 6)
                        val rate = oneRate(p.u(i+2) and 0xf0, mapOf(0x80 to 16000, 0x40 to 32000, 0x20 to 44100, 0x10 to 48000))
                        require(rate != null && (p.u(i+2) and 15).countOneBits() == 1 &&
                            (p.u(i+3) and 0xf0).countOneBits() == 1 && (p.u(i+3) and 0x0c).countOneBits() == 1 &&
                            (p.u(i+3) and 3).countOneBits() == 1 && p.u(i+4) in 2..250 && p.u(i+5) in p.u(i+4)..250)
                        "SBC" to rate
                    }
                    2 -> {
                        require(n == 8)
                        val mask = (p.u(i+3) shl 4) or (p.u(i+4) shr 4)
                        val rate = oneRate(mask, mapOf(0x800 to 8000, 0x400 to 11025, 0x200 to 12000, 0x100 to 16000,
                            0x80 to 22050, 0x40 to 24000, 0x20 to 32000, 0x10 to 44100, 8 to 48000, 4 to 64000, 2 to 88200, 1 to 96000))
                        require(rate != null && (p.u(i+4) and 0x0c).countOneBits() == 1)
                        "AAC" to rate
                    }
                    255 -> {
                        require(n >= 8)
                        val vendor = (0..3).fold(0L) { a, j -> a or (p.u(i+2+j).toLong() shl (8*j)) }
                        val id = p.le16(i+6)
                        when (vendor to id) {
                            0x12dL to 0xaa -> "LDAC" to null
                            0x4fL to 1 -> "aptX" to null
                            0xd7L to 0x24 -> "aptX HD" to null
                            else -> "Códec de fabricante no identificado" to null
                        }
                    }
                    else -> "Códec no identificado" to null
                }
            }
            i += n
        }
        return result
    }

    fun read(input: InputStream, targetAddress: String, stillRequested: () -> Boolean = { true }): Result {
        if (!Wave2PublicBluetoothProfileEvidence.sameAddress(targetAddress, targetAddress)) return Result(Status.NO_MATCH)
        return try {
            parse(DataInputStream(input), targetAddress, stillRequested)
        } catch (_: Exception) { Result(Status.INCOMPLETE_OR_UNSUPPORTED) }
    }

    private fun parse(data: DataInputStream, target: String, current: () -> Boolean): Result {
        val magic = ByteArray(8); data.readFully(magic)
        require(magic.contentEquals(byteArrayOf(98,116,115,110,111,111,112,0)) && data.readInt()==1 && data.readInt()==1002)
        var bytes = 16L; var records = 0; var previousTime = Long.MIN_VALUE
        var handle: Int? = null
        var connect: Connect? = null
        var channel: Channel? = null
        var signalingSeen = false
        val fragments = arrayOfNulls<Fragment>(2)
        val pending = mutableMapOf<Pair<Int,Int>,Pending>()
        val events = ArrayList<Negotiation>(8)
        fun reset(h: Int?) { handle=h; connect=null; channel=null; signalingSeen=false; pending.clear(); fragments.fill(null) }
        fun l2cap(direction: Int, pdu: ByteArray) {
            val cid=pdu.le16(2)
            val payload=pdu.copyOfRange(4,pdu.size)
            if (cid==1) {
                var offset=0
                while(offset<payload.size) {
                    require(offset+4<=payload.size)
                    val code=payload.u(offset); val ident=payload.u(offset+1); val len=payload.le16(offset+2)
                    val at=offset+4; require(at+len<=payload.size)
                    if(code==2 && len==4 && payload.le16(at)==0x19 && !signalingSeen) {
                        require(connect==null)
                        val source=payload.le16(at+2); require(source>=0x40)
                        connect=Connect(direction,ident,source)
                    } else if(code==3 && len==8) {
                        val req=connect
                        if(req!=null && direction!=req.direction && ident==req.identifier && payload.le16(at+2)==req.sourceCid) {
                            val result=payload.le16(at+4)
                            if(result!=1) {
                                connect=null
                                if(result==0) {
                                    val dest=payload.le16(at); require(dest>=0x40 && payload.le16(at+6)==0)
                                    channel=if(req.direction==0) Channel(req.sourceCid,dest) else Channel(dest,req.sourceCid)
                                    signalingSeen=true
                                }
                            }
                        }
                    } else if ((code==6 || code==7) && len==4) {
                        val c=channel
                        if(c!=null && ((payload.le16(at)==c.remoteCid && payload.le16(at+2)==c.localCid) ||
                                    (payload.le16(at)==c.localCid && payload.le16(at+2)==c.remoteCid))) {
                            channel=null; pending.clear() // do not guess which subsequent PSM channel is signaling
                        }
                    }
                    offset=at+len
                }
                return
            }
            if(channel?.receives(direction,cid)!=true) return
            require(payload.size>=2)
            val header=payload.u(0); val label=header shr 4; val packetType=(header shr 2) and 3; val type=header and 3
            require(packetType==0) // fragmented AVDTP signaling is deliberately not interpreted
            val signal=payload.u(1); require(signal and 0xc0==0)
            if(type==0) {
                val key=direction to label
                require(key !in pending)
                if(signal==3 || signal==5) {
                    val start=if(signal==3)4 else 3
                    require(payload.size>=start)
                    val configured=codec(payload,start)
                    if(configured!=null) pending[key]=Pending(direction,label,signal,configured.first,configured.second)
                }
            } else {
                val key=(1-direction) to label
                val req=pending.remove(key) ?: return
                require(req.signal==signal || type==1)
                if(type==2) {
                    require(payload.size==2 && req.signal==signal)
                    if(events.size==8) events.removeAt(0)
                    events.add(Negotiation(req.codec,req.rate,req.signal==5,records))
                }
            }
        }
        while(true) {
            check(current())
            val first=data.read(); if(first<0) break
            require(++records<=MAX_RECORDS)
            val original=(first shl 24) or (data.readUnsignedByte() shl 16) or (data.readUnsignedByte() shl 8) or data.readUnsignedByte()
            val included=data.readInt(); val flags=data.readInt(); val drops=data.readInt(); val time=data.readLong()
            require(original==included && included in 1..MAX_PDU && drops==0 && time>=previousTime && flags in 0..3)
            previousTime=time; bytes+=24L+included; require(bytes<=MAX_BYTES)
            val p=ByteArray(included); data.readFully(p)
            val direction=flags and 1
            if(p.u(0)==4) {
                require(direction==1 && p.size>=3 && p.u(2)==p.size-3)
                if(p.u(1)==0x10) reset(null) // Hardware Error: cannot trust old handle
                if(p.u(1)==3 && p.size==14 && p.u(3)==0 && p.u(12)==1) {
                    val h=p.le16(4) and 0xfff
                    val address=(11 downTo 6).joinToString(":") { p.u(it).toString(16).padStart(2,'0') }
                    if(Wave2PublicBluetoothProfileEvidence.sameAddress(target,address)) { require(handle==null); reset(h) }
                    else if(handle==h) error("reused handle without disconnect")
                } else if(p.u(1)==5 && p.size==7 && p.u(3)==0 && handle==(p.le16(4) and 0xfff)) reset(null)
            } else if(p.u(0)==1 && p.size==4 && p.le16(1)==0x0c03 && p.u(3)==0) {
                reset(null) // HCI Reset invalidates all prior handles
            } else if(p.u(0)==2 && handle!=null) {
                require(p.size>=5 && p.le16(3)==p.size-5)
                val hf=p.le16(1)
                if((hf and 0xfff)!=handle) continue
                require(hf shr 14==0)
                val boundary=(hf shr 12) and 3
                if(boundary==1) {
                    val f=fragments[direction] ?: error("orphan ACL continuation")
                    val count=p.size-5; require(count>0 && f.used+count<=f.bytes.size)
                    p.copyInto(f.bytes,f.used,5); f.used+=count
                    if(f.used==f.bytes.size) { fragments[direction]=null; l2cap(direction,f.bytes) }
                } else {
                    require(fragments[direction]==null && p.size>=9)
                    val total=p.le16(5)+4; require(total>=4 && p.size-5<=total)
                    val f=Fragment(ByteArray(total),p.size-5); p.copyInto(f.bytes,0,5)
                    if(f.used==total) l2cap(direction,f.bytes) else fragments[direction]=f
                }
            }
        }
        require(fragments.all { it==null } && current())
        return if(events.isEmpty()) Result(Status.NO_MATCH) else Result(Status.ACCEPTED,events.toList())
    }
}
