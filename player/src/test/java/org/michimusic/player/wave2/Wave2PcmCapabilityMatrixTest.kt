package org.michimusic.player.wave2

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Request
import org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Profile
import org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Mixer
import org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Match

class Wave2PcmCapabilityMatrixTest {
    private val req = Request(96000,21,12)
    private val profile = Profile(21,listOf(96000),listOf(12),emptyList(),0)
    @Test fun noCrossProductBetweenProfiles() {
        val result = Wave2PcmCapabilityMatrix.assess(req,listOf(profile.copy(rates=listOf(48000)),
            profile.copy(encoding=2)),true,emptyList(),false,null,false)
        assertEquals(Match.NOT_LISTED,result.device)
        assertEquals(Match.UNKNOWN,result.defaultMixer)
    }
    @Test fun exactBehaviorAndPreferenceAreSeparate() {
        val r = Wave2PcmCapabilityMatrix.assess(req,listOf(profile),true,
            listOf(Mixer(req,0),Mixer(req.copy(rate=48000),1)),true,Mixer(req,0),false)
        assertEquals(Match.EXACT_ADVERTISED,r.device)
        assertEquals(Match.EXACT_ADVERTISED,r.defaultMixer)
        assertEquals(Match.NOT_LISTED,r.bitPerfectMixer)
        assertEquals(Match.EXACT_ADVERTISED,r.preferred)
    }
    @Test fun wildcardTruncationAndEncapsulation() {
        fun device(profiles: List<Profile>, truncated:Boolean=false) = Wave2PcmCapabilityMatrix.assess(req,
            profiles,true,emptyList(),false,null,truncated).device
        assertEquals(Match.UNKNOWN,device(listOf(profile.copy(rates=emptyList()))))
        assertEquals(Match.UNKNOWN,device(listOf(profile.copy(encoding=2)),true))
        assertEquals(Match.NOT_LISTED,device(listOf(profile.copy(encapsulation=1))))
        assertEquals(Match.EXACT_ADVERTISED,device(listOf(profile),true))
    }
}
