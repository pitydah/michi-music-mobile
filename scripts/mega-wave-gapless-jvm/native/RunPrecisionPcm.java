package org.michimusic.player.wave2;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.audio.AudioProcessor.AudioFormat;
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException;
import android.media.MediaFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;
import java.util.Arrays;

public final class RunPrecisionPcm {
    private static int checks;
    static void yes(boolean ok,String what){if(!ok)throw new AssertionError(what);checks++;}
    static byte[] transform(Wave2PrecisionPcmNormalizer n,byte[] src){
        ByteBuffer b=ByteBuffer.allocateDirect(src.length+7);b.position(7);b.put(src);b.flip();b.position(7);
        n.queueInput(b);yes(!b.hasRemaining(),"consumed exact input");ByteBuffer o=n.getOutput();byte[] out=new byte[o.remaining()];o.get(out);return out;
    }
    public static void main(String[] args)throws Exception {
        int[] inputs={C.ENCODING_PCM_16BIT_BIG_ENDIAN,C.ENCODING_PCM_24BIT_BIG_ENDIAN,C.ENCODING_PCM_32BIT_BIG_ENDIAN};
        int[] outputs={2,21,22};
        for(int i=0;i<3;i++)for(int ch:new int[]{1,2,8})for(int rate:new int[]{44100,96000,192000}) {
            int width=i+2,frames=257;byte[] src=new byte[frames*ch*width];new Random(i+ch+rate).nextBytes(src);byte[] exp=src.clone();
            for(int k=0;k<src.length;k+=width)for(int q=0;q<width;q++)exp[k+q]=src[k+width-1-q];
            Wave2PrecisionPcmNormalizer n=new Wave2PrecisionPcmNormalizer();AudioFormat f=n.configure(new AudioFormat(rate,ch,inputs[i]));yes(f.encoding==outputs[i]&&f.channelCount==ch&&f.sampleRate==rate,"negotiation");n.flush();yes(Arrays.equals(exp,transform(n,src)),"all bits preserved");
            byte[] split=Arrays.copyOfRange(src,0,ch*width);yes(Arrays.equals(Arrays.copyOfRange(exp,0,ch*width),transform(n,split)),"frame partition");
            ByteBuffer partial=ByteBuffer.allocate(width*ch-1);try{n.queueInput(partial);throw new AssertionError("partial accepted");}catch(IllegalArgumentException expected){yes(partial.position()==0,"partial frame not consumed");}
        }
        Wave2PrecisionPcmNormalizer n=new Wave2PrecisionPcmNormalizer();n.configure(new AudioFormat(48000,1,3));n.flush();byte[] src=new byte[256];for(int i=0;i<256;i++)src[i]=(byte)i;ByteBuffer result=ByteBuffer.wrap(transform(n,src)).order(ByteOrder.LITTLE_ENDIAN);for(int i=0;i<256;i++)yes(result.getShort()==(short)((i-128)<<8),"PCM8 unsigned exact");
        for(int e:outputs)yes(n.configure(new AudioFormat(48000,2,e))==AudioFormat.NOT_SET,"LE bypass");yes(n.configure(new AudioFormat(48000,2,4))==AudioFormat.NOT_SET,"float bypass");
        try{n.configure(new AudioFormat(48000,2,99));throw new AssertionError("unsupported");}catch(UnhandledAudioFormatException expected){checks++;}
        for(String mime:new String[]{"audio/flac","audio/alac","audio/wav"}){
            yes(Wave2PrecisionCodecAudioRenderer.requestedEncoding(mime,22,4)==22,"32 native request");yes(Wave2PrecisionCodecAudioRenderer.requestedEncoding(mime,21,4)==4,"24 exact float");yes(Wave2PrecisionCodecAudioRenderer.requestedEncoding(mime,21,0)==21,"24 integer request");yes(Wave2PrecisionCodecAudioRenderer.requestedEncoding(mime,2,4)==2,"16 native request");yes(Wave2PrecisionCodecAudioRenderer.requestedEncoding(mime,-1,4)==4,"unknown width unchanged");
        }
        for(String mime:new String[]{"audio/raw","audio/opus","audio/aac",null})yes(Wave2PrecisionCodecAudioRenderer.requestedEncoding(mime,22,4)==4,"not reinterpret unknown/lossy/raw");
        Wave2PrecisionCodecAudioRenderer renderer=new Wave2PrecisionCodecAudioRenderer(null,null,null,null,null);yes(renderer.getMediaFormat(new Format("audio/flac",22),"audio/flac",4096,1).getInteger(MediaFormat.KEY_PCM_ENCODING)==22,"actual renderer callback requests int32");
        Wave2RendererStreamEpoch streams = new Wave2RendererStreamEpoch();
        Object first = new Object(), second = new Object(), third = new Object();
        streams.positionReset(true); // enable may reset before first stream announcement
        streams.announced(first,1,true);
        yes(streams.observable()==null,"input announcement is not output identity");
        yes(!streams.processed() && streams.observable().periodId==first,"first output epoch, no boundary");
        var firstEpoch=streams.observable();
        streams.announced(second,2,true); streams.announced(third,3,true);
        yes(streams.observable()==null,"read-ahead suppresses probe");
        yes(streams.processed() && streams.observable()==null,"intermediate output boundary");
        yes(streams.processed() && streams.observable().periodId==third,"latest output identity");
        streams.positionReset(true);
        yes(streams.observable().periodId==third && streams.observable()!=firstEpoch,"unique output identity survives reset without seek trim authority");
        streams.positionReset(false); yes(streams.observable()==null,"ambiguous reset blocks observations");
        streams.clear(); streams.announced(first,5,true); streams.processed();
        streams.announced(first,5,true); yes(!streams.processed(),"same window is not a new trim occurrence");
        streams.announced(first,6,true); yes(streams.processed(),"same UID repeated in new window is distinct occurrence");
        streams.announced(second,6,false); yes(!streams.processed() && streams.observable()==null,"ad not a content boundary");
        streams.clear(); for(int i=0;i<33;i++) streams.announced(new Object(),i,true);
        yes(!streams.processed() && streams.observable()==null,"bounded queue fails closed");
        streams.clear(); streams.announced(first,1,true,true,4,9,48000,2,1000000L);
        yes(streams.positionReset(true,1000000L)!=null && streams.observable().periodId==first,"single startup announcement with keyframe reset");
        streams.clear(); streams.announced(first,1,true,true,4,9,48000,2,1000000L); streams.processed();
        var restart=streams.positionReset(true,1000000L);
        yes(restart!=null && restart.atPeriodStart,"explicit seek at period zero");
        var middle=streams.positionReset(true,1500000L);
        yes(middle!=null && !middle.atPeriodStart,"explicit seek within period");
        streams.announced(second,2,true,true,4,9,48000,2,2000000L);
        yes(streams.positionReset(true,2000000L)==null,"lookahead cannot rearm seek trim");
        yes(streams.observable()==null && streams.processedEpoch()==null,"ambiguous seek revokes all output identity");
        streams.announced(third,3,true); yes(!streams.processed() && streams.observable()==null,"ambiguous FIFO cannot self-authorize");
        streams.clear(); streams.announced(first,1,true); streams.processed();
        Wave2DecodedPcmProbe probe = new Wave2DecodedPcmProbe(); Object config = new Object();
        Wave2DecodedPcmProbe.Ticket noEpoch=new Wave2DecodedPcmProbe.Ticket();
        yes(!probe.arm(noEpoch,config,48000,2,2,0,0),"no output identity no probe");
        probe.setStreamEpoch(streams.observable());
        Wave2DecodedPcmProbe.Ticket ticket = new Wave2DecodedPcmProbe.Ticket();
        yes(probe.arm(ticket,config,96000,2,21,0,0),"arm exact decoder config");
        probe.observe(config,0,100); yes(ticket.observation()==null,"empty not evidence");
        probe.observe(config,12,101); yes(ticket.observation().frames==2 && ticket.observation().encoding==21,"actual packed frames");
        probe.observe(config,24,102); yes(ticket.observation().observedAtMs==101,"receipt single-shot");
        yes(ticket.observation().fresh(601,500) && !ticket.observation().fresh(602,500) && !ticket.observation().fresh(100,500),"freshness bounded");
        yes(ticket.observation().streamEpoch==streams.observable(),"receipt binds exact output epoch");
        streams.announced(second,2,true); probe.setStreamEpoch(streams.observable());
        yes(ticket.observation()==null,"read-ahead revokes receipt");
        streams.processed(); probe.setStreamEpoch(streams.observable());
        probe.invalidate(); yes(ticket.observation()==null,"flush revokes receipt");
        ticket=new Wave2DecodedPcmProbe.Ticket(); yes(!probe.arm(ticket,config,96000,2,4,0,0),"float not integer evidence");
        ticket=new Wave2DecodedPcmProbe.Ticket(); yes(!probe.arm(ticket,config,96000,2,21,1,0),"trim rejected");
        ticket=new Wave2DecodedPcmProbe.Ticket(); yes(probe.arm(ticket,config,48000,2,2,0,0),"rearm new ticket");
        probe.observe(new Object(),4,200); yes(ticket.observation()==null,"different config revoked");
        ticket=new Wave2DecodedPcmProbe.Ticket(); yes(probe.arm(ticket,config,48000,2,2,0,0),"arm for partial");
        probe.observe(config,3,200); yes(ticket.observation()==null,"partial frame rejected");
        ticket=new Wave2DecodedPcmProbe.Ticket(); ticket.cancel(); yes(!probe.arm(ticket,config,48000,2,2,0,0),"late arm cancelled");
        streams.clear(); streams.announced(first,4,true,true,0,0,48000,2,1000000L); streams.processed();
        probe.setStreamEpoch(streams.observable());
        yes(!probe.arm(new Wave2DecodedPcmProbe.Ticket(),config,96000,2,22,0,0),"known source geometry conflict rejects evidence");
        yes(!probe.arm(new Wave2DecodedPcmProbe.Ticket(),config,48000,1,22,0,0),"known source channel conflict rejects evidence");
        yes(probe.arm(new Wave2DecodedPcmProbe.Ticket(),config,48000,2,22,0,0),"matching known source geometry accepted");
        streams.clear(); streams.announced(first,4,true,true,4,0,48000,2,1000000L); streams.processed();
        probe.setStreamEpoch(streams.observable());
        yes(!probe.arm(new Wave2DecodedPcmProbe.Ticket(),config,48000,2,22,0,0),"source trim cannot be hidden by sink format");
        // Exact lossless configuration identity survives only a unique epoch and seek.
        byte[] init=new byte[34]; init[10]=1;
        String sig=Wave2RendererStreamEpoch.losslessSourceSignature("audio/flac", java.util.List.of(init),48000,2,0,0,true);
        yes(sig!=null && sig.length()==64,"valid fingerprint");
        yes(sig.equals(Wave2RendererStreamEpoch.losslessSourceSignature("audio/flac",java.util.List.of(init.clone()),48000,2,0,0,true)),"same bytes");
        init[10]=2;
        String other=Wave2RendererStreamEpoch.losslessSourceSignature("audio/flac",java.util.List.of(init),48000,2,0,0,true);
        yes(!sig.equals(other),"changed cookie");
        yes(Wave2RendererStreamEpoch.losslessSourceSignature("audio/flac",java.util.List.of(init),48000,2,0,0,false)==null,"encrypted");
        String trimSig=Wave2RendererStreamEpoch.losslessSourceSignature("audio/flac",java.util.List.of(init),48000,2,4,3,true);
        yes(trimSig!=null&&!trimSig.equals(other),"trim bound to configuration");
        yes(!trimSig.equals(Wave2RendererStreamEpoch.losslessSourceSignature("audio/flac",java.util.List.of(init),48000,2,3,4,true)),"delay/padding distinct");
        yes(Wave2RendererStreamEpoch.losslessSourceSignature("audio/flac",java.util.List.of(init),48000,2,-1,0,true)==null,"negative trim");
        yes(Wave2RendererStreamEpoch.losslessSourceSignature("audio/flac",java.util.List.of(init),48000,2,0,65537,true)==null,"oversize trim");
        streams.clear();streams.announced(first,5,true,true,4,3,48000,2,1000000L,null,trimSig);streams.processed();
        probe.setStreamEpoch(streams.observable());probe.onInputSourceSignature(trimSig);
        yes(!probe.arm(new Wave2DecodedPcmProbe.Ticket(),config,48000,2,21,4,2),"wrong padding rejected");
        var trimTicket=new Wave2DecodedPcmProbe.Ticket();
        yes(probe.arm(trimTicket,config,48000,2,21,4,3),"known exact trim accepted");
        probe.observe(config,12,100);yes(trimTicket.observation()!=null&&trimTicket.observation().delay==4&&trimTicket.observation().padding==3,"trim receipt exact");
        String trimMarker=Wave2RendererStreamEpoch.nativeProjectionMarker("flac",24,trimSig,48000,2,4,3);
        yes(("native:flac:24:"+trimSig).equals(Wave2RendererStreamEpoch.nativeProjectionSignature("audio/raw",trimMarker,22,48000,2,4,3,true,true)),"native trim authenticated");
        yes(Wave2RendererStreamEpoch.nativeProjectionSignature("audio/raw",trimMarker,22,48000,2,3,4,true,true)==null,"native trim cannot be swapped");
        yes(Wave2RendererStreamEpoch.losslessSourceSignature("audio/alac",java.util.List.of(init),48000,2,0,0,true)==null,"wrong cookie size");
        yes(Wave2RendererStreamEpoch.losslessSourceSignature("audio/flac",java.util.List.of(init,init),48000,2,0,0,true)==null,"ambiguous cookie");
        Wave2RendererStreamEpoch signedEpoch=new Wave2RendererStreamEpoch();
        signedEpoch.announced("lossless",77,true,true,0,0,48000,2,0,null,sig);signedEpoch.processed();
        Wave2DecodedPcmProbe signedProbe=new Wave2DecodedPcmProbe();signedProbe.setStreamEpoch(signedEpoch.observable());
        yes(!signedProbe.arm(new Wave2DecodedPcmProbe.Ticket(),config,48000,2,21,0,0),"input format must be observed");
        signedProbe.onInputSourceSignature(other);
        yes(!signedProbe.arm(new Wave2DecodedPcmProbe.Ticket(),config,48000,2,21,0,0),"different input signature");
        signedProbe.onInputSourceSignature(sig);
        Wave2DecodedPcmProbe.Ticket signedTicket=new Wave2DecodedPcmProbe.Ticket();
        yes(signedProbe.arm(signedTicket,config,48000,2,21,0,0),"matching input signature");
        signedProbe.observe(config,6,100);yes(signedTicket.observation()!=null,"nonempty PCM receipt");
        signedProbe.onInputSourceSignature(other);yes(signedTicket.observation()==null,"invalidate published ticket on changed format");
        yes(sig.equals(signedEpoch.positionReset(true,123).sourceSignature),"same signature retained at unique seek");
        // Test actual renderer callbacks with authenticated native Format, then tamper.
        for (String name : new String[]{"flac","alac"}) for (int bits : new int[]{16,24,32}) {
            String marker=Wave2RendererStreamEpoch.nativeProjectionMarker(name,bits,sig,48000,2);
            String expected="native:"+name+":"+bits+":"+sig;
            yes(marker!=null && marker.equals(Wave2RendererStreamEpoch.nativeProjectionMarker(name,bits,sig,48000,2)),"stable process tag");
            yes(expected.equals(Wave2RendererStreamEpoch.nativeProjectionSignature("audio/raw",marker,22,48000,2,0,0,true,true)),"valid projected identity");
            for(int mode=0;mode<8;mode++) {
                String changed=mode==0?marker.substring(0,marker.length()-1)+(marker.endsWith("a")?"b":"a"):marker;
                yes(Wave2RendererStreamEpoch.nativeProjectionSignature(mode==1?"audio/flac":"audio/raw",changed,mode==2?21:22,
                    mode==3?44100:48000,mode==4?1:2,mode==5?1:0,0,mode!=6,mode!=7)==null,"forged/changed marker "+mode);
            }
            class Sink implements androidx.media3.exoplayer.audio.AudioSink, Wave2RendererStreamEpoch.SinkPort {
                String input,output; Wave2RendererStreamEpoch.Epoch epoch,outputEpoch; int outputs;
                public void onRendererOutputSourceSignature(Wave2RendererStreamEpoch.Epoch e,String v){outputEpoch=e;output=v;outputs++;}
                public void onRendererInputSourceSignature(String v){input=v;}
                public void onRendererPcmEpoch(Wave2RendererStreamEpoch.Epoch v){}
                public void onRendererProcessingPeriod(Wave2RendererStreamEpoch.Epoch v){epoch=v;}
                public void onRendererPositionReset(Wave2RendererStreamEpoch.Epoch v){}
                public void onRendererSourceBoundary(Wave2RendererStreamEpoch.Epoch a,Wave2RendererStreamEpoch.Epoch b,boolean c){}
            }
            Sink sink=new Sink(); Wave2PrecisionCodecAudioRenderer nativeRenderer=new Wave2PrecisionCodecAudioRenderer(null,null,null,null,sink);
            Format projectedFormat=new Format("audio/raw",22,marker);
            androidx.media3.exoplayer.FormatHolder holder=new androidx.media3.exoplayer.FormatHolder(); holder.format=projectedFormat;
            Object period=new Object();nativeRenderer.onStreamChanged(new Format[]{projectedFormat},0,0,new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(period,1));
            nativeRenderer.onInputFormatChanged(holder);nativeRenderer.onProcessedStreamChange();
            yes(expected.equals(sink.input) && sink.epoch!=null && expected.equals(sink.epoch.sourceSignature),"actual native callbacks agree");
            holder.format=new Format("audio/raw",22,"michi-native-lossless/"+name+"/"+bits);nativeRenderer.onInputFormatChanged(holder);
            yes("UNSUPPORTED".equals(sink.input),"legacy marker revoked for diagnostic input");
            yes(sink.outputs==0,"input callback cannot authorize or revoke actual USB output");
            Wave2RendererStreamEpoch.Epoch firstOutputEpoch=sink.epoch;
            java.nio.ByteBuffer pcm=java.nio.ByteBuffer.allocate(8);
            nativeRenderer.processOutputBuffer(0,0,null,pcm,0,0,1,0,false,false,projectedFormat);
            yes(sink.outputEpoch==firstOutputEpoch && expected.equals(sink.output),"actual output uses previous format despite future input");
            nativeRenderer.onStreamChanged(new Format[]{holder.format},100,100,new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(period,2));
            nativeRenderer.onInputFormatChanged(holder);
            nativeRenderer.processOutputBuffer(0,0,null,pcm,0,0,1,0,false,false,projectedFormat);
            yes(sink.outputEpoch==firstOutputEpoch && expected.equals(sink.output),"read ahead retains active output epoch");
            nativeRenderer.processOutputBuffer(0,0,null,pcm,0,0,1,0,true,false,holder.format);
            yes(sink.outputs==2,"decode-only buffer supplies no proof");
            nativeRenderer.testOutputOffsetUs=99;
            nativeRenderer.processOutputBuffer(0,0,null,pcm,0,0,1,0,false,false,projectedFormat);
            yes(sink.outputEpoch==null,"wrong Media3 offset fails closed");
            nativeRenderer.testOutputOffsetUs=100;nativeRenderer.onProcessedStreamChange();
            nativeRenderer.processOutputBuffer(0,0,null,pcm,0,0,1,100,false,false,holder.format);
            yes(sink.outputEpoch==sink.epoch && sink.outputEpoch!=firstOutputEpoch && "UNSUPPORTED".equals(sink.output),"only processed successor supplies new output proof");
        }
        // A raw bypass source can be exhausted even though Media3 masks EOS
        // pending the next item's preparation. No timeout or last-buffer flag
        // alone can authorize a drain. Test the actual renderer callback with
        // a controlled Media3 double, not merely a standalone predicate.
        for (int scenario=0;scenario<12;scenario++) {
            class EndSink implements androidx.media3.exoplayer.audio.AudioSink, Wave2RendererStreamEpoch.SinkPort,
                    Wave2PrecisionCodecAudioRenderer.RawEndSinkPort {
                int drains; Wave2RendererStreamEpoch.Epoch current, drained;
                public void onRendererPcmEpoch(Wave2RendererStreamEpoch.Epoch e){}
                public void onRendererProcessingPeriod(Wave2RendererStreamEpoch.Epoch e){current=e;}
                public void onRendererPositionReset(Wave2RendererStreamEpoch.Epoch e){}
                public void onRendererSourceBoundary(Wave2RendererStreamEpoch.Epoch a,Wave2RendererStreamEpoch.Epoch b,boolean c){}
                public void drainExhaustedRawSource(Wave2RendererStreamEpoch.Epoch e) throws androidx.media3.exoplayer.audio.AudioSink.WriteException {
                    drained=e;drains++;
                }
            }
            EndSink endSink=new EndSink(); Wave2PrecisionCodecAudioRenderer rr=new Wave2PrecisionCodecAudioRenderer(null,null,null,null,endSink);
            Format raw=new Format(scenario==7?"audio/flac":"audio/raw",22);
            Object uid=new Object();rr.onStreamChanged(new Format[]{raw},0,0,new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(uid,1));
            rr.onProcessedStreamChange(); rr.testBypass=true;
            rr.testLastSourceTime=rr.testLargestQueuedTime=100;
            rr.testReadToEnd=scenario!=1;rr.testConsumed=scenario!=2;
            if(scenario==3)rr.testLargestQueuedTime=101;
            if(scenario==4)rr.testState=1;
            if(scenario==5)rr.testBypass=false;
            if(scenario==6)rr.testOutputOffsetUs=1;
            rr.processOutputBuffer(0,0,null,ByteBuffer.allocate(8),0,0,scenario==8?2:1,100,scenario==9,false,raw);
            if(scenario==10)rr.onStreamChanged(new Format[]{raw},200,200,new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(uid,2));
            if(scenario==11)rr.processOutputBuffer(0,0,null,ByteBuffer.allocate(8),0,0,1,100,false,false,raw);
            rr.render(0,0);
            yes(endSink.drains==(scenario==0?1:0),"raw EOF causal fence "+scenario);
            if(scenario==0)yes(endSink.drained==endSink.current,"raw drain bound to processed epoch");
            if(scenario==2){rr.testConsumed=true;rr.processOutputBuffer(0,0,null,ByteBuffer.allocate(8),0,0,1,100,false,false,raw);rr.render(0,0);yes(endSink.drains==1,"raw tail retries before seal");}
        }
        yes(Wave2RendererStreamEpoch.nativeProjectionMarker("flac",20,sig,48000,2)==null,"unsupported precision");
        System.out.println("WAVE2_PRECISION_PCM=PASS checks="+checks);
    }
}
