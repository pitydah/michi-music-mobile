package org.michimusic.player.wave2

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class Wave2A2dpCaptureReaderTest {
    private fun b(vararg values: Int) = values.map(Int::toByte).toByteArray()
    private fun acl(cid: Int, payload: ByteArray): ByteArray {
        val n=payload.size
        return b(2,1,0x20,n+4,0,n,0,cid and 255,cid shr 8)+payload
    }
    private fun capture(accept: Boolean = true, wrongLabel: Boolean = false, drop: Boolean = false): ByteArray {
        val out=ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.write(b(98,116,115,110,111,111,112,0));d.writeInt(1);d.writeInt(1002)
            var counter=0L
            fun record(p: ByteArray, flags: Int) {
                d.writeInt(p.size);d.writeInt(p.size);d.writeInt(flags);d.writeInt(if(drop && counter==3L) 1 else 0);d.writeLong(++counter);d.write(p)
            }
            record(b(4,3,11,0,1,0,6,5,4,3,2,1,1,0),3)
            record(acl(1,b(2,1,4,0,0x19,0,0x40,0)),0)
            record(acl(1,b(3,1,8,0,0x41,0,0x40,0,0,0,0,0)),1)
            record(acl(0x41,b(0x20,3,4,8,1,0,7,6,0,0,0x21,0x15,2,53)),0)
            record(acl(0x40,b((if(wrongLabel) 0x30 else 0x20) or (if(accept) 2 else 3),3)),1)
        }
        return out.toByteArray()
    }
    private val target="01:02:03:04:05:06"
    private fun read(data: ByteArray, address: String = target) = Wave2A2dpCaptureReader.read(data.inputStream(),address)
    @Test fun acceptedExactPeer() {
        val result=read(capture());assertEquals(Wave2A2dpCaptureReader.Status.ACCEPTED,result.status)
        assertEquals("SBC",result.negotiations.single().codec);assertEquals(44100,result.negotiations.single().sampleRateHz)
    }
    @Test fun rejectedAndUnmatchedNotEvidence() {
        assertEquals(Wave2A2dpCaptureReader.Status.NO_MATCH,read(capture(accept=false)).status)
        assertEquals(Wave2A2dpCaptureReader.Status.NO_MATCH,read(capture(wrongLabel=true)).status)
        assertEquals(Wave2A2dpCaptureReader.Status.NO_MATCH,read(capture(),"01:02:03:04:05:07").status)
    }
    @Test fun truncatedOrDroppedCaptureRejected() {
        assertEquals(Wave2A2dpCaptureReader.Status.INCOMPLETE_OR_UNSUPPORTED,read(capture().dropLast(1).toByteArray()).status)
        assertEquals(Wave2A2dpCaptureReader.Status.INCOMPLETE_OR_UNSUPPORTED,read(capture(drop=true)).status)
    }
}
