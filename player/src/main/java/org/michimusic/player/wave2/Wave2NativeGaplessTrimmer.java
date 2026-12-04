/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * Modified for Michi Wave2: explicit terminal EOS, bounded native PCM trim.
 */
package org.michimusic.player.wave2;

import androidx.media3.common.audio.AudioProcessor.AudioFormat;
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import java.nio.ByteBuffer;

/**
 * Single byte-exact trim owner for the opt-in precision sink. The renderer's
 * encoderDelay/encoderPadding are the only trim metadata. The sink marks a
 * final source EOS explicitly; a mid-stream drain is not a track boundary.
 * No PCM conversion and no physical gapless/bit-perfect assertion.
 * Adapted algorithm from Media3 1.9.0 TrimmingAudioProcessor (Apache-2.0).
 */
@UnstableApi
public final class Wave2NativeGaplessTrimmer extends BaseAudioProcessor {
    private static final int MAX_TRIM_FRAMES = 65_536;
    private static final int MAX_TRIM_BYTES = 2 * 1024 * 1024;
    private int pendingDelay, pendingPadding;
    private boolean reconfigurationPending, finalTrackEnd;
    // A parameter-only drain is not a source boundary. Keep the rolling padding
    // window until more source frames arrive, or an actual terminal EOS drops it.
    private boolean parameterDrain;
    private boolean nextOccurrence;
    private boolean receivedInputSinceFlush, seekPositionApplied;
    private int activeDelay, activePadding;
    private int delayBytes, tailSize;
    private byte[] tail = new byte[0];
    private long trimmedFrames;

    public void setTrimFrameCount(int delay, int padding) {
        pendingDelay = delay;
        pendingPadding = padding;
    }

    /** Called ONLY by the sink's final EOS entry, before queuing pipeline EOS. */
    public void markFinalTrackEnd() {
        finalTrackEnd = true;
        // A pipeline may already be draining an intermediate EOS. Its queueEndOfStream
        // is idempotent, so discard a still-retained tail here as well.
        if (super.isEnded()) discardTail();
    }

    /** A processed content-window change, not a timestamp jump or UI transition.
     * If Media3 reuses an identical sink configuration, rearm its one trim owner
     * for the next occurrence. A new configuration takes precedence. */
    public void markSourceBoundary(boolean rearmIdenticalTrim) {
        nextOccurrence = rearmIdenticalTrim;
        markFinalTrackEnd();
    }

    /** Renderer-only marker, before the parameter drain (never a seek/reset). */
    public void markParameterDrain() {
        if (!reconfigurationPending && !finalTrackEnd) parameterDrain = true;
    }

    /** The sink's timing-only drain is distinct from a destructive flush. A pending
     * configuration or final EOS still wins. This is not proof of stream identity. */
    public void markTimestampResyncDrain() {
        markParameterDrain();
    }

    /** Retained source frames precede the next input timestamp. */
    public int getRetainedParameterFrames() {
        return parameterDrain && !reconfigurationPending && !finalTrackEnd
                && inputAudioFormat.bytesPerFrame > 0
                ? tailSize / inputAudioFormat.bytesPerFrame : 0;
    }

    /** Destructive sink flush: held bytes are abandoned, NOT codec trim. */
    public void discardForDiscontinuity() {
        parameterDrain = false;
        nextOccurrence = false;
        tailSize = 0;
    }

    /** Apply once, immediately before first PCM after a renderer-confirmed seek.
     * Actual activated decoder metadata, not the seek timestamp, controls trim size. */
    public boolean applyConfirmedSeekPosition(boolean atStart, int delay, int padding) {
        if (receivedInputSinceFlush || seekPositionApplied || reconfigurationPending || finalTrackEnd || parameterDrain || nextOccurrence || tailSize != 0 ||
                activeDelay != delay || activePadding != padding || inputAudioFormat.bytesPerFrame <= 0) return false;
        delayBytes = atStart ? activeDelay * inputAudioFormat.bytesPerFrame : 0;
        seekPositionApplied = true;
        return true;
    }

    public long getTrimmedFrameCount() { return trimmedFrames; }
    public void resetTrimmedFrameCount() { trimmedFrames = 0; }

    @Override public long getDurationAfterProcessorApplied(long durationUs) {
        if (inputAudioFormat.sampleRate <= 0) return durationUs;
        long trim = (long) activeDelay + activePadding;
        return Math.max(0L, durationUs - Util.sampleCountToDurationUs(trim, inputAudioFormat.sampleRate));
    }

    @Override protected AudioFormat onConfigure(AudioFormat format) throws UnhandledAudioFormatException {
        int frameBytes = format.bytesPerFrame;
        if (!Util.isEncodingLinearPcm(format.encoding) || frameBytes <= 0 || format.sampleRate <= 0
                || pendingDelay < 0 || pendingPadding < 0
                || pendingDelay > MAX_TRIM_FRAMES || pendingPadding > MAX_TRIM_FRAMES
                || (long) frameBytes * pendingDelay > MAX_TRIM_BYTES
                || (long) frameBytes * pendingPadding > MAX_TRIM_BYTES) {
            throw new UnhandledAudioFormatException(format);
        }
        // An identical configure is not a new source. Preserve the remaining
        // priming and rolling padding until a renderer boundary actually arrives.
        // A terminal source marker or a geometry/trim change still requires a
        // pending configuration, activated only at the next pipeline flush.
        boolean same = format.equals(inputAudioFormat) && pendingDelay == activeDelay &&
                pendingPadding == activePadding && !finalTrackEnd;
        reconfigurationPending = !same;
        if (same) parameterDrain = true;
        return pendingDelay == 0 && pendingPadding == 0 ? AudioFormat.NOT_SET : format;
    }

    @Override protected void onFlush() {
        boolean retain = parameterDrain && !reconfigurationPending && !finalTrackEnd;
        if (reconfigurationPending) {
            reconfigurationPending = false;
            int bytes = inputAudioFormat.bytesPerFrame;
            activeDelay = pendingDelay;
            activePadding = pendingPadding;
            tail = new byte[activePadding * bytes];
            delayBytes = activeDelay * bytes;
        } else if (nextOccurrence && finalTrackEnd) {
            // Same configuration, distinct source. Previous tail was resolved by EOS.
            delayBytes = activeDelay * inputAudioFormat.bytesPerFrame;
        }
        nextOccurrence = false;
        if (!retain) tailSize = 0;
        parameterDrain = false;
        finalTrackEnd = false;
        receivedInputSinceFlush = seekPositionApplied = false;
        // Same-format midstream flush preserves remaining start trim like Media3.
        // Seek-to-start/non-zero before priming requires stream-position metadata;
        // no inference from the sink's global presentation time.
    }

    @Override public void queueInput(ByteBuffer input) {
        if (!input.hasRemaining()) return;
        if (finalTrackEnd) throw new IllegalStateException("PCM after terminal trim boundary without flush");
        int frameBytes = inputAudioFormat.bytesPerFrame;
        if (frameBytes <= 0 || input.remaining() % frameBytes != 0)
            throw new IllegalArgumentException("Incomplete PCM frame");
        receivedInputSinceFlush = true;
        int skip = Math.min(delayBytes, input.remaining());
        input.position(input.position() + skip);
        delayBytes -= skip;
        trimmedFrames += skip / frameBytes;
        if (!input.hasRemaining()) return;
        int remaining = input.remaining();
        int emit = (int) Math.max(0L, (long) tailSize + remaining - tail.length);
        ByteBuffer output = replaceOutputBuffer(emit);
        int fromTail = Math.min(emit, tailSize);
        output.put(tail, 0, fromTail);
        int fromInput = emit - fromTail;
        int originalLimit = input.limit();
        input.limit(input.position() + fromInput);
        output.put(input);
        input.limit(originalLimit);
        tailSize -= fromTail;
        System.arraycopy(tail, fromTail, tail, 0, tailSize);
        int retain = input.remaining();
        input.get(tail, tailSize, retain);
        tailSize += retain;
        output.flip();
    }

    @Override protected void onQueueEndOfStream() {
        if (reconfigurationPending || finalTrackEnd) discardTail();
    }

    private void discardTail() {
        if (tailSize > 0) trimmedFrames += tailSize / inputAudioFormat.bytesPerFrame;
        tailSize = 0;
    }

    @Override public ByteBuffer getOutput() {
        // Parameter/discontinuity drains must not lose retained valid audio.
        // A terminal EOS or actual reconfiguration never emits the padding.
        if (super.isEnded() && tailSize > 0) {
            if (finalTrackEnd || reconfigurationPending) discardTail();
            else if (!parameterDrain) {
                replaceOutputBuffer(tailSize).put(tail, 0, tailSize).flip();
                tailSize = 0;
            }
        }
        return super.getOutput();
    }

    @Override public boolean isEnded() { return super.isEnded() && (tailSize == 0 || (parameterDrain && !finalTrackEnd && !reconfigurationPending)); }

    @Override protected void onReset() {
        pendingDelay = pendingPadding = delayBytes = tailSize = 0;
        reconfigurationPending = finalTrackEnd = parameterDrain = nextOccurrence = false;
        activeDelay = activePadding = 0;
        receivedInputSinceFlush = seekPositionApplied = false;
        trimmedFrames = 0;
        tail = new byte[0];
    }
}
