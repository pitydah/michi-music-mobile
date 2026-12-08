package org.michimusic.mobile.ui.components

/** No equals override: every reopening creates a new, non-transferable lease. */
internal class UI9MenuLease<T : Any>(val identity: T)

internal fun <T : Any> ui9OpenMenu(current: UI9MenuLease<T>?, identity: T): UI9MenuLease<T> =
    current?.takeIf { it.identity == identity } ?: UI9MenuLease(identity)

/** A dismissal or action from a former popup cannot consume its replacement. */
internal fun <T : Any> ui9MenuCanClaim(current: UI9MenuLease<T>?, expected: UI9MenuLease<T>?): Boolean =
    expected != null && current === expected

internal data class UI9PlaylistMenuIdentity(val id: String, val name: String,
                                            val trackCount: Int, val trackIds: List<String>)
