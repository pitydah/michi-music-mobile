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
    private long flacMd5Generation = 0L;
    private long flacBufferToken = 0L;
    private int flacExpectedBytesPerSample = 0;
    private int flacBufferStartPos = -1;
    private int flacBufferLastLimit = -1;
    @Nullable private Format lastOutputSourceFormat;
    @Nullable private String lastOutputSourceSignature;

    public org.michimusic.player.metrology.SignalTruthFlacMd5Verifier getFlacMd5Verifier() {
        return flacMd5Verifier;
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
        flacBufferToken++;
        flacBufferStartPos = -1;
        flacBufferLastLimit = -1;
        Format declared = formats.length == 1 ? formats[0] : null;
        if (declared != null && MimeTypes.AUDIO_FLAC.equals(declared.sampleMimeType)
                && declared.initializationData != null && declared.initializationData.size() == 1) {
            byte[] streamInfo = declared.initializationData.get(0);
            org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.StreamInfo parsed =
                    org.michimusic.player.metrology.SignalTruthFlacMd5Verifier.Companion.parseStreamInfo(streamInfo);
            flacExpectedBytesPerSample = parsed != null ? (parsed.getBitsPerSample() + 7) / 8 : 0;
            flacMd5Generation = flacMd5Verifier.beginTrack(streamInfo, startPositionUs == offsetUs);
        } else {
            flacExpectedBytesPerSample = 0;
            flacMd5Generation = flacMd5Verifier.beginTrack(null, false);
        }
        if (epochSink != null) {
            epochs.announced(periodId, periodId.windowSequenceNumber, !periodId.isAd(),
                    startPositionUs == offsetUs, declared == null ? -1 : declared.encoderDelay,
                    declared == null ? -1 : declared.encoderPadding,
                    declared == null ? -1 : declared.sampleRate, declared == null ? -1 : declared.channelCount, offsetUs,
                    periodId.isAd() ? null : org.michimusic.player.Wave2PeriodGainRegistry.keyOf(getTimeline(), periodId.periodUid),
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
        int beforePos = (buffer != null) ? buffer.position() : 0;
        int beforeLimit = (buffer != null) ? buffer.limit() : 0;
        boolean flacCandidate = flacMd5Generation > 0L && flacExpectedBytesPerSample > 0
                && !isDecodeOnlyBuffer && buffer != null && buffer.hasRemaining()
                && MimeTypes.AUDIO_FLAC.equals(format.sampleMimeType);
        boolean widthMatches = flacCandidate && (
                (format.pcmEncoding == C.ENCODING_PCM_16BIT && flacExpectedBytesPerSample == 2)
                || (format.pcmEncoding == C.ENCODING_PCM_24BIT && flacExpectedBytesPerSample == 3)
                || (format.pcmEncoding == C.ENCODING_PCM_32BIT && flacExpectedBytesPerSample == 4));
        if (flacCandidate && !widthMatches) {
            flacMd5Verifier.markNotComplete(flacMd5Generation);
        }
        if (widthMatches && flacBufferStartPos < 0) {
            flacBufferStartPos = beforePos;
            flacBufferLastLimit = beforeLimit;
        }
        boolean consumed = super.processOutputBuffer(positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex,
                bufferFlags, sampleCount, bufferPresentationTimeUs, isDecodeOnlyBuffer, isLastBuffer, format);
        if (widthMatches) {
            int accepted = consumed ? (beforeLimit - flacBufferStartPos) : (buffer.position() - flacBufferStartPos);
            if (flacBufferLastLimit == beforeLimit && accepted > 0) {
                flacMd5Verifier.feedAcceptedPcmBytes(
                        flacMd5Generation, buffer, flacBufferStartPos, accepted, flacBufferToken);
            }
            if (consumed) {
                flacBufferToken++;
                flacBufferStartPos = -1;
                flacBufferLastLimit = -1;
                if (isLastBuffer) {
                    flacMd5Verifier.finishAtEos(flacMd5Generation);
                }
            }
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
        flacMd5Verifier.markNotComplete(flacMd5Generation);
        flacBufferStartPos = -1;
        flacBufferLastLimit = -1;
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

    @Override protected void onDisabled() {
        epochs.clear();
        rawEnd.reset();
        flacMd5Verifier.markNotComplete(flacMd5Generation);
        flacBufferStartPos = -1;
        flacBufferLastLimit = -1;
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
