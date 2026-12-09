package org.michimusic.player.wave2

/** Pure diagnostic intersection. Missing, dynamic and truncated evidence is not a negative.
 * This is an advertised tuple, not playback capability proof or exclusive authorization. */
object Wave2PcmCapabilityMatrix {
    data class Request(val rate: Int, val encoding: Int, val mask: Int, val indexMask: Int = 0)
    data class Profile(val encoding: Int, val rates: List<Int>, val masks: List<Int>,
        val indexMasks: List<Int>, val encapsulation: Int)
    data class Mixer(val request: Request, val behavior: Int)
    enum class Match { EXACT_ADVERTISED, NOT_LISTED, UNKNOWN }
    data class Result(val device: Match, val defaultMixer: Match, val bitPerfectMixer: Match,
        val preferred: Match)
    fun assess(request: Request, profiles: List<Profile>, profilesObserved: Boolean,
        mixers: List<Mixer>, mixerObserved: Boolean, preference: Mixer?, truncated: Boolean): Result {
        require(request.rate > 0 && request.encoding > 0 && ((request.mask != 0) xor (request.indexMask != 0)))
        val related = profiles.filter { it.encoding == request.encoding && it.encapsulation == 0 }
        fun Profile.exact() = request.rate in rates &&
            (request.mask == 0 || request.mask in masks) &&
            (request.indexMask == 0 || request.indexMask in indexMasks)
        fun Profile.couldMatch() = (rates.isEmpty() || request.rate in rates) &&
            (request.mask == 0 || masks.isEmpty() || request.mask in masks) &&
            (request.indexMask == 0 || indexMasks.isEmpty() || request.indexMask in indexMasks)
        val device = when {
            !profilesObserved -> Match.UNKNOWN
            related.any { it.exact() } -> Match.EXACT_ADVERTISED
            truncated || profiles.isEmpty() || related.any { it.couldMatch() } -> Match.UNKNOWN
            else -> Match.NOT_LISTED
        }
        fun mixer(behavior: Int) = when {
            !mixerObserved -> Match.UNKNOWN
            mixers.any { it.behavior == behavior && it.request == request } -> Match.EXACT_ADVERTISED
            truncated || mixers.isEmpty() -> Match.UNKNOWN
            else -> Match.NOT_LISTED
        }
        // Android public constants DEFAULT=0, BIT_PERFECT=1. A preference is
        // a point observation of configuration only, independent of inventory truncation.
        val preferred = if (!mixerObserved) Match.UNKNOWN else if (preference?.request == request)
            Match.EXACT_ADVERTISED else Match.NOT_LISTED
        return Result(device, mixer(0), mixer(1), preferred)
    }
}
