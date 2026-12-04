package org.michimusic.player
import android.os.SystemClock
import kotlinx.coroutines.*
import org.michimusic.player.wave2.*

fun facadeCases() = runBlocking {
    var checks = 0
    fun verify(v: Boolean) { check(v) { "facade case ${checks + 1}" }; checks++ }
    fun controller(session: String): PlayerController = PlayerController().also {
        it.consent = it.consent.copy(serviceSessionId = session); Wave2ExclusiveLabAccess.bind(session, it)
    }
    fun probe(safe: Boolean = true, read: () -> Unit = {}): Wave2LabVolumeSafetyProbe = Wave2LabVolumeSafetyProbe {
        read(); Wave2LabVolumeSafetyObservation("dac", SystemClock.now, safe, safe, -30.0, -45.0)
    }
    val c = controller("s")
    BuildConfig.DEBUG = false
    BuildConfig.WAVE2_TIER2_PROVISION = "nonempty-not-production-authority"
    verify(Wave2ExclusiveLabAccess.tier2Binding() == null)
    val manager = requireNotNull(PlayerDependencies.usbDacManager)
    fun diagnostic() = requireNotNull(Wave2Tier2UiControls.offerQualification(manager, manager.profiles.single(), 1, 7))
    val first = diagnostic()
    verify(Wave2Tier2UiControls.qualifyHal(first) == Tier2HalQualification.READBACK_AND_CLEAR_CONFIRMED)
    verify(Wave2Tier2UiControls.qualifyHal(first) == Tier2HalQualification.REJECTED)
    val stale = diagnostic(); manager.context = manager.context.copy(mediaEpoch=99)
    verify(Wave2Tier2UiControls.qualifyHal(stale) == Tier2HalQualification.REJECTED)
    manager.context = manager.context.copy(mediaEpoch=1)
    val expired = diagnostic(); SystemClock.now += 30_001
    verify(!expired.isFresh() && Wave2Tier2UiControls.qualifyHal(expired) == Tier2HalQualification.REJECTED)
    val replaced = diagnostic(); PlayerDependencies.usbDacManager = Manager()
    verify(Wave2Tier2UiControls.qualifyHal(replaced) == Tier2HalQualification.REJECTED)
    PlayerDependencies.usbDacManager = manager
    verify(c.qualifications == 1 && c.preparations == 0 && Wave2ExclusiveLabAccess.tier2Binding() == null)
    verify(Wave2Tier2UiControls.offerQualification(manager, manager.profiles.single(), 2, 7) == null)
    c.qualificationBlocked = true; c.cleanupPending = true
    val blocked = Wave2Tier2UiControls.snapshot()
    verify(blocked.status == Wave2Tier2UiControls.Status.UNAVAILABLE && blocked.qualificationBlocked && blocked.qualificationCleanupPending)
    verify(!Wave2Tier2UiControls.recoverQualification(Manager()) && c.cleanupRetries == 0)
    verify(Wave2Tier2UiControls.recoverQualification(manager) && c.cleanupRetries == 1 && c.preparations == 0)
    verify(!Wave2Tier2UiControls.snapshot().qualificationBlocked && !Wave2Tier2UiControls.recoverQualification(manager))
    verify(!Wave2ExclusiveLabAccess.installTier2UiProbe("s",probe()))
    verify(Wave2Tier2UiControls.inspect().offers.isEmpty())
    BuildConfig.DEBUG = true
    BuildConfig.WAVE2_TIER2_PROVISION = ""
    verify(Wave2Tier2UiControls.inspect().offers.isEmpty())
    verify(!Wave2ExclusiveLabAccess.installTier2UiProbe("wrong", probe()))
    verify(Wave2ExclusiveLabAccess.installTier2UiProbe("s", probe()))
    verify(!Wave2ExclusiveLabAccess.installTier2UiProbe("s", probe()))
    val a = Wave2Tier2UiControls.inspect().offers.single()
    SystemClock.now += 30_001
    verify(!Wave2Tier2UiControls.confirm(a)); verify(c.preparations == 0)
    val b = Wave2Tier2UiControls.inspect().offers.single()
    c.consent = c.consent.copy(routeGeneration = 2)
    verify(!Wave2Tier2UiControls.confirm(b)); verify(c.preparations == 0)
    val d = Wave2Tier2UiControls.inspect().offers.single()
    val e = controller("new")
    verify(!Wave2Tier2UiControls.confirm(d)); verify(e.preparations == 0)
    verify(Wave2ExclusiveLabAccess.installTier2UiProbe("new", probe(false)))
    val invalid = Wave2Tier2UiControls.inspect().offers.single()
    verify(!Wave2Tier2UiControls.confirm(invalid)); verify(e.preparations == 0)
    val f = controller("fresh")
    verify(Wave2ExclusiveLabAccess.installTier2UiProbe("fresh", probe()))
    val valid = Wave2Tier2UiControls.inspect().offers.single()
    verify(Wave2Tier2UiControls.confirm(valid)); verify(f.preparations == 1)
    verify(Wave2Tier2UiControls.status() == Wave2Tier2UiControls.Status.HAL_CONFIRMED)
    verify(!Wave2Tier2UiControls.confirm(valid))
    Wave2Tier2UiControls.revoke(valid)
    verify(Wave2Tier2UiControls.status() == Wave2Tier2UiControls.Status.REVOKED)
    verify(f.cancellations == 1)
    val g = controller("cancel")
    verify(Wave2ExclusiveLabAccess.installTier2UiProbe("cancel", probe()))
    val gate = CompletableDeferred<Unit>(); val started = CompletableDeferred<Unit>()
    g.beforePrepare = { started.complete(Unit); gate.await() }
    val offer = Wave2Tier2UiControls.inspect().offers.single()
    val job = async { Wave2Tier2UiControls.confirm(offer) }
    started.await(); verify(Wave2Tier2UiControls.status() == Wave2Tier2UiControls.Status.PREPARING)
    Wave2Tier2UiControls.revoke(valid); verify(Wave2Tier2UiControls.status() == Wave2Tier2UiControls.Status.PREPARING)
    Wave2Tier2UiControls.revoke(offer); gate.complete(Unit)
    verify(!job.await()); verify(Wave2Tier2UiControls.status() == Wave2Tier2UiControls.Status.REVOKED)
    Wave2ExclusiveLabAccess.unbind("cancel")
    verify(Wave2Tier2UiControls.status() == Wave2Tier2UiControls.Status.UNAVAILABLE)
    println("TIER2_UI_FACADE=$checks/$checks PASS (dispatcher substituted; Android/controller shapes)")
}
