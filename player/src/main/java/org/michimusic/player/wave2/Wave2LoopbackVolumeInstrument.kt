package org.michimusic.player.wave2

import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel

/** Explicit instrument transport for lab or reviewed Tier2 provision. Localhost only, no listener, discovery,
 * automatic provisioning, trust-on-first-use or external IP. The lab operator can
 * explicitly forward a local port to a separately calibrated instrument. Every
 * response is independently verified by Wave2CalibratedVolumeProbe. */
internal class Wave2LoopbackVolumeInstrument(private val port: Int) {
    init { require(port in 1024..65535) }
    fun exchange(challenge: Wave2CalibratedVolumeProbe.Challenge): Wave2CalibratedVolumeProbe.Response? =
        runCatching {
            val payload = Wave2CalibratedVolumeProbe.challengeBytes(challenge)
            val response = Wave2LoopbackInstrumentFrame.exchange(port, MAGIC, payload, 20, 140, 800_000_000L)
                ?: return null
            val db=Double.fromBits(response.long)
            val attenuation=response.get().toInt(); val route=response.get().toInt()
            check(attenuation in 0..1 && route in 0..1)
            val signatureSize=response.short.toInt() and 0xffff
            check(signatureSize in 8..128 && response.remaining()==signatureSize)
            val signature=ByteArray(signatureSize); response.get(signature)
            Wave2CalibratedVolumeProbe.Response(db,attenuation==1,route==1,signature)
        }.getOrNull()
    companion object {
        const val MAGIC = 0x4d573256 // MW2V; both frames use network byte order
        const val MAX_CHALLENGE_BYTES = 4096
    }
}

/** Distinct bounded wire protocol for the external playout instrument. A reply
 * is NOT accepted as a measurement until Wave2UsbIndependentPlayout verifies it. */
internal class Wave2LoopbackPlayoutInstrument(private val port: Int) {
    init { require(port in 1024..65535) }
    fun exchange(challenge: Wave2UsbIndependentPlayout.Challenge): Wave2UsbIndependentPlayout.Response? =
        runCatching {
            val response = Wave2LoopbackInstrumentFrame.exchange(port, MAGIC,
                Wave2UsbIndependentPlayout.challengeBytes(challenge), 18, 138, 180_000_000L) ?: return null
            val frames = response.long
            val size = response.short.toInt() and 0xffff
            check(size in 8..128 && response.remaining()==size)
            val signature=ByteArray(size); response.get(signature)
            Wave2UsbIndependentPlayout.Response(frames,signature)
        }.getOrNull()
    companion object { const val MAGIC=0x4d573250 } // MW2P
}

private object Wave2LoopbackInstrumentFrame {
    fun exchange(port: Int, magic: Int, payload: ByteArray, low: Int, high: Int, timeoutNs: Long): ByteBuffer? =
        runCatching {
            require(payload.size in 1..Wave2LoopbackVolumeInstrument.MAX_CHALLENGE_BYTES)
            val deadline = System.nanoTime() + timeoutNs
            val target = InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127,0,0,1)),port)
            Selector.open().use { selector ->
                SocketChannel.open().use { channel ->
                    channel.configureBlocking(false)
                    val key = channel.register(selector, 0)
                    fun checkTime() { check(deadline - System.nanoTime() > 0) { "instrument deadline" } }
                    fun await(op: Int) {
                        key.interestOps(op)
                        while (true) {
                            val remaining = deadline - System.nanoTime()
                            check(remaining > 0 && !Thread.currentThread().isInterrupted) { "instrument deadline/interruption" }
                            val ready = selector.select(maxOf(1L,remaining / 1_000_000L))
                            selector.selectedKeys().clear()
                            checkTime()
                            if (ready > 0) return
                        }
                    }
                    fun write(data: ByteBuffer) {
                        while (data.hasRemaining()) { checkTime(); if (channel.write(data)==0) await(SelectionKey.OP_WRITE) }
                    }
                    fun read(data: ByteBuffer) {
                        while (data.hasRemaining()) {
                            checkTime(); val n=channel.read(data); check(n>=0) { "truncated instrument frame" }
                            if (n==0) await(SelectionKey.OP_READ)
                        }
                        data.flip()
                    }
                    checkTime()
                    if (!channel.connect(target)) while (!channel.finishConnect()) await(SelectionKey.OP_CONNECT)
                    val request=ByteBuffer.allocate(8+payload.size).putInt(magic).putInt(payload.size).put(payload)
                    request.flip(); write(request)
                    val header=ByteBuffer.allocate(8); read(header)
                    check(header.int==magic) { "instrument protocol" }
                    val count=header.int
                    check(count in low..high) { "instrument frame size" }
                    val response=ByteBuffer.allocate(count); read(response)
                    checkTime()
                    response
                }
            }
        }.getOrNull()
}
