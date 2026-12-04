package org.michimusic.player
import org.junit.Test
fun main() {
    val suite = Wave2CueSessionFactoryTest()
    val tests = suite.javaClass.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.sortedBy { it.name }
    require(tests.size == 18)
    tests.forEach { it.invoke(suite); println("PASS CUE_MEDIA3_${it.name}") }
    HostCueFactoryTest().sourceFactorySelectsExactFlacAndRejectsInvalidTag()
    println("PASS CUE_MEDIA3_exactSourceFactory")
    HostCueFactoryTest().exactAiffSourcePreservesFlacOnlyUsbAuthority()
    println("PASS CUE_MEDIA3_exactAiffSourceFactory")
    HostCueFactoryTest().exactAlacSourceRequiresInspectionAndPreservesOrdinaryM4a()
    println("PASS CUE_MEDIA3_exactAlacSourceFactory")
    HostCueFactoryTest().exactWavSourcePreservesOrdinaryAndUsbBoundary()
    println("PASS CUE_MEDIA3_exactWavSourceFactory")
    HostCueFactoryTest().m4aUpgradeRequiresTrustedServiceDigestAndReconfirmation()
    println("PASS CUE_MEDIA3_m4aServiceProof")
    HostCueFactoryTest().rawOccurrenceMarkerRequiresProofAndCannotBeReused()
    println("PASS CUE_MEDIA3_rawOccurrenceMarker")
    HostCueFactoryTest().stoppedRawProposalCannotGrantPcmAndMustMatchLiveGeometry()
    println("PASS CUE_MEDIA3_rawStoppedProposal")
    println("MEGA_WAVE_CUE_MEDIA3_STUB_JVM=${tests.size+7}/${tests.size+7}_PASS")
}
