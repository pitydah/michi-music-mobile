package org.michimusic.mobile.playback

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class UI9ConfirmationClaimTest {
    private data class Confirmation(val ticket: String, val uri: String)

    @Test fun oldTicketCannotConsumeNewConfirmation() {
        val next = Confirmation("B", "content://b")
        val pending = MutableStateFlow<Confirmation?>(next)
        assertNull(ui9ClaimConfirmation(pending, "A") { it.ticket })
        assertEquals(next, pending.value)
    }

    @Test fun oneTicketCanBeClaimedOnlyOnce() {
        val first = Confirmation("A", "content://a")
        val pending = MutableStateFlow<Confirmation?>(first)
        assertEquals(first, ui9ClaimConfirmation(pending, "A") { it.ticket })
        assertNull(ui9ClaimConfirmation(pending, "A") { it.ticket })
    }

    @Test fun replacementBetweenReadAndClaimIsPreserved() {
        val first = Confirmation("A", "content://a")
        val next = Confirmation("B", "content://b")
        val pending = MutableStateFlow<Confirmation?>(first)
        assertNull(ui9ClaimConfirmation(pending, "A") {
            pending.value = next
            it.ticket
        })
        assertEquals(next, pending.value)
    }
    @Test fun equalButDifferentProposalDoesNotAuthorizeItsReplacement() {
        val first = Confirmation("A", "content://a")
        val replacement = first.copy()
        val pending = MutableStateFlow<Confirmation?>(replacement)
        assertNull(ui9ClaimDisplayedConfirmation(pending, first))
        assertTrue(pending.value === replacement)
        assertTrue(ui9ClaimDisplayedConfirmation(pending, replacement) === replacement)
        assertNull(ui9ClaimDisplayedConfirmation(pending, replacement))
    }
    @Test fun ticketAndConnectionMustBeTheExactIssuedObjects() {
        val ticket = Confirmation("A", "content://a")
        val connection = Confirmation("host", "same-url")
        val binding = UI9ConfirmationBinding<Confirmation>()
        binding.issue(ticket, connection)
        assertTrue(binding.matches(ticket, connection))
        assertFalse(binding.matches(ticket.copy(), connection))
        assertFalse(binding.matches(ticket, connection.copy()))
        assertFalse(binding.matches(ticket, null))
    }
    @Test fun lateRetirementCannotRevokeNewTicket() {
        val a = Confirmation("A", "content://a")
        val b = Confirmation("B", "content://b")
        val client = Any()
        val binding = UI9ConfirmationBinding<Confirmation>()
        binding.issue(a, client)
        binding.issue(b, client)
        binding.retire(a)
        assertFalse(binding.matches(a, client))
        assertTrue(binding.matches(b, client))
        binding.retire(b)
        assertFalse(binding.matches(b, client))
    }
    @Test fun reservationRetainsOnlyTheSameTicketAndEpochRetiresIt() {
        val a = Confirmation("A", "content://a")
        val client = Any()
        val binding = UI9ConfirmationBinding<Confirmation>()
        binding.issue(a, client)
        binding.retainOnly(a)
        assertTrue(binding.matches(a, client))
        binding.retainOnly(a.copy())
        assertFalse(binding.matches(a, client))
        binding.issue(a, client)
        binding.clear()
        assertFalse(binding.matches(a, client))
        binding.issue(a, client)
        binding.retainOnly(null)
        assertFalse(binding.matches(a, client))
    }
    @Test fun exactIssuedTicketRequiredEvenWhenValueEqualsReplacement() {
        data class Proposal(val ticket: Confirmation)
        val ticket = Confirmation("A", "content://a")
        val replacement = Proposal(ticket.copy())
        val pending = MutableStateFlow<Proposal?>(replacement)
        assertNull(ui9ClaimTicketConfirmation(pending, ticket) { it.ticket })
        assertTrue(pending.value === replacement)
        assertTrue(ui9ClaimTicketConfirmation(pending, replacement.ticket) { it.ticket } === replacement)
    }
    @Test fun lateCancellationCannotConsumeDifferentDisplayedProposal() {
        val old = Confirmation("A", "content://a")
        val next = Confirmation("B", "content://b")
        val pending = MutableStateFlow<Confirmation?>(next)
        assertNull(ui9ClaimDisplayedConfirmation(pending, old))
        assertTrue(pending.value === next)
    }
}
