package org.michimusic.mobile.ui.components

import android.graphics.Bitmap

enum class MpxArtworkResultKind { SUCCESS, ERROR, ABSENT, UNUSABLE }

data class MpxArtworkReceipt(
    val owner: Any,
    val branch: MpxArtworkBranch,
    val resultKind: MpxArtworkResultKind,
    val bitmap: Bitmap?,
    /** Resource identity captured where the request launched; null for an absent resource. */
    val resourceKey: MpxArtworkResourceKey? = null,
) {
    override fun toString(): String = "MpxArtworkReceipt(branch=$branch,result=$resultKind)"
}

/** Referential owner gate for one visible artwork surface. */
class MpxArtworkReceiptGate {
    private var current: Any? = null
    private var generation: Long = 0L

    @Synchronized fun begin(): Any {
        generation += 1L
        return Any().also { current = it }
    }

    @Synchronized fun generation(): Long = generation

    @Synchronized fun isCurrent(owner: Any?): Boolean = owner != null && current === owner

    @Synchronized fun retire() {
        generation += 1L
        current = null
    }
}
