package org.michimusic.mobile.ui.components

import android.graphics.Bitmap

enum class MpxArtworkResultKind { SUCCESS, ERROR, ABSENT, UNUSABLE }

data class MpxArtworkReceipt(
    val owner: Any,
    val branch: MpxArtworkBranch,
    val resultKind: MpxArtworkResultKind,
    val bitmap: Bitmap?,
) {
    override fun toString(): String = "MpxArtworkReceipt(branch=$branch,result=$resultKind)"
}

/** Referential owner gate for one visible artwork surface. */
class MpxArtworkReceiptGate {
    private var current: Any? = null

    @Synchronized fun begin(): Any = Any().also { current = it }

    @Synchronized fun isCurrent(owner: Any?): Boolean = owner != null && current === owner

    @Synchronized fun retire() {
        current = null
    }
}
