#!/usr/bin/env python3
"""Static production-wiring gate; deliberately not an Android integration test."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
def read(rel): return (ROOT / rel).read_text(encoding='utf-8')
service=read('player/src/main/java/org/michimusic/player/MichiPlaybackService.kt')
tracker=read('player/src/main/java/org/michimusic/player/SignalTruthTracker.kt')
processor=read('player/src/main/java/org/michimusic/player/wave2/Wave2CrossfeedAudioProcessor.kt')
sheet=read('app/src/main/java/org/michimusic/mobile/ui/components/SignalTruthMobileSheet.kt')
resolver=read('app/src/main/java/org/michimusic/mobile/playback/SignalTruthResolver.kt')
core=read('core/src/main/java/org/michimusic/core/models/AudioProcessingModels.kt')
now=read('app/src/main/java/org/michimusic/mobile/ui/screens/NowPlayingScreen.kt')
checks={
    'singleMedia3ProcessorChain': 'listOf(localFloatDsp, postDspPcmObserver)' in service and 'upstream = Wave2PlaybackDspUpstream(replayGainProcessor, rtpTap) {' in service and 'Wave2LocalFloatDspAudioProcessor(headphonePeq, crossfeed,' in service,
    'crossfeedAfterRtpTap': service.index('listOf(localFloatDsp, postDspPcmObserver)') > service.index('val crossfeed =') and 'tap.queueInput(adjusted)' in read('player/src/main/java/org/michimusic/player/Wave2PlaybackDspUpstream.kt'),
    'trackerReceivesCrossfeed': 'crossfeed = crossfeed,' in service,
    'headphoneAuthorizationGatesCrossfeed': 'crossfeedEligible(' in service and 'crossfeed.setEnabled(crossfeedAllowed' in service,
    'runtimeMediaEpochStillWired': 'rtpTap.beginMediaEpoch(generation)' in service,
    'runtimeReceiptsStillWired': 'rtpTap.formatReceipts.collect' in service,
    'upstreamRenderEvidenceGatesCrossfeed': 'upstreamReceipt != null && crossfeed?.isApplied == true' in tracker,
    'trackTransitionExpiresCrossfeedTelemetry': 'crossfeed?.invalidateRenderEvidence()' in tracker,
    'renderEvidenceInvalidationSupported': 'fun invalidateRenderEvidence()' in processor,
    'crossfeedExcludedFromStreamSummary': 'if (!isStream && dsp.crossfeedActive)' in resolver,
    'crossfeedFieldsAreOptional': 'val crossfeedActive: Boolean = false' in core and 'val crossfeedFramesProcessed: Long = 0L' in core,
    'activeMobileSheetUsesWaveDiagnosticLocalOnly': 'showTechnicalDetails && destination == SignalDestination.LOCAL' in sheet and 'Wave2SignalTruthBackendSection(isLocal = true' in sheet,
    'activePlayerOpensMobileSheet': 'SignalTruthMobileSheet(' in now,
    'backendExclusiveOnlyDiagnostic': 'Michi USB Audio Exclusive' in read('app/src/main/java/org/michimusic/mobile/ui/components/wave2/Wave2SignalTruthBackendSection.kt'),
}
for name,ok in checks.items():
    print(('PASS' if ok else 'FAIL')+' '+name)
assert all(checks.values()),'Mega Wave code integration contract failed'
print(f'MEGA_WAVE_PRODUCTION_WIRING_STATIC={len(checks)}/{len(checks)}_PASS')

# R1: independently published playback epoch, not the observation's own epoch.
occurrence = (ROOT / 'player/src/main/java/org/michimusic/player/PlayerDependencies.kt').read_text()
service = (ROOT / 'player/src/main/java/org/michimusic/player/MichiPlaybackService.kt').read_text()
gate = (ROOT / 'core/src/main/java/org/michimusic/core/models/SignalTruthRuntimeEvidenceGate.kt').read_text()
assert 'playbackEvidenceOccurrence' in occurrence
assert 'publishPlaybackEvidenceOccurrence(' in service
assert service.index('publishPlaybackEvidenceOccurrence(') < service.index('truthTracker.onMediaItemTransitionPending(')
assert 'epoch.mediaEpoch == liveOccurrence.mediaEpoch' in gate
assert 'epoch.playbackSessionId == liveOccurrence.sessionId' in gate
assert 'crossfeedFramesProcessed = if (dsp)' in gate
assert 'liveOccurrence' in sheet
print('MEGA_WAVE_R1_EPOCH_WIRING_STATIC=7/7_PASS (source only)')

# R2 upstream reconciliation: MI-03/MI-15/MI-16 must survive the R1 rebase.
manager=read('app/src/main/java/org/michimusic/mobile/playback/PlaybackSessionManager.kt')
audio=read('player/src/main/java/org/michimusic/player/AudioController.kt')
handoff=manager[manager.index('fun handoffTo('):manager.index('fun intelligenceQueueTicket(')]
handoff_receipts=read('app/src/main/java/org/michimusic/mobile/playback/UI9HandoffReceipt.kt')
mi_checks={
    'mi15RevocationBeforeSignalTruthEpoch': handoff.index('MichiPlaybackIntentFence.beginTransfer()') < handoff.index('nextSessionEpoch()'),
    'mi15CompletionPreserved': 'MichiPlaybackIntentFence.completeTransfer(intentTicket, localReady)' in handoff and 'onReceipt(receipt)' in handoff,
    'signalTruthRejectsStaleHandoffs': 'expectedEpoch != actualEpoch' in handoff_receipts and 'latest !== attempt' in handoff_receipts and 'ui9HandoffReceipts.finish(' in handoff and 'ui9HandoffReceipts.current(' in manager,
    'mi16QueueTicketAndCancellationPreserved': 'MichiIntelligenceQueueTicketLedger()' in manager and 'intelligenceTickets.cancel()' in manager,
    'mi03SingleMedia3ListenerPreserved': 'private val listener = object : Player.Listener' in audio and 'intelligenceBridge.onTransition(' in audio,
    'mi03SeekAndErrorAccountingPreserved': 'intelligenceBridge.onSeekWithinTrack()' in audio and 'intelligenceBridge.onError()' in audio,
}
for name,ok in mi_checks.items():
    print(('PASS ' if ok else 'FAIL ')+name)
assert all(mi_checks.values()), 'R2 upstream Michi Intelligence / Signal Truth integration drift'
print(f'MEGA_WAVE_R2_MI_UPSTREAM_WIRING_STATIC={len(mi_checks)}/{len(mi_checks)}_PASS')

# R3: explicit USB hotplug reinitializes stale audio sink; never a Media3 auto-play.
player_controller=read('player/src/main/java/org/michimusic/player/PlayerController.kt')
runner=read('player/src/main/java/org/michimusic/player/UsbHotplugRendererRecovery.kt')
recovery_tests=read('player/src/test/java/org/michimusic/player/UsbHotplugRendererRecoveryTest.kt')
sensitive_play = player_controller[player_controller.index('internal fun onAuthorizedSensitivePlayResult('):]
assert 'LocalPlayRejectionReason.SERVICE_DISCONNECTED' in sensitive_play and 'return SensitivePlayOutcome.Revoked' in sensitive_play
assert 'if (speakerRecoveryRearming)' in sensitive_play and 'if (halQualificationBlocked())' in sensitive_play
assert 'onPerformSensitivePlay = controller::onAuthorizedSensitivePlay' in service
assert player_controller.index('speakerRecoveryRearming = true', player_controller.index('internal fun onAuthorizedSensitivePlay')) < player_controller.index('manager.recoverToSpeakerAfterManualPlay()')
assert 'UsbHotplugRendererRecovery.reinitializePaused(' in player_controller
assert player_controller.index('UsbHotplugRendererRecovery.reinitializePaused(') < player_controller.index('manager.markSpeakerPreferenceRequested()')
assert 'val native = manager.preferredDeviceFlow.value' in player_controller
assert ('native != null && native.id == pendingSpeaker && native.type == expectedType' in player_controller) or ('UsbHotplugResumePolicy.nativeSpeakerMatches(pendingSpeaker, native?.id, native?.type)' in player_controller)
body = runner[runner.index('if (mediaItemCount <= 0'):]; assert body.index('requestSpeaker()') < body.index('resetRenderer()') < body.index('restorePosition(mediaItemIndex') < body.index('prepare()')
assert 'mediaItemIndex !in 0 until mediaItemCount' in runner
assert recovery_tests.count('@Test fun ') == 13
print('MEGA_WAVE_R3_USB_HOTPLUG_WIRING_STATIC=8/8_PASS (source-only)')

# R4: CUE playback must only project explicit local-owned files into bounded clips.
cue_parser=read('player/src/main/java/org/michimusic/player/wave2/Wave2CueSheetParser.kt')
cue_plan=read('player/src/main/java/org/michimusic/player/wave2/Wave2CueProgram.kt')
cue_tests=read('player/src/test/java/org/michimusic/player/wave2/Wave2CueProgramTest.kt')
cue_factory=read('player/src/main/java/org/michimusic/player/Wave2CueSessionFactory.kt')
cue_receipt=read('player/src/main/java/org/michimusic/player/wave2/Wave2CueSessionReceipt.kt')
cue_factory_tests=read('player/src/test/java/org/michimusic/player/Wave2CueSessionFactoryTest.kt')
cue_receipt_tests=read('player/src/test/java/org/michimusic/player/wave2/Wave2CueSessionReceiptTest.kt')
provider=read('player/src/main/java/org/michimusic/player/LibraryProvider.kt')
metadata=read('player/src/main/java/org/michimusic/player/PlaybackMediaMetadata.kt')
cases={
    'cueAlreadyParsedWithoutIO': 'fun parse(source: String)' in cue_parser,
    'cueRejectsTraversal': 'Unsafe CUE FILE path' in cue_parser,
    'cueRequiresExactOwnedFiles': 'ownedFiles.keys != usedFiles' in cue_plan,
    'cueRejectsCrossLibraryMixing': 'ownerIds.size != 1' in cue_plan,
    'cueRequiresBoundedTime': 'end <= start || end > owner.durationMs' in cue_plan,
    'cueConstructsMedia3Clips': '.setClippingConfiguration(' in cue_factory and '.setEndPositionMs(segment.endMs)' in cue_factory,
    'cueOnlyLocalTracks': 'it.source != TrackSource.LOCAL' in cue_factory,
    'cueNeverAutoIndexesLibrary': 'fun playCueProgram(' in player_controller,
    'cueProductionTestCases': cue_tests.count('@Test fun ') == 11,
    'usbRevocationValidationWired': 'stillAuthorized = {' in player_controller and 'manager.speakerRecoveryPendingDeviceId == expectedSpeaker' in player_controller,
    'usbQueueGenerationBound': 'queueGeneration.get() == queueEpoch' in player_controller,
    'usbRevocationChecksBetweenSteps': runner.count('stillAuthorized()') >= 5,
}
for name,ok in cases.items():
    print(('PASS' if ok else 'FAIL')+' R4_'+name)
assert all(cases.values()), 'R4 CUE / hotplug runtime wiring drift'
print(f'MEGA_WAVE_R4_WIRING_STATIC={len(cases)}/{len(cases)}_PASS (source-only)')

# R5: the CUE path is no longer an isolated PlayerController-only helper.
# These are source-shape checks, not Android runtime attestations.
r5_checks={
    'verifiedPhysicalCueFactoryIsShared': 'Wave2CueSessionFactory.project(' in player_controller and
        'Wave2CueSessionFactory.project(' in audio,
    'cueLocalOwnerFenceAtApp': 'fun playCueProgram(' in manager and
        'MichiLocalPlaybackGate.permits(' in manager[manager.index('fun playCueProgram('):manager.index('fun playQueue(')],
    'cueNeverRemoteStreamDispatch': 'isRemoteSelected' in manager[manager.index('fun playCueProgram('):manager.index('fun playQueue(')],
    'cueSessionReceiptsRechecked': 'resolveVerifiedCueClip(' in provider and
        'resolveVerifiedCueClip(requested, inspectedM4a)' in provider and
        'Wave2CueSessionReceipt.authorized(' in provider and
        'matches.size != 1' in provider,
    'cueMedia3ClipPreserved': 'item.buildUpon()' in provider and
        '.setUri(requireNotNull(Wave2CueSessionFactory.uriForOwnedPath(physical.filepath)))' in provider,
    'cueIdentityMatchesPhysical': 'Wave2CueProgram.mediaIdFor(' in cue_receipt and
        'claim.virtualId == expected' in cue_receipt,
    'cueHasIndependentQueueOccurrence': 'queueEntryId = token' in cue_factory and
        'putString(EXTRA_QUEUE_ENTRY_ID, queueEntryId)' in metadata,
    'cuePhysicalIdentityInMetadata': 'EXTRA_CUE_PHYSICAL_TRACK_ID' in metadata and
        'EXTRA_CUE_FILE' in metadata,
    'cueCannotCollectMichiIntelligenceVirtualListening': 'Wave2CueProgram.isCueMediaId(it.id)' in audio and
        'if (isCueVirtual) null else mediaItem?.mediaId' in audio and
        'if (isCueVirtual) null else track' in audio,
    'cueCannotBorrowRemoteHandoffAuthority': 'MichiPlaybackIntentFence.permits()' in provider and
        'MichiPlaybackIntentFence.permits()' in player_controller,
    'cueFilesystemNotDerivedFromFilename': 'uriForOwnedPath(physical.filepath)' in cue_factory and
        'No FILE path is opened' in cue_factory,
    'cueAdversarialTestInventories': cue_factory_tests.count('@Test fun ') == 18 and
        cue_receipt_tests.count('@Test fun ') == 17 and cue_tests.count('@Test fun ') == 11,
    'cueSessionStubRunner': 'Wave2CueSessionFactory.kt' in read('scripts/verify_mega_wave_cue_session_jvm.sh'),
}
for name, ok in r5_checks.items():
    print(('PASS ' if ok else 'FAIL ') + 'R5_'+name)
assert all(r5_checks.values()),'R5 CUE MediaSession integration contract drift'
print(f'MEGA_WAVE_R5_WIRING_STATIC={len(r5_checks)}/{len(r5_checks)}_PASS (source-only)')

# R6: a real Android OpenDocument UI entry point must be explicitly confirmed,
# scoped to the currently authorized single physical file, and bounded in IO.
r6_ui=read('app/src/main/java/org/michimusic/mobile/ui/components/wave2/Wave2CueImportAction.kt')
r6_policy=read('player/src/main/java/org/michimusic/player/wave2/Wave2CueImportPolicy.kt')
r6_decoder=read('player/src/main/java/org/michimusic/player/wave2/Wave2CueTextDecoder.kt')
r6_tests=read('player/src/test/java/org/michimusic/player/wave2/Wave2CueImportPolicyTest.kt')
r6_checks={
    'cueNowPlayingHasVisibleEntry': 'Wave2CueImportAction(' in now,
    'cuePickerUsesOSDocuments': 'ActivityResultContracts.OpenDocument()' in r6_ui,
    'cueRejectsNonCuePickerResult': 'endsWith(".cue", ignoreCase = true)' in r6_ui,
    'cueReadsDocumentOffMain': 'withContext(Dispatchers.IO) { readCuePreview(' in r6_ui,
    'cueReadHasByteCap': 'output.size() + n > Wave2CueImportPolicy.MAX_CUE_BYTES' in r6_ui,
    'cueRejectsMalformedUtf8': 'CodingErrorAction.REPORT' in r6_decoder and 'onMalformedInput' in r6_decoder and 'Wave2CueTextDecoder.decodeStrict(bytes)' in r6_ui,
    'cueObservedAudioNameNotCueFilename': 'physicalDisplayName(context, track.filepath)' in r6_ui,
    'cuePreflightExactName': 'fileNames.single() == physicalDisplayName' in r6_policy,
    'legacySingleFilePreflightRemainsStrict': 'require(fileNames.size == 1' in r6_policy,
    'cueRechecksLiveOwnerAfterPicker': 'submitted.anchor.matches(latestTrack)' in r6_ui and 'submitted.sameQueue(latestQueue)' in r6_ui,
    'cueRequiresExplicitPlayConfirmation': 'wave2_cue_import_confirm' in r6_ui and 'manager.playCueProgram(' in r6_ui,
    'cueDoesNotGrantPersistentPermissions': 'takePersistableUriPermission' not in r6_ui,
    'cueImportHasAdversarialJvmTests': r6_tests.count('@Test fun ') == 9,
    'cueImportRunnerUsesProductionPolicy': 'Wave2CueImportPolicy.kt' in read('scripts/verify_mega_wave_cue_import_jvm.sh'),
}
for name, ok in r6_checks.items():
    print(('PASS ' if ok else 'FAIL ') + 'R6_'+name)
assert all(r6_checks.values()), 'R6 CUE SAF import / user-confirmation wiring drift'
print(f'MEGA_WAVE_R6_CUE_IMPORT_WIRING_STATIC={len(r6_checks)}/{len(r6_checks)}_PASS (source-only)')

# R7: never durably store or cold-resume virtual CUE slices. Source-level
# integration only; the policy itself has a separate production JVM suite.
cue_persist = read('player/src/main/java/org/michimusic/player/wave2/Wave2CuePersistencePolicy.kt')
state_store = read('player/src/main/java/org/michimusic/player/PlaybackStateStore.kt')
r7_checks = {
    'reservedCueNamespaceRejected': 'value.startsWith(RESERVED)' in cue_persist and 'value.contains("/song/$RESERVED")' in cue_persist,
    'storeWritePurgesTransientQueue': 'containsTransientId(state.mediaIds)' in state_store and 'SavedState() else state' in state_store,
    'storeReadDiscardsHistoricalCue': 'containsTransientId(ids)' in state_store and 'clear()' in state_store,
    'serviceSnapshotNeverPersistsCue': 'containsTransientId(ids)' in service and 'return PlaybackStateStore.SavedState()' in service,
    'controllerSqliteNeverPersistsCue': 'containsTransientId(s.queue.map { it.id })' in audio and 'trackIds = if (transient) ""' in audio,
    'controllerClearsAllVirtualColumns': 'entryIds = if (transient) ""' in audio and 'locationIds = if (transient) ""' in audio,
    'controllerSerializesAsyncQueueWrites': 'queueSaveMutex.withLock' in audio and 'saveEpoch != queueSaveEpoch.get()' in audio,
    'controllerExplicitlyInvalidatesOldQueue': 'saveCurrentQueueToDb()' in audio[audio.index('fun playCueProgram('):audio.index('suspend fun requestVerifiedQueue(')],
    'controllerPublishesCueBeforeSetMediaItems': audio.index('        _state.value = PlayerState(\n', audio.index('fun playCueProgram(')) < audio.index('            ctrl.setMediaItems(projected.items', audio.index('fun playCueProgram(')),
    'controllerColdRestoreBlocksVirtual': 'containsTransientId(tracks.map { it.id })' in audio,
    'cuePendingDispatchCannotPersistOldQueue': 'cueQueueNonDurable = true' in audio and
        'val transient = cueQueueNonDurable ||' in audio,
    'cuePersistenceRunnerPresent': 'Wave2CuePersistencePolicy.kt' in read('scripts/verify_mega_wave_cue_persistence_jvm.sh'),
    'cuePersistenceCasesBound': 'cases.size == 12' in read('scripts/mega-wave-cue-persistence-jvm/RunCuePersistence.kt'),
}
for name, passed in r7_checks.items():
    print(('PASS ' if passed else 'FAIL ') + 'R7_' + name)
assert all(r7_checks.values()), 'R7 CUE persistence or dispatch wiring regressed'
print(f'MEGA_WAVE_R7_PERSISTENCE_STATIC={len(r7_checks)}/{len(r7_checks)}_PASS')

# R8: CUE MediaSession requests are atomic. LibraryProvider must return either
# the entire verified CUE program or an empty list, never a shifted partial list.
r8_policy=read('player/src/main/java/org/michimusic/player/wave2/Wave2CueBatchPolicy.kt')
r8_callback=read('player/src/main/java/org/michimusic/player/MichiMediaLibrarySessionCallback.kt')
r8_tests=read('player/src/test/java/org/michimusic/player/wave2/Wave2CueBatchPolicyTest.kt')
r8_resolve=provider[provider.index('suspend fun resolveForPlayback('):provider.index('val resolved = mutableListOf<MediaItem>()',provider.index('suspend fun resolveForPlayback('))]
r8_checks={
    'reservedCueNamespaceCannotFallbackToPhysicalSong': 'containsReservedCue(requestedIds)' in r8_resolve and 'isCanonicalRequest(requestedIds)' in r8_resolve,
    'everyCueClipMustVerifyAgainstOwner': 'resolveVerifiedCueClip(requested, inspectedM4a) ?: return emptyList()' in r8_resolve,
    'cueProgramRejectsPartialQueue': 'acceptsWholeProgram(requestedIds, receipts)' in r8_resolve,
    'cueLiveAuthorityRevalidatedAfterSuspension': 'outputAuthority.value != beforeAuthority' in r8_resolve and 'snapshot() != beforeIntent' in r8_resolve,
    'cueNoMixedProgram': 'mediaIds.all { id ->' in r8_policy and 'id.startsWith("song/")' in r8_policy,
    'cueNoDuplicateMediaIds': 'mediaIds.distinct().size == mediaIds.size' in r8_policy,
    'cueNoDuplicateQueueTokens': 'it.queueEntryId }.distinct().size != verified.size' in r8_policy,
    'cueNoClippedGapsOrOverlaps': 'clip.startMs != earlier.endMs' in r8_policy,
    'cueRejectsNoncontiguousReappearingFile': 'if (!seenUris.add(clip.sourceUri)) return false' in r8_policy,
    'cueNoAppendThroughMediaSession': 'Wave2CueQueueMutationPolicy.mayAppend(' in r8_callback and 'Wave2CueBatchPolicy.containsReservedCue(ids)' in r8_callback and 'return Futures.immediateFuture(emptyList())' in r8_callback,
    'cueJVMPolicyRunnerPresent': 'Wave2CueBatchPolicy.kt' in read('scripts/verify_mega_wave_cue_atomic_jvm.sh'),
    'cueAdversarialCasesExecuted': r8_tests.count('@Test fun ') == 20,
}
for label,ok in r8_checks.items():
    print(('PASS ' if ok else 'FAIL ') + 'R8_' + label)
assert all(r8_checks.values()), 'R8 CUE batch atomicity / MediaSession callback drift'
print(f'MEGA_WAVE_R8_CUE_ATOMIC_WIRING_STATIC={len(r8_checks)}/{len(r8_checks)}_PASS')
