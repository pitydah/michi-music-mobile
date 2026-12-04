package org.michimusic.player

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import kotlin.concurrent.thread
import org.michimusic.player.wave2.*

/** Real loopback sockets, ephemeral signing key, simulated physical instrument. */
fun loopbackCases() {
    var checks=0
    fun verify(v:Boolean) { check(v) { "loopback case ${checks+1}" }; checks++ }
    val key=KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1"));generateKeyPair() }
    val ctx=Wave2Tier2OwnerRuntime.Context(1,"wire",3,4,7,"dac")
    val loopback=InetAddress.getByAddress(byteArrayOf(127,0,0,1))
    fun exchange(action:(DataOutputStream, ByteArray)->Unit):Wave2LabVolumeSafetyObservation? {
        ServerSocket(0,1,loopback).use { server ->
            server.soTimeout=2000
            var failure:Throwable?=null
            val worker=thread(isDaemon=true) {
                try { server.accept().use { client ->
                    client.soTimeout=1500
                    val input=DataInputStream(client.getInputStream());check(input.readInt()==Wave2LoopbackVolumeInstrument.MAGIC)
                    val n=input.readInt();check(n in 1..4096)
                    val payload=ByteArray(n);input.readFully(payload)
                    action(DataOutputStream(client.getOutputStream()),payload)
                } } catch(t:Throwable) { failure=t }
            }
            val wire=Wave2LoopbackVolumeInstrument(server.localPort)
            val probe=Wave2CalibratedVolumeProbe(ctx,key.public,"fixture",-30.0,{System.nanoTime()/1_000_000L},wire::exchange)
            val result=probe.read();worker.join(2500);check(!worker.isAlive);failure?.let { throw it };return result
        }
    }
    fun writeSigned(out:DataOutputStream,payload:ByteArray,db:Double=-45.0,flags:Int=1,broken:Boolean=false) {
        val fields=java.nio.ByteBuffer.allocate(10).putLong(db.toBits()).put(1).put(1).array()
        val sig=Signature.getInstance("SHA256withECDSA").run { initSign(key.private);update(payload);update(fields);sign() }
        out.writeInt(Wave2LoopbackVolumeInstrument.MAGIC);out.writeInt(12+sig.size)
        out.writeLong(db.toBits());out.writeByte(flags);out.writeByte(1);out.writeShort(if(broken) sig.size+1 else sig.size);out.write(sig);out.flush()
    }
    verify(exchange { out,payload -> writeSigned(out,payload) }?.observedVolumeDb == -45.0)
    verify(exchange { out,payload -> writeSigned(out,payload,db=-20.0) }==null)
    verify(exchange { out,payload -> writeSigned(out,payload,flags=2) }==null)
    verify(exchange { out,payload -> writeSigned(out,payload,broken=true) }==null)
    verify(exchange { out,_ -> out.writeInt(0);out.writeInt(40);out.flush() }==null)
    verify(exchange { out,_ -> out.writeInt(Wave2LoopbackVolumeInstrument.MAGIC);out.writeInt(141);out.flush() }==null)
    verify(exchange { out,_ -> out.writeInt(Wave2LoopbackVolumeInstrument.MAGIC);out.writeInt(20);out.writeByte(1);out.flush() }==null)
    verify(exchange { _,_ -> Thread.sleep(1000) }==null)
    verify(runCatching { Wave2LoopbackVolumeInstrument(0) }.isFailure)
    verify(runCatching { Wave2LoopbackVolumeInstrument(65536) }.isFailure)
    println("TIER2_LOOPBACK_WIRE=$checks/$checks PASS (real sockets, simulated instrument)")
}

fun playoutLoopbackCases() {
    var checks=0
    fun verify(v:Boolean) { check(v) { "playout loopback ${checks+1}" }; checks++ }
    val key=KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1"));generateKeyPair() }
    val ctx=Wave2Tier2OwnerRuntime.Context(1,"playout-wire",3,4,7,"dac")
    val src=Wave2UsbPcmInputContract(96000,2,Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE,0)
    val sig="native:flac:24:"+"a".repeat(64)
    val magic=Wave2LoopbackPlayoutInstrument.MAGIC
    fun exchange(action:(DataOutputStream,ByteArray)->Unit):Boolean {
        ServerSocket(0,1,InetAddress.getByAddress(byteArrayOf(127,0,0,1))).use { server ->
            server.soTimeout=2000
            var failure:Throwable?=null
            val worker=thread(isDaemon=true) {
                try { server.accept().use { client ->
                    client.soTimeout=1500
                    val input=DataInputStream(client.getInputStream());check(input.readInt()==magic)
                    val n=input.readInt();check(n in 1..4096)
                    val payload=ByteArray(n);input.readFully(payload)
                    action(DataOutputStream(client.getOutputStream()),payload)
                } } catch(t:Throwable) { failure=t }
            }
            val wire=Wave2LoopbackPlayoutInstrument(server.localPort)
            val probe=Wave2UsbIndependentPlayout(ctx,"usb:exact",src,sig,3,1000,key.public,wire::exchange)
            check(probe.claim());val result=probe.refresh { System.nanoTime()/1000000L }
            worker.join(2500);check(!worker.isAlive);failure?.let { throw it }
            return result
        }
    }
    fun signed(out:DataOutputStream,payload:ByteArray,frames:Long=0,broken:Boolean=false) {
        val raw=java.nio.ByteBuffer.allocate(8).putLong(frames).array()
        val signature=Signature.getInstance("SHA256withECDSA").run { initSign(key.private);update(payload);update(raw);sign() }
        out.writeInt(magic);out.writeInt(10+signature.size);out.writeLong(frames)
        out.writeShort(if (broken) signature.size+1 else signature.size);out.write(signature);out.flush()
    }
    verify(exchange{out,payload->signed(out,payload)})
    verify(!exchange{out,payload->signed(out,payload,1)})
    verify(!exchange{out,payload->signed(out,payload,broken=true)})
    verify(!exchange{out,payload->signed(out,payload.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()})})
    verify(!exchange{out,_->out.writeInt(Wave2LoopbackVolumeInstrument.MAGIC);out.writeInt(18);out.flush()})
    verify(!exchange{out,_->out.writeInt(magic);out.writeInt(139);out.flush()})
    verify(!exchange{out,_->out.writeInt(magic);out.writeInt(18);out.writeByte(1);out.flush()})
    verify(!exchange{_,_->Thread.sleep(300)})
    verify(runCatching{Wave2LoopbackPlayoutInstrument(0)}.isFailure)
    verify(runCatching{Wave2LoopbackPlayoutInstrument(65536)}.isFailure)
    println("USB_PLAYOUT_LOOPBACK=$checks/$checks PASS (real sockets, simulated instrument)")
}
