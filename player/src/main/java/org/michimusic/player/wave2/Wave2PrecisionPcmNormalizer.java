package org.michimusic.player.wave2;

import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.audio.AudioProcessor.AudioFormat;
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException;
import androidx.media3.common.util.UnstableApi;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Lossless representation adaptation AFTER trimming/channel mapping and BEFORE DSP.
 * Never truncate high-resolution PCM or send a private encoding to Media3. */
@UnstableApi
public final class Wave2PrecisionPcmNormalizer extends BaseAudioProcessor {
    public static int normalizedEncoding(int encoding) {
        switch (encoding) {
            case C.ENCODING_PCM_8BIT:
            case C.ENCODING_PCM_16BIT_BIG_ENDIAN: return C.ENCODING_PCM_16BIT;
            case C.ENCODING_PCM_24BIT_BIG_ENDIAN: return C.ENCODING_PCM_24BIT;
            case C.ENCODING_PCM_32BIT_BIG_ENDIAN: return C.ENCODING_PCM_32BIT;
            case C.ENCODING_PCM_16BIT:
            case C.ENCODING_PCM_24BIT:
            case C.ENCODING_PCM_32BIT:
            case C.ENCODING_PCM_FLOAT: return encoding;
            default: return C.ENCODING_INVALID;
        }
    }
    public static boolean isHighResolution(int encoding) {
        int normalized = normalizedEncoding(encoding);
        return normalized == C.ENCODING_PCM_24BIT || normalized == C.ENCODING_PCM_32BIT
            || normalized == C.ENCODING_PCM_FLOAT;
    }
    @Override protected AudioFormat onConfigure(AudioFormat input) throws UnhandledAudioFormatException {
        int encoding = normalizedEncoding(input.encoding);
        if (encoding == C.ENCODING_INVALID || input.channelCount < 1 || input.channelCount > 8
                || input.bytesPerFrame <= 0 || input.sampleRate < 8000 || input.sampleRate > 384000) {
            throw new UnhandledAudioFormatException(input);
        }
        return encoding == input.encoding ? AudioFormat.NOT_SET
            : new AudioFormat(input.sampleRate, input.channelCount, encoding);
    }
    @Override public void queueInput(ByteBuffer input) {
        if (!input.hasRemaining()) return;
        int frameBytes = inputAudioFormat.bytesPerFrame;
        if (inputAudioFormat.channelCount <= 0 || frameBytes <= 0)
            throw new IllegalStateException("PCM normalizer not configured");
        int width = frameBytes / inputAudioFormat.channelCount;
        if (width < 1 || frameBytes <= 0 || input.remaining() % frameBytes != 0)
            throw new IllegalArgumentException("Incomplete PCM frame before DSP");
        int encoding = inputAudioFormat.encoding;
        if (encoding != C.ENCODING_PCM_8BIT && encoding != C.ENCODING_PCM_16BIT_BIG_ENDIAN
                && encoding != C.ENCODING_PCM_24BIT_BIG_ENDIAN && encoding != C.ENCODING_PCM_32BIT_BIG_ENDIAN)
            throw new IllegalStateException("Inactive PCM normalizer called");
        int frames = input.remaining() / frameBytes;
        int bytes = Math.multiplyExact(frames, outputAudioFormat.bytesPerFrame);
        if (bytes > 16 * 1024 * 1024) throw new IllegalArgumentException("PCM normalization buffer too large");
        ByteBuffer output = replaceOutputBuffer(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (encoding == C.ENCODING_PCM_8BIT) {
            // Android PCM8 is unsigned; shift the centered integer exactly into PCM16.
            while (input.hasRemaining()) output.putShort((short)(((input.get() & 255) - 128) << 8));
        } else {
            while (input.hasRemaining()) {
                int start = input.position();
                for (int i = width - 1; i >= 0; i--) output.put(input.get(start + i));
                input.position(start + width);
            }
        }
        output.flip();
    }
}
