#pragma once
#include <cstddef>
#include <cstdint>
#include <limits>

// Pure helpers shared by JNI and host tests. No codec, JNI, Android or float.
namespace wave2::lossless {
inline bool leftAlignSigned(int32_t sample, unsigned bits, uint32_t& out) noexcept {
    if (bits < 4 || bits > 32) return false;
    if (bits < 32) {
        const int64_t limit = int64_t{1} << (bits - 1);
        if (sample < -limit || sample >= limit) return false;
    }
    out = static_cast<uint32_t>(sample) << (32 - bits);
    return true;
}
inline bool isLeftAligned(uint32_t sample, unsigned bits) noexcept {
    if (bits < 4 || bits > 32) return false;
    return bits == 32 || (sample & ((uint32_t{1} << (32 - bits)) - 1u)) == 0;
}
inline bool planeBytes(size_t frames, size_t channels, size_t width, bool planar, size_t& bytes) noexcept {
    if (frames == 0 || channels == 0 || channels > 2 || (width != 2 && width != 4)) return false;
    const size_t stride = width * (planar ? 1 : channels);
    if (frames > std::numeric_limits<size_t>::max() / stride) return false;
    bytes = frames * stride;
    return true;
}
inline void storeLE(uint32_t sample, uint8_t* dst) noexcept {
    for (unsigned i=0;i<4;++i) dst[i]=static_cast<uint8_t>(sample >> (8*i));
}
} // namespace wave2::lossless
