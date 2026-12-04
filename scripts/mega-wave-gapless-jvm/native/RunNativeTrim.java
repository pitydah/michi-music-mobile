package org.michimusic.player.wave2;

import androidx.media3.common.audio.AudioProcessor.AudioFormat;
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

public final class RunNativeTrim {
    private static int checks;
    private static void yes(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
    private static byte[] pcm(int frames, int width, int seed) {
        byte[] bytes = new byte[frames * width];
        new Random(seed).nextBytes(bytes);
        return bytes;
    }
    private static void output(Wave2NativeGaplessTrimmer t, ByteArrayOutputStream dst) {
        ByteBuffer b = t.getOutput();
        byte[] bytes = new byte[b.remaining()]; b.get(bytes); dst.writeBytes(bytes);
    }
    private static void push(Wave2NativeGaplessTrimmer t, ByteArrayOutputStream dst, byte[] bytes, int width) {
        int pos = 0;
        int[] cuts = {1, 2, 17, 3, 41, 7}; int index = 0;
        while (pos < bytes.length) {
            int n = Math.min(bytes.length-pos, width * cuts[index++ % cuts.length]);
            // Non-zero buffer position; format is raw bytes, including Float NaN payloads.
            ByteBuffer b = ByteBuffer.allocateDirect(n+7); b.position(7); b.put(bytes,pos,n); b.flip(); b.position(7);
            t.queueInput(b); if (b.hasRemaining()) throw new AssertionError("input not consumed");
            output(t,dst); pos += n;
        }
    }
    private static void finish(Wave2NativeGaplessTrimmer t, ByteArrayOutputStream dst) {
        t.queueEndOfStream(); output(t,dst); output(t,dst);
        if (!t.isEnded()) throw new AssertionError("end not drained");
    }
    private static byte[] cut(byte[] bytes, int width, int delay, int pad) {
        return Arrays.copyOfRange(bytes, width*delay, bytes.length-width*pad);
    }
    public static void main(String[] args) throws Exception {
        for (int enc : new int[]{2,21,22,4}) for (int ch : new int[]{1,2,6}) {
            AudioFormat f = new AudioFormat(48000,ch,enc); int width = f.bytesPerFrame;
            byte[] a=pcm(121,width,enc), b=pcm(173,width,enc+1);
            var t = new Wave2NativeGaplessTrimmer(); var dst = new ByteArrayOutputStream();
            t.setTrimFrameCount(7,11); t.configure(f); t.flush();
            push(t,dst,Arrays.copyOfRange(a,0,93*width),width);
            // Configure successor while predecessor still has pending input.
            t.setTrimFrameCount(3,19); t.configure(f);
            push(t,dst,Arrays.copyOfRange(a,93*width,a.length),width);
            finish(t,dst);
            yes(Arrays.equals(dst.toByteArray(),cut(a,width,7,11)),"transition trim "+enc+"/"+ch);
            yes(t.getTrimmedFrameCount()==18,"first trim count");
            t.flush(); dst.reset(); push(t,dst,b,width);
            t.markFinalTrackEnd(); finish(t,dst);
            yes(Arrays.equals(dst.toByteArray(),cut(b,width,3,19)),"terminal trim "+enc+"/"+ch);
            yes(t.getTrimmedFrameCount()==40,"cumulative trim count");
            t.queueEndOfStream(); output(t,dst);
            yes(t.getTrimmedFrameCount()==40,"repeated EOS idempotent");
            t.reset(); t.setTrimFrameCount(0,0);
            yes(t.configure(f)==AudioFormat.NOT_SET,"zero trim inactive");
        }
        AudioFormat f = new AudioFormat(48000,2,22); int w=f.bytesPerFrame;
        var t = new Wave2NativeGaplessTrimmer(); var dst = new ByteArrayOutputStream();
        t.setTrimFrameCount(4,9); t.configure(f); t.flush();
        byte[] a=pcm(40,w,7); push(t,dst,a,w); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(a,w,4,0)),"internal drain retains valid audio");
        t.flush(); dst.reset(); byte[] b=pcm(40,w,8); push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(b,w,0,9)),"internal drain does not retrim start");
        t.reset(); t.setTrimFrameCount(0,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.queueEndOfStream(); t.markFinalTrackEnd(); output(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(a,w,0,9)),"late final marker discards still-retained tail");
        yes(t.isEnded() && t.getTrimmedFrameCount()==9,"late final marker accounting");
        t.reset(); t.setTrimFrameCount(20,20); t.configure(f); t.flush(); dst.reset();
        push(t,dst,pcm(25,w,1),w); t.markFinalTrackEnd(); finish(t,dst);
        yes(dst.size()==0 && t.getTrimmedFrameCount()==25,"short source emits no padding");
        // A parameter drain immediately before terminal EOS must never emit padding.
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.markParameterDrain(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(a,w,4,9)),"parameter drain holds tail");
        yes(t.getRetainedParameterFrames()==9,"checkpoint held frame count");
        t.markFinalTrackEnd(); finish(t,dst);
        yes(t.getTrimmedFrameCount()==13,"final after parameter drain trims once");
        yes(Arrays.equals(dst.toByteArray(),cut(a,w,4,9)),"no final padding leak");
        // A same-format continuation must emit the retained prefix before new PCM.
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.markParameterDrain(); finish(t,dst); t.flush();
        push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
        byte[] joined=Arrays.copyOf(a,a.length+b.length); System.arraycopy(b,0,joined,a.length,b.length);
        yes(Arrays.equals(dst.toByteArray(),cut(joined,w,4,9)),"parameter continuation PCM exact");
        yes(t.getTrimmedFrameCount()==13,"continuation trim count");
        // A destructive flush clears retained bytes but may not claim codec trim.
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.markParameterDrain(); finish(t,dst); t.discardForDiscontinuity(); t.flush(); dst.reset();
        push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(b,w,0,9)),"seek does not replay retained PCM");
        yes(t.getTrimmedFrameCount()==13,"destructive discard not codec trim");
        // Media3 timestamp-only resync must keep the tail, even after a previous
        // parameter drain and before a final EOS with no new samples.
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.markParameterDrain(); finish(t,dst); t.flush();
        t.markTimestampResyncDrain(); finish(t,dst);
        yes(t.getRetainedParameterFrames()==9,"timestamp resync preserves padding window");
        t.markFinalTrackEnd(); finish(t,dst);
        yes(t.getTrimmedFrameCount()==13,"timestamp resync late terminal trim once");
        yes(Arrays.equals(dst.toByteArray(),cut(a,w,4,9)),"timestamp resync no padding leak");
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.markTimestampResyncDrain(); finish(t,dst); t.flush();
        push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(joined,w,4,9)),"timestamp resync continuation exact");
        // Renderer-confirmed same-format occurrence boundary: old padding is dropped
        // and next occurrence re-arms priming even without a configure callback.
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.markSourceBoundary(true); t.markTimestampResyncDrain(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(a,w,4,9)),"same-config boundary drops old padding");
        t.flush(); dst.reset(); push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(b,w,4,9)),"same-config new occurrence rearms delay");
        yes(t.getTrimmedFrameCount()==26,"both occurrence trim counts exactly once");
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.markSourceBoundary(true); t.discardForDiscontinuity(); t.flush(); dst.reset();
        push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(b,w,0,9)),"seek cancels pending occurrence rearm");
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.markSourceBoundary(false); finish(t,dst); t.flush(); dst.reset();
        push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(b,w,0,9)),"unknown successor delay is not rearmed");
        // A repeated decoder configuration without a renderer source boundary
        // must not trim the priming again or drop the retained mid-track PCM.
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.setTrimFrameCount(4,9); t.configure(f); finish(t,dst);
        yes(t.getRetainedParameterFrames()==9,"identical reconfigure keeps rolling tail");
        t.flush(); push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(joined,w,4,9)),"identical reconfigure does not retrim");
        yes(t.getTrimmedFrameCount()==13,"identical reconfigure trim accounting");
        // Explicit renderer seek markers are applied after destructive flush and
        // before first input. A seek to zero re-arms delay; a middle seek does not.
        for (boolean atStart : new boolean[]{true,false}) {
            t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
            push(t,dst,a,w); t.discardForDiscontinuity(); t.flush(); dst.reset();
            yes(t.applyConfirmedSeekPosition(atStart,4,9),"confirmed seek applies actual trim");
            push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
            yes(Arrays.equals(dst.toByteArray(),cut(b,w,atStart?4:0,9)),"seek PCM exact");
        }
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        yes(!t.applyConfirmedSeekPosition(true,7,9),"seek metadata mismatch does not rearm");
        // Successor metadata cannot replace active duration before activation.
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush();
        long firstDuration=t.getDurationAfterProcessorApplied(1_000_000);
        t.setTrimFrameCount(8,17); t.configure(f);
        yes(t.getDurationAfterProcessorApplied(1_000_000)==firstDuration,"pending metadata isolated");
        for (int n:new int[]{-1,65537,Integer.MAX_VALUE}) {
            t.reset(); t.setTrimFrameCount(n,0);
            boolean denied=false; try{t.configure(f);}catch(UnhandledAudioFormatException e){denied=true;}
            yes(denied,"bad delay "+n);
            t.reset(); t.setTrimFrameCount(0,n); denied=false; try{t.configure(f);}catch(UnhandledAudioFormatException e){denied=true;}
            yes(denied,"bad padding "+n);
        }
        t.reset(); t.setTrimFrameCount(1,1); t.configure(f); t.flush();
        boolean denied=false; try{t.queueInput(ByteBuffer.allocate(w+1));}catch(IllegalArgumentException e){denied=true;}
        yes(denied,"partial frame rejected");
        t.reset(); t.setTrimFrameCount(4,9); t.configure(f); t.flush(); dst.reset();
        push(t,dst,a,w); t.markSourceBoundary(true); finish(t,dst);
        ByteBuffer late=ByteBuffer.allocate(w); boolean lateDenied=false;
        try{t.queueInput(late);}catch(IllegalStateException e){lateDenied=true;}
        yes(lateDenied && late.position()==0,"terminal source cannot consume successor before flush");
        t.flush(); dst.reset(); push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
        yes(Arrays.equals(dst.toByteArray(),cut(b,w,4,9)),"successor trim after explicit flush");
        // A confirmed seek is single-use and must precede ANY PCM, including priming-only input.
        for (int padding : new int[]{0,9}) {
            t.reset(); t.setTrimFrameCount(4,padding); t.configure(f); t.flush(); dst.reset();
            yes(t.applyConfirmedSeekPosition(true,4,padding),"first seek confirmation");
            yes(!t.applyConfirmedSeekPosition(false,4,padding),"duplicate seek cannot change delay");
            push(t,dst,pcm(1,w,21),w);
            yes(!t.applyConfirmedSeekPosition(true,4,padding),"seek after priming rejected");
            t.discardForDiscontinuity(); t.flush(); dst.reset();
            yes(t.applyConfirmedSeekPosition(false,4,padding),"new flush grants one seek");
            push(t,dst,b,w); t.markFinalTrackEnd(); finish(t,dst);
            yes(Arrays.equals(dst.toByteArray(),cut(b,w,0,padding)),"midtrack seek preserves PCM");
            t.reset(); t.setTrimFrameCount(4,padding); t.configure(f); t.flush(); dst.reset();
            push(t,dst,pcm(1,w,22),w);
            yes(!t.applyConfirmedSeekPosition(true,4,padding),"no late first confirmation after priming");
        }
        // Every length around delay+padding, including a source with no useful PCM,
        // followed by two distinct occurrences. No inherited priming or padding.
        for (int enc : new int[]{2,21,22,4}) for (int ch : new int[]{1,2,6}) {
            AudioFormat fmt=new AudioFormat(48000,ch,enc); int width=fmt.bytesPerFrame;
            for(int n=0;n<=18;n++) {
                t.reset(); t.setTrimFrameCount(4,9); t.configure(fmt); t.flush(); dst.reset();
                byte[] shortSource=pcm(n,width,n+1);
                push(t,dst,shortSource,width); t.markSourceBoundary(true); finish(t,dst);
                int kept=Math.max(0,n-13);
                yes(dst.size()==kept*width,"short occurrence PCM length");
                if(kept>0) yes(Arrays.equals(dst.toByteArray(),cut(shortSource,width,4,9)),"short PCM exact");
                yes(t.getTrimmedFrameCount()==n-kept,"short trim accounting");
                t.flush(); dst.reset(); byte[] next=pcm(32,width,n+100);
                push(t,dst,next,width); t.markSourceBoundary(true); finish(t,dst);
                yes(Arrays.equals(dst.toByteArray(),cut(next,width,4,9)),"short predecessor cannot affect successor");
                t.flush(); dst.reset(); push(t,dst,next,width); t.markFinalTrackEnd(); finish(t,dst);
                yes(Arrays.equals(dst.toByteArray(),cut(next,width,4,9)),"third occurrence exact");
                yes(t.getTrimmedFrameCount()==n-kept+26,"three occurrences trim once");
            }
        }
        // Exclusive integer path: exact source bytes across sample rates, widths and seek positions.
        for(int rate:new int[]{44100,96000,192000}) for(int enc:new int[]{2,21,22}) for(int ch:new int[]{1,2})
          for(int delay:new int[]{0,1,7,31}) for(int pad:new int[]{1,9,31}) for(boolean atStart:new boolean[]{true,false}) {
            var tr=new Wave2NativeGaplessTrimmer();var bytes=new ByteArrayOutputStream();var fmt=new AudioFormat(rate,ch,enc);
            int width=fmt.bytesPerFrame;byte[] payload=pcm(79,width,rate+enc+ch+delay+pad);
            tr.setTrimFrameCount(delay,pad);tr.configure(fmt);tr.flush();
            yes(tr.applyConfirmedSeekPosition(atStart,delay,pad),"exclusive seek contract");
            push(tr,bytes,payload,width);tr.markFinalTrackEnd();finish(tr,bytes);
            yes(Arrays.equals(bytes.toByteArray(),cut(payload,width,atStart?delay:0,pad)),"exclusive byte-exact sample window");
            yes(tr.getTrimmedFrameCount()==(atStart?delay:0)+pad,"exclusive trim counted once");
          }
        System.out.println("WAVE2_NATIVE_GAPLESS="+checks+"/"+checks+" PASS (Media3 shape stubs)");
    }
}
