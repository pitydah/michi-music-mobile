package org.michimusic.player.wave2;

import java.util.ArrayDeque;

/** Playback-thread identity of the stream whose decoded output is being processed.
 * No timestamp inference. Mirrors Media3 1.9.0's ordered processed-stream callbacks.
 * Ambiguous overflow or a missing callback fails closed until renderer disable. */
public final class Wave2RendererStreamEpoch {
    public static final class Epoch {
        public final Object periodId;
        public final Object gainKey;
        public final String sourceSignature;
        public final long windowSequence;
        public final long streamOffsetUs;
        public final boolean content, atPeriodStart;
        public final int encoderDelay, encoderPadding, sampleRate, channelCount;
        private Epoch(Object id, long sequence, boolean content, boolean atStart, int delay, int padding, int rate, int channels, long offsetUs, Object gainKey, String sourceSignature) {
            this.gainKey = gainKey;
            this.sourceSignature = sourceSignature;
            this.streamOffsetUs = offsetUs;
            this.periodId = id; this.windowSequence = sequence; this.content = content;
            this.atPeriodStart = atStart; this.encoderDelay = delay; this.encoderPadding = padding;
            this.sampleRate = rate; this.channelCount = channels;
        }
    }
    public static boolean validUsbTrim(int delay, int padding) {
        return delay >= 0 && delay <= 65_536 && padding >= 0 && padding <= 65_536;
    }
    /** A bounded fingerprint of the exact declared FLAC/ALAC configuration.
     * Not a decoded-bit-depth proof. Unknown/ambiguous initialization is ineligible. */
    public static String losslessSourceSignature(String mime, java.util.List<byte[]> initialization,
            int rate, int channels, int delay, int padding, boolean unencrypted) {
        if (!("audio/flac".equals(mime) || "audio/alac".equals(mime)) || !unencrypted ||
                rate < 8000 || rate > 384000 || channels < 1 || channels > 2 || !validUsbTrim(delay,padding) ||
                initialization == null || initialization.size() != 1) return null;
        byte[] bytes = initialization.get(0);
        if (bytes == null || ("audio/flac".equals(mime) ? bytes.length != 34 && bytes.length != 42 : bytes.length != 24 && bytes.length != 36)) return null;
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            digest.update(mime.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            digest.update(java.nio.ByteBuffer.allocate(8).putInt(rate).putInt(channels).array());
            // Preserve legacy zero-trim digest; nonzero metadata is a distinct domain.
            if (delay != 0 || padding != 0) digest.update(java.nio.ByteBuffer.allocate(9).put((byte) 1).putInt(delay).putInt(padding).array());
            byte[] hash = digest.digest(bytes);
            StringBuilder out = new StringBuilder(64);
            for (byte value : hash) { int b = value & 255; out.append(Character.forDigit(b >>> 4, 16)); out.append(Character.forDigit(b & 15, 16)); }
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException unavailable) { return null; }
    }
    /** A projected PCM marker carries the exact compressed initialization digest
     * from the Michi extractor. It is configuration provenance, not attestation
     * of sample equality. Legacy markers and other raw formats are not eligible. */
    private static final String NATIVE_PREFIX = "michi-native-lossless/";
    // Process-local tag prevents a raw file from self-declaring our native
    // extractor's marker. Never persisted or treated as codec/PCM attestation.
    private static final class NativeTagKey {
        static final byte[] KEY = create();
        private static byte[] create() {
            byte[] key = new byte[32]; new java.security.SecureRandom().nextBytes(key); return key;
        }
    }
    private static String nativeTag(String payload, int rate, int channels, int delay, int padding) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(NativeTagKey.KEY, "HmacSHA256"));
            mac.update(java.nio.ByteBuffer.allocate(8).putInt(rate).putInt(channels).array());
            if (delay != 0 || padding != 0) mac.update(java.nio.ByteBuffer.allocate(9).put((byte) 1).putInt(delay).putInt(padding).array());
            byte[] tag = mac.doFinal(payload.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            StringBuilder out = new StringBuilder(64);
            for (byte value : tag) { int v = value & 255; out.append(Character.forDigit(v >>> 4, 16)); out.append(Character.forDigit(v & 15, 16)); }
            return out.toString();
        } catch (java.security.GeneralSecurityException unavailable) { return null; }
    }
    public static String nativeProjectionMarker(String name, int bits, String compressedSignature, int rate, int channels) {
        return nativeProjectionMarker(name,bits,compressedSignature,rate,channels,0,0);
    }
    public static String nativeProjectionMarker(String name, int bits, String compressedSignature, int rate, int channels, int delay, int padding) {
        if (!("flac".equals(name) || "alac".equals(name)) || rate < 8000 || rate > 384000 || channels < 1 || channels > 2 ||
                !(bits == 16 || bits == 24 || bits == 32) || !validUsbTrim(delay,padding) || compressedSignature == null ||
                !compressedSignature.matches("[0-9a-f]{64}")) return null;
        String payload = NATIVE_PREFIX + "v2/" + name + "/" + bits + "/" + compressedSignature;
        String tag = nativeTag(payload, rate, channels, delay, padding);
        return tag == null ? null : payload + "/" + tag;
    }
    public static String nativeProjectionSignature(String mime, String codecs, int encoding,
            int rate, int channels, int delay, int padding, boolean unencrypted,
            boolean noInitializationData) {
        if (!"audio/raw".equals(mime) || codecs == null || codecs.length() > 192 || encoding != 22 || !unencrypted ||
                !noInitializationData || rate < 8000 || rate > 384000 || channels < 1 || channels > 2 ||
                !validUsbTrim(delay,padding) || !codecs.startsWith(NATIVE_PREFIX + "v2/")) return null;
        String[] parts = codecs.substring((NATIVE_PREFIX + "v2/").length()).split("/", -1);
        if (parts.length != 4 || !("16".equals(parts[1]) || "24".equals(parts[1]) || "32".equals(parts[1])) ||
                !parts[3].matches("[0-9a-f]{64}")) return null;
        String expected = nativeProjectionMarker(parts[0], Integer.parseInt(parts[1]), parts[2], rate, channels, delay, padding);
        if (expected == null || !java.security.MessageDigest.isEqual(codecs.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                expected.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) return null;
        return "native:" + parts[0] + ":" + parts[1] + ":" + parts[2];
    }
    // Distinct domain for exact raw PCM: bind to an app-issued occurrence nonce,
    // not the file extension or a generic audio/raw geometry.
    public static String rawExactMarker(String kind, int bits, String nonce, int rate, int channels) {
        if (!("wav".equals(kind) || "aiff".equals(kind)) || rate < 8000 || rate > 384000 ||
                channels < 1 || channels > 2 || !(bits == 16 || bits == 24 || bits == 32) ||
                nonce == null || !nonce.matches("[0-9a-f]{64}")) return null;
        String payload = "michi-exact-raw/v1/" + kind + "/" + bits + "/" + nonce;
        String mac = nativeTag(payload, rate, channels, 0, 0);
        return mac == null ? null : payload + "/" + mac;
    }
    public static String rawExactSignature(String mime, String codecs, int encoding, int rate,
            int channels, int delay, int padding, boolean unencrypted, boolean noInitializationData) {
        String prefix = "michi-exact-raw/v1/";
        if (!"audio/raw".equals(mime) || codecs == null || codecs.length() > 192 || !codecs.startsWith(prefix) ||
                !unencrypted || !noInitializationData || delay != 0 || padding != 0) return null;
        String[] parts = codecs.substring(prefix.length()).split("/", -1);
        if (parts.length != 4) return null;
        int bits = encoding == 2 ? 16 : encoding == 21 ? 24 : encoding == 22 ? 32 : 0;
        if (bits == 0 || !Integer.toString(bits).equals(parts[1])) return null;
        String expected = rawExactMarker(parts[0], bits, parts[2], rate, channels);
        if (expected == null || !java.security.MessageDigest.isEqual(codecs.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                expected.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) return null;
        return "rawcue:" + parts[0] + ":" + bits + ":" + parts[2];
    }
    /** Raw bypass exhaustion is distinct from final window EOS. Only a single,
     * unambiguous output epoch and fully consumed, strictly ordered samples
     * qualify. Call after the upstream bypass render loop has returned. */
    public static final class RawEndProof {
        private Epoch epoch;
        private long acceptedTime = Long.MIN_VALUE, pendingTime = Long.MIN_VALUE;
        private boolean invalid;
        public void reset() { epoch = null; acceptedTime = pendingTime = Long.MIN_VALUE; invalid = false; }
        public void observe(Epoch before, Epoch after, boolean eligible, long timeUs, boolean consumed) {
            if (invalid) return;
            if (!eligible || before == null || before != after || !before.content ||
                    before.streamOffsetUs == Long.MIN_VALUE || timeUs < before.streamOffsetUs ||
                    before.encoderDelay != 0 || before.encoderPadding != 0 ||
                    (epoch != null && epoch != before) ||
                    (pendingTime != Long.MIN_VALUE && pendingTime != timeUs) ||
                    timeUs <= acceptedTime) { invalid = true; return; }
            epoch = before;
            if (consumed) { acceptedTime = timeUs; pendingTime = Long.MIN_VALUE; }
            else pendingTime = timeUs;
        }
        public Epoch exhausted(Epoch current, boolean bypass, boolean readToEnd,
                long lastSourceTime, long largestQueuedTime) {
            return !invalid && bypass && readToEnd && current != null && current == epoch &&
                    pendingTime == Long.MIN_VALUE && acceptedTime != Long.MIN_VALUE &&
                    lastSourceTime == acceptedTime && largestQueuedTime == acceptedTime ? epoch : null;
        }
    }
    public interface SinkPort {
        void onRendererPcmEpoch(Epoch epoch);
        default void onRendererInputSourceSignature(String signature) {}
        /** Actual decoder output; not a lookahead input notification. */
        default void onRendererOutputSourceSignature(Epoch epoch, String signature) {}
        void onRendererProcessingPeriod(Epoch epoch);
        void onRendererPositionReset(Epoch seekEpoch);
        void onRendererSourceBoundary(Epoch predecessor, Epoch successor, boolean latestUnambiguous);
    }
    private final ArrayDeque<Epoch> pending = new ArrayDeque<>();
    private Epoch latest, active, predecessor;
    private boolean ambiguous;
    public void announced(Object id, long sequence, boolean content) {
        announced(id, sequence, content, false, -1, -1);
    }
    public void announced(Object id, long sequence, boolean content, boolean atStart, int delay, int padding) {
        announced(id, sequence, content, atStart, delay, padding, -1, -1);
    }
    public void announced(Object id, long sequence, boolean content, boolean atStart, int delay, int padding, int rate, int channels) {
        announced(id, sequence, content, atStart, delay, padding, rate, channels, Long.MIN_VALUE);
    }
    public void announced(Object id, long sequence, boolean content, boolean atStart, int delay, int padding, int rate, int channels, long offsetUs) {
        announced(id, sequence, content, atStart, delay, padding, rate, channels, offsetUs, null);
    }
    public void announced(Object id, long sequence, boolean content, boolean atStart, int delay, int padding, int rate, int channels, long offsetUs, Object gainKey) {
        announced(id, sequence, content, atStart, delay, padding, rate, channels, offsetUs, gainKey, null);
    }
    public void announced(Object id, long sequence, boolean content, boolean atStart, int delay, int padding, int rate, int channels, long offsetUs, Object gainKey, String sourceSignature) {
        if (ambiguous) return;
        if (id == null || pending.size() >= 32) { fail(); return; }
        latest = new Epoch(id, sequence, content, atStart, delay, padding, rate, channels, offsetUs, gainKey, sourceSignature);
        pending.addLast(latest);
    }
    /** True only for an actual processed boundary between distinct content occurrences. */
    public boolean processed() {
        if (ambiguous) return false;
        Epoch next = pending.pollFirst();
        if (next == null) { fail(); return false; }
        Epoch previous = active;
        predecessor = previous;
        active = next;
        return previous != null && previous.content && next.content && previous.windowSequence >= 0
                && next.windowSequence >= 0 && previous.windowSequence != next.windowSequence;
    }
    public Epoch processedEpoch() { return ambiguous ? null : active; }
    /** Media3's output stream offset corroborates the FIFO; it never selects a
     * different occurrence, even when two streams happen to share an offset. */
    public Epoch processedEpochForOffset(long offsetUs) {
        Epoch e = processedEpoch();
        return e != null && offsetUs != Long.MIN_VALUE && e.streamOffsetUs == offsetUs ? e : null;
    }
    public Epoch predecessor() { return ambiguous ? null : predecessor; }
    /** While a future source is queued, do not issue new diagnostic tickets for either source. */
    public Epoch observable() {
        return !ambiguous && pending.isEmpty() && active != null && active == latest && active.content
                ? active : null;
    }
    /** Media3 collapses its pending output stream list on reset. A non-keyframe reset
     * can preserve codec buffers: do not attribute these to the most recent period. */
    public void positionReset(boolean sampleStreamReset) { positionReset(sampleStreamReset, Long.MIN_VALUE); }
    /** A seek may re-arm trim only when the prior processed stream was the unique
     * stream and its renderer-time offset is known. Lookahead is not proof. */
    public Epoch positionReset(boolean sampleStreamReset, long rendererPositionUs) {
        // Identity and position are separate. A single initial announcement has
        // no earlier output to confuse with it when the codec is reset to a keyframe.
        boolean unique = !ambiguous && latest != null &&
                ((pending.isEmpty() && active == latest) ||
                 (active == null && pending.size() == 1 && pending.peekFirst() == latest));
        boolean known = unique && latest.content && latest.streamOffsetUs != Long.MIN_VALUE &&
                rendererPositionUs != Long.MIN_VALUE && rendererPositionUs >= latest.streamOffsetUs;
        pending.clear(); predecessor = null;
        if (ambiguous || latest == null) return null;
        if (!sampleStreamReset || !unique) { fail(); return null; }
        latest = new Epoch(latest.periodId, latest.windowSequence, latest.content,
                known && rendererPositionUs == latest.streamOffsetUs, latest.encoderDelay, latest.encoderPadding,
                latest.sampleRate, latest.channelCount, latest.streamOffsetUs, latest.gainKey, latest.sourceSignature);
        active = latest;
        return known ? active : null;
    }
    public void clear() { pending.clear(); latest = active = predecessor = null; ambiguous = false; }
    private void fail() { pending.clear(); latest = active = predecessor = null; ambiguous = true; }
}
