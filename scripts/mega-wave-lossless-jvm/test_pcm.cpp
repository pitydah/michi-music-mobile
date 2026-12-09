#include "wave2_lossless_pcm.h"
#include <cassert>
#include <iostream>
#include <random>
using namespace wave2::lossless;
int main() {
    size_t checks=0;
    auto yes=[&](bool v){assert(v);++checks;};
    std::mt19937 gen(2790);
    for(unsigned bits=4;bits<=32;++bits){
        const int64_t limit=int64_t{1}<<(bits-1);
        uint32_t out=0;
        for(int64_t v: {-limit,-limit+1,int64_t{-1},int64_t{0},int64_t{1},limit-1}) {
            yes(leftAlignSigned(static_cast<int32_t>(v),bits,out));
            const auto expected=static_cast<uint32_t>(v*(int64_t{1}<<(32-bits)));
            yes(out==expected);yes(isLeftAligned(out,bits));
            uint8_t bytes[4];storeLE(out,bytes);
            yes((uint32_t(bytes[0])|(uint32_t(bytes[1])<<8)|(uint32_t(bytes[2])<<16)|(uint32_t(bytes[3])<<24))==expected);
            if(bits<32)yes(!isLeftAligned(out|1u,bits));
        }
        if(bits<32){yes(!leftAlignSigned(static_cast<int32_t>(limit),bits,out));yes(!leftAlignSigned(static_cast<int32_t>(-limit-1),bits,out));}
        std::uniform_int_distribution<int64_t> samples(-limit,limit-1);
        for(int i=0;i<100;++i){auto v=samples(gen);yes(leftAlignSigned(static_cast<int32_t>(v),bits,out));yes(out==static_cast<uint32_t>(v*(int64_t{1}<<(32-bits))));}
    }
    uint32_t out=0;yes(!leftAlignSigned(0,0,out));yes(!leftAlignSigned(0,33,out));yes(!isLeftAligned(0,0));yes(!isLeftAligned(0,33));
    for(size_t frames:{size_t{1},size_t{4096},size_t{65536}})for(size_t channels:{size_t{1},size_t{2}})for(size_t width:{size_t{2},size_t{4}})for(bool planar:{true,false}){size_t bytes=0;yes(planeBytes(frames,channels,width,planar,bytes));yes(bytes==frames*width*(planar?1:channels));}
    size_t bytes=0;yes(!planeBytes(0,2,4,false,bytes));yes(!planeBytes(2,0,4,false,bytes));yes(!planeBytes(2,3,4,false,bytes));yes(!planeBytes(2,2,3,false,bytes));yes(!planeBytes(std::numeric_limits<size_t>::max(),2,4,false,bytes));
    std::cout<<"WAVE2_LOSSLESS_PCM="<<checks<<"/"<<checks<<" PASS (host integer projection, no codecs)\n";
}
