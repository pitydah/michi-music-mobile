package org.michimusic.player.wave2;

import java.util.concurrent.atomic.AtomicReference;

/** One-shot observation of a non-empty decoder buffer at the sink input.
 * Never an output/USB receipt, source-bit-depth assertion, or playback permission.
 * No PCM bytes are copied. The configuration identity is renderer-local. */
public final class Wave2DecodedPcmProbe {
    public static final class Observation {
        public final int rate, channels, encoding, frames, delay, padding;
        public final long observedAtMs;
        public final Wave2RendererStreamEpoch.Epoch streamEpoch;
        private Observation(int rate, int channels, int encoding, int frames, long at, Wave2RendererStreamEpoch.Epoch epoch, int delay, int padding) {
            this.streamEpoch = epoch;
            this.rate = rate; this.channels = channels; this.encoding = encoding;
            this.frames = frames; this.observedAtMs = at; this.delay = delay; this.padding = padding;
        }
        public boolean fresh(long now, long maxAgeMs) {
            return maxAgeMs >= 0 && observedAtMs >= 0 && now >= observedAtMs && now - observedAtMs <= maxAgeMs;
        }
    }
    public static final class Ticket {
        private static final Object CANCELLED = new Object();
        private final AtomicReference<Object> state = new AtomicReference<>();
        public void cancel() { state.set(CANCELLED); }
        public Observation observation() {
            Object value = state.get(); return value instanceof Observation ? (Observation)value : null;
        }
        private boolean pending() { return state.get() == null; }
        private void publish(Observation value) { state.compareAndSet(null, value); }
    }
    // Accessed only on the renderer thread; Main only cancels/reads the ticket.
    private Ticket active;
    private Object configuration;
    private Wave2RendererStreamEpoch.Epoch streamEpoch;
    public void setStreamEpoch(Wave2RendererStreamEpoch.Epoch epoch) {
        if (streamEpoch != epoch) invalidate();
        streamEpoch = epoch;
    }
    private String latestInputSignature;
    private boolean inputSignatureObserved;
    public void onInputSourceSignature(String signature) {
        latestInputSignature = signature;
        inputSignatureObserved = true;
        if (streamEpoch == null || !java.util.Objects.equals(streamEpoch.sourceSignature, signature)) invalidate();
    }
    private int rate, channels, encoding, frameBytes, delay, padding;
    public void invalidate() {
        if (active != null) active.cancel();
        active = null; configuration = null;
    }
    /** Strict integer-PCM-only probe contract (16/24/32-bit, mono/stereo). */
    public boolean arm(Ticket ticket, Object config, int rate, int channels, int encoding,
            int delay, int padding) {
        return armInternal(ticket, config, rate, channels, encoding, delay, padding, false);
    }

    /** Extended diagnostic probe supporting Float32 (4) and multichannel (1..8) without altering [arm]. */
    public boolean armExtendedFloatOrMultichannel(Ticket ticket, Object config, int rate, int channels,
            int encoding, int delay, int padding) {
        return armInternal(ticket, config, rate, channels, encoding, delay, padding, true);
    }

    private boolean armInternal(Ticket ticket, Object config, int rate, int channels, int encoding,
            int delay, int padding, boolean allowFloatAndMultichannel) {
        invalidate();
        int width = encoding == 2 ? 2 : encoding == 21 ? 3 : encoding == 22 ? 4
                : (allowFloatAndMultichannel && encoding == 4) ? 4 : 0;
        int maxChannels = allowFloatAndMultichannel ? 8 : 2;
        if (ticket == null || !ticket.pending() || config == null || rate < 8000 || rate > 384000
                || channels < 1 || channels > maxChannels || width == 0 || !Wave2RendererStreamEpoch.validUsbTrim(delay,padding) || streamEpoch == null
                || !streamEpoch.content || (streamEpoch.sourceSignature != null &&
                    (!inputSignatureObserved || !java.util.Objects.equals(streamEpoch.sourceSignature, latestInputSignature)))
                || (streamEpoch.sampleRate > 0 && streamEpoch.sampleRate != rate)
                || (streamEpoch.channelCount > 0 && streamEpoch.channelCount != channels)
                || ((delay != 0 || padding != 0) && (streamEpoch.encoderDelay != delay || streamEpoch.encoderPadding != padding))
                || (streamEpoch.encoderDelay >= 0 && streamEpoch.encoderDelay != delay)
                || (streamEpoch.encoderPadding >= 0 && streamEpoch.encoderPadding != padding)) {
            if (ticket != null) ticket.cancel();
            return false;
        }
        active = ticket; configuration = config; this.rate = rate; this.channels = channels;
        this.encoding = encoding; frameBytes = width * channels; this.delay = delay; this.padding = padding;
        return true;
    }
    public boolean isArmed() { return active != null && active.pending(); }
    public void observe(Object config, int remaining, long now) {
        Ticket ticket = active;
        if (ticket == null) return;
        if (config != configuration || remaining < 0 || now < 0 || remaining % frameBytes != 0) {
            invalidate(); return;
        }
        if (!ticket.pending() || remaining == 0) return;
        ticket.publish(new Observation(rate, channels, encoding, remaining / frameBytes, now, streamEpoch, delay, padding));
        // Retain the ticket so configure/flush/reset can invalidate even a published receipt.
    }
}
