#include <jni.h>
#include "wave2_lossless_pcm.h"
#include <FLAC/stream_decoder.h>
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/samplefmt.h>
#include <libavutil/mem.h>
}
#include <algorithm>
#include <cstdint>
#include <cerrno>
#include <cstring>
#include <memory>
#include <vector>

namespace {
constexpr size_t kMaxPacket = 4u * 1024u * 1024u;
struct State {
    int rate, channels, bits, maxFrames;
    FLAC__StreamDecoder* flac = nullptr;
    AVCodecContext* alac = nullptr;
    AVPacket* packet = nullptr;
    AVFrame* frame = nullptr;
    std::vector<uint8_t> input, output;
    size_t cursor = 0;
    bool fault = false;
    int framesWritten = 0;
    bool metadataOk = false;
    State(int r,int c,int b,int m): rate(r),channels(c),bits(b),maxFrames(m) {}
    ~State() {
        if (flac) { FLAC__stream_decoder_finish(flac); FLAC__stream_decoder_delete(flac); }
        av_packet_free(&packet); av_frame_free(&frame); avcodec_free_context(&alac);
    }
    void append32(uint32_t sample) {
        uint8_t bytes[4]; wave2::lossless::storeLE(sample,bytes);
        output.insert(output.end(),bytes,bytes+4);
    }
};
FLAC__StreamDecoderReadStatus readFlac(const FLAC__StreamDecoder*, FLAC__byte* dst,size_t* count,void* opaque) {
    auto& s=*static_cast<State*>(opaque);
    if (*count==0 || s.cursor>s.input.size()) return FLAC__STREAM_DECODER_READ_STATUS_ABORT;
    *count=std::min(*count,s.input.size()-s.cursor);
    if (*count==0) return FLAC__STREAM_DECODER_READ_STATUS_END_OF_STREAM;
    std::memcpy(dst,s.input.data()+s.cursor,*count); s.cursor+=*count;
    return FLAC__STREAM_DECODER_READ_STATUS_CONTINUE;
}
FLAC__StreamDecoderTellStatus tellFlac(const FLAC__StreamDecoder*,FLAC__uint64* pos,void* opaque) {
    *pos=static_cast<State*>(opaque)->cursor; return FLAC__STREAM_DECODER_TELL_STATUS_OK;
}
FLAC__StreamDecoderWriteStatus writeFlac(const FLAC__StreamDecoder*,const FLAC__Frame* f,
    const FLAC__int32* const samples[],void* opaque) {
    auto& s=*static_cast<State*>(opaque);
    const auto& h=f->header;
    if (s.fault || s.framesWritten!=0 || h.blocksize==0 || h.blocksize>static_cast<unsigned>(s.maxFrames) ||
        h.channels!=static_cast<unsigned>(s.channels) || h.sample_rate!=static_cast<unsigned>(s.rate) ||
        h.bits_per_sample!=static_cast<unsigned>(s.bits)) return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
    if (!samples) { s.fault=true; return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT; }
    for (int ch=0;ch<s.channels;ch++) if (!samples[ch]) { s.fault=true; return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT; }
    // No allocation is needed: open() reserved maxFrames*channels*4.
    // Reject out-of-contract integer samples before promoting PCM.
    for (unsigned i=0;i<h.blocksize;i++) for (int ch=0;ch<s.channels;ch++) {
        uint32_t aligned=0;
        if (!wave2::lossless::leftAlignSigned(samples[ch][i],s.bits,aligned)) {
            s.fault=true; return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
        }
        s.append32(aligned);
    }
    s.framesWritten=static_cast<int>(h.blocksize);
    return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;
}
void metadataFlac(const FLAC__StreamDecoder*,const FLAC__StreamMetadata* m,void* opaque) {
    auto& s=*static_cast<State*>(opaque);
    if (m->type!=FLAC__METADATA_TYPE_STREAMINFO) return;
    const auto& i=m->data.stream_info;
    s.metadataOk=i.sample_rate==static_cast<unsigned>(s.rate) && i.channels==static_cast<unsigned>(s.channels) &&
        i.bits_per_sample==static_cast<unsigned>(s.bits) && i.max_blocksize==static_cast<unsigned>(s.maxFrames);
}
void errorFlac(const FLAC__StreamDecoder*,FLAC__StreamDecoderErrorStatus,void* opaque) { static_cast<State*>(opaque)->fault=true; }
bool openFlac(State& s,const std::vector<uint8_t>& extra) {
    if(extra.size()!=34) return false;
    s.flac=FLAC__stream_decoder_new(); if(!s.flac) return false;
    s.input={'f','L','a','C',0x80,0,0,34}; s.input.insert(s.input.end(),extra.begin(),extra.end());
    if(FLAC__stream_decoder_init_stream(s.flac,readFlac,nullptr,tellFlac,nullptr,nullptr,writeFlac,metadataFlac,errorFlac,&s)
        !=FLAC__STREAM_DECODER_INIT_STATUS_OK) return false;
    return FLAC__stream_decoder_process_until_end_of_metadata(s.flac) && !s.fault && s.metadataOk;
}
bool openAlac(State& s,const std::vector<uint8_t>& extra) {
    if(extra.size()!=36) return false;
    auto be32 = [&](size_t i) -> uint32_t {
        return (uint32_t(extra[i]) << 24) | (uint32_t(extra[i+1]) << 16) |
            (uint32_t(extra[i+2]) << 8) | uint32_t(extra[i+3]);
    };
    // Validate the allocation-controlling fields again at the native boundary.
    if(be32(0)!=36 || be32(4)!=0x616c6163u || be32(8)!=0 ||
        be32(12)!=static_cast<uint32_t>(s.maxFrames) || extra[16]!=0 || extra[17]!=s.bits ||
        extra[21]!=s.channels || be32(32)!=static_cast<uint32_t>(s.rate) ||
        (s.bits!=16 && s.bits!=20 && s.bits!=24 && s.bits!=32)) return false;
    auto* codec=avcodec_find_decoder(AV_CODEC_ID_ALAC); if(!codec) return false;
    s.alac=avcodec_alloc_context3(codec); s.packet=av_packet_alloc(); s.frame=av_frame_alloc();
    if(!s.alac||!s.packet||!s.frame) return false;
    s.alac->extradata=static_cast<uint8_t*>(av_mallocz(extra.size()+AV_INPUT_BUFFER_PADDING_SIZE));
    if(!s.alac->extradata) return false;
    std::memcpy(s.alac->extradata,extra.data(),extra.size()); s.alac->extradata_size=static_cast<int>(extra.size());
    s.alac->thread_count=1; s.alac->err_recognition=AV_EF_EXPLODE; s.alac->sample_rate=s.rate;
    av_channel_layout_default(&s.alac->ch_layout,s.channels);
    return avcodec_open2(s.alac,codec,nullptr)>=0 && s.alac->sample_rate==s.rate &&
        s.alac->ch_layout.nb_channels==s.channels && s.alac->bits_per_raw_sample==s.bits;
}
bool decodeAlac(State& s) {
    av_packet_unref(s.packet); av_frame_unref(s.frame);
    if(av_new_packet(s.packet,static_cast<int>(s.input.size()))<0) return false;
    std::memcpy(s.packet->data,s.input.data(),s.input.size());
    if(avcodec_send_packet(s.alac,s.packet)<0 || avcodec_receive_frame(s.alac,s.frame)<0) return false;
    const auto& f=*s.frame;
    if(f.sample_rate!=s.rate || f.ch_layout.nb_channels!=s.channels || f.nb_samples<=0 || f.nb_samples>s.maxFrames ||
        (f.flags & AV_FRAME_FLAG_CORRUPT)!=0 || s.alac->bits_per_raw_sample!=s.bits) return false;
    const auto fmt=static_cast<AVSampleFormat>(f.format);
    if(fmt!=AV_SAMPLE_FMT_S16 && fmt!=AV_SAMPLE_FMT_S16P && fmt!=AV_SAMPLE_FMT_S32 && fmt!=AV_SAMPLE_FMT_S32P) return false;
    const int width=av_get_bytes_per_sample(fmt); const bool planar=av_sample_fmt_is_planar(fmt)!=0;
    if(width*8<s.bits || !f.extended_data) return false;
    size_t requiredPlane=0;
    if (!wave2::lossless::planeBytes(f.nb_samples,s.channels,width,planar,requiredPlane) ||
        f.linesize[0]<0 || static_cast<size_t>(f.linesize[0])<requiredPlane) return false;
    for(int i=0;i<f.nb_samples;i++) for(int ch=0;ch<s.channels;ch++) {
        const uint8_t* base=f.extended_data[planar?ch:0]; if(!base) return false;
        const size_t index=static_cast<size_t>(planar?i:i*s.channels+ch)*width;
        uint32_t u=0;
        if(width==2) { uint16_t v; std::memcpy(&v,base+index,2); u=static_cast<uint32_t>(v)<<16; }
        else std::memcpy(&u,base+index,4);
        if(!wave2::lossless::isLeftAligned(u,s.bits)) return false;
        s.append32(u);
    }
    // ALAC must return exactly one frame per complete demuxed packet; do not drop delayed output.
    av_frame_unref(s.frame);
    return avcodec_receive_frame(s.alac,s.frame)==AVERROR(EAGAIN);
}
State* ptr(jlong h) { return reinterpret_cast<State*>(static_cast<intptr_t>(h)); }
}
#define JNI_LOSSLESS(name) Java_org_michimusic_player_wave2_Wave2NativeLossless_##name
extern "C" JNIEXPORT jint JNICALL JNI_LOSSLESS(abi)(JNIEnv*,jobject) { return 1; }
extern "C" JNIEXPORT jlong JNICALL JNI_LOSSLESS(open)(JNIEnv* env,jobject,jint codec,jbyteArray init,jint rate,jint channels,jint bits,jint frames) {
    if(!init || rate<8000||rate>384000||channels<1||channels>2||bits<4||bits>32||frames<1||frames>65536) return 0;
    const jsize n=env->GetArrayLength(init); if(n!=34 && n!=36) return 0;
    try {
        auto s=std::make_unique<State>(rate,channels,bits,frames); std::vector<uint8_t> extra(n);
        env->GetByteArrayRegion(init,0,n,reinterpret_cast<jbyte*>(extra.data())); if(env->ExceptionCheck()) return 0;
        s->output.reserve(static_cast<size_t>(frames)*channels*4);
        if(!((codec==1&&openAlac(*s,extra))||(codec==2&&openFlac(*s,extra)))) return 0;
        return static_cast<jlong>(reinterpret_cast<intptr_t>(s.release()));
    } catch(...) { return 0; }
}
extern "C" JNIEXPORT jbyteArray JNICALL JNI_LOSSLESS(decode)(JNIEnv* env,jobject,jlong handle,jbyteArray input,jint size) {
    State* s=ptr(handle); if(!s||s->fault||!input||size<=0||static_cast<size_t>(size)>kMaxPacket||size>env->GetArrayLength(input)) return nullptr;
    try {
        s->input.resize(size); env->GetByteArrayRegion(input,0,size,reinterpret_cast<jbyte*>(s->input.data()));
        if(env->ExceptionCheck()) { s->fault=true; return nullptr; }
        s->output.clear(); s->cursor=0; s->framesWritten=0;
        bool ok=false;
        if(s->flac) {
            // Each demuxed FLAC packet is independently framed. Flush prior read-ahead;
            // STREAMINFO remains established. Error callback makes corruption terminal.
            FLAC__uint64 decodedPosition=0;
            ok=FLAC__stream_decoder_flush(s->flac) && FLAC__stream_decoder_process_single(s->flac) &&
                s->framesWritten>0 && FLAC__stream_decoder_get_decode_position(s->flac,&decodedPosition) &&
                decodedPosition==s->input.size();
        } else if(s->alac) ok=decodeAlac(*s);
        if(!ok||s->fault||s->output.empty()||s->output.size()>static_cast<size_t>(s->maxFrames)*s->channels*4) {s->fault=true; return nullptr;}
        auto out=env->NewByteArray(static_cast<jsize>(s->output.size()));
        if(!out) {s->fault=true; return nullptr;}
        env->SetByteArrayRegion(out,0,static_cast<jsize>(s->output.size()),reinterpret_cast<const jbyte*>(s->output.data()));
        if(env->ExceptionCheck()) {s->fault=true; return nullptr;}
        return out;
    } catch(...) {s->fault=true; return nullptr;}
}
extern "C" JNIEXPORT jboolean JNICALL JNI_LOSSLESS(flush)(JNIEnv*,jobject,jlong handle) {
    State* s=ptr(handle); if(!s||s->fault) return JNI_FALSE;
    s->input.clear(); s->output.clear(); s->cursor=0; s->framesWritten=0;
    if(s->flac && !FLAC__stream_decoder_flush(s->flac)) {s->fault=true; return JNI_FALSE;}
    if(s->alac) {avcodec_flush_buffers(s->alac); av_packet_unref(s->packet); av_frame_unref(s->frame);}
    return JNI_TRUE;
}
extern "C" JNIEXPORT void JNICALL JNI_LOSSLESS(close)(JNIEnv*,jobject,jlong handle) { delete ptr(handle); }
