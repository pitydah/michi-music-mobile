/*
 * Generates a source-pinned adaptation of Media3 1.9.0 DefaultAudioSink.
 * The upstream source is Apache-2.0; its license header is retained verbatim.
 * No reflection, source downloads at runtime, or replacement of the stock FQN.
 */
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.zip.ZipFile;

public final class GenerateWave2PrecisionSink {
    private static final String UPSTREAM_BLOB = "74c9298bbe5f1ecada1d8e1fced38575fe43c19f";
    private static final String ENTRY = "androidx/media3/exoplayer/audio/DefaultAudioSink.java";
    private static final String PACKAGE_DIR = "androidx/media3/exoplayer/audio/";
    private static final String FACTORY_DIR = "org/michimusic/player/wave2/";
    private static final String CLASS = "Wave2PrecisionAudioSink";

    private static String once(String text, String before, String after) {
        int i = text.indexOf(before);
        if (i < 0 || text.indexOf(before, i + before.length()) >= 0)
            throw new IllegalStateException("Media3 source anchor missing or repeated: " + before);
        return text.substring(0, i) + after + text.substring(i + before.length());
    }
    private static int anchor(String text, String value) {
        int i = text.indexOf(value);
        if (i < 0 || text.indexOf(value, i + value.length()) >= 0)
            throw new IllegalStateException("Media3 source anchor missing or repeated: " + value);
        return i;
    }
    static String gitBlobSha1(byte[] bytes) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        md.update(("blob " + bytes.length + "\0").getBytes(StandardCharsets.US_ASCII));
        return HexFormat.of().formatHex(md.digest(bytes));
    }
    static String transform(String source) {
        // Remove only legacy nested provider interfaces and Builder: they refer to
        // stock DefaultAudioSink's nested types in AudioTrackAudioOutputProvider.
        // Preserve all timeline, gapless, buffer, clock and output lifecycle code.
        String declaration = "public final class DefaultAudioSink implements AudioSink {";
        int classStart = anchor(source, declaration);
        int constants = anchor(source, "  /**\n   * If an attempt to instantiate an AudioOutput");
        int legacyChain = anchor(source, "  /**\n   * @deprecated Use {@link androidx.media3.common.audio.AudioProcessorChain}.");
        int playbackConstants = anchor(source, "  /** The default playback speed. */");
        if (!(classStart < constants && constants < legacyChain && legacyChain < playbackConstants))
            throw new IllegalStateException("Unexpected upstream declaration ordering");
        String builder = """
          /** Michi adaptation: only the modern provider and one processor array. */
          public static final class Builder {
            private final Context context;
            private final AudioOutputProvider audioOutputProvider;
            private final androidx.media3.common.audio.AudioProcessorChain audioProcessorChain;
            private final AudioProcessor[] precisionProcessors;
            private final boolean enableFloatOutput = true;
            private final boolean enableAudioOutputPlaybackParameters = false;
            @Nullable private final AudioOffloadListener audioOffloadListener = null;
            private boolean buildCalled;
            public Builder(Context context, AudioOutputProvider provider, AudioProcessor[] processors) {
              this.context = checkNotNull(context);
              this.audioOutputProvider = checkNotNull(provider);
              this.precisionProcessors = checkNotNull(processors).clone();
              this.audioProcessorChain = new DefaultAudioSink.DefaultAudioProcessorChain();
              for (AudioProcessor processor : precisionProcessors) checkNotNull(processor);
            }
            public Wave2PrecisionAudioSink build() {
              checkState(!buildCalled);
              buildCalled = true;
              return new Wave2PrecisionAudioSink(this);
            }
          }

        """;
        String s = source.substring(0, classStart) + "public final class " + CLASS + " implements AudioSink, org.michimusic.player.wave2.Wave2RendererStreamEpoch.SinkPort, org.michimusic.player.wave2.Wave2PrecisionCodecAudioRenderer.RawEndSinkPort {\n\n"
            + source.substring(constants, legacyChain) + builder + source.substring(playbackConstants);
        s = once(s, "private static final String TAG = \"DefaultAudioSink\";", "private static final String TAG = \"Wave2PrecisionAudioSink\";");
        s = once(s, "private DefaultAudioSink(Builder builder)", "private Wave2PrecisionAudioSink(Builder builder)");
        s = once(s, "  private final ImmutableList<AudioProcessor> availableAudioProcessors;",
            "  private final ImmutableList<AudioProcessor> availableAudioProcessors;\n  private final ImmutableList<AudioProcessor> precisionProcessors;"
            + "\n  private org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch wave2TrimSuccessor, wave2SeekEpoch, wave2ProcessingEpoch;"
            + "\n  private org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch wave2ExclusiveTrimEpoch;"
            + "\n  private org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch wave2RawDrainEpoch;"
            + "\n  private boolean wave2RawDrainSealed;"
            + "\n  @Override public void drainExhaustedRawSource(org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch epoch) throws WriteException {"
            + "\n    if (!(audioOutput instanceof org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput)) return;"
            + "\n    org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput usb = (org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput) audioOutput;"
            + "\n    if (!usb.usesHostOperationalClock() || !playing || stoppedAudioOutput || handledEndOfStream) return;"
            + "\n    if (wave2RawDrainEpoch != null && wave2RawDrainEpoch != epoch) throwUsbTerminalWriteError();"
            + "\n    if (epoch == null || epoch != wave2ProcessingEpoch || configuration == null || !configuration.isPcm() || !configuration.tier2NativePcm || pendingConfiguration != null || wave2TrimSuccessor != null || afterDrainParameters != null || inputBuffer != null || configuration.inputFormat.encoderDelay != 0 || configuration.inputFormat.encoderPadding != 0) return;"
            + "\n    checkUsbTerminalOutput();"
            + "\n    if (wave2RawDrainSealed) return;"
            + "\n    wave2RawDrainEpoch = epoch; trimmingAudioProcessor.markFinalTrackEnd();"
            + "\n    if (drainToEndOfStream()) { if (!usb.sealExhaustedRawSource(getWrittenFrames())) throwUsbTerminalWriteError(); wave2RawDrainSealed = true; }"
            + "\n  }"
            + "\n  private final org.michimusic.player.wave2.Wave2DecodedPcmProbe decodedPcmProbe = new org.michimusic.player.wave2.Wave2DecodedPcmProbe();"
            + "\n  @Override public void onRendererInputSourceSignature(String signature) { decodedPcmProbe.onInputSourceSignature(signature); }"
            + "\n  @Override public void onRendererOutputSourceSignature(org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch epoch, String signature) { if (audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) ((org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) audioOutputProvider).onRendererOutputSourceSignature(epoch == wave2ProcessingEpoch ? epoch : null, signature); }"
            + "\n  @Override public void onRendererPcmEpoch(org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch epoch) { decodedPcmProbe.setStreamEpoch(epoch); }"
            + "\n  @Override public void onRendererProcessingPeriod(org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch epoch) { wave2ProcessingEpoch = epoch; if (audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) ((org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) audioOutputProvider).onProcessedRendererEpoch(epoch); if (wave2SeekEpoch != epoch) wave2SeekEpoch = null; for (AudioProcessor processor : precisionProcessors) if (processor instanceof org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) ((org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) processor).setRendererProcessingPeriod(epoch == null || !epoch.content ? null : epoch.periodId, epoch == null || !epoch.content ? null : epoch.gainKey); }"
            + "\n  @Override public void onRendererPositionReset(org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch epoch) { wave2SeekEpoch = epoch; }"
            + "\n  @Override public void onRendererSourceBoundary(org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch predecessor, org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch successor, boolean latestUnambiguous) { decodedPcmProbe.invalidate(); wave2SeekEpoch = null; wave2TrimSuccessor = null; if (configuration != null && configuration.isPcm() && !configuration.tier2NativePcm) { wave2TrimSuccessor = successor; Format current = configuration.inputFormat; boolean sameTrim = successor != null && successor.atPeriodStart && successor.encoderDelay == current.encoderDelay && successor.encoderPadding == current.encoderPadding; trimmingAudioProcessor.markSourceBoundary(sameTrim); for (AudioProcessor processor : precisionProcessors) { if (processor instanceof org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) ((org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) processor).markRendererSourceBoundary(latestUnambiguous && successor != null && successor.atPeriodStart && successor.encoderDelay >= 0 && successor.encoderPadding >= 0 && successor.sampleRate == current.sampleRate && successor.channelCount == current.channelCount, predecessor == null ? null : predecessor.periodId, successor == null ? null : successor.periodId); if (processor instanceof org.michimusic.player.Wave2PostDspPcmObserver) ((org.michimusic.player.Wave2PostDspPcmObserver) processor).suppressRendererBoundaryEvidence(); } } }"
            + "\n  public boolean armDecodedPcmProbe(org.michimusic.player.wave2.Wave2DecodedPcmProbe.Ticket ticket) {\n"
            + "    if (configuration == null || !configuration.isPcm() || pendingConfiguration != null || wave2TrimSuccessor != null || tier2NativePcmRequired() || !playing) { ticket.cancel(); return false; }\n"
            + "    Format f = configuration.inputFormat;\n"
            + "    return decodedPcmProbe.arm(ticket, configuration, f.sampleRate, f.channelCount, f.pcmEncoding, f.encoderDelay, f.encoderPadding);\n  }"
            );
        s = once(s, "  public void flush() {", "  public void flush() {\n    wave2TrimSuccessor = null; wave2SeekEpoch = null; wave2ProcessingEpoch = null; wave2ExclusiveTrimEpoch = null; wave2RawDrainEpoch = null; wave2RawDrainSealed = false;\n    decodedPcmProbe.invalidate();\n    trimmingAudioProcessor.discardForDiscontinuity();\n    for (AudioProcessor processor : precisionProcessors) { if (processor instanceof org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) { org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor bus = (org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) processor; bus.discardRendererSourceBoundary(); bus.commitRendererGainSource(null, null); } if (processor instanceof org.michimusic.player.Wave2PostDspPcmObserver) ((org.michimusic.player.Wave2PostDspPcmObserver) processor).discardRendererCarry(); }");
        s = once(s, "  public void reset() {", "  public void reset() {\n    decodedPcmProbe.invalidate();");
        s = once(s, "  public void pause() {", "  public void pause() {\n    decodedPcmProbe.invalidate();");
        s = once(s, "  public void release() {", "  public void release() {\n    decodedPcmProbe.invalidate();");
        s = once(s, "ImmutableList.of(trimmingAudioProcessor, channelMappingAudioProcessor);",
            "ImmutableList.of(trimmingAudioProcessor, channelMappingAudioProcessor, new org.michimusic.player.wave2.Wave2PrecisionPcmNormalizer());\n    precisionProcessors = ImmutableList.copyOf(builder.precisionProcessors);");
        s = once(s, "    checkArgument(inputBuffer == null || buffer == inputBuffer);",
            "    checkArgument(inputBuffer == null || buffer == inputBuffer);\n"
            + "    if (wave2RawDrainEpoch != null && buffer.hasRemaining() && audioOutput instanceof org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput) throwUsbTerminalWriteError();");
        // USBFS must not inherit AudioTrack's recoverable stall/drop policy.
        // The source is pinned and each anchor must occur exactly once.
        s = once(s, "    if (audioOutput.isStalled()) {\n      Log.w(TAG, \"Resetting stalled audio output\");",
            "    if (audioOutput.isStalled()) {\n      if (audioOutput instanceof org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput) { throwUsbTerminalWriteError(); }\n      Log.w(TAG, \"Resetting stalled audio output\");");
        s = once(s, "    } catch (AudioOutput.WriteException e) {\n      // Treat a write error",
            "    } catch (AudioOutput.WriteException e) {\n      if (audioOutput instanceof org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput) { throwUsbTerminalWriteError(); }\n      // Treat a write error");
        s = once(s, "  public void playToEndOfStream() throws WriteException {",
            "  public void playToEndOfStream() throws WriteException {\n    checkUsbTerminalOutput();");
        s = once(s, "      playPendingData();\n      handledEndOfStream = true;",
            "      if (!stoppedAudioOutput && audioOutput instanceof org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput) ((org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput) audioOutput).markNaturalEndFromPrecisionSink();\n      playPendingData();\n      checkUsbTerminalOutput();\n      handledEndOfStream = true;");
        s = once(s, "  private boolean hasAudioOutputPendingData(long writtenFrames) {",
            "  private void throwUsbTerminalWriteError() throws WriteException {\n"
            + "    WriteException error = new WriteException(-1, configuration.inputFormat, false);\n"
            + "    if (listener != null) listener.onAudioSinkError(error);\n    throw error;\n  }\n"
            + "  private void checkUsbTerminalOutput() throws WriteException {\n"
            + "    if (audioOutput instanceof org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput && audioOutput.isStalled()) throwUsbTerminalWriteError();\n  }\n"
            + "  private boolean hasAudioOutputPendingData(long writtenFrames) {\n"
            + "    if (audioOutput instanceof org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput) {\n"
            + "      org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput usb = (org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput) audioOutput;\n"
            + "      if (usb.usesHostOperationalClock()) { boolean pending = usb.hasOperationalPendingFrames(writtenFrames); return pending || (wave2RawDrainEpoch != null && !wave2RawDrainSealed && !stoppedAudioOutput && !handledEndOfStream); }\n    }");
        // Exactly one trim owner. Mark terminal EOS separately from internal drains.
        s = once(s, "private final TrimmingAudioProcessor trimmingAudioProcessor;",
            "private final org.michimusic.player.wave2.Wave2NativeGaplessTrimmer trimmingAudioProcessor;");
        s = once(s, "trimmingAudioProcessor = new TrimmingAudioProcessor();",
            "trimmingAudioProcessor = new org.michimusic.player.wave2.Wave2NativeGaplessTrimmer();");
        s = once(s, "    if (!handledEndOfStream && isAudioOutputInitialized() && drainToEndOfStream()) {",
            "    if (!handledEndOfStream && isAudioOutputInitialized() && configuration.isPcm()) {\n"
            + "      requireNoRendererSrcCarry(); trimmingAudioProcessor.markFinalTrackEnd();\n    }\n"
            + "    if (!handledEndOfStream && isAudioOutputInitialized() && drainToEndOfStream()) {");
        // Parameter drains retain the padding window; source transitions and
        // destructive flushes must not inherit it. The next checkpoint begins at
        // the first retained frame, not the timestamp of the next input buffer.
        s = once(s, "      if (afterDrainParameters != null) {\n        if (!drainToEndOfStream()) {",
            "      if (afterDrainParameters != null) {\n        requireNoRendererSrcCarry(); trimmingAudioProcessor.markParameterDrain();\n        if (!drainToEndOfStream()) {");
        s = once(s, "      if (startMediaTimeUsNeedsSync) {\n        if (!drainToEndOfStream()) {",
            "      if (startMediaTimeUsNeedsSync || wave2TrimSuccessor != null) {\n        trimmingAudioProcessor.markTimestampResyncDrain();\n"
            + "        boolean wave2SourceBoundary = wave2TrimSuccessor != null;\n        boolean wave2Carry = armRendererSrcBoundary(null);\n        if (!drainToEndOfStream()) {");
        s = once(s, "      inputBuffer = buffer;",
            "      if (configuration.tier2NativePcm && audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider && (configuration.inputFormat.encoderDelay != 0 || configuration.inputFormat.encoderPadding != 0)) {\n"
            + "        org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch epoch = wave2ProcessingEpoch;\n"
            + "        if (wave2ExclusiveTrimEpoch == null) {\n"
            + "          if (epoch == null || (!epoch.atPeriodStart && wave2SeekEpoch != epoch) || !trimmingAudioProcessor.applyConfirmedSeekPosition(epoch.atPeriodStart, configuration.inputFormat.encoderDelay, configuration.inputFormat.encoderPadding)) throw new IllegalStateException(\"USB trim start position not confirmed\");\n"
            + "          wave2ExclusiveTrimEpoch = epoch;\n"
            + "        } else if (wave2ExclusiveTrimEpoch != epoch) throw new IllegalStateException(\"USB trim occurrence changed\");\n"
            + "      }\n      if (wave2SeekEpoch != null) {\n"
            + "        org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch seek = wave2SeekEpoch; wave2SeekEpoch = null;\n"
            + "        if (seek == wave2ProcessingEpoch && configuration.isPcm() && !configuration.tier2NativePcm && configuration.unmappedPcm) {\n"
            + "          Format f = configuration.inputFormat;\n"
            + "          if (seek.encoderDelay == f.encoderDelay && seek.encoderPadding == f.encoderPadding && seek.sampleRate == f.sampleRate && seek.channelCount == f.channelCount && (f.encoderDelay != 0 || f.encoderPadding != 0)) {\n"
            + "            if (!trimmingAudioProcessor.applyConfirmedSeekPosition(seek.atPeriodStart, f.encoderDelay, f.encoderPadding)) throw new IllegalStateException(\"PCM seek trim contract changed\");\n"
            + "          }\n        }\n      }\n      inputBuffer = buffer;");
        s = once(s, "        long adjustmentUs = presentationTimeUs - expectedPresentationTimeUs;",
            "        long adjustmentUs = presentationTimeUs - ((wave2Carry || wave2SourceBoundary) ? startMediaTimeUs + configuration.inputFramesToDurationUs(getSubmittedFrames() - trimmingAudioProcessor.getTrimmedFrameCount()) : expectedPresentationTimeUs);");
        s = once(s, "    if (pendingConfiguration != null) {\n      if (!drainToEndOfStream()) {",
            "    if (pendingConfiguration != null) {\n      boolean wave2Carry = armRendererSrcBoundary(pendingConfiguration);\n      if (!drainToEndOfStream()) {");
        s = once(s, "      // Re-apply playback parameters.\n      applyAudioProcessorPlaybackParametersAndSkipSilence(presentationTimeUs);",
            "      // A qualified boundary already drained the old pipeline. Rebase once; a second\n"
            + "      // timestamp-only drain here would finalize the carried sinc run.\n"
            + "      long wave2Adjustment = 0;\n"
            + "      if (wave2Carry) {\n"
            + "        long expected = startMediaTimeUs + configuration.inputFramesToDurationUs(getSubmittedFrames() - trimmingAudioProcessor.getTrimmedFrameCount());\n"
            + "        wave2Adjustment = presentationTimeUs - expected;\n"
            + "        startMediaTimeUs += wave2Adjustment; startMediaTimeUsNeedsSync = false;\n      }\n"
            + "      applyAudioProcessorPlaybackParametersAndSkipSilence(presentationTimeUs);\n"
            + "      if (wave2Carry && wave2Adjustment != 0 && listener != null) listener.onPositionDiscontinuity();");
        s = once(s, "  private void applyAudioProcessorPlaybackParametersAndSkipSilence(long presentationTimeUs) {",
            "  private void requireNoRendererSrcCarry() {\n"
            + "    for (AudioProcessor processor : precisionProcessors) if (processor instanceof org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) ((org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) processor).requireNoRendererCarry();\n  }\n\n"
            + "  private boolean armRendererSrcBoundary(Configuration next) {\n"
            + "    boolean eligible = configuration != null && configuration.isPcm() && configuration.unmappedPcm && !configuration.tier2NativePcm && inputBuffer == null && (startMediaTimeUsNeedsSync || wave2TrimSuccessor != null) && !startMediaTimeUsNeedsInit && isAudioOutputInitialized() && afterDrainParameters == null && !skipSilenceEnabled && PlaybackParameters.DEFAULT.equals(playbackParameters);\n"
            + "    if (next != null) eligible = eligible && next.isPcm() && next.unmappedPcm && next.canReuseAudioOutput(configuration) && next.inputFormat.pcmEncoding == configuration.inputFormat.pcmEncoding && next.inputFormat.sampleRate == configuration.inputFormat.sampleRate && next.inputFormat.channelCount == configuration.inputFormat.channelCount && next.inputPcmFrameSize == configuration.inputPcmFrameSize && next.outputPcmFrameSize == configuration.outputPcmFrameSize;\n"
            + "    Format candidate = next == null ? (configuration == null ? null : configuration.inputFormat) : next.inputFormat;\n"
            + "    org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch successor = wave2TrimSuccessor;\n"
            + "    eligible = eligible && candidate != null && successor != null && successor.atPeriodStart && successor.encoderDelay == candidate.encoderDelay && successor.encoderPadding == candidate.encoderPadding && successor.sampleRate == candidate.sampleRate && successor.channelCount == candidate.channelCount;\n"
            + "    boolean armed = false;\n"
            + "    for (AudioProcessor processor : precisionProcessors) if (processor instanceof org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) {\n"
            + "      org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor bus = (org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) processor;\n"
            + "      if (!eligible) bus.requireNoRendererCarry(); else armed = bus.armRendererTimestampContinuity();\n    }\n"
            + "    return armed;\n  }\n\n"
            + "  private long rendererSrcCheckpointDelayUs() {\n"
            + "    long delay = 0; long mixed = 0;\n"
            + "    for (AudioProcessor processor : precisionProcessors) if (processor instanceof org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) {\n"
            + "      org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor bus = (org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) processor;\n"
            + "      delay = bus.rendererCarryDeferredUs(); mixed = bus.rendererCarryMixedFrames();\n    }\n"
            + "    if (mixed > 0) for (AudioProcessor processor : precisionProcessors) if (processor instanceof org.michimusic.player.Wave2PostDspPcmObserver) ((org.michimusic.player.Wave2PostDspPcmObserver) processor).prepareRendererCarryAfterFlush(mixed);\n"
            + "    wave2TrimSuccessor = null;\n    return delay;\n  }\n\n  private void applyAudioProcessorPlaybackParametersAndSkipSilence(long presentationTimeUs) {");
        s = once(s, "/* mediaTimeUs= */ max(0, presentationTimeUs),",
            "/* mediaTimeUs= */ max(0, max(0, presentationTimeUs) - configuration.inputFramesToDurationUs(trimmingAudioProcessor.getRetainedParameterFrames()) - rendererSrcCheckpointDelayUs()),");
        s = once(s, "      inputBuffer = buffer;", "      if (configuration.isPcm() && !configuration.tier2NativePcm) for (AudioProcessor processor : precisionProcessors) { if (processor instanceof org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) ((org.michimusic.player.wave2.Wave2LocalFloatDspAudioProcessor) processor).commitRendererGainSource(wave2ProcessingEpoch == null ? null : wave2ProcessingEpoch.periodId, wave2ProcessingEpoch == null ? null : wave2ProcessingEpoch.gainKey); }\n      inputBuffer = buffer;");
        // Replace using anchors rather than indentation-dependent text blocks.
        int pipelineStart = anchor(s, "      pipelineProcessors.addAll(availableAudioProcessors);");
        int pipelineEnd = anchor(s, "      audioProcessingPipeline = new AudioProcessingPipeline(pipelineProcessors.build());");
        String expected = "      pipelineProcessors.addAll(availableAudioProcessors);\n"
            + "      if (shouldUseFloatOutput(inputFormat.pcmEncoding)) {\n"
            + "        pipelineProcessors.add(toFloatPcmAudioProcessor);\n"
            + "      } else {\n"
            + "        pipelineProcessors.add(toInt16PcmAudioProcessor);\n"
            + "        pipelineProcessors.add(audioProcessorChain.getAudioProcessors());\n"
            + "      }\n";
        if (!s.substring(pipelineStart, pipelineEnd).equals(expected)) throw new IllegalStateException("Pipeline layout changed");
        s = s.substring(0, pipelineStart) + "      if (tier2NativePcm && audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) {\n"
            + "        pipelineProcessors.add(trimmingAudioProcessor); // single byte-exact trim owner; no mapping, normalizer, ramp or DSP\n"
            + "      } else pipelineProcessors.addAll(availableAudioProcessors);\n"
            + "      // Native decoder bytes -> trim -> channel mapping -> lossless normalization -> DSP.\n"
            + "      // Tier2 is a separately authorized, immutable native integer path.\n"
            + "      if (!tier2NativePcm) {\n"
            + "        pipelineProcessors.addAll(precisionProcessors);\n"
            + "        if (!shouldUseFloatOutput(inputFormat.pcmEncoding)) {\n"
            + "          pipelineProcessors.add(audioProcessorChain.getAudioProcessors());\n"
            + "        }\n      }\n" + s.substring(pipelineEnd);
        // Media3 1.9.0 #3338: release callbacks are not a reliable global counter.
        // Restore bounded retries (200 ms/50 ms upstream constants) independently of
        // release notifications. Ownership is still enforced by the provider and
        // controller's exact release/registry proof; retry expiry never grants it.
        s = once(s, "  private static final AtomicInteger pendingReleaseCount = new AtomicInteger();\n", "");
        s = once(s, "      pendingReleaseCount.incrementAndGet();\n", "");
        s = once(s, "      pendingReleaseCount.getAndDecrement();\n", "");
        s = once(s, "  private static boolean hasPendingAudioOutputReleases() {\n    return pendingReleaseCount.get() > 0;\n  }\n", "");
        s = once(s, "throwDeadlineMs == C.TIME_UNSET && !hasPendingAudioOutputReleases()", "throwDeadlineMs == C.TIME_UNSET");
        s = once(s, "      if (hasPendingAudioOutputReleases()) {\n        // Wait until other outputs are released before retrying.\n        return true;\n      }\n", "");
        if (s.contains("pendingReleaseCount") || s.contains("hasPendingAudioOutputReleases()"))
            throw new IllegalStateException("Unrecognized release retry reference");
        // The PCM drain sentinel is not a PCM timestamp or an encoded access unit.
        s = once(s, "          audioOutput.write(outputBuffer, inputBufferAccessUnitCount, avSyncPresentationTimeUs);",
            "          audioOutput instanceof org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput\n"
            + "              ? ((org.michimusic.player.wave2.Wave2UsbMedia3AudioOutput) audioOutput).writePcmFromPrecisionSink(outputBuffer)\n"
            + "              : audioOutput.write(outputBuffer, inputBufferAccessUnitCount, avSyncPresentationTimeUs);");
        // Stock recovery flush returns true even for unconsumed input. Never use
        // that shortcut on USB: a terminal stall is an error, not consumed PCM.
        s = once(s, "    if (audioOutput.isStalled()) {",
            "    if (audioOutput.isStalled()) {\n"
            + "      if (audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) throw new WriteException(-1, configuration.inputFormat, false);");
        // DSP must not be silently bypassed by encoded passthrough or offload.
        s = once(s, "  public @SinkFormatSupport int getFormatSupport(Format format) {",
            "  public @SinkFormatSupport int getFormatSupport(Format format) {\n"
            + "    if (!MimeTypes.AUDIO_RAW.equals(format.sampleMimeType)\n"
            + "        || org.michimusic.player.wave2.Wave2PrecisionPcmNormalizer.normalizedEncoding(format.pcmEncoding) == C.ENCODING_INVALID)\n"
            + "      return SINK_FORMAT_UNSUPPORTED;");
        int offloadStart = anchor(s, "  public AudioOffloadSupport getFormatOffloadSupport(Format format) {");
        int offloadEnd = anchor(s, "  @Override\n  public long getCurrentPositionUs(boolean sourceEnded) {");
        s = s.substring(0, offloadStart) + "  public AudioOffloadSupport getFormatOffloadSupport(Format format) {\n"
            + "    return AudioOffloadSupport.DEFAULT_UNSUPPORTED;\n  }\n\n" + s.substring(offloadEnd);
        s = once(s, "    this.offloadMode = offloadMode;",
            "    this.offloadMode = OFFLOAD_MODE_DISABLED;");
        s = once(s, "    maybeAddAudioOutputProviderListener();\n\n    if (MimeTypes.AUDIO_RAW.equals(inputFormat.sampleMimeType)) {",
            "    decodedPcmProbe.invalidate();\n"
            + "    requireNoRendererSrcCarry();\n"
            + "    if (!MimeTypes.AUDIO_RAW.equals(inputFormat.sampleMimeType) || tunneling)\n"
            + "      throw new ConfigurationException(\"Precision sink requires decoded PCM without tunneling\", inputFormat);\n"
            + "    maybeAddAudioOutputProviderListener();\n\n    if (MimeTypes.AUDIO_RAW.equals(inputFormat.sampleMimeType)) {");
        // Pin the pipeline contract to each Configuration, including retries and reconfiguration.
        // The provider remains the independent owner of actual renderer authorization.
        s = once(s, "    AudioProcessingPipeline audioProcessingPipeline;\n    int inputPcmFrameSize;",
            "    final boolean tier2NativePcm = tier2NativePcmRequired();\n"
            + "    if (audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider\n"
            + "        && ((org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) audioOutputProvider).requiresNativeIntegerPipeline()\n"
            + "        && !((org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) audioOutputProvider).validateCommittedDecoderPcm(\n"
            + "            inputFormat.pcmEncoding, inputFormat.sampleRate, inputFormat.channelCount, inputFormat.encoderDelay, inputFormat.encoderPadding, outputChannels))\n"
            + "      throw new ConfigurationException(\"USB decoder PCM differs from admitted contract\", inputFormat);\n"
            + "    if (tier2NativePcm && (!org.michimusic.player.wave2.Wave2Tier2PcmContract.nativePipeline(\n"
            + "        inputFormat.pcmEncoding, inputFormat.sampleRate, inputFormat.channelCount, outputChannels)\n"
            + "        || volume != 1f || skipSilenceEnabled || !PlaybackParameters.DEFAULT.equals(playbackParameters)))\n"
            + "      throw new ConfigurationException(\"Exclusive output requires unchanged native integer PCM\", inputFormat);\n"
            + "    AudioProcessingPipeline audioProcessingPipeline;\n    int inputPcmFrameSize;");
        s = once(s, "            outputConfig,\n            audioProcessingPipeline);",
            "            outputConfig,\n            audioProcessingPipeline,\n            tier2NativePcm, outputChannels == null);");
        s = once(s, "              outputConfig,\n              configuration.audioProcessingPipeline);",
            "              outputConfig,\n              configuration.audioProcessingPipeline,\n              configuration.tier2NativePcm, configuration.unmappedPcm);");
        s = once(s, "    private final AudioProcessingPipeline audioProcessingPipeline;",
            "    private final AudioProcessingPipeline audioProcessingPipeline;\n    private final boolean tier2NativePcm;\n    private final boolean unmappedPcm;");
        s = once(s, "        AudioProcessingPipeline audioProcessingPipeline) {\n      this.inputFormat = inputFormat;",
            "        AudioProcessingPipeline audioProcessingPipeline, boolean tier2NativePcm, boolean unmappedPcm) {\n"
            + "      this.tier2NativePcm = tier2NativePcm; this.unmappedPcm = unmappedPcm;\n      this.inputFormat = inputFormat;");
        s = once(s, "          outputConfig,\n          audioProcessingPipeline);",
            "          outputConfig,\n          audioProcessingPipeline,\n          tier2NativePcm, unmappedPcm);");
        s = once(s, "      return newConfiguration.outputConfig.equals(outputConfig);",
            "      return tier2NativePcm == newConfiguration.tier2NativePcm && newConfiguration.outputConfig.equals(outputConfig);");
        s = once(s, "    checkArgument(inputBuffer == null || buffer == inputBuffer);",
            "    if (configuration == null || configuration.tier2NativePcm != tier2NativePcmRequired()\n"
            + "        || (pendingConfiguration != null && pendingConfiguration.tier2NativePcm != configuration.tier2NativePcm))\n"
            + "      throw new IllegalStateException(\"Exclusive pipeline changed; stopped reconfiguration required\");\n"
            + "    if (configuration.tier2NativePcm && (volume != 1f || skipSilenceEnabled\n"
            + "        || !PlaybackParameters.DEFAULT.equals(playbackParameters)))\n"
            + "      throw new IllegalStateException(\"Exclusive output rejects PCM processing controls\");\n"
            + "    checkArgument(inputBuffer == null || buffer == inputBuffer);\n"
            + "    if (buffer.hasRemaining() && audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) {\n"
            + "      org.michimusic.player.wave2.Wave2RendererStreamEpoch.Epoch epoch = wave2ProcessingEpoch;\n"
            + "      Object uid = epoch != null && epoch.periodId instanceof androidx.media3.exoplayer.source.MediaSource.MediaPeriodId ? ((androidx.media3.exoplayer.source.MediaSource.MediaPeriodId) epoch.periodId).periodUid : null;\n"
            + "      if (!((org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) audioOutputProvider).validateRendererBuffer(epoch, uid, epoch != null && epoch.content, epoch == null ? -1 : epoch.sampleRate, epoch == null ? -1 : epoch.channelCount, epoch == null ? -1 : epoch.encoderDelay, epoch == null ? -1 : epoch.encoderPadding, epoch == null ? null : epoch.sourceSignature)) throw new IllegalStateException(\"USB exclusive renderer occurrence changed\");\n"
            + "    }\n"
            + "    if (pendingConfiguration != null) decodedPcmProbe.invalidate();\n"
            + "    else if (inputBuffer == null && decodedPcmProbe.isArmed()) decodedPcmProbe.observe(configuration, buffer.remaining(), android.os.SystemClock.elapsedRealtime());");
        s = once(s, "  private ByteBuffer maybeRampUpVolume(ByteBuffer buffer) {",
            "  private boolean tier2NativePcmRequired() {\n"
            + "    if (audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider)\n"
            + "      return ((org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) audioOutputProvider).requiresNativeIntegerPipeline();\n"
            + "    return audioOutputProvider instanceof org.michimusic.player.wave2.Wave2SwitchingAudioOutputProvider\n"
            + "        && ((org.michimusic.player.wave2.Wave2SwitchingAudioOutputProvider) audioOutputProvider).tier2NativePcmRequired();\n"
            + "  }\n\n  private ByteBuffer maybeRampUpVolume(ByteBuffer buffer) {\n"
            + "    if (configuration.tier2NativePcm) return buffer;");
        // Media3's stock swap reuses the previous afterProcessingInputFormat.
        // A stopped USB takeover must instead discard the entire old DSP configuration.
        s = once(s, "    this.audioOutputProvider.release();\n    this.audioOutputProvider = audioOutputProvider;",
            "    if (audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) {\n"
            + "      if (!((org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) audioOutputProvider).requiresNativeIntegerPipeline()\n"
            + "          || isAudioOutputInitialized() || playing)\n"
            + "        throw new IllegalStateException(\"USB provider takeover requires a stopped released sink and armed lease\");\n"
            + "      reset();\n      configuration = null;\n      pendingConfiguration = null;\n    } else if (this.audioOutputProvider instanceof org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) {\n"
            + "      if (isAudioOutputInitialized() || playing\n"
            + "          || !((org.michimusic.player.wave2.Wave2UsbMedia3OutputProvider) this.audioOutputProvider).closeForExplicitAndroidRecovery())\n"
            + "        throw new IllegalStateException(\"USB recovery requires stopped sink and confirmed native cleanup\");\n"
            + "      reset();\n      configuration = null;\n      pendingConfiguration = null;\n    }\n"
            + "    this.audioOutputProvider.release();\n    this.audioOutputProvider = audioOutputProvider;");
        s = once(s, "    return !tunneling\n        && configuration.isPcm()",
            "    return !tunneling\n        && !configuration.tier2NativePcm\n        && configuration.isPcm()");
        s = once(s, "    if (outputConfig.encoding == C.ENCODING_INVALID) {",
            "    requireExactPcmConfig(afterProcessingFormat, outputConfig);\n"
            + "    if (outputConfig.encoding == C.ENCODING_INVALID) {");
        s = once(s, "  private void reconfigureAndFlush() {",
            "  private static void requireExactPcmConfig(Format format, OutputConfig config)\n"
            + "      throws ConfigurationException {\n"
            + "    if (MimeTypes.AUDIO_RAW.equals(format.sampleMimeType)\n"
            + "        && (config.encoding != format.pcmEncoding || config.sampleRate != format.sampleRate\n"
            + "            || Integer.bitCount(config.channelMask) != format.channelCount\n"
            + "            || config.isOffload || config.isTunneling)) {\n"
            + "      throw new ConfigurationException(\"Provider changed PCM layout or mode\", format);\n"
            + "    }\n  }\n\n  private void reconfigureAndFlush() {");
        s = once(s, "      configuration =\n          new Configuration(\n              configuration.inputFormat,",
            "      try {\n        requireExactPcmConfig(configuration.afterProcessingInputFormat, outputConfig);\n"
            + "      } catch (ConfigurationException e) {\n        throw new IllegalStateException(e);\n      }\n"
            + "      configuration =\n          new Configuration(\n              configuration.inputFormat,");
        s = once(s, "return enableFloatOutput && Util.isEncodingHighResolutionPcm(pcmEncoding);",
            "return enableFloatOutput && org.michimusic.player.wave2.Wave2PrecisionPcmNormalizer.isHighResolution(pcmEncoding);");
        // The stock reset already resets its pipeline; explicitly reset our
        // processors when no active pipeline exists (e.g. configure then teardown).
        s = once(s, "    if (audioProcessingPipeline != null) {\n      audioProcessingPipeline.reset();\n    }",
            "    if (audioProcessingPipeline != null) {\n      audioProcessingPipeline.reset();\n    }\n"
            + "    for (AudioProcessor processor : precisionProcessors) processor.reset();");
        if (s.contains("pipelineProcessors.add(toInt16PcmAudioProcessor)")
                || s.contains("pipelineProcessors.add(toFloatPcmAudioProcessor)"))
            throw new IllegalStateException("Unexpected PCM conversion before DSP");
        // Checker-framework annotations are compile-time-only and not part of this module's API.
        s = s.replace("import org.checkerframework.checker.nullness.qual.MonotonicNonNull;\n", "")
             .replace("import org.checkerframework.checker.nullness.qual.RequiresNonNull;\n", "")
             .replace("import com.google.errorprone.annotations.CanIgnoreReturnValue;\n", "")
             .replace("@MonotonicNonNull ", "")
             .replace("  @RequiresNonNull(\"#1.audioProcessorChain\")\n", "");
        if (s.contains("@CanIgnoreReturnValue") || s.contains("@MonotonicNonNull") || s.contains("@RequiresNonNull"))
            throw new IllegalStateException("Unrecognized source annotations");
        return s;
    }
    static String factory(boolean precision) {
        return """
            package org.michimusic.player.wave2;
            import android.content.Context;
            import androidx.media3.common.audio.AudioProcessor;
            import androidx.media3.common.util.UnstableApi;
            import androidx.media3.exoplayer.audio.AudioOutputProvider;
            import androidx.media3.exoplayer.audio.AudioSink;
            import androidx.media3.exoplayer.audio.DefaultAudioSink;
            @UnstableApi
            public final class Wave2PrecisionSinkFactory {
              private Wave2PrecisionSinkFactory() {}
              public static AudioSink create(Context context, AudioOutputProvider provider, AudioProcessor[] processors) {
            """ + (precision
            ? "    return new androidx.media3.exoplayer.audio.Wave2PrecisionAudioSink.Builder(context, provider, processors).build();\n"
            : "    return new DefaultAudioSink.Builder(context).setAudioOutputProvider(provider).setAudioProcessors(processors).build();\n")
            + "  }\n  public static boolean armDecodedPcmProbe(AudioSink sink, Wave2DecodedPcmProbe.Ticket ticket) {\n"
            + (precision ? "    if (sink instanceof androidx.media3.exoplayer.audio.Wave2PrecisionAudioSink) return ((androidx.media3.exoplayer.audio.Wave2PrecisionAudioSink)sink).armDecodedPcmProbe(ticket);\n" : "")
            + "    ticket.cancel(); return false;\n  }\n  public static boolean isPrecisionEnabled() { return " + precision + "; }\n}\n";
    }
    private static void write(Path path, String text) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, text, StandardCharsets.UTF_8);
    }
    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) throw new IllegalArgumentException("output-directory stock|precision [media3-sources.jar]");
        Path out = Path.of(args[0]);
        boolean precision = switch (args[1]) { case "stock" -> false; case "precision" -> true; default -> throw new IllegalArgumentException("unknown mode"); };
        if (precision != (args.length == 3)) throw new IllegalArgumentException("precision mode requires source artifact");
        Path fork = out.resolve(PACKAGE_DIR + CLASS + ".java");
        if (precision) {
            byte[] source;
            try (ZipFile zip = new ZipFile(args[2])) {
                var entry = zip.getEntry(ENTRY);
                if (entry == null || entry.getSize() < 1 || entry.getSize() > 512_000) throw new IOException("unexpected Media3 source entry");
                try (var stream = zip.getInputStream(entry)) { source = stream.readNBytes(512_001); }
            }
            if (!UPSTREAM_BLOB.equals(gitBlobSha1(source))) throw new IOException("Media3 1.9.0 source blob mismatch; review upstream before updating");
            write(fork, transform(new String(source, StandardCharsets.UTF_8)));
        } else Files.deleteIfExists(fork); // only our own generated file, not source tree
        write(out.resolve(FACTORY_DIR + "Wave2PrecisionSinkFactory.java"), factory(precision));
    }
}
