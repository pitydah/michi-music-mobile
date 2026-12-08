package org.michimusic.mobile.ui.components

/** Main-thread window tree. Only the most recently attached sibling and its
 * topmost descendant may dispatch. Leases use referential, not value, equality. */
internal class UI9WindowContactAuthority(private val onOpenChanged: (Boolean) -> Unit = {},
                                         private val onRevisionChanged: () -> Unit = {},
                                         private val onBlocked: (Boolean) -> Unit = {}) {
    private val contacts = UI9TouchArbiter()
    private val children = mutableListOf<Any>()
    private var parent: UI9WindowContactAuthority? = null
    private var retired = false
    private var foreground = true
    private var focused = true
    private var modalGeneration = Any()
    var revision: Any = Any()
        private set
    private val admitted: Boolean get() = !retired && foreground && (parent?.allowsChild(this) != false)
    private fun allowsChild(child: UI9WindowContactAuthority): Boolean =
        admitted && children.lastOrNull() === child
    /** Native dismissal may arrive after focus loss; only the structural owner may close. */
    val canDismiss: Boolean get() = admitted && children.isEmpty()
    val open: Boolean get() = canDismiss && focused
    fun setWindowFocused(value: Boolean) {
        if (focused == value) return
        focused = value
        revokeSelf() // Do not revoke a newly focused native child when its parent loses focus.
        publishState()
    }
    // This is lifecycle RESUMED, not native focus. A background ancestor
    // revokes descendants; ordinary native dialog focus does not change it.
    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        if (!value) { modalGeneration = Any(); revokeBranch() }
        publishTree()
    }
    val blocked: Boolean get() = !open || contacts.blocked

    /** Invalidate an entire covered branch, including a contact whose up arrives
     * only after the covering sibling has disappeared. Never consume scroll. */
    private fun revokeSelf() {
        revision = Any()
        contacts.revoke()
        onRevisionChanged()
    }
    private fun revokeBranch() {
        revokeSelf()
        children.filterIsInstance<UI9WindowContactAuthority>().forEach { it.revokeBranch() }
    }
    private fun publishState() { onOpenChanged(open); onBlocked(blocked) }
    private fun publishTree() {
        publishState()
        children.filterIsInstance<UI9WindowContactAuthority>().forEach { it.publishTree() }
    }
    fun childOpened(child: Any) {
        if (retired) {
            if (child is UI9WindowContactAuthority && child.parent == null) child.retire()
            return
        }
        if (children.any { it === child }) return
        if (child is UI9WindowContactAuthority) {
            // Single attachment for a lifetime. Refuse cycles and cross-window reuse.
            if (child === this || child.retired || child.parent != null) return
            var ancestor: UI9WindowContactAuthority? = this
            while (ancestor != null) {
                if (ancestor === child) return
                ancestor = ancestor.parent
            }
            child.parent = this
        }
        modalGeneration = Any()
        revokeBranch()
        children.add(child)
        if (child is UI9WindowContactAuthority) child.revokeBranch()
        publishTree()
    }
    fun childClosed(child: Any) {
        val index = children.indexOfFirst { it === child }
        if (index < 0) return
        // Closing a covered sibling is not a transition of the current owner.
        val wasTop = index == children.lastIndex
        if (wasTop) revokeBranch()
        children.removeAt(index)
        if (child is UI9WindowContactAuthority) {
            child.retire()
        }
        publishTree()
    }
    fun begin(count: Int) {
        contacts.begin(count)
        if (!open) contacts.revoke()
        publishState()
    }
    fun observe(count: Int, released: Boolean) {
        contacts.observe(count, released)
        if (!open) contacts.revoke()
        publishState()
    }
    fun nominate(owner: Any) { if (open) contacts.nominate(owner) }
    fun claim(physical: Boolean = contacts.physicalContact, owner: Any? = null): Boolean = open && contacts.claim(physical, owner)
    fun capture(owner: Any? = null): UI9ContactPermit? = if (open) contacts.capture(owner) else null
    fun revokeInteractions() { revokeBranch(); publishTree() }
    fun current(expected: Any): Boolean = open && revision === expected
    fun reset() { contacts.reset(); publishState() }
    /** Wait only for the one already presented modal. Opening a replacement,
     * backgrounding or retiring this window cancels, even across an ABA. */
    fun captureHandoff(): UI9ModalHandoffPermit? {
        if (retired || !foreground || !admitted || children.size > 1 || (!open && children.isEmpty())) return null
        val generation = modalGeneration
        return UI9ModalHandoffPermit({ !retired && foreground && admitted && modalGeneration === generation }, { open })
    }
    fun retire() {
        if (retired) return
        retired = true
        modalGeneration = Any()
        revokeBranch()
        val descendants = children.filterIsInstance<UI9WindowContactAuthority>()
        children.clear()
        descendants.forEach { it.retire() }
        publishState()
    }
}
