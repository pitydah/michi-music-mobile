package org.michimusic.player.wave2;

import android.content.Context;
import android.media.MediaFormat;
import android.os.Handler;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.FormatHolder;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter;
import java.nio.ByteBuffer;

/** A decoder request is not evidence. Media3 still configures the sink from the
 * actual output MediaFormat, never from the requested encoding. */
@UnstableApi
public final class Wave2PrecisionCodecAudioRenderer extends MediaCodecAudioRenderer {
    private final Wave2RendererStreamEpoch epochs = new Wave2RendererStreamEpoch();
    private final Wave2RendererStreamEpoch.RawEndProof rawEnd = new Wave2RendererStreamEpoch.RawEndProof();
    @Nullable private final RawEndSinkPort rawEndSink;
    public interface RawEndSinkPort {
        void drainExhaustedRawSource(Wave2RendererStreamEpoch.Epoch epoch) throws AudioSink.WriteException;
    }
    @Nullable private final Wave2RendererStreamEpoch.SinkPort epochSink;
    private final org.michimusic.player.metrology.SignalTruthFlacMd5Verifier flacMd5Verifier =
            new org.michimusic.player.metrology.SignalTruthFlacMd5Verifier();
    private final org.michimusic.player.metrology.SignalTruthObservedStreamMimeTracker observedStreamMimeTracker =
            new org.michimusic.player.metrology.SignalTruthObservedStreamMimeTracker();
    private long flacMd5Generation = 0L;
    private long flacBufferToken = 0L;
    private int flacExpectedBytesPerSample = 0;
    private int flacExpectedSampleRate = 0;
    private int flacExpectedChannels = 0;
    private int activeOutputPcmEncoding = C.ENCODING_INVALID;
    private int activeOutputSampleRate = Format.NO_VALUE;
    private int activeOutputChannelCount = Format.NO_VALUE;
    private int flacActiveBufferIndex = Integer.MIN_VALUE;
    private int flacInitialBufferPos = 0;
    private int flacStagedLength = 0;
    private byte[] flacStagingBuffer = new byte[0];
    private final java.util.Map<Long, byte[]> pendingFlacStreamInfoByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, Boolean> pendingFlacAtStartByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, String> pendingFlacTrackKeyByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, Boolean> pendingFlacNativeProjectedByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, org.michimusic.player.Wave2PeriodGainRegistry.Key> pendingFlacPeriodKeyByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, Long> pendingFlacWindowSeqByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, String> pendingStreamMimeByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, org.michimusic.player.Wave2PeriodGainRegistry.Key> pendingStreamPeriodKeyByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, Long> pendingStreamWindowSeqByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, Integer> pendingStreamRateByOffset = new java.util.HashMap<>();
    private final java.util.Map<Long, Integer> pendingStreamBitsByOffset = new java.util.HashMap<>();
    private long activeFlacStreamOffsetUs = Long.MIN_VALUE;
    private boolean activeFlacNativeProjected = false;
    private boolean flacDecodedAnyBuffer = false;
    private long flacDecoderGeneration = 0L;
    @Nullable private String lastAssignedSessionId = null;
    private long lastAssignedOccEpoch = 0L;
    private int lastAssignedPeriodUidHash = 0;
    @Nullable private java.lang.ref.WeakReference<Object> lastAssignedPeriodUidRef = null;
    private long lastAssignedWindowSeqNum = -1L;
    @Nullable private Format lastOutputSourceFormat;
    @Nullable private String lastOutputSourceSignature;

    public org.michimusic.player.metrology.SignalTruthFlacMd5Verifier getFlacMd5Verifier() {
        return flacMd5Verifier;
    }

    public org.michimusic.player.metrology.SignalTruthObservedStreamMimeTracker getObservedStreamMimeTracker() {
        return observedStreamMimeTracker;
    }

    @Nullable private static byte[] extractFlacStreamInfo(@Nullable Format format) {
        if (format == null) return null;
        if (MimeTypes.AUDIO_FLAC.equals(format.sampleMimeType)
                && format.initializationData != null && format.initializationData.size() == 1
                && format.encoderDelay == 0 && format.encoderPadding == 0) {
            return format.initializationData.get(0);
        }
        if (MimeTypes.AUDIO_RAW.equals(format.sampleMimeType) && format.metadata != null) {
            for (int i = 0; i < format.metadata.length(); i++) {
                androidx.media3.common.Metadata.Entry entry = format.metadata.get(i);
                if (entry instanceof Wave2NativeFlacStreamInfoEntry) {
                    return ((Wave2NativeFlacStreamInfoEntry) entry).streamInfoCopy();
                }
            }
        }
        return null;
    }

    private void activateFlacStreamForOffset(long offsetUs) {
        boolean hasPendingMime = pendingStreamMimeByOffset.containsKey(offsetUs);
        boolean hasPendingFlac = pendingFlacStreamInfoByOffset.containsKey(offsetUs)
                || pendingFlacAtStartByOffset.containsKey(offsetUs);
        if (offsetUs == activeFlacStreamOffsetUs && !hasPendingMime && !hasPendingFlac) return;

        // Protect active FLAC verification ONLY when a format re-announcement updates MIME for the SAME occurrence.
        if (offsetUs == activeFlacStreamOffsetUs && hasPendingMime && !hasPendingFlac) {
            org.michimusic.player.Wave2PeriodGainRegistry.Key peekKey = pendingStreamPeriodKeyByOffset.get(offsetUs);
            Long peekWindowSeqBox = pendingStreamWindowSeqByOffset.get(offsetUs);
            long peekWindowSeq = peekWindowSeqBox != null ? peekWindowSeqBox : -1L;
            org.michimusic.core.models.SignalTruthPlaybackOccurrence occ =
                    org.michimusic.player.PlayerDependencies.INSTANCE.getPlaybackEvidenceOccurrence().getValue();
            boolean sameSession = occ != null && occ.isBound() && occ.getSessionId().equals(lastAssignedSessionId);
            boolean sameEpoch = occ != null && occ.getMediaEpoch() == lastAssignedOccEpoch;
            Object peekUid = peekKey != null ? peekKey.getUid() : null;
            int peekUidHash = peekUid != null ? System.identityHashCode(peekUid) : 0;
            boolean sameUid = (peekUid != null && lastAssignedPeriodUidRef != null && lastAssignedPeriodUidRef.get() != null)
                    ? lastAssignedPeriodUidRef.get() == peekUid
                    : (peekUidHash != 0 && peekUidHash == lastAssignedPeriodUidHash);
            boolean sameWindow = (peekWindowSeq >= 0L && lastAssignedWindowSeqNum >= 0L)
                    ? peekWindowSeq == lastAssignedWindowSeqNum
                    : true;
            if (sameSession && sameEpoch && sameUid && sameWindow) {
                String observedMime = pendingStreamMimeByOffset.remove(offsetUs);
                org.michimusic.player.Wave2PeriodGainRegistry.Key streamPeriodKey = pendingStreamPeriodKeyByOffset.remove(offsetUs);
                pendingStreamWindowSeqByOffset.remove(offsetUs);
                Integer rBox = pendingStreamRateByOffset.remove(offsetUs);
                Integer bBox = pendingStreamBitsByOffset.remove(offsetUs);
                updateObservedStreamMime(observedMime, streamPeriodKey, peekWindowSeq, occ,
                        rBox != null ? rBox : 0, bBox != null ? bBox : 0);
                return;
            }
        }

        // Finalize gapless predecessor cleanly (both stock MediaCodec and native projected FLAC)
        // before switching stream identity; finishAtEos verifies exact bytesFed == expectedBytesTotal.
        if (offsetUs != activeFlacStreamOffsetUs && flacMd5Generation > 0L && flacDecodedAnyBuffer) {
            flacMd5Verifier.finishAtEos(flacMd5Generation);
        }
        activeFlacStreamOffsetUs = offsetUs;
        flacDecodedAnyBuffer = false;
        flacBufferToken++;
        flacActiveBufferIndex = Integer.MIN_VALUE;
        flacStagedLength = 0;
        byte[] streamInfo = pendingFlacStreamInfoByOffset.remove(offsetUs);
        Boolean atStart = pendingFlacAtStartByOffset.remove(offsetUs);
        String trackKey = pendingFlacTrackKeyByOffset.remove(offsetUs);
        Boolean nativeProjected = pendingFlacNativeProjectedByOffset.remove(offsetUs);
        org.michimusic.player.Wave2PeriodGainRegistry.Key periodKey = pendingFlacPeriodKeyByOffset.remove(offsetUs);
        Long flacWindowSeqBox = pendingFlacWindowSeqByOffset.remove(offsetUs);
        String observedMime = pendingStreamMimeByOffset.remove(offsetUs);
        org.michimusic.player.Wave2PeriodGainRegistry.Key streamPeriodKey = pendingStreamPeriodKeyByOffset.remove(offsetUs);
        Long streamWindowSeqBox = pendingStreamWindowSeqByOffset.remove(offsetUs);
        Integer streamRateBox = pendingStreamRateByOffset.remove(offsetUs);
        Integer streamBitsBox = pendingStreamBitsByOffset.remove(offsetUs);
        if (streamPeriodKey == null) streamPeriodKey = periodKey;
        long flacWindowSeq = flacWindowSeqBox != null ? flacWindowSeqBox : -1L;
        long streamWindowSeq = streamWindowSeqBox != null ? streamWindowSeqBox : flacWindowSeq;
        activeFlacNativeProjected = Boolean.TRUE.equals(nativeProjected);

        org.michimusic.core.models.SignalTruthPlaybackOccurrence occ =
                org.michimusic.player.PlayerDependencies.INSTANCE.getPlaybackEvidenceOccurrence().getValue();
        updateObservedStreamMime(observedMime, streamPeriodKey, streamWindowSeq, occ,
                streamRateBox != null ? streamRateBox : 0,
                streamBitsBox != null ? streamBitsBox : 0);

        long producerEpoch = 0L;
        String producerSession = null;
        String producerEntry = periodKey != null ? periodKey.getEntry() : null;
        Object periodUidObj = periodKey != null ? periodKey.getUid() : null;
        int periodUidHash = periodUidObj != null ? System.identityHashCode(periodUidObj) : 0;
        if (periodKey != null) {
            if (occ != null && occ.isBound()
                    && periodKey.getEntry().equals(occ.getQueueEntryId())
                    && periodKey.getTrack().equals(occ.getTrackId())
                    && periodKey.getSource().equals(occ.getSourceId())) {
                boolean sameSession = occ.getSessionId().equals(lastAssignedSessionId);
                Object boundUidObj = lastAssignedPeriodUidRef != null ? lastAssignedPeriodUidRef.get() : null;
                boolean sameUid = (periodUidObj != null && boundUidObj != null)
                        ? boundUidObj == periodUidObj
                        : (periodUidHash != 0 && lastAssignedPeriodUidHash != 0 && periodUidHash == lastAssignedPeriodUidHash);
                boolean differentWindow = flacWindowSeq >= 0L && lastAssignedWindowSeqNum >= 0L
                        && flacWindowSeq != lastAssignedWindowSeqNum;
                boolean differentOccurrence = differentWindow || (lastAssignedPeriodUidHash != 0 && !sameUid);
                boolean sameEpochDifferentPeriod =
                        (sameSession && occ.getMediaEpoch() == lastAssignedOccEpoch && differentOccurrence)
                        || flacMd5Verifier.isEpochBoundToOtherPeriod(
                                occ.getMediaEpoch(), periodUidHash, periodUidObj, flacWindowSeq, occ.getSessionId());
                if (!sameEpochDifferentPeriod) {
                    producerEpoch = occ.getMediaEpoch();
                    producerSession = occ.getSessionId();
                    lastAssignedSessionId = producerSession;
                    lastAssignedOccEpoch = producerEpoch;
                    lastAssignedPeriodUidHash = periodUidHash;
                    lastAssignedPeriodUidRef = periodUidObj != null
                            ? new java.lang.ref.WeakReference<>(periodUidObj) : null;
                    lastAssignedWindowSeqNum = flacWindowSeq;
                }
            }
        }
        long decGen = ++flacDecoderGeneration;

        if (streamInfo != null) {
            org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.StreamInfo parsed =
                    org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Companion.parseStreamInfo(streamInfo);
            if (parsed != null && (parsed.getBitsPerSample() == 16 || parsed.getBitsPerSample() == 24 || parsed.getBitsPerSample() == 32)) {
                flacExpectedBytesPerSample = (parsed.getBitsPerSample() + 7) / 8;
                flacExpectedSampleRate = parsed.getSampleRateHz();
                flacExpectedChannels = parsed.getChannels();
                flacMd5Generation = flacMd5Verifier.beginTrack(
                        streamInfo, Boolean.TRUE.equals(atStart), producerEpoch, trackKey,
                        producerSession, producerEntry, periodUidHash, decGen, periodUidObj, flacWindowSeq);
                return;
            }
            // Preserve streamInfo for unsupported bit depths (e.g. 4/8/12/20-bit)
            // so the verifier publishes UNSUPPORTED_FORMAT instead of IDLE.
            flacExpectedBytesPerSample = 0;
            flacExpectedSampleRate = 0;
            flacExpectedChannels = 0;
            flacMd5Generation = flacMd5Verifier.beginTrack(
                    streamInfo, false, producerEpoch, trackKey,
                    producerSession, producerEntry, periodUidHash, decGen, periodUidObj, flacWindowSeq);
            return;
        }
        flacExpectedBytesPerSample = 0;
        flacExpectedSampleRate = 0;
        flacExpectedChannels = 0;
        flacMd5Generation = flacMd5Verifier.beginTrack(
                null, false, producerEpoch, trackKey,
                producerSession, producerEntry, periodUidHash, decGen, periodUidObj, flacWindowSeq);
    }

    private void updateObservedStreamMime(
            @Nullable String observedMime,
            @Nullable org.michimusic.player.Wave2PeriodGainRegistry.Key streamPeriodKey,
            long streamWindowSeq,
            @Nullable org.michimusic.core.models.SignalTruthPlaybackOccurrence occ,
            int inputSampleRateHz,
            int inputBitDepth) {
        long mimeEpoch = 0L;
        String mimeSession = null;
        String mimeEntry = streamPeriodKey != null ? streamPeriodKey.getEntry() : null;
        String mimeTrackKey = streamPeriodKey != null
                ? org.michimusic.player.metrology.SignalTruthTrackKey.encode(
                        streamPeriodKey.getSource(), streamPeriodKey.getTrack())
                : null;
        Object mimeUidObj = streamPeriodKey != null ? streamPeriodKey.getUid() : null;
        int mimeUidHash = mimeUidObj != null ? System.identityHashCode(mimeUidObj) : 0;
        if (streamPeriodKey != null && occ != null && occ.isBound()
                && streamPeriodKey.getEntry().equals(occ.getQueueEntryId())
                && streamPeriodKey.getTrack().equals(occ.getTrackId())
                && streamPeriodKey.getSource().equals(occ.getSourceId())
                && !observedStreamMimeTracker.isEpochBoundToOtherPeriod(
                        occ.getMediaEpoch(), mimeUidHash, mimeUidObj, streamWindowSeq, occ.getSessionId())) {
            mimeEpoch = occ.getMediaEpoch();
            mimeSession = occ.getSessionId();
        }
        observedStreamMimeTracker.beginStream(
                observedMime, mimeEpoch, mimeTrackKey, mimeSession, mimeEntry,
                mimeUidHash, mimeUidObj, streamWindowSeq, inputSampleRateHz, inputBitDepth);
    }

    public Wave2PrecisionCodecAudioRenderer(Context context, MediaCodecSelector selector,
            @Nullable Handler handler, @Nullable AudioRendererEventListener listener, AudioSink sink) {
        super(context, selector, /* enableDecoderFallback= */ true, handler, listener, sink);
        epochSink = sink instanceof Wave2RendererStreamEpoch.SinkPort
                ? (Wave2RendererStreamEpoch.SinkPort) sink : null;
        rawEndSink = sink instanceof RawEndSinkPort ? (RawEndSinkPort) sink : null;
        if (epochSink != null) experimentalEnableProcessedStreamChangedAtStart();
    }

    @Override protected void onStreamChanged(Format[] formats, long startPositionUs, long offsetUs,
            MediaSource.MediaPeriodId periodId) throws ExoPlaybackException {
        rawEnd.reset();
        Format declared = formats.length == 1 ? formats[0] : null;
        org.michimusic.player.Wave2PeriodGainRegistry.Key periodKey = periodId.isAd()
                ? null : org.michimusic.player.Wave2PeriodGainRegistry.keyOf(getTimeline(), periodId.periodUid);
        byte[] flacStreamInfo = extractFlacStreamInfo(declared);
        boolean isNativeProjectedFlac = flacStreamInfo != null && declared != null
                && MimeTypes.AUDIO_RAW.equals(declared.sampleMimeType);
        String observedMime = null;
        if (isNativeProjectedFlac) {
            observedMime = MimeTypes.AUDIO_FLAC;
        } else if (declared != null && declared.sampleMimeType != null) {
            if (MimeTypes.AUDIO_RAW.equals(declared.sampleMimeType) && declared.codecs != null) {
                // DeepSeek HIGH-1: Support both v2 ("michi-native-lossless/v2/alac/...") and legacy markers.
                if (declared.codecs.startsWith("michi-native-lossless/v2/alac/")
                        || declared.codecs.startsWith("michi-native-lossless/alac/")) {
                    observedMime = MimeTypes.AUDIO_ALAC;
                } else if (declared.codecs.startsWith("michi-native-lossless/v2/flac/")
                        || declared.codecs.startsWith("michi-native-lossless/flac/")) {
                    observedMime = MimeTypes.AUDIO_FLAC;
                } else {
                    observedMime = declared.sampleMimeType;
                }
            } else {
                observedMime = declared.sampleMimeType;
            }
        }
        if (observedMime != null && periodKey != null) {
            int encodedRate = (declared != null && declared.sampleRate > 0) ? declared.sampleRate : 0;
            int encodedBits = 0;
            if (flacStreamInfo != null) {
                org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.StreamInfo parsed =
                        org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Companion.parseStreamInfo(flacStreamInfo);
                if (parsed != null) {
                    if (encodedRate <= 0 && parsed.getSampleRateHz() > 0) encodedRate = parsed.getSampleRateHz();
                    encodedBits = parsed.getBitsPerSample();
                }
            } else if (declared != null && (MimeTypes.AUDIO_RAW.equals(declared.sampleMimeType)
                    || MimeTypes.AUDIO_WAV.equals(declared.sampleMimeType)
                    || "audio/aiff".equals(declared.sampleMimeType)
                    || "audio/x-aiff".equals(declared.sampleMimeType))) {
                switch (declared.pcmEncoding) {
                    case C.ENCODING_PCM_16BIT: encodedBits = 16; break;
                    case C.ENCODING_PCM_24BIT: encodedBits = 24; break;
                    case C.ENCODING_PCM_32BIT:
                    case C.ENCODING_PCM_FLOAT: encodedBits = 32; break;
                    default: encodedBits = 0;
                }
            }
            pendingStreamMimeByOffset.put(offsetUs, observedMime);
            pendingStreamPeriodKeyByOffset.put(offsetUs, periodKey);
            pendingStreamWindowSeqByOffset.put(offsetUs, periodId.windowSequenceNumber);
            pendingStreamRateByOffset.put(offsetUs, encodedRate);
            pendingStreamBitsByOffset.put(offsetUs, encodedBits);
        } else {
            pendingStreamMimeByOffset.remove(offsetUs);
            pendingStreamPeriodKeyByOffset.remove(offsetUs);
            pendingStreamWindowSeqByOffset.remove(offsetUs);
            pendingStreamRateByOffset.remove(offsetUs);
            pendingStreamBitsByOffset.remove(offsetUs);
        }
        if (flacStreamInfo != null) {
            pendingFlacStreamInfoByOffset.put(offsetUs, flacStreamInfo);
            pendingFlacAtStartByOffset.put(offsetUs, startPositionUs == offsetUs);
            pendingFlacNativeProjectedByOffset.put(offsetUs, isNativeProjectedFlac);
            if (periodKey != null) {
                pendingFlacTrackKeyByOffset.put(offsetUs,
                        org.michimusic.player.metrology.SignalTruthTrackKey.encode(
                                periodKey.getSource(), periodKey.getTrack()));
                pendingFlacPeriodKeyByOffset.put(offsetUs, periodKey);
                pendingFlacWindowSeqByOffset.put(offsetUs, periodId.windowSequenceNumber);
            } else {
                pendingFlacTrackKeyByOffset.remove(offsetUs);
                pendingFlacPeriodKeyByOffset.remove(offsetUs);
                pendingFlacWindowSeqByOffset.remove(offsetUs);
            }
        } else {
            pendingFlacStreamInfoByOffset.remove(offsetUs);
            pendingFlacAtStartByOffset.remove(offsetUs);
            pendingFlacTrackKeyByOffset.remove(offsetUs);
            pendingFlacNativeProjectedByOffset.remove(offsetUs);
            pendingFlacPeriodKeyByOffset.remove(offsetUs);
            pendingFlacWindowSeqByOffset.remove(offsetUs);
        }
        if (epochSink != null) {
            epochs.announced(periodId, periodId.windowSequenceNumber, !periodId.isAd(),
                    startPositionUs == offsetUs, declared == null ? -1 : declared.encoderDelay,
                    declared == null ? -1 : declared.encoderPadding,
                    declared == null ? -1 : declared.sampleRate, declared == null ? -1 : declared.channelCount, offsetUs,
                    periodKey,
                    sourceSignature(declared));
            epochSink.onRendererPcmEpoch(null);
            // If the FIFO has failed, revoke processing identity as well. An
            // ordinary lookahead announcement retains the previous processed id.
            epochSink.onRendererProcessingPeriod(epochs.processedEpoch());
        }
        super.onStreamChanged(formats, startPositionUs, offsetUs, periodId);
    }

    @Nullable private static String sourceSignature(@Nullable Format format) {
        if (format == null || format.drmInitData != null || format.cryptoType != C.CRYPTO_TYPE_NONE) return "UNSUPPORTED";
        if (MimeTypes.AUDIO_RAW.equals(format.sampleMimeType)) {
            if (format.codecs != null && format.codecs.startsWith("michi-exact-raw/")) {
                String exact = Wave2RendererStreamEpoch.rawExactSignature(format.sampleMimeType,
                        format.codecs, format.pcmEncoding, format.sampleRate, format.channelCount,
                        format.encoderDelay, format.encoderPadding, true, format.initializationData.isEmpty());
                return exact == null ? "UNSUPPORTED" : exact;
            }
            if (format.codecs == null || !format.codecs.startsWith("michi-native-lossless/")) return null;
            if (!org.michimusic.player.BuildConfig.WAVE2_NATIVE_LOSSLESS) return "UNSUPPORTED";
            String projected = Wave2RendererStreamEpoch.nativeProjectionSignature(format.sampleMimeType,
                    format.codecs, format.pcmEncoding, format.sampleRate, format.channelCount,
                    format.encoderDelay, format.encoderPadding, true, format.initializationData.isEmpty());
            return projected == null ? "UNSUPPORTED" : projected;
        }
        String signature = Wave2RendererStreamEpoch.losslessSourceSignature(format.sampleMimeType,
                format.initializationData, format.sampleRate, format.channelCount, format.encoderDelay,
                format.encoderPadding, true);
        return signature == null ? "UNSUPPORTED" : signature;
    }

    @Override @Nullable protected DecoderReuseEvaluation onInputFormatChanged(FormatHolder holder) throws ExoPlaybackException {
        // Input format is diagnostic evidence only: it can belong to a future
        // reading period while the current output still contains earlier PCM.
        rawEnd.reset();
        if (epochSink != null) epochSink.onRendererInputSourceSignature(sourceSignature(holder.format));
        return super.onInputFormatChanged(holder);
    }

    /** Media3 1.9.0 passes the Format associated with the decoded output, not
     * the latest input Format. Validate before the superclass calls handleBuffer.
     * Format is immutable by Media3 contract; cache only for its object identity. */
    @Override protected void onOutputFormatChanged(Format format, @Nullable MediaFormat mediaFormat)
            throws ExoPlaybackException {
        if (mediaFormat != null) {
            // Per Android MediaFormat contract, omitted KEY_PCM_ENCODING on decoded PCM output defaults to PCM 16-bit.
            // Never fall back to source format.pcmEncoding, which could mask truncation.
            activeOutputPcmEncoding = mediaFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
                    ? mediaFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    : C.ENCODING_PCM_16BIT;
            activeOutputSampleRate = mediaFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? mediaFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    : Format.NO_VALUE;
            activeOutputChannelCount = mediaFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? mediaFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    : Format.NO_VALUE;
        } else {
            activeOutputPcmEncoding = C.ENCODING_INVALID;
            activeOutputSampleRate = Format.NO_VALUE;
            activeOutputChannelCount = Format.NO_VALUE;
        }
        super.onOutputFormatChanged(format, mediaFormat);
    }

    @Override protected boolean processOutputBuffer(long positionUs, long elapsedRealtimeUs,
            @Nullable MediaCodecAdapter codec, @Nullable ByteBuffer buffer, int bufferIndex,
            int bufferFlags, int sampleCount, long bufferPresentationTimeUs,
            boolean isDecodeOnlyBuffer, boolean isLastBuffer, Format format) throws ExoPlaybackException {
        if (epochSink != null && !isDecodeOnlyBuffer && buffer != null && buffer.hasRemaining()) {
            if (lastOutputSourceFormat != format) {
                lastOutputSourceFormat = format;
                lastOutputSourceSignature = sourceSignature(format);
            }
            epochSink.onRendererOutputSourceSignature(
                    epochs.processedEpochForOffset(getOutputStreamOffsetUs()), lastOutputSourceSignature);
        }
        Wave2RendererStreamEpoch.Epoch before = epochs.observable();
        boolean raw = codec == null && isBypassEnabled() && buffer != null && buffer.hasRemaining() &&
                sampleCount == 1 && !isDecodeOnlyBuffer && bufferFlags == 0 &&
                MimeTypes.AUDIO_RAW.equals(format.sampleMimeType) && format.encoderDelay == 0 &&
                format.encoderPadding == 0 && format.drmInitData == null && format.cryptoType == C.CRYPTO_TYPE_NONE &&
                before != null && before.streamOffsetUs == getOutputStreamOffsetUs();
        // Snapshot PCM bytes BEFORE super.processOutputBuffer(...) can release the MediaCodec buffer.
        long outOffsetUs = getOutputStreamOffsetUs();
        if (outOffsetUs != Long.MIN_VALUE
                && ((outOffsetUs != activeFlacStreamOffsetUs
                        && (pendingFlacStreamInfoByOffset.containsKey(outOffsetUs)
                                || pendingFlacAtStartByOffset.containsKey(outOffsetUs)))
                        || pendingStreamMimeByOffset.containsKey(outOffsetUs))) {
            activateFlacStreamForOffset(outOffsetUs);
        }
        int beforePos = (buffer != null) ? buffer.position() : 0;
        int beforeRemaining = (buffer != null) ? buffer.remaining() : 0;
        boolean isNativeProjectedFlacOut = activeFlacNativeProjected && codec == null && isBypassEnabled()
                && MimeTypes.AUDIO_RAW.equals(format.sampleMimeType);
        // Fail closed for stock MediaCodec FLAC until onOutputFormatChanged reports real decoder encoding.
        // Native projected FLAC bypasses MediaCodec and delivers MSB-aligned PCM32 directly.
        int effectiveEncoding = isNativeProjectedFlacOut ? format.pcmEncoding : activeOutputPcmEncoding;
        int effectiveRate = isNativeProjectedFlacOut ? format.sampleRate : activeOutputSampleRate;
        int effectiveChannels = isNativeProjectedFlacOut ? format.channelCount : activeOutputChannelCount;
        boolean flacStream = flacMd5Generation > 0L && flacExpectedBytesPerSample > 0
                && !isDecodeOnlyBuffer
                && (MimeTypes.AUDIO_FLAC.equals(format.sampleMimeType) || isNativeProjectedFlacOut);
        boolean rateAndChannelsMatch = flacStream
                && effectiveRate == flacExpectedSampleRate
                && effectiveChannels == flacExpectedChannels;
        boolean encodingCompatible = rateAndChannelsMatch
                && effectiveEncoding != C.ENCODING_INVALID
                && (((effectiveEncoding == C.ENCODING_PCM_16BIT || effectiveEncoding == C.ENCODING_PCM_32BIT)
                        && flacExpectedBytesPerSample == 2)
                || ((effectiveEncoding == C.ENCODING_PCM_24BIT || effectiveEncoding == C.ENCODING_PCM_32BIT)
                        && flacExpectedBytesPerSample == 3)
                || (effectiveEncoding == C.ENCODING_PCM_32BIT && flacExpectedBytesPerSample == 4));
        if (flacStream && buffer != null && beforeRemaining > 0 && !encodingCompatible) {
            if (!rateAndChannelsMatch) {
                flacMd5Verifier.markNotComplete(flacMd5Generation);
            } else {
                flacMd5Verifier.markUnsupportedFormat(flacMd5Generation);
            }
        }
        if (encodingCompatible && buffer != null && beforeRemaining > 0 && flacActiveBufferIndex != bufferIndex) {
            if (flacStagingBuffer.length < beforeRemaining) {
                flacStagingBuffer = new byte[beforeRemaining];
            }
            for (int i = 0; i < beforeRemaining; i++) {
                flacStagingBuffer[i] = buffer.get(beforePos + i);
            }
            flacInitialBufferPos = beforePos;
            flacStagedLength = beforeRemaining;
            flacActiveBufferIndex = bufferIndex;
        }
        boolean consumed;
        try {
            consumed = super.processOutputBuffer(positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex,
                    bufferFlags, sampleCount, bufferPresentationTimeUs, isDecodeOnlyBuffer, isLastBuffer, format);
        } catch (ExoPlaybackException error) {
            if (error.getCause() instanceof AudioSink.WriteException) {
                flacMd5Verifier.markNotComplete(flacMd5Generation);
            } else {
                flacMd5Verifier.markDecodeError(flacMd5Generation);
            }
            throw error;
        }
        if (encodingCompatible && flacStagedLength > 0) {
            int accepted = consumed ? flacStagedLength : Math.max(0, Math.min(flacStagedLength, buffer.position() - flacInitialBufferPos));
            if (accepted > 0) {
                flacDecodedAnyBuffer = true;
                flacMd5Verifier.feedAcceptedPcmContainer(
                        flacMd5Generation, flacStagingBuffer, flacStagedLength, accepted, flacBufferToken, effectiveEncoding);
            }
            if (consumed) {
                flacBufferToken++;
                flacActiveBufferIndex = Integer.MIN_VALUE;
                flacStagedLength = 0;
            }
        }
        // Finalize on EOS even when the final buffer is empty (0 bytes).
        if (flacStream && isLastBuffer && consumed) {
            flacMd5Verifier.finishAtEos(flacMd5Generation);
        }
        if (rawEndSink != null) rawEnd.observe(before, epochs.observable(), raw, bufferPresentationTimeUs, consumed);
        return consumed;
    }

    /** Media3 1.9.0 bypassRender consumes its single raw sample batch before
     * reading the next one. BaseRenderer records source EOS even when it masks
     * that EOS from the decoder until the stream is made final (#3516). Never
     * apply this to codecs with hidden output, lookahead or incomplete writes. */
    @Override public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
        super.render(positionUs, elapsedRealtimeUs);
        if (activeFlacNativeProjected && flacMd5Generation > 0L && isEnded()) {
            flacMd5Verifier.finishAtEos(flacMd5Generation);
        }
        if (rawEndSink == null || getState() != STATE_STARTED) return;
        Wave2RendererStreamEpoch.Epoch proven = rawEnd.exhausted(epochs.observable(), isBypassEnabled(),
                hasReadStreamToEnd(), getLastBufferInStreamPresentationTimeUs(), getLargestQueuedPresentationTimeUs());
        if (proven == null) return;
        try {
            rawEndSink.drainExhaustedRawSource(proven);
        } catch (AudioSink.WriteException e) {
            throw createRendererException(e, e.format, false, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED);
        }
    }

    @Override protected void onProcessedStreamChange() {
        super.onProcessedStreamChange();
        long offsetUs = getOutputStreamOffsetUs();
        if (offsetUs != Long.MIN_VALUE) {
            activateFlacStreamForOffset(offsetUs);
        }
        if (epochSink != null) {
            boolean boundary = epochs.processed();
            if (boundary) epochSink.onRendererSourceBoundary(epochs.predecessor(), epochs.processedEpoch(), epochs.processedEpoch() != null);
            epochSink.onRendererProcessingPeriod(epochs.processedEpoch());
            epochSink.onRendererPcmEpoch(epochs.observable());
        }
    }

    @Override protected void onPositionReset(long positionUs, boolean joining,
            boolean sampleStreamIsResetToKeyFrame) throws ExoPlaybackException {
        rawEnd.reset();
        if (flacDecodedAnyBuffer) {
            // Stream already started decoding -> genuine seek/discontinuity.
            flacMd5Verifier.markNotComplete(flacMd5Generation);
            prunePendingOffsetsExcept(positionUs, activeFlacStreamOffsetUs, getOutputStreamOffsetUs());
        } else if (activeFlacStreamOffsetUs != Long.MIN_VALUE && positionUs != activeFlacStreamOffsetUs) {
            // Stream started mid-track (not at its start offset).
            flacMd5Verifier.markNotComplete(flacMd5Generation);
            prunePendingOffsetsExcept(positionUs, activeFlacStreamOffsetUs, getOutputStreamOffsetUs());
        } else {
            // Initial enable before any decoded output buffer: keep atStart=true only when offsetUs == positionUs.
            for (java.util.Map.Entry<Long, Boolean> entry : pendingFlacAtStartByOffset.entrySet()) {
                if (entry.getKey() != positionUs) {
                    entry.setValue(Boolean.FALSE);
                }
            }
        }
        flacActiveBufferIndex = Integer.MIN_VALUE;
        flacInitialBufferPos = 0;
        flacStagedLength = 0;
        lastOutputSourceFormat = null; lastOutputSourceSignature = null;
        if (epochSink != null) { epochSink.onRendererPcmEpoch(null); epochSink.onRendererProcessingPeriod(null); }
        super.onPositionReset(positionUs, joining, sampleStreamIsResetToKeyFrame);
        if (epochSink != null) {
            Wave2RendererStreamEpoch.Epoch seekEpoch = epochs.positionReset(sampleStreamIsResetToKeyFrame, positionUs);
            epochSink.onRendererProcessingPeriod(epochs.processedEpoch());
            epochSink.onRendererPositionReset(seekEpoch);
            epochSink.onRendererPcmEpoch(epochs.observable());
        }
    }

    private void prunePendingOffsetsExcept(long posOffsetUs, long activeOffsetUs, long outputOffsetUs) {
        java.util.function.Predicate<Long> stale = k ->
                k != posOffsetUs && k != activeOffsetUs && k != outputOffsetUs;
        pendingFlacStreamInfoByOffset.keySet().removeIf(stale);
        pendingFlacAtStartByOffset.keySet().removeIf(stale);
        pendingFlacTrackKeyByOffset.keySet().removeIf(stale);
        pendingFlacNativeProjectedByOffset.keySet().removeIf(stale);
        pendingFlacPeriodKeyByOffset.keySet().removeIf(stale);
        pendingFlacWindowSeqByOffset.keySet().removeIf(stale);
        pendingStreamMimeByOffset.keySet().removeIf(stale);
        pendingStreamPeriodKeyByOffset.keySet().removeIf(stale);
        pendingStreamWindowSeqByOffset.keySet().removeIf(stale);
        pendingStreamRateByOffset.keySet().removeIf(stale);
        pendingStreamBitsByOffset.keySet().removeIf(stale);
    }

    @Override protected void onReset() {
        flacMd5Verifier.markNotComplete(flacMd5Generation);
        flacMd5Verifier.clearAll();
        observedStreamMimeTracker.clear();
        pendingFlacStreamInfoByOffset.clear();
        pendingFlacAtStartByOffset.clear();
        pendingFlacTrackKeyByOffset.clear();
        pendingFlacNativeProjectedByOffset.clear();
        pendingFlacPeriodKeyByOffset.clear();
        pendingFlacWindowSeqByOffset.clear();
        pendingStreamMimeByOffset.clear();
        pendingStreamPeriodKeyByOffset.clear();
        pendingStreamWindowSeqByOffset.clear();
        pendingStreamRateByOffset.clear();
        pendingStreamBitsByOffset.clear();
        activeFlacStreamOffsetUs = Long.MIN_VALUE;
        activeFlacNativeProjected = false;
        flacDecodedAnyBuffer = false;
        lastAssignedSessionId = null;
        lastAssignedOccEpoch = 0L;
        lastAssignedPeriodUidHash = 0;
        lastAssignedPeriodUidRef = null;
        lastAssignedWindowSeqNum = -1L;
        activeOutputPcmEncoding = C.ENCODING_INVALID;
        activeOutputSampleRate = Format.NO_VALUE;
        activeOutputChannelCount = Format.NO_VALUE;
        flacActiveBufferIndex = Integer.MIN_VALUE;
        flacStagedLength = 0;
        super.onReset();
    }

    @Override protected void onDisabled() {
        epochs.clear();
        rawEnd.reset();
        flacMd5Verifier.markNotComplete(flacMd5Generation);
        flacMd5Verifier.clearAll();
        observedStreamMimeTracker.clear();
        pendingFlacStreamInfoByOffset.clear();
        pendingFlacAtStartByOffset.clear();
        pendingFlacTrackKeyByOffset.clear();
        pendingFlacNativeProjectedByOffset.clear();
        pendingFlacPeriodKeyByOffset.clear();
        pendingFlacWindowSeqByOffset.clear();
        pendingStreamMimeByOffset.clear();
        pendingStreamPeriodKeyByOffset.clear();
        pendingStreamWindowSeqByOffset.clear();
        pendingStreamRateByOffset.clear();
        pendingStreamBitsByOffset.clear();
        activeFlacStreamOffsetUs = Long.MIN_VALUE;
        activeFlacNativeProjected = false;
        flacDecodedAnyBuffer = false;
        lastAssignedSessionId = null;
        lastAssignedOccEpoch = 0L;
        lastAssignedPeriodUidHash = 0;
        lastAssignedPeriodUidRef = null;
        lastAssignedWindowSeqNum = -1L;
        activeOutputPcmEncoding = C.ENCODING_INVALID;
        activeOutputSampleRate = Format.NO_VALUE;
        activeOutputChannelCount = Format.NO_VALUE;
        flacActiveBufferIndex = Integer.MIN_VALUE;
        flacInitialBufferPos = 0;
        flacStagedLength = 0;
        lastOutputSourceFormat = null; lastOutputSourceSignature = null;
        if (epochSink != null) { epochSink.onRendererPcmEpoch(null); epochSink.onRendererProcessingPeriod(null); }
        super.onDisabled();
    }

    /** Only declared lossless integer PCM width may override Media3's float request.
     * Unknown or lossy codec precision retains the platform's normal negotiation. */
    static int requestedEncoding(String mime, int sourceEncoding, int inherited) {
        if (!MimeTypes.AUDIO_FLAC.equals(mime) && !MimeTypes.AUDIO_ALAC.equals(mime)
                && !MimeTypes.AUDIO_WAV.equals(mime)) return inherited;
        switch (Wave2PrecisionPcmNormalizer.normalizedEncoding(sourceEncoding)) {
            case C.ENCODING_PCM_16BIT: return C.ENCODING_PCM_16BIT;
            case C.ENCODING_PCM_24BIT:
                // All signed 24-bit integers are exactly representable in normalized float32.
                return inherited == C.ENCODING_PCM_FLOAT ? inherited : C.ENCODING_PCM_24BIT;
            case C.ENCODING_PCM_32BIT: return C.ENCODING_PCM_32BIT;
            default: return inherited;
        }
    }

    @Override protected MediaFormat getMediaFormat(Format format, String codecMimeType,
            int codecMaxInputSize, float codecOperatingRate) {
        MediaFormat configured = super.getMediaFormat(format, codecMimeType, codecMaxInputSize, codecOperatingRate);
        int inherited = configured.containsKey(MediaFormat.KEY_PCM_ENCODING)
            ? configured.getInteger(MediaFormat.KEY_PCM_ENCODING) : C.ENCODING_INVALID;
        int desired = requestedEncoding(format.sampleMimeType, format.pcmEncoding, inherited);
        if (desired != inherited && desired != C.ENCODING_INVALID)
            configured.setInteger(MediaFormat.KEY_PCM_ENCODING, desired);
        return configured;
    }
}
