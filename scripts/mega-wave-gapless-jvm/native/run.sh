#!/usr/bin/env bash
set -Eeuo pipefail
ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
S="$TMP/src/androidx/media3/common"; mkdir -p "$S/audio" "$S/util" "$TMP/src/androidx/annotation" "$TMP/src/android/content" "$TMP/src/android/media" "$TMP/src/android/os" "$TMP/src/androidx/media3/exoplayer/audio" "$TMP/src/androidx/media3/exoplayer/mediacodec"
cat > "$S/C.java" <<'JAVA'
package androidx.media3.common;
public final class C {public static final int CRYPTO_TYPE_NONE=0,ENCODING_INVALID=0,ENCODING_PCM_8BIT=3,ENCODING_PCM_16BIT=2,ENCODING_PCM_24BIT=21,ENCODING_PCM_32BIT=22,ENCODING_PCM_FLOAT=4,ENCODING_PCM_16BIT_BIG_ENDIAN=0x10000000,ENCODING_PCM_24BIT_BIG_ENDIAN=0x50000000,ENCODING_PCM_32BIT_BIG_ENDIAN=0x60000000;}
JAVA
cat > "$S/Format.java" <<'JAVA'
package androidx.media3.common;
public final class Format {public static final int NO_VALUE=-1; public final String sampleMimeType; public final int pcmEncoding; public final String codecs; public final Object drmInitData=null; public final int cryptoType=0; public final java.util.List<byte[]> initializationData=java.util.Collections.emptyList(); public final Metadata metadata=null; public final int encoderDelay=0,encoderPadding=0,sampleRate=48000,channelCount=2; public Format(String m,int e){this(m,e,null);} public Format(String m,int e,String c){sampleMimeType=m;pcmEncoding=e;codecs=c;}}
JAVA
cat > "$S/Metadata.java" <<'JAVA'
package androidx.media3.common;
public final class Metadata { public interface Entry {} public int length(){return 0;} public Entry get(int i){return null;} }
JAVA
cat > "$S/PlaybackException.java" <<'JAVA'
package androidx.media3.common; public class PlaybackException {public static final int ERROR_CODE_AUDIO_TRACK_WRITE_FAILED=5002;}
JAVA
cat > "$S/MimeTypes.java" <<'JAVA'
package androidx.media3.common;
public final class MimeTypes {public static final String AUDIO_RAW="audio/raw",AUDIO_FLAC="audio/flac",AUDIO_ALAC="audio/alac",AUDIO_WAV="audio/wav";}
JAVA
cat > "$TMP/src/androidx/annotation/Nullable.java" <<'JAVA'
package androidx.annotation; public @interface Nullable {}
JAVA
cat > "$TMP/src/android/content/Context.java" <<'JAVA'
package android.content; public class Context {}
JAVA
cat > "$TMP/src/android/os/Handler.java" <<'JAVA'
package android.os; public class Handler {}
JAVA
cat > "$TMP/src/android/media/MediaFormat.java" <<'JAVA'
package android.media; import java.util.HashMap; public final class MediaFormat {public static final String KEY_PCM_ENCODING="pcm-encoding",KEY_SAMPLE_RATE="sample-rate",KEY_CHANNEL_COUNT="channel-count"; private final HashMap<String,Integer> values=new HashMap<>();public boolean containsKey(String k){return values.containsKey(k);}public int getInteger(String k){return values.get(k);}public void setInteger(String k,int v){values.put(k,v);}}
JAVA
cat > "$TMP/src/androidx/media3/exoplayer/mediacodec/MediaCodecSelector.java" <<'JAVA'
package androidx.media3.exoplayer.mediacodec; public interface MediaCodecSelector {}
JAVA
cat > "$TMP/src/androidx/media3/exoplayer/audio/AudioSink.java" <<'JAVA'
package androidx.media3.exoplayer.audio; public interface AudioSink { class WriteException extends Exception {public androidx.media3.common.Format format;} }
JAVA
cat > "$TMP/src/androidx/media3/exoplayer/audio/AudioRendererEventListener.java" <<'JAVA'
package androidx.media3.exoplayer.audio; public interface AudioRendererEventListener {}
JAVA
mkdir -p "$TMP/src/androidx/media3/exoplayer/source"
cat > "$TMP/src/androidx/media3/exoplayer/ExoPlaybackException.java" <<'JAVA'
package androidx.media3.exoplayer; public class ExoPlaybackException extends Exception {}
JAVA
cat > "$TMP/src/androidx/media3/exoplayer/FormatHolder.java" <<'JAVA'
package androidx.media3.exoplayer; public class FormatHolder {public androidx.media3.common.Format format;}
JAVA
cat > "$TMP/src/androidx/media3/exoplayer/DecoderReuseEvaluation.java" <<'JAVA'
package androidx.media3.exoplayer; public class DecoderReuseEvaluation {}
JAVA
cat > "$TMP/src/androidx/media3/exoplayer/source/MediaSource.java" <<'JAVA'
package androidx.media3.exoplayer.source;
public interface MediaSource { final class MediaPeriodId { public final Object periodUid; public final long windowSequenceNumber; public MediaPeriodId(Object uid,long seq){periodUid=uid;windowSequenceNumber=seq;} public boolean isAd(){return false;} } }
JAVA
cat > "$TMP/src/androidx/media3/exoplayer/mediacodec/MediaCodecAdapter.java" <<'JAVA'
package androidx.media3.exoplayer.mediacodec; public interface MediaCodecAdapter {}
JAVA
cat > "$TMP/src/androidx/media3/exoplayer/audio/MediaCodecAudioRenderer.java" <<'JAVA'
package androidx.media3.exoplayer.audio;
import android.content.Context; import android.media.MediaFormat; import android.os.Handler; import androidx.media3.common.Format; import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
public class MediaCodecAudioRenderer {public long testOutputOffsetUs, testLastSourceTime=Long.MIN_VALUE, testLargestQueuedTime=Long.MIN_VALUE; public boolean testBypass=false,testReadToEnd=false,testConsumed=true; public int testState=2; protected static final int STATE_STARTED=2; public int getState(){return testState;} public boolean hasReadStreamToEnd(){return testReadToEnd;} public boolean isEnded(){return false;} protected final boolean isBypassEnabled(){return testBypass;} protected long getLastBufferInStreamPresentationTimeUs(){return testLastSourceTime;} protected long getLargestQueuedPresentationTimeUs(){return testLargestQueuedTime;} public void render(long p,long t)throws androidx.media3.exoplayer.ExoPlaybackException{} protected androidx.media3.exoplayer.ExoPlaybackException createRendererException(Throwable e,Format f,boolean recoverable,int code){return new androidx.media3.exoplayer.ExoPlaybackException();} protected final long getOutputStreamOffsetUs(){return testOutputOffsetUs;} protected void onOutputFormatChanged(Format fmt,MediaFormat mf)throws androidx.media3.exoplayer.ExoPlaybackException{} protected boolean processOutputBuffer(long p,long t,androidx.media3.exoplayer.mediacodec.MediaCodecAdapter c,java.nio.ByteBuffer b,int i,int f,int n,long pts,boolean d,boolean l,Format fmt)throws androidx.media3.exoplayer.ExoPlaybackException{return testConsumed;} public Object getTimeline(){return null;} public void experimentalEnableProcessedStreamChangedAtStart(){} protected void onStreamChanged(Format[] f,long start,long offset,androidx.media3.exoplayer.source.MediaSource.MediaPeriodId id)throws androidx.media3.exoplayer.ExoPlaybackException{} protected androidx.media3.exoplayer.DecoderReuseEvaluation onInputFormatChanged(androidx.media3.exoplayer.FormatHolder holder)throws androidx.media3.exoplayer.ExoPlaybackException{return null;} protected void onProcessedStreamChange(){} protected void onPositionReset(long p,boolean j,boolean r)throws androidx.media3.exoplayer.ExoPlaybackException{} protected void onReset(){} protected void onDisabled(){} public MediaCodecAudioRenderer(Context c,MediaCodecSelector s,boolean fallback,Handler h,AudioRendererEventListener l,AudioSink a){} protected MediaFormat getMediaFormat(Format f,String m,int size,float rate){MediaFormat x=new MediaFormat();x.setInteger(MediaFormat.KEY_PCM_ENCODING,4);return x;}}
JAVA
mkdir -p "$TMP/src/org/michimusic/player/metrology"
cat > "$TMP/src/org/michimusic/player/metrology/SignalTruthFlacMd5Verifier.java" <<'JAVA'
package org.michimusic.player.metrology;
public final class SignalTruthFlacMd5Verifier {
 public static final class StreamInfo { public int getBitsPerSample(){return 0;} public int getSampleRateHz(){return 0;} public int getChannels(){return 0;} }
 public static final class CompanionClass { public StreamInfo parseStreamInfo(byte[] data){return null;} }
 public static final CompanionClass Companion = new CompanionClass();
 public long beginTrack(byte[] d,boolean s){return 0L;}
 public long beginTrack(byte[] d,boolean s,long e,String k){return 0L;}
 public long beginTrack(byte[] d,boolean s,long e,String k,String sid,String qid,int pid,long dg){return 0L;}
 public void feedAcceptedStagedBytes(long g,byte[] b,int l,int a,long t){}
 public void feedAcceptedPcmContainer(long g,byte[] b,int l,int a,long t,int enc){}
 public void markUnsupportedFormat(long g){}
 public void finishAtEos(long g){}
 public void markNotComplete(long g){}
 public void markDecodeError(long g){}
}
JAVA
mkdir -p "$TMP/src/org/michimusic/player"
cat > "$TMP/src/org/michimusic/player/BuildConfig.java" <<'JAVA'
package org.michimusic.player; public final class BuildConfig {public static final boolean WAVE2_NATIVE_LOSSLESS=true;}
JAVA
cat > "$TMP/src/org/michimusic/player/Wave2PeriodGainRegistry.java" <<'JAVA'
package org.michimusic.player; public final class Wave2PeriodGainRegistry {public static final class Key { public final Object uid; public Key(Object u){uid=u;} public Object getUid(){return uid;} public String getSource(){return "";} public String getTrack(){return "";} public String getEntry(){return "";} } public static Key keyOf(Object timeline,Object uid){return uid==null?null:new Key(uid);}}
JAVA
mkdir -p "$TMP/src/org/michimusic/core/models" "$TMP/src/org/michimusic/player/wave2"
cat > "$TMP/src/org/michimusic/core/models/SignalTruthPlaybackOccurrence.java" <<'JAVA'
package org.michimusic.core.models;
public final class SignalTruthPlaybackOccurrence { public boolean isBound(){return false;} public long getMediaEpoch(){return 0L;} public String getSessionId(){return "";} public String getQueueEntryId(){return "";} public String getTrackId(){return "";} public String getSourceId(){return "";} }
JAVA
cat > "$TMP/src/org/michimusic/player/PlayerDependencies.java" <<'JAVA'
package org.michimusic.player;
public final class PlayerDependencies { public static final PlayerDependencies INSTANCE = new PlayerDependencies(); public static final class Holder { public org.michimusic.core.models.SignalTruthPlaybackOccurrence getValue(){return null;} } private static final Holder H=new Holder(); public static Holder getPlaybackEvidenceOccurrence(){return H;} }
JAVA
cat > "$TMP/src/org/michimusic/player/wave2/Wave2NativeFlacStreamInfoEntry.java" <<'JAVA'
package org.michimusic.player.wave2;
public final class Wave2NativeFlacStreamInfoEntry implements androidx.media3.common.Metadata.Entry { public byte[] streamInfoCopy(){return null;} }
JAVA
cat > "$S/util/UnstableApi.java" <<'JAVA'
package androidx.media3.common.util;
public @interface UnstableApi {}
JAVA
cat > "$S/util/Util.java" <<'JAVA'
package androidx.media3.common.util;
public final class Util {
 public static boolean isEncodingLinearPcm(int e){return e==2||e==21||e==22||e==4||e==3||e==0x10000000||e==0x50000000||e==0x60000000;}
 public static long sampleCountToDurationUs(long n,int rate){return n*1000000L/rate;}
}
JAVA
cat > "$S/audio/AudioProcessor.java" <<'JAVA'
package androidx.media3.common.audio;
public interface AudioProcessor {
 final class AudioFormat {
  public static final AudioFormat NOT_SET=new AudioFormat(-1,-1,-1);
  public final int sampleRate,channelCount,encoding,bytesPerFrame;
  public boolean equals(Object o){return o instanceof AudioFormat && ((AudioFormat)o).sampleRate==sampleRate && ((AudioFormat)o).channelCount==channelCount && ((AudioFormat)o).encoding==encoding;}
  public int hashCode(){return java.util.Objects.hash(sampleRate,channelCount,encoding);}
  public AudioFormat(int rate,int ch,int enc){sampleRate=rate;channelCount=ch;encoding=enc;bytesPerFrame=ch*(enc==3?1:enc==2||enc==0x10000000?2:enc==21||enc==0x50000000?3:enc==22||enc==4||enc==0x60000000?4:0);}
 }
 final class UnhandledAudioFormatException extends Exception { public UnhandledAudioFormatException(AudioFormat f){} }
}
JAVA
cat > "$S/audio/BaseAudioProcessor.java" <<'JAVA'
package androidx.media3.common.audio;
import java.nio.ByteBuffer;
public abstract class BaseAudioProcessor implements AudioProcessor {
 private static final ByteBuffer EMPTY=ByteBuffer.allocateDirect(0);
 protected AudioFormat inputAudioFormat=AudioFormat.NOT_SET, outputAudioFormat=AudioFormat.NOT_SET;
 private AudioFormat pendingIn=AudioFormat.NOT_SET,pendingOut=AudioFormat.NOT_SET;
 private ByteBuffer buffer=EMPTY,output=EMPTY; private boolean ended;
 public final AudioFormat configure(AudioFormat f)throws UnhandledAudioFormatException{pendingIn=f;pendingOut=onConfigure(f);return pendingOut;}
 protected AudioFormat onConfigure(AudioFormat f)throws UnhandledAudioFormatException{return AudioFormat.NOT_SET;}
 public long getDurationAfterProcessorApplied(long d){return d;}
 public final void flush(){output=EMPTY;ended=false;inputAudioFormat=pendingIn;outputAudioFormat=pendingOut;onFlush();}
 public final void reset(){output=buffer=EMPTY;ended=false;inputAudioFormat=outputAudioFormat=pendingIn=pendingOut=AudioFormat.NOT_SET;onReset();}
 public final void queueEndOfStream(){ended=true;onQueueEndOfStream();}
 public boolean isEnded(){return ended&&output==EMPTY;}
 public ByteBuffer getOutput(){ByteBuffer b=output;output=EMPTY;return b;}
 protected final ByteBuffer replaceOutputBuffer(int n){if(buffer.capacity()<n)buffer=ByteBuffer.allocateDirect(n);else buffer.clear();output=buffer;return buffer;}
 protected void onQueueEndOfStream(){} protected void onFlush(){} protected void onReset(){}
 public abstract void queueInput(ByteBuffer b);
}
JAVA
javac -d "$TMP/classes" $(find "$TMP/src" -name '*.java' | sort) \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2NativeGaplessTrimmer.java" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2RendererStreamEpoch.java" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2DecodedPcmProbe.java" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2PrecisionPcmNormalizer.java" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2PrecisionCodecAudioRenderer.java" \
 "$ROOT/scripts/mega-wave-gapless-jvm/native/RunPrecisionPcm.java" \
 "$ROOT/scripts/mega-wave-gapless-jvm/native/RunNativeTrim.java"
java -cp "$TMP/classes" org.michimusic.player.wave2.RunNativeTrim
java -cp "$TMP/classes" org.michimusic.player.wave2.RunPrecisionPcm
