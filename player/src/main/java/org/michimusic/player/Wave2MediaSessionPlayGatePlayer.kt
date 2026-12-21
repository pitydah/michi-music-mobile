package org.michimusic.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession

/**
 * Declares that a MediaSession-facing Player wraps exactly this gate.
 * Used instead of a fragile cast when UI9SessionPlayer composes the gate.
 */
internal interface Wave2SessionPlayerBinding {
    val boundGate: Wave2MediaSessionPlayGatePlayer
}

/** Resolve the exact declared gate, never an arbitrary nested Player wrapper. */
internal fun wave2SessionGate(player: Player): Wave2MediaSessionPlayGatePlayer? =
    (player as? Wave2MediaSessionPlayGatePlayer)
        ?: (player as? Wave2SessionPlayerBinding)?.boundGate

/**
 * Bridges MediaSession's direct Player commands on Android 13+ to Michi's explicit
 * USB hot-unplug recovery. onMediaButtonEvent() alone cannot cover notification and
 * AVRCP commands. Unknown controllers NEVER unlock speaker recovery.
 *
 * Only MediaSession receives this wrapper. The service's internal ExoPlayer remains
 * behind PlayerController's independent route/owner/queue/intention fences.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class Wave2MediaSessionPlayGatePlayer(
    delegate: Player,
    private val appPackageName: String,
    private val isUsbRecoveryRequired: () -> Boolean,
    private val isLocalPhoneOwner: () -> Boolean,
    private val hasPendingHandoff: () -> Boolean,
    private val onManualStallPlay: (PlayCommandOrigin) -> ManualStallPlayOutcome = {
        ManualStallPlayOutcome.NO_TICKET
    },
    private val onManualStallPause: () -> Unit = {},
    private val onAuthorizeSpeakerRecovery: (PlayCommandOrigin) -> Boolean,
    private val onPerformSensitivePlay: ((PlayCommandOrigin) -> Unit)? = null,
) : ForwardingPlayer(delegate) {

    /** Assigned immediately after MediaLibrarySession.Builder.build(). */
    @Volatile var sessionSupplier: () -> MediaSession? = { null }

    /** Bound by the owning service to the same UI9 external queue authority used by
     * UI9SessionPlayer. A legacy media key is a Play command and therefore needs
     * both the Mega Wave gate and the current UI9 musical identity. */
    internal var legacyPlayAdmission: (() -> Boolean)? = null
    internal var legacyPlayCurrent: (() -> Boolean)? = null

    private val legacyKeys = Wave2LegacyMediaKeyGate()
    // Assigned by the owning service before publishing the MediaSession.
    internal var onStopCommand: (() -> Unit)? = null
    internal var onSeekCommand: (() -> Unit)? = null
    internal var onSameItemSeekCommand: ((Int, Long) -> Boolean)? = null

    /** Called only by the live MediaSession callback on its player application thread.
     * No pending token is ever exposed to an unrelated controller or focus callback. */
    internal fun onLegacyMediaKey(session: MediaSession, caller: MediaSession.ControllerInfo,
                                  event: android.view.KeyEvent): Boolean {
        // MediaSession may expose this gate directly or through UI9SessionPlayer.
        // The latter is a declared binding, never an arbitrary Player wrapper.
        val exposed = session.player
        if (sessionSupplier() !== session || wave2SessionGate(exposed) !== this) return false
        val now = android.os.SystemClock.uptimeMillis()
        val recovery = isUsbRecoveryRequired()
        val stall = Wave2ManualStallUiHint.hasFreshTicket(android.os.SystemClock.elapsedRealtime())
        val notification = session.isMediaNotificationController(caller)
        val trusted = caller.isTrusted && (notification || caller.packageName == "android" ||
            caller.packageName in allowedHeadsetPackages)
        val decision = legacyKeys.decide(android.os.Build.VERSION.SDK_INT,
            Wave2LegacyMediaKeyGate.Event(event.keyCode, event.deviceId, event.downTime,
                event.eventTime, event.action == android.view.KeyEvent.ACTION_DOWN,
                event.repeatCount, event.isCanceled), now, trusted, recovery || stall,
            !isPlaying && (recovery || stall || !playWhenReady))
        when (decision) {
            Wave2LegacyMediaKeyGate.Decision.DELEGATE -> return false
            Wave2LegacyMediaKeyGate.Decision.CONSUME -> return true
            Wave2LegacyMediaKeyGate.Decision.RECOVER -> Unit
        }
        if (!isLocalPhoneOwner() || hasPendingHandoff() || mediaItemCount == 0 ||
            !isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) return true
        // The MediaSession callback must not grant Play without the same UI9 queue
        // authority that UI9SessionPlayer enforces for ordinary controller commands.
        // A composed session (UI9SessionPlayer) fails closed when either binding is
        // missing. A direct gate remains usable only as an explicit isolated policy
        // fixture, never as a production composed session.
        if (exposed is Wave2SessionPlayerBinding) {
            val admission = legacyPlayAdmission ?: return true
            val current = legacyPlayCurrent ?: return true
            if (!admission() || !current()) return true
        } else {
            if (!(legacyPlayAdmission?.invoke() ?: true)) return true
            if (legacyPlayCurrent?.invoke() == false) return true
        }
        val origin = if (notification) PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON
            else PlayCommandOrigin.WIRED_OR_BT_HEADSET_KEY
        // Execute within this callback, not via a later null-controller command.
        if (recovery) {
            if (performSensitivePlay(origin) && isLocalPhoneOwner() && !hasPendingHandoff()) {
                super.play()
            }
        } else {
            // The existing ticket validates occurrence, route and intent on every mutation.
            // NO_TICKET is not authorization to issue a new Play after a stale hint.
            onManualStallPlay(origin)
        }
        return true
    }

    override fun play() {
        if (allowOrRecoverIfNeeded()) super.play()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        // Pauses are always allowed; a programmatic resume is not an explicit gesture.
        if (!playWhenReady) {
            onManualStallPause()
            super.setPlayWhenReady(false)
        } else if (allowOrRecoverIfNeeded()) super.setPlayWhenReady(true)
    }

    override fun pause() {
        onManualStallPause()
        super.pause()
    }

    override fun stop() {
        (onStopCommand ?: onManualStallPause).invoke()
        super.stop()
    }

    override fun seekTo(positionMs: Long) {
        if (onSameItemSeekCommand?.invoke(currentMediaItemIndex, positionMs) == true) return
        onSeekCommand?.invoke()
        super.seekTo(positionMs)
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (onSameItemSeekCommand?.invoke(mediaItemIndex, positionMs) == true) return
        onSeekCommand?.invoke()
        super.seekTo(mediaItemIndex, positionMs)
    }

    // These commands cannot implicitly reauthorize a terminal USB output.
    override fun seekBack() { onSeekCommand?.invoke(); super.seekBack() }
    override fun seekForward() { onSeekCommand?.invoke(); super.seekForward() }
    override fun seekToNext() { onSeekCommand?.invoke(); super.seekToNext() }
    override fun seekToPrevious() { onSeekCommand?.invoke(); super.seekToPrevious() }
    override fun seekToNextMediaItem() { onSeekCommand?.invoke(); super.seekToNextMediaItem() }
    override fun seekToPreviousMediaItem() { onSeekCommand?.invoke(); super.seekToPreviousMediaItem() }
    override fun seekToDefaultPosition() { onSeekCommand?.invoke(); super.seekToDefaultPosition() }
    override fun seekToDefaultPosition(mediaItemIndex: Int) { onSeekCommand?.invoke(); super.seekToDefaultPosition(mediaItemIndex) }

    private fun allowOrRecoverIfNeeded(): Boolean {
        // A new Play may arrive while playWhenReady is ALREADY true. Inspect the
        // validated controller synchronously rather than waiting for a state callback.
        val session = sessionSupplier()
        val caller = session?.controllerForCurrentRequest
        val classified = classifyOrigin(
            isNotificationController = session != null && caller != null &&
                session.isMediaNotificationController(caller),
            controllerPackageName = caller?.packageName,
            appPackageName = appPackageName,
        )
        // MediaSession's package name does not distinguish a timer from a user tap.
        val origin = if (classified == PlayCommandOrigin.IN_APP_UI_BUTTON && !run {
                val now = android.os.SystemClock.elapsedRealtime()
                val mgr = PlayerDependencies.usbDacManager
                if (mgr != null) {
                    Wave2InAppManualPlayLease.consume(
                        now,
                        ManualPlayLeaseContext(
                            ownerRevision = PlayerDependencies.outputAuthority.value.revision,
                            routeGeneration = mgr.manualStallRouteGeneration,
                            attachGeneration = mgr.routeAttachGeneration,
                        ),
                    )
                } else {
                    Wave2InAppManualPlayLease.consume(now)
                }
            }) {
            PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK
        } else classified
        if (!isUsbRecoveryRequired()) {
            // Success already calls player.play() under the same human authorization.
            // REJECTED suppresses even a no-op delegate Play while the ticket is stale.
            return when (onManualStallPlay(origin)) {
                ManualStallPlayOutcome.NO_TICKET -> true
                ManualStallPlayOutcome.RETRY_SUCCEEDED, ManualStallPlayOutcome.RETRY_REJECTED -> false
            }
        }
        if (!UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
                origin, isLocalPhoneOwner(), hasPendingHandoff())) return false
        if (origin == PlayCommandOrigin.WIRED_OR_BT_HEADSET_KEY && caller?.isTrusted != true) return false
        return performSensitivePlay(origin)
    }

    private fun performSensitivePlay(origin: PlayCommandOrigin): Boolean {
        val perform = onPerformSensitivePlay ?: return onAuthorizeSpeakerRecovery(origin)
        perform(origin)
        return false // production owns final Play; no second delegation
    }

    companion object {
        private val allowedHeadsetPackages = setOf("com.android.bluetooth", "com.google.android.bluetooth")

        /** MediaSession validates the ControllerInfo identity. Never trust caller strings from IPC extras. */
        @JvmStatic fun classifyOrigin(
            isNotificationController: Boolean,
            controllerPackageName: String?,
            appPackageName: String = "org.michimusic.mobile",
        ): PlayCommandOrigin = when {
            isNotificationController -> PlayCommandOrigin.NOTIFICATION_MEDIA_BUTTON
            controllerPackageName == null -> PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK
            controllerPackageName == appPackageName -> PlayCommandOrigin.IN_APP_UI_BUTTON
            controllerPackageName in allowedHeadsetPackages -> PlayCommandOrigin.WIRED_OR_BT_HEADSET_KEY
            else -> PlayCommandOrigin.UNKNOWN_EXTERNAL_CONTROLLER
        }
    }
}
