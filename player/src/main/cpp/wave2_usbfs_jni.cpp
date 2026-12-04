#include "wave2_usbfs_ring.h"
#include "wave2_usbfs_handle_slot.h"
#include <jni.h>
#include <cstdint>
#include <memory>
#include <new>

namespace {
wave2::LinuxUsbFsSystem kSys;
using Ring = wave2::UsbIsoRing;
wave2::UsbfsHandleSlot<Ring> kHandles;
}

extern "C" JNIEXPORT jint JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeCleanupAbiVersion(JNIEnv*, jobject) { return 8; }

extern "C" JNIEXPORT jint JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeSpeed(JNIEnv*, jobject, jint fd) {
    return Ring::getSpeed(fd, kSys);
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeOpenV2(JNIEnv*, jobject,
    jint fd, jint endpointOut, jint maxPayload, jint interfaceNumber) {
    auto handles = kHandles.lock();
    if (!handles.available()) return 0;
    std::unique_ptr<Ring> ring(new (std::nothrow) Ring(kSys));
    if (!ring || fd < 0 || endpointOut < 1 || endpointOut > 15 || maxPayload < 1 ||
        maxPayload > static_cast<jint>(Ring::kMaxPacket) || interfaceNumber < 0 || interfaceNumber > 255 ||
        !ring->open(fd, static_cast<unsigned>(endpointOut),static_cast<unsigned>(maxPayload),
            static_cast<unsigned>(interfaceNumber))) return 0;
    return static_cast<jlong>(handles.install(std::move(ring)));
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeSubmit(JNIEnv* env, jobject,
    jlong handle, jbyteArray array, jint offset, jint length) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    if (!ring || !array || offset < 0 || !ring->alignedPcmOffset(static_cast<unsigned>(offset)) || length <= 0 || length > static_cast<jint>(Ring::kMaxPacket))
        return JNI_FALSE;
    const jsize total = env->GetArrayLength(array);
    if (offset > total || length > total - offset) return JNI_FALSE;
    uint8_t temp[Ring::kMaxPacket]{}; // bounded stack copy, never pin a Java array over ioctl.
    env->GetByteArrayRegion(array, offset, length, reinterpret_cast<jbyte*>(temp));
    if (env->ExceptionCheck()) return JNI_FALSE;
    return ring->submit(temp, static_cast<size_t>(length)) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeClose(JNIEnv*, jobject, jlong handle) {
    auto handles = kHandles.lock();
    (void)handles.close(handle);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeCloseV2(JNIEnv*, jobject, jlong handle) {
    auto handles = kHandles.lock();
    if (!handles.close(handle)) return JNI_FALSE;
    return Ring::cleanupConfirmed() ? JNI_TRUE : JNI_FALSE;
}

/** ABI 8: close exact handle and return both URB and packet wire-domain partitions. */
extern "C" JNIEXPORT jlongArray JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeCloseReceipt(JNIEnv* env, jobject, jlong handle) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    if (!ring) return nullptr;
    ring->stop();
    std::array<int64_t,11> receipt{};
    const bool valid = ring->terminalReceipt(receipt);
    (void)handles.close(handle);
    if (!valid) return nullptr;
    jlong values[11]{};
    for (unsigned i=0; i<receipt.size(); ++i) values[i] = static_cast<jlong>(receipt[i]);
    jlongArray result = env->NewLongArray(11);
    if (result) env->SetLongArrayRegion(result, 0, 11, values);
    return result;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeArmFeedback(JNIEnv*, jobject,
    jlong handle, jint endpointIn, jint wordBytes) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    return ring && ring->armFeedback(static_cast<unsigned>(endpointIn),
        static_cast<unsigned>(wordBytes)) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jlong JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeFeedbackSnapshot(JNIEnv*, jobject,
    jlong handle) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    return ring ? static_cast<jlong>(ring->feedbackSnapshot()) : 0;
}

/** Only verified USBFS OUT completions; not a DAC playback timestamp. */
extern "C" JNIEXPORT jlong JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeCompletedPcmBytes(JNIEnv*, jobject,
    jlong handle) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    if (!ring || !ring->harvest()) return -1;
    const uint64_t completed = ring->completedPcmBytes();
    return completed <= static_cast<uint64_t>(INT64_MAX) ? static_cast<jlong>(completed) : -1;
}

/** Positive accepted, zero bounded native ring full, negative fatal. */
extern "C" JNIEXPORT jint JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeSubmitStatus(JNIEnv* env, jobject,
    jlong handle, jbyteArray array, jint offset, jint length) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    if (!ring || !array || offset < 0 || !ring->alignedPcmOffset(static_cast<unsigned>(offset)) || length <= 0 ||
        length > static_cast<jint>(Ring::kMaxPacket)) return -1;
    const jsize total = env->GetArrayLength(array);
    if (offset > total || length > total-offset) return -1;
    uint8_t temp[Ring::kMaxPacket]{};
    env->GetByteArrayRegion(array, offset, length, reinterpret_cast<jbyte*>(temp));
    if (env->ExceptionCheck()) return -1;
    if (ring->submit(temp, static_cast<size_t>(length))) return 1;
    return ring->active() ? 0 : -1;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeFault(JNIEnv* env, jobject, jlong handle) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    if (!ring || ring->fault()[0] == 0) return nullptr;
    const auto& fault = ring->fault();
    jint values[5]{};
    for (unsigned i=0; i<5; ++i) values[i] = static_cast<jint>(fault[i]);
    jintArray result = env->NewIntArray(5);
    if (result) env->SetIntArrayRegion(result, 0, 5, values);
    return result;
}

/** Host transfer receipt, never an acoustic timestamp. ABI 3. */
extern "C" JNIEXPORT jlongArray JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeClockSnapshot(JNIEnv* env, jobject, jlong handle) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    std::array<int64_t,5> snapshot{};
    if (!ring || !ring->clockSnapshot(snapshot)) return nullptr;
    jlong values[5]{};
    for (unsigned i=0; i<5; ++i) values[i] = static_cast<jlong>(snapshot[i]);
    jlongArray result = env->NewLongArray(5);
    if (result) env->SetLongArrayRegion(result, 0, 5, values);
    return result;
}

/** One URB containing 1..8 consecutive service intervals. ABI 4. */
extern "C" JNIEXPORT jint JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeSubmitBatchStatus(JNIEnv* env, jobject,
    jlong handle, jbyteArray array, jint offset, jintArray packetLengths, jboolean terminal) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    if (!ring || !array || !packetLengths || offset < 0 || !ring->alignedPcmOffset(static_cast<unsigned>(offset))) return -1;
    const jsize count = env->GetArrayLength(packetLengths);
    if (count < 1 || count > static_cast<jsize>(Ring::kMaxPacketsPerUrb)) return -1;
    jint lengths[Ring::kMaxPacketsPerUrb]{};
    env->GetIntArrayRegion(packetLengths, 0, count, lengths);
    if (env->ExceptionCheck()) return -1;
    unsigned nativeLengths[Ring::kMaxPacketsPerUrb]{};
    jint size = 0;
    for (jsize i=0; i<count; ++i) {
        if (lengths[i] <= 0 || lengths[i] > static_cast<jint>(Ring::kMaxPacket)) return -1;
        nativeLengths[i] = static_cast<unsigned>(lengths[i]);
        size += lengths[i];
    }
    const jsize total = env->GetArrayLength(array);
    if (offset > total || size > total-offset) return -1;
    uint8_t temp[Ring::kMaxUrbBytes];
    env->GetByteArrayRegion(array, offset, size, reinterpret_cast<jbyte*>(temp));
    if (env->ExceptionCheck()) return -1;
    if (ring->submitBatch(temp, static_cast<size_t>(size), nativeLengths, static_cast<unsigned>(count), terminal == JNI_TRUE)) return 1;
    return ring->active() ? 0 : -1;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeConfigureFixedRate(JNIEnv*, jobject,
    jlong handle, jint rate, jint interval, jint frameBytes) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    return ring && ring->configureFixedRate(static_cast<unsigned>(rate),
        static_cast<unsigned>(interval), static_cast<unsigned>(frameBytes)) ? JNI_TRUE : JNI_FALSE;
}

/** ABI 5: same ring and fd as OUT; caller must own both interfaces. */
extern "C" JNIEXPORT jboolean JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeArmImplicit(JNIEnv*, jobject,
    jlong handle, jint interfaceIn, jint endpointIn, jint maxPacketIn, jint packets,
    jint inFrameBytes, jint outFrameBytes, jint rate, jint interval) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    return ring && ring->armImplicit(static_cast<unsigned>(interfaceIn), static_cast<unsigned>(endpointIn),
        static_cast<unsigned>(maxPacketIn), static_cast<unsigned>(packets), static_cast<unsigned>(inFrameBytes),
        static_cast<unsigned>(outFrameBytes), static_cast<unsigned>(rate), static_cast<unsigned>(interval)) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jintArray JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeImplicitPreview(JNIEnv* env, jobject,
    jlong handle, jint limit) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    if (!ring || limit < 1 || limit > static_cast<jint>(Ring::kMaxPacketsPerUrb)) return nullptr;
    unsigned lengths[Ring::kMaxPacketsPerUrb]{};
    const int count = ring->implicitPreview(lengths, static_cast<unsigned>(limit));
    if (count < 0) return nullptr;
    jint result[Ring::kMaxPacketsPerUrb]{};
    for (int i=0; i<count; ++i) result[i] = static_cast<jint>(lengths[i]);
    jintArray array = env->NewIntArray(count);
    if (array && count) env->SetIntArrayRegion(array, 0, count, result);
    return array;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeSealImplicitInput(JNIEnv*, jobject, jlong handle) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    return ring && ring->sealImplicitInput() ? JNI_TRUE : JNI_FALSE;
}

/** ABI 6: exact wire-frame contract, monotonic lower bound on feedback age, EOS seal. */
extern "C" JNIEXPORT jboolean JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeConfigureFrameBytes(JNIEnv*, jobject, jlong handle, jint bytes) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    return ring && bytes >= 2 && bytes <= 32 && ring->configureFrameBytes(static_cast<unsigned>(bytes)) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeSealInput(JNIEnv*, jobject, jlong handle) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    return ring && ring->sealInput() ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jlongArray JNICALL
Java_org_michimusic_player_wave2_Wave2UsbFsNative_nativeFeedbackObservation(JNIEnv* env, jobject, jlong handle) {
    auto handles = kHandles.lock();
    Ring* ring = handles.get(handle);
    std::array<int64_t,2> obs{};
    if (!ring || !ring->feedbackObservation(obs)) return nullptr;
    jlong values[2]{static_cast<jlong>(obs[0]), static_cast<jlong>(obs[1])};
    jlongArray result = env->NewLongArray(2);
    if (result) env->SetLongArrayRegion(result, 0, 2, values);
    return result;
}
