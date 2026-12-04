#pragma once
#include "wave2_usbfs_uapi.h"
#include <array>
#include <cstddef>
#include <cstdint>
#include <memory>

namespace wave2 {
/** Injectable syscall boundary: tests use a fake; production uses Linux USBFS. */
class UsbFsSystem {
public:
    virtual ~UsbFsSystem() = default;
    virtual int duplicate(int fd) = 0;
    virtual int control(int fd, unsigned long request, void* arg) = 0;
    virtual int closeFd(int fd) = 0;
    virtual int lastError() const = 0;
};

class LinuxUsbFsSystem final : public UsbFsSystem {
public:
    int duplicate(int fd) override;
    int control(int fd, unsigned long request, void* arg) override;
    int closeFd(int fd) override;
    int lastError() const override;
};

/**
 * A bounded, multi-packet-per-URB asynchronous PCM submit queue. URB acceptance
 * is NOT proof of conversion at the DAC. A single explicit feedback IN URB
 * shares the same completion owner as the PCM OUT URBs.
 * Caller must serialize all methods, including teardown; do not expose to UI.
 */
class UsbIsoRing final {
public:
    static constexpr unsigned kSlotCount = 16;
    static constexpr unsigned kMaxPacket = 3072;
    static constexpr unsigned kMaxPacketsPerUrb = 8;
    static constexpr unsigned kMaxUrbBytes = kMaxPacket * kMaxPacketsPerUrb;
    explicit UsbIsoRing(UsbFsSystem& system) : sys_(system) {}
    UsbIsoRing(const UsbIsoRing&) = delete;
    UsbIsoRing& operator=(const UsbIsoRing&) = delete;
    ~UsbIsoRing() { stop(); }

    bool open(int ownedUsbConnectionFd, unsigned endpointOut, unsigned maxPacket, unsigned interfaceNumber);
    bool submit(const uint8_t* payload, size_t size);
    bool submitBatch(const uint8_t* payload, size_t size, const unsigned* lengths, unsigned count, bool terminal = false);
    bool configureFixedRate(unsigned rate, unsigned intervalMicros, unsigned frameBytes);
    /** A single bounded isochronous feedback IN URB shares this USBFS reap owner. */
    bool armFeedback(unsigned endpointIn, unsigned wordBytes);
    /** Zero means no fresh observation or failed transport. High 32 bits sequence. */
    uint64_t feedbackSnapshot();
    bool feedbackObservation(std::array<int64_t,2>& out);
    bool configureFrameBytes(unsigned bytes);
    bool alignedPcmOffset(unsigned offset) const { return frameBytes_ && offset % frameBytes_ == 0; }
    bool sealInput();
    // Implicit feedback: restricted to equal service interval and sample rate,
    // separate, already-authorized IN interface. No capture payload leaves this ring.
    bool armImplicit(unsigned interfaceIn, unsigned endpointIn, unsigned maxPacketIn,
        unsigned packetsPerUrb, unsigned inFrameBytes, unsigned outFrameBytes,
        unsigned rate, unsigned intervalMicros);
    // Non-destructive preview. Exact cadence is committed only by successful OUT submit.
    // -1 terminal, 0 waiting, positive number of ready lengths.
    int implicitPreview(unsigned* lengths, unsigned limit);
    bool sealImplicitInput();

    /** Nonblocking completion harvest; false on malformed or failed completion. */
    bool harvest();
    void stop();
    static bool cleanupConfirmed();
    // Immutable after stop: submitted, full-success, zero-length cancellation,
    // other reaped, unreaped, contiguous prefix, cleanup (0/1). Wire bytes.
    // Followed by packet-level reported successful actual, failed actual,
    // reported remainder and unknown bytes. Both partitions describe wire bytes,
    // never acoustic output; packet actuals need not be whole PCM frames.
    bool terminalReceipt(std::array<int64_t,11>& out) const;

    // First terminal failure only. No successful PCM credit for these records.
    // kind: 1 submit ioctl, 2 reap ioctl, 3 PCM completion, 4 feedback completion,
    // 5 unknown completion, 6 invalid feedback word, 7 implicit cadence. Statuses are signed errno.
    const std::array<int32_t,5>& fault() const { return fault_; }
    bool active() const { return fd_ >= 0 && !failed_; }
    unsigned pending() const { return pending_; }
    uint64_t acceptedPackets() const { return accepted_; }
    uint64_t completedPackets() const { return completed_; }
    /** USBFS completed PCM payload bytes, NOT DAC acoustic/bit-perfect evidence. */
    uint64_t completedPcmBytes() const { return completedPcmBytes_; }
    // Serialized on the sole reap owner; one harvest and one monotonic observation.
    // [submitted bytes, completed bytes, last OUT reap ns, pending OUT, observed ns].
    bool clockSnapshot(std::array<int64_t,5>& out);
    static int getSpeed(int alreadyAuthorizedFd, UsbFsSystem& sys);
private:
    struct Slot {
        // usbdevfs_urb has a flexible-array tail: store header+bounded descriptor array
        // in aligned raw storage (not a variable-sized C++ struct member).
        alignas(usbdevfs_urb) std::array<std::byte,
            sizeof(usbdevfs_urb) + kMaxPacketsPerUrb * sizeof(usbdevfs_iso_packet_desc)> storage{};
        usbdevfs_urb* urb() { return reinterpret_cast<usbdevfs_urb*>(storage.data()); }
        usbdevfs_iso_packet_desc* packet(unsigned i = 0) {
            return reinterpret_cast<usbdevfs_iso_packet_desc*>(
                storage.data() + sizeof(usbdevfs_urb)) + i;
        }
        std::array<uint8_t, kMaxUrbBytes> bytes{};
        std::array<unsigned, kMaxPacketsPerUrb> submittedLengths{};
        unsigned submittedCount = 0;
        uint64_t sequence = 0;
        uint64_t reapedBytes = 0;
        int64_t submittedNs = 0;
        bool reaped = false;
        bool pending = false;
    };
    struct FeedbackSlot {
        alignas(usbdevfs_urb) std::array<std::byte,
            sizeof(usbdevfs_urb) + sizeof(usbdevfs_iso_packet_desc)> storage{};
        usbdevfs_urb* urb() { return reinterpret_cast<usbdevfs_urb*>(storage.data()); }
        usbdevfs_iso_packet_desc* packet() {
            return reinterpret_cast<usbdevfs_iso_packet_desc*>(storage.data() + sizeof(usbdevfs_urb));
        }
        std::array<uint8_t, 4> bytes{};
        int64_t submittedNs = 0;
        bool pending = false;
    };
    UsbFsSystem& sys_;
    struct CaptureSlot { Slot slot{}; uint64_t sequence = 0; };
    struct ImplicitSet {
        std::array<CaptureSlot,kSlotCount> slots{};
        std::array<unsigned,256> cadence{};
        std::array<int64_t,256> cadenceNs{};
        unsigned head = 0, count = 0, pending = 0;
        unsigned interfaceIn = 0, endpointIn = 0, maxPacketIn = 0, packets = 0;
        unsigned inFrameBytes = 0, outFrameBytes = 0, minFrames = 0, maxFrames = 0;
        uint64_t nextSubmit = 0, nextReap = 0;
        uint64_t nominalStep = 0, windowFrames = 0;
        unsigned windowIntervals = 0;
        int64_t armedNs = 0, lastInNs = 0, retiredNs = 0;
        bool sealed = false;
    };
    struct SlotSet {
        std::array<Slot,kSlotCount> slots{};
        FeedbackSlot feedback{};
        std::unique_ptr<ImplicitSet> implicit;
    };
    enum class OutResult { Full, CancelledZero, Other };
    OutResult classifyOut(Slot& slot, uint64_t& requested, int32_t& packetStatus, int32_t& packetActual);
    OutResult recordOut(Slot& slot, uint64_t& requested, int32_t& packetStatus, int32_t& packetActual);
    bool queueCapture(CaptureSlot& capture);
    bool reapCapture(CaptureSlot& capture);
    bool implicitFresh();
    bool queueFeedback();
    bool cancelInput(void* urb, int kind);
    // URB payloads may still be referenced by kernel until completion is reaped.
    std::unique_ptr<SlotSet> allocation_;
    int fd_ = -1;
    unsigned interfaceNumber_ = 0;
    unsigned endpoint_ = 0;
    unsigned maxPacket_ = 0;
    unsigned pending_ = 0; // kernel-owned only
    unsigned frameBytes_ = 0;
    bool inputSealed_ = false;
    uint64_t nextOutSubmit_ = 0, nextOutCredit_ = 0;
    // Fixed mode: verify the Kotlin packet schedule against an independent integer phase.
    uint64_t fixedStep_ = 0;
    uint64_t fixedPhase_ = 0;
    unsigned fixedFrameBytes_ = 0;
    bool fixedSealed_ = false;
    uint64_t accepted_ = 0;
    uint64_t completed_ = 0;
    uint64_t completedPcmBytes_ = 0;
    uint64_t submittedPcmBytes_ = 0;
    uint64_t fullOutBytes_ = 0, cancelledOutBytes_ = 0, otherOutBytes_ = 0;
    uint64_t packetOkBytes_ = 0, packetErrorBytes_ = 0, packetRemainderBytes_ = 0;
    bool terminalReady_ = false;
    std::array<int64_t,11> terminal_{};
    int64_t lastReapMonotonicNs_ = 0;
    bool failed_ = false;
    std::array<int32_t,5> fault_{};
    bool fail(int32_t kind, int32_t status=0, int32_t errors=0, int32_t packet=0, int32_t actual=0) {
        if (fault_[0] == 0) fault_ = {kind,status,errors,packet,actual};
        failed_ = true; return false;
    }
    unsigned feedbackEndpoint_ = 0;
    unsigned feedbackBytes_ = 0;
    uint32_t feedbackWord_ = 0;
    uint32_t feedbackSequence_ = 0;
    int64_t feedbackLowerBoundNs_ = 0;
};
}
