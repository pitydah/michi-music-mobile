#include "wave2_usbfs_ring.h"
#include <cerrno>
#include <cstring>
#include <atomic>
#include <memory>
#include <sys/ioctl.h>
#include <unistd.h>
#include <fcntl.h>
#include <new>
#include <time.h>
#include <limits>
#include <algorithm>

namespace wave2 {
namespace {
// If a broken/disconnected kernel never returns ownership of a cancelled URB,
// pin its buffers until process death and refuse future native sessions. This
// is deliberately fail-closed, rather than use-after-free through USBFS.
std::atomic<bool> gPoisonedUsbfs{false};
// One completion owner process-wide, including teardown.
std::atomic<bool> gActiveUsbfs{false};
int64_t monotonicNs() {
    timespec ts{};
    if (::clock_gettime(CLOCK_MONOTONIC, &ts) != 0 || ts.tv_sec < 0 ||
        ts.tv_sec > (std::numeric_limits<int64_t>::max() - ts.tv_nsec) / 1000000000LL) return -1;
    return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}
}

int LinuxUsbFsSystem::duplicate(int fd) { return ::fcntl(fd, F_DUPFD_CLOEXEC, 0); }
int LinuxUsbFsSystem::control(int fd, unsigned long request, void* arg) { return ::ioctl(fd,request,arg); }
int LinuxUsbFsSystem::closeFd(int fd) { return ::close(fd); }
int LinuxUsbFsSystem::lastError() const { return errno; }

int UsbIsoRing::getSpeed(int fd, UsbFsSystem& sys) {
    if (fd < 0) return 0;
    const int speed = sys.control(fd, USBDEVFS_GET_SPEED, nullptr);
    return speed >= 2 && speed <= 6 ? speed : 0; // Never infer speed from endpoint labels.
}

bool UsbIsoRing::open(int usbFd, unsigned endpointOut, unsigned maxPacket, unsigned interfaceNumber) {
    if (fd_ >= 0) return false; // Never replace a live session implicitly.
    // USB endpoints 1..15 OUT only. The Java host port verifies the ISO descriptor.
    if (usbFd < 0 || endpointOut == 0 || endpointOut > 15 || maxPacket == 0 ||
        maxPacket > kMaxPacket || interfaceNumber > 255) return false;
    bool expected = false;
    if (!gActiveUsbfs.compare_exchange_strong(expected, true)) return false;
    if (gPoisonedUsbfs.load()) { gActiveUsbfs.store(false); return false; }
    allocation_.reset(new (std::nothrow) SlotSet());
    if (!allocation_) { gActiveUsbfs.store(false); return false; }
    int dupFd = sys_.duplicate(usbFd);
    if (dupFd < 0) { allocation_.reset(); gActiveUsbfs.store(false); return false; }
    interfaceNumber_ = interfaceNumber;
    fd_ = dupFd;
    endpoint_ = endpointOut;
    maxPacket_ = maxPacket;
    pending_ = 0;
    frameBytes_ = 0;
    inputSealed_ = false;
    nextOutSubmit_ = nextOutCredit_ = 0;
    feedbackLowerBoundNs_ = 0;
    fixedStep_ = fixedPhase_ = 0;
    fixedFrameBytes_ = 0;
    fixedSealed_ = false;
    accepted_ = 0;
    completed_ = 0;
    completedPcmBytes_ = 0;
    submittedPcmBytes_ = 0;
    fullOutBytes_ = cancelledOutBytes_ = otherOutBytes_ = 0;
    packetOkBytes_ = packetErrorBytes_ = packetRemainderBytes_ = 0;
    terminalReady_ = false; terminal_.fill(0);
    lastReapMonotonicNs_ = 0;
    fault_.fill(0);
    failed_ = false;
    feedbackEndpoint_ = 0;
    feedbackBytes_ = 0;
    feedbackWord_ = 0;
    feedbackSequence_ = 0;
    return true;
}

bool UsbIsoRing::queueFeedback() {
    if (!active() || !allocation_ || feedbackEndpoint_ == 0 ||
        feedbackBytes_ < 3 || feedbackBytes_ > 4) return false;
    auto& fb = allocation_->feedback;
    if (fb.pending) return false;
    fb.storage.fill(std::byte{0});
    fb.bytes.fill(0);
    fb.urb()->type = USBDEVFS_URB_TYPE_ISO;
    fb.urb()->endpoint = static_cast<unsigned char>(feedbackEndpoint_);
    fb.urb()->flags = USBDEVFS_URB_ISO_ASAP;
    fb.urb()->buffer = fb.bytes.data();
    fb.urb()->buffer_length = static_cast<int>(feedbackBytes_);
    fb.urb()->number_of_packets = 1;
    fb.urb()->usercontext = &fb;
    fb.packet()->length = feedbackBytes_;
    fb.submittedNs = monotonicNs();
    if (fb.submittedNs <= 0) return fail(4, -EIO);
    if (sys_.control(fd_, USBDEVFS_SUBMITURB, fb.urb()) < 0) {
        return fail(1, -sys_.lastError());
    }
    fb.pending = true;
    return true;
}

bool UsbIsoRing::armFeedback(unsigned endpointIn, unsigned wordBytes) {
    if (!active() || inputSealed_ || allocation_->implicit || fixedStep_ != 0 || feedbackEndpoint_ != 0 || pending_ != 0 ||
        endpointIn < 0x81 || endpointIn > 0x8f || (wordBytes != 3 && wordBytes != 4)) return false;
    feedbackEndpoint_ = endpointIn;
    feedbackBytes_ = wordBytes;
    return queueFeedback();
}

uint64_t UsbIsoRing::feedbackSnapshot() {
    if (!active() || !harvest() || feedbackSequence_ == 0) return 0;
    return (static_cast<uint64_t>(feedbackSequence_) << 32) | feedbackWord_;
}

bool UsbIsoRing::feedbackObservation(std::array<int64_t,2>& out) {
    const uint64_t word = feedbackSnapshot();
    if (!word || feedbackLowerBoundNs_ <= 0) return false;
    out = {static_cast<int64_t>(word), feedbackLowerBoundNs_};
    return true;
}

bool UsbIsoRing::configureFrameBytes(unsigned bytes) {
    if (!active() || inputSealed_ || accepted_ || frameBytes_ || bytes < 2 || bytes > 32) return false;
    frameBytes_ = bytes;
    return true;
}

// Retire feedback without retiring PCM OUT. A successful DISCARDURB only
// requests cancellation; its storage remains kernel-owned until REAP.
// EINVAL/ENOENT can mean a completion won the cancellation race.
bool UsbIsoRing::cancelInput(void* urb, int kind) {
    if (sys_.control(fd_, USBDEVFS_DISCARDURB, urb) >= 0) return true;
    const int e = sys_.lastError();
    return e == EINVAL || e == ENOENT || fail(kind, -e);
}
bool UsbIsoRing::sealInput() {
    if (!active()) return false;
    if (inputSealed_) return true;
    inputSealed_ = true;
    fixedSealed_ = true;
    auto& feedback = allocation_->feedback;
    if (feedback.pending && !cancelInput(feedback.urb(), 4)) return false;
    if (allocation_->implicit) return sealImplicitInput();
    return true;
}

// On a sealed stream these IN completions cannot authorize another OUT
// interval. Still verify the exact owned storage, bounded descriptors and
// expected cancellation/normal completion. Never credit them to the PCM ledger.
static bool retiredInput(const usbdevfs_urb* urb, const usbdevfs_iso_packet_desc* packets,
        void* context, const uint8_t* buffer, unsigned endpoint, unsigned count, unsigned length) {
    if (count < 1 || count > UsbIsoRing::kMaxPacketsPerUrb ||
        urb->type != USBDEVFS_URB_TYPE_ISO || urb->endpoint != endpoint ||
        urb->usercontext != context || urb->buffer != buffer ||
        urb->number_of_packets != static_cast<int>(count) ||
        urb->buffer_length != static_cast<int>(count * length) ||
        urb->actual_length < 0 || urb->error_count < 0 || urb->error_count > static_cast<int>(count)) return false;
    const bool cancelled = urb->status == -ECONNRESET || urb->status == -ENOENT;
    if (!cancelled && (urb->status != 0 || urb->error_count != 0)) return false;
    unsigned total = 0;
    for (unsigned j = 0; j < count; ++j) {
        const auto& d = packets[j];
        const auto status = static_cast<int32_t>(d.status);
        if (d.length != length || d.actual_length > length ||
            (status != 0 && !(cancelled && (status == -ENOENT || status == -ECONNRESET || status == -EXDEV)))) return false;
        total += d.actual_length;
    }
    return total == static_cast<unsigned>(urb->actual_length);
}

bool UsbIsoRing::queueCapture(CaptureSlot& capture) {
    auto& in = *allocation_->implicit;
    auto& slot = capture.slot;
    if (!active() || slot.pending || in.sealed || in.nextSubmit == UINT64_MAX) return fail(7, -EINVAL);
    slot.storage.fill(std::byte{0});
    slot.urb()->type = USBDEVFS_URB_TYPE_ISO;
    slot.urb()->endpoint = static_cast<unsigned char>(in.endpointIn);
    slot.urb()->flags = USBDEVFS_URB_ISO_ASAP;
    slot.urb()->buffer = slot.bytes.data();
    slot.urb()->buffer_length = static_cast<int>(in.maxPacketIn * in.packets);
    slot.urb()->number_of_packets = static_cast<int>(in.packets);
    slot.urb()->usercontext = &capture;
    for (unsigned j=0; j<in.packets; ++j) slot.packet(j)->length = in.maxPacketIn;
    slot.submittedNs = monotonicNs();
    if (slot.submittedNs <= 0) return fail(7, -EIO);
    if (sys_.control(fd_, USBDEVFS_SUBMITURB, slot.urb()) < 0) return fail(1, -sys_.lastError());
    capture.sequence = in.nextSubmit++;
    slot.pending = true;
    ++in.pending;
    return true;
}

bool UsbIsoRing::armImplicit(unsigned interfaceIn, unsigned endpointIn, unsigned maxPacketIn,
    unsigned packetsPerUrb, unsigned inFrameBytes, unsigned outFrameBytes,
    unsigned rate, unsigned intervalMicros) {
    if (!active() || inputSealed_ || allocation_->implicit || accepted_ || pending_ || fixedStep_ || feedbackEndpoint_ ||
        (frameBytes_ && frameBytes_ != outFrameBytes) ||
        interfaceIn > 255 || interfaceIn == interfaceNumber_ || endpointIn < 0x81 || endpointIn > 0x8f ||
        maxPacketIn == 0 || maxPacketIn > kMaxPacket || packetsPerUrb == 0 || packetsPerUrb > kMaxPacketsPerUrb ||
        inFrameBytes < 2 || inFrameBytes > 32 || outFrameBytes < 2 || outFrameBytes > 32 ||
        rate < 8000 || rate > 384000 || intervalMicros < 125 || intervalMicros > 16000 || intervalMicros % 125) return false;
    // A separate parser/claim proof must establish common clock/rate/interval.
    // Permit per-interval floor/ceil variation within +/-2% of nominal; reject empty packets.
    const uint64_t step = static_cast<uint64_t>(rate) * intervalMicros;
    const unsigned low = static_cast<unsigned>(step * 98 / 100000000);
    const unsigned high = static_cast<unsigned>((step * 102 + 99999999) / 100000000);
    if (low == 0 || high * inFrameBytes > maxPacketIn || high * outFrameBytes > maxPacket_) return false;
    allocation_->implicit.reset(new (std::nothrow) ImplicitSet());
    if (!allocation_->implicit) return fail(7, -ENOMEM);
    auto& in = *allocation_->implicit;
    in.interfaceIn = interfaceIn; in.endpointIn = endpointIn; in.maxPacketIn = maxPacketIn;
    in.packets = packetsPerUrb; in.inFrameBytes = inFrameBytes; in.outFrameBytes = outFrameBytes;
    in.minFrames = low; in.maxFrames = high; in.nominalStep = step; in.armedNs = monotonicNs();
    if (in.armedNs <= 0) return fail(7, -EIO);
    for (auto& capture : in.slots) if (!queueCapture(capture)) return false;
    return true;
}

bool UsbIsoRing::reapCapture(CaptureSlot& capture) {
    auto& in = *allocation_->implicit;
    auto& slot = capture.slot;
    slot.pending = false;
    --in.pending;
    if (in.sealed) {
        const bool ok = retiredInput(slot.urb(), slot.packet(), &capture, slot.bytes.data(),
                                     in.endpointIn, in.packets, in.maxPacketIn);
        slot.bytes.fill(0);
        return ok || fail(7, -EIO);
    }
    // Never invent missing intervals, reorder unknown completions, or expose IN PCM.
    bool ok = capture.sequence == in.nextReap && slot.urb()->status == 0 && slot.urb()->error_count == 0 &&
        slot.urb()->number_of_packets == static_cast<int>(in.packets) &&
        slot.urb()->buffer_length == static_cast<int>(in.packets * in.maxPacketIn);
    unsigned total = 0;
    std::array<unsigned,kMaxPacketsPerUrb> lengths{};
    for (unsigned j=0; j<in.packets; ++j) {
        const auto& d = *slot.packet(j);
        const unsigned frames = d.actual_length / in.inFrameBytes;
        if (d.status || d.length != in.maxPacketIn || d.actual_length > in.maxPacketIn ||
            d.actual_length % in.inFrameBytes || frames < in.minFrames || frames > in.maxFrames) ok = false;
        if (d.actual_length <= in.maxPacketIn) total += d.actual_length;
        lengths[j] = frames * in.outFrameBytes;
    }
    // Erase the input payload as soon as USBFS returns ownership. Only lengths survive.
    std::fill(slot.bytes.begin(), slot.bytes.end(), 0);
    if (!ok || slot.urb()->actual_length != static_cast<int>(total)) return fail(7, -EIO);
    ++in.nextReap;
    const int64_t stamp = monotonicNs();
    if (stamp <= 0 || stamp < in.armedNs || stamp < in.lastInNs) return fail(7, -EIO);
    if (slot.submittedNs <= 0 || stamp < slot.submittedNs || stamp - slot.submittedNs >= 250000000LL)
        return fail(7, -ETIMEDOUT);
    in.lastInNs = slot.submittedNs; // No new cadence after final OUT batch.
    // Per-packet rounding can hide a sustained bad rate. Check non-overlapping
    // 64-interval windows, +/-2% nominal plus one frame of quantization slack.
    // This is a cadence sanity check, not a measurement of DAC drift.
    for (unsigned j=0; j<in.packets; ++j) {
        in.windowFrames += lengths[j] / in.outFrameBytes;
        if (++in.windowIntervals == 64) {
            const uint64_t reference = in.nominalStep * 64;
            const uint64_t actual = in.windowFrames * 100000000ULL;
            constexpr uint64_t oneFrame = 100000000ULL;
            if (actual + oneFrame < reference * 98 || actual > reference * 102 + oneFrame)
                return fail(7, -ERANGE);
            in.windowFrames = 0; in.windowIntervals = 0;
        }
    }
    if (in.packets > in.cadence.size() - in.count) return fail(7, -ENOBUFS);
    for (unsigned j=0; j<in.packets; ++j) {
        const auto index = (in.head + in.count) % in.cadence.size();
        in.cadence[index] = lengths[j];
        in.cadenceNs[index] = slot.submittedNs;
        ++in.count;
    }
    return queueCapture(capture);
}

bool UsbIsoRing::implicitFresh() {
    auto& in = *allocation_->implicit;
    const int64_t now = monotonicNs();
    if (in.sealed) {
        if (in.pending && (in.retiredNs <= 0 || now < in.retiredNs || now - in.retiredNs > 500000000LL))
            return fail(7, -ETIMEDOUT);
        return true;
    }
    const int64_t start = in.lastInNs > 0 ? in.lastInNs : in.armedNs;
    if (now < start || start <= 0 || now - start > (in.lastInNs > 0 ? 250000000LL : 500000000LL))
        return fail(7, -ETIMEDOUT);
    if (in.count && (now < in.cadenceNs[in.head] || now - in.cadenceNs[in.head] >= 250000000LL))
        return fail(7, -ETIMEDOUT);
    return true;
}

int UsbIsoRing::implicitPreview(unsigned* lengths, unsigned limit) {
    if (!active() || !allocation_->implicit || !lengths || limit == 0 || limit > kMaxPacketsPerUrb ||
        !harvest() || !implicitFresh()) return -1;
    auto& in = *allocation_->implicit;
    if (in.sealed) return -1;
    const unsigned count = std::min(limit, in.count);
    for (unsigned j=0; j<count; ++j) lengths[j] = in.cadence[(in.head + j) % in.cadence.size()];
    return static_cast<int>(count);
}

bool UsbIsoRing::sealImplicitInput() {
    if (!active() || !allocation_->implicit) return false;
    auto& in = *allocation_->implicit;
    if (in.sealed) return true;
    in.retiredNs = monotonicNs();
    if (in.retiredNs <= 0) return fail(7, -EIO);
    in.sealed = true;
    in.count = 0;
    for (auto& capture : in.slots)
        if (capture.slot.pending && !cancelInput(capture.slot.urb(), 7)) return false;
    return true;
}

UsbIsoRing::OutResult UsbIsoRing::classifyOut(Slot& slot, uint64_t& requested,
        int32_t& packetStatus, int32_t& packetActual) {
    // Only submittedCount and submittedLengths are authoritative for the ledger.
    // Reaped kernel metadata can be malformed; never use it to index the tail.
    const auto* urb = slot.urb();
    const unsigned count = slot.submittedCount;
    requested = 0;
    uint64_t actual = 0, okActual = 0, errorActual = 0;
    bool geometry = count >= 1 && count <= kMaxPacketsPerUrb &&
        urb->type == USBDEVFS_URB_TYPE_ISO && urb->endpoint == endpoint_ &&
        urb->buffer == slot.bytes.data() && urb->number_of_packets == static_cast<int>(count);
    bool full = urb->status == 0 && urb->error_count == 0;
    const auto cancelled = [](int32_t status) { return status == -ENOENT || status == -ECONNRESET; };
    bool zeroCancellation = cancelled(urb->status);
    for (unsigned j=0; j<count && j<kMaxPacketsPerUrb; ++j) {
        const auto* desc = slot.packet(j);
        requested += slot.submittedLengths[j];
        actual += desc->actual_length;
        const auto status = static_cast<int32_t>(desc->status);
        geometry = geometry && desc->length == slot.submittedLengths[j] &&
            desc->actual_length <= slot.submittedLengths[j] && status <= 0;
        if (status == 0) okActual += desc->actual_length;
        else errorActual += desc->actual_length;
        if (status != 0 || desc->actual_length != slot.submittedLengths[j] ||
            desc->length != slot.submittedLengths[j]) {
            full = false; packetStatus = status; packetActual = static_cast<int32_t>(desc->actual_length);
        }
        zeroCancellation = zeroCancellation && desc->actual_length == 0 && (status == 0 || cancelled(status));
    }
    geometry = geometry && urb->buffer_length >= 0 && urb->actual_length >= 0 &&
        urb->status <= 0 && urb->error_count >= 0 && urb->error_count <= static_cast<int>(count) &&
        requested == static_cast<uint64_t>(urb->buffer_length) && actual == static_cast<uint64_t>(urb->actual_length);
    // Only after the entire descriptor set is coherent. On malformed metadata
    // the whole requested URB remains unknown in the packet partition.
    // The sum is bounded by submittedPcmBytes_ (<= INT64_MAX), one reap per slot.
    if (geometry) {
        packetOkBytes_ += okActual;
        packetErrorBytes_ += errorActual;
        packetRemainderBytes_ += requested - actual;
    }
    if (geometry && full && actual == requested) return OutResult::Full;
    if (geometry && zeroCancellation && actual == 0) return OutResult::CancelledZero;
    return OutResult::Other;
}

UsbIsoRing::OutResult UsbIsoRing::recordOut(Slot& slot, uint64_t& requested,
        int32_t& packetStatus, int32_t& packetActual) {
    const auto outcome = classifyOut(slot, requested, packetStatus, packetActual);
    if (outcome == OutResult::Full) fullOutBytes_ += requested;
    else if (outcome == OutResult::CancelledZero) cancelledOutBytes_ += requested;
    else otherOutBytes_ += requested;
    slot.pending = false;
    --pending_;
    slot.bytes.fill(0);
    return outcome;
}

bool UsbIsoRing::harvest() {
    if (!active() || (allocation_->implicit && !implicitFresh())) return false;
    const auto now = monotonicNs();
    if (now <= 0) return fail(2, -EIO);
    // A missing head OUT completion must not pin the ring forever. Conservative
    // watchdog; physical-device tuning is still required.
    for (const auto& slot : allocation_->slots) if (slot.pending &&
        (now < slot.submittedNs || now - slot.submittedNs > 500000000LL)) return fail(3, -ETIMEDOUT);
    const auto& pendingFeedback = allocation_->feedback;
    // Explicit feedback is a separately owned IN URB. A dead IN endpoint must
    // fail even when no OUT transfer has yet been admitted or while draining.
    if (pendingFeedback.pending && (pendingFeedback.submittedNs <= 0 || now < pendingFeedback.submittedNs ||
        now - pendingFeedback.submittedNs > 500000000LL)) return fail(4, -ETIMEDOUT);
    for (unsigned i=0; i<kSlotCount * (allocation_->implicit ? 2U : 1U); ++i) {
        void* completed = nullptr;
        const int rc = sys_.control(fd_, USBDEVFS_REAPURBNDELAY, &completed);
        if (rc < 0) {
            const int e = sys_.lastError();
            if (e == EAGAIN || e == EINTR) return !allocation_->implicit || implicitFresh();
            return fail(2, -e);
        }
        // A single USBFS reap owner handles *both* PCM OUT and feedback IN.
        // Reaping on a second duplicated fd would steal the other ring's URBs.
        auto& fb = allocation_->feedback;
        if (fb.pending && static_cast<void*>(fb.urb()) == completed) {
            if (inputSealed_) {
                const bool ok = retiredInput(fb.urb(), fb.packet(), &fb, fb.bytes.data(), feedbackEndpoint_, 1, feedbackBytes_);
                fb.pending = false;
                fb.bytes.fill(0);
                if (!ok) return fail(4, -EIO);
                continue;
            }
            const bool ok = fb.urb()->type == USBDEVFS_URB_TYPE_ISO &&
                fb.urb()->endpoint == feedbackEndpoint_ && fb.urb()->buffer == fb.bytes.data() &&
                fb.urb()->number_of_packets == 1 && fb.urb()->buffer_length == static_cast<int>(feedbackBytes_) &&
                fb.urb()->status == 0 && fb.urb()->error_count == 0 && fb.packet()->length == feedbackBytes_ &&
                fb.packet()->status == 0 && fb.packet()->actual_length == feedbackBytes_ &&
                fb.urb()->actual_length == static_cast<int>(feedbackBytes_);
            fb.pending = false;
            if (!ok) return fail(4, fb.urb()->status, fb.urb()->error_count, static_cast<int32_t>(fb.packet()->status), static_cast<int32_t>(fb.packet()->actual_length));
            uint32_t raw = 0;
            for (unsigned j=0; j<feedbackBytes_; ++j) raw |= static_cast<uint32_t>(fb.bytes[j]) << (8*j);
            if (raw == 0 || feedbackSequence_ == 0xffff'ffffU) {
                return fail(6);
            }
            fb.bytes.fill(0);
            feedbackWord_ = raw;
            feedbackLowerBoundNs_ = fb.submittedNs;
            ++feedbackSequence_;
            if (!inputSealed_ && !queueFeedback()) return false;
            continue;
        }
        if (allocation_->implicit) {
            CaptureSlot* capture = nullptr;
            for (auto& candidate : allocation_->implicit->slots) {
                if (candidate.slot.pending && static_cast<void*>(candidate.slot.urb()) == completed) {
                    capture = &candidate; break;
                }
            }
            if (capture) { if (!reapCapture(*capture)) return false; continue; }
        }
        // Unknown pointer is a contract violation; never dereference it.
        Slot* found = nullptr;
        for (auto& slot : allocation_->slots) {
            if (static_cast<void*>(slot.urb()) == completed && slot.pending) {
                found = &slot;
                break;
            }
        }
        if (!found) return fail(5);
        uint64_t actual = 0;
        int32_t packetStatus = 0, packetActual = 0;
        const auto outcome = recordOut(*found, actual, packetStatus, packetActual);
        if (outcome != OutResult::Full)
            return fail(3, found->urb()->status, found->urb()->error_count, packetStatus, packetActual);
        // Retain the slot until all earlier OUT submissions have completed.
        // A later successful URB cannot advance the contiguous PCM prefix.
        found->reaped = true;
        found->reapedBytes = actual;
        for (;;) {
            Slot* head = nullptr;
            for (auto& slot : allocation_->slots)
                if (slot.reaped && slot.sequence == nextOutCredit_) { head = &slot; break; }
            if (!head) break;
            const int64_t stamp = monotonicNs();
            if (stamp <= 0 || stamp < lastReapMonotonicNs_ || completedPcmBytes_ > submittedPcmBytes_ ||
                head->reapedBytes > submittedPcmBytes_ - completedPcmBytes_) return fail(3, -EIO);
            completedPcmBytes_ += head->reapedBytes;
            completed_ += head->submittedCount;
            lastReapMonotonicNs_ = stamp;
            head->reaped = false;
            ++nextOutCredit_;
        }
    }
    return !allocation_->implicit || implicitFresh();
}

bool UsbIsoRing::submit(const uint8_t* payload, size_t size) {
    if (size > kMaxPacket) return false;
    const unsigned length = static_cast<unsigned>(size);
    return submitBatch(payload, size, &length, 1);
}

bool UsbIsoRing::configureFixedRate(unsigned rate, unsigned intervalMicros, unsigned frameBytes) {
    if (!active() || inputSealed_ || allocation_->implicit || accepted_ != 0 || feedbackEndpoint_ != 0 || fixedStep_ != 0 ||
        (frameBytes_ && frameBytes_ != frameBytes) ||
        rate < 8000 || rate > 384000 || intervalMicros < 125 || intervalMicros > 16000 ||
        intervalMicros % 125 != 0 || frameBytes < 2 || frameBytes > 32) return false;
    const uint64_t step = static_cast<uint64_t>(rate) * intervalMicros;
    if (((step + 999999) / 1000000) * frameBytes > maxPacket_) return false;
    fixedStep_ = step;
    fixedPhase_ = 0;
    fixedFrameBytes_ = frameBytes;
    return true;
}

bool UsbIsoRing::submitBatch(const uint8_t* payload, size_t size, const unsigned* lengths, unsigned count, bool terminal) {
    if (!active()) return false;
    if (inputSealed_) return fail(1, -EINVAL);
    if (!payload || !lengths || count == 0 || count > kMaxPacketsPerUrb ||
        size == 0 || size > kMaxUrbBytes) return frameBytes_ ? fail(1, -EINVAL) : false;
    size_t sum = 0;
    for (unsigned j=0; j<count; ++j) {
        if (lengths[j] == 0 || lengths[j] > maxPacket_ ||
            (frameBytes_ && lengths[j] % frameBytes_ != 0)) return frameBytes_ ? fail(1, -EINVAL) : false;
        sum += lengths[j];
    }
    if (sum != size) return frameBytes_ ? fail(1, -EINVAL) : false;
    uint64_t nextPhase = fixedPhase_;
    if (fixedStep_ != 0) {
        if (fixedSealed_) return fail(1, -EINVAL);
        for (unsigned j=0; j<count; ++j) {
            const uint64_t numerator = nextPhase + fixedStep_;
            const uint64_t expected = (numerator / 1000000) * fixedFrameBytes_;
            if (lengths[j] % fixedFrameBytes_ != 0 || lengths[j] > expected ||
                (lengths[j] != expected && !(terminal && j+1 == count))) return fail(1, -EINVAL);
            nextPhase = numerator % 1000000;
        }
    }
    if (!harvest()) return false;
    auto* implicit = allocation_->implicit.get();
    if (implicit) {
        if (implicit->sealed) return fail(7, -EINVAL);
        if (count > implicit->count) return false;
        for (unsigned j=0; j<count; ++j) {
            const unsigned expected = implicit->cadence[(implicit->head + j) % implicit->cadence.size()];
            if (lengths[j] % implicit->outFrameBytes || lengths[j] > expected ||
                (lengths[j] != expected && !(terminal && j+1 == count))) return fail(7, -EINVAL);
        }
    }
    Slot* freeSlot = nullptr;
    for (auto& slot : allocation_->slots) if (!slot.pending && !slot.reaped) { freeSlot = &slot; break; }
    if (!freeSlot) return false; // bounded backpressure, never allocate in playback.
    if (size > static_cast<uint64_t>(INT64_MAX) - submittedPcmBytes_ || nextOutSubmit_ == UINT64_MAX)
        return fail(1, -EOVERFLOW);
    std::memcpy(freeSlot->bytes.data(), payload, size);
    freeSlot->storage.fill(std::byte{0});
    freeSlot->urb()->type = USBDEVFS_URB_TYPE_ISO;
    freeSlot->urb()->endpoint = static_cast<unsigned char>(endpoint_);
    freeSlot->urb()->flags = USBDEVFS_URB_ISO_ASAP;
    freeSlot->urb()->buffer = freeSlot->bytes.data();
    freeSlot->urb()->buffer_length = static_cast<int>(size);
    freeSlot->urb()->number_of_packets = static_cast<int>(count);
    freeSlot->urb()->usercontext = freeSlot;
    freeSlot->submittedCount = count;
    for (unsigned j=0; j<count; ++j) {
        freeSlot->submittedLengths[j] = lengths[j];
        freeSlot->packet(j)->length = lengths[j];
    }
    freeSlot->submittedNs = monotonicNs();
    if (freeSlot->submittedNs <= 0) return fail(1, -EIO);
    if (sys_.control(fd_, USBDEVFS_SUBMITURB, freeSlot->urb()) < 0) {
        return fail(1, -sys_.lastError());
    }
    freeSlot->sequence = nextOutSubmit_++;
    freeSlot->pending = true;
    ++pending_;
    accepted_ += count;
    submittedPcmBytes_ += size;
    if (fixedStep_ != 0) { fixedPhase_ = nextPhase; fixedSealed_ = terminal; }
    if (implicit) {
        implicit->head = (implicit->head + count) % implicit->cadence.size();
        implicit->count -= count;
    }
    if (terminal) return sealInput();
    return true;
}

bool UsbIsoRing::clockSnapshot(std::array<int64_t,5>& out) {
    if (!harvest()) return false;
    const int64_t now = monotonicNs();
    if (now <= 0 || now < lastReapMonotonicNs_) return fail(2, -EIO);
    out = {static_cast<int64_t>(submittedPcmBytes_), static_cast<int64_t>(completedPcmBytes_),
        lastReapMonotonicNs_, static_cast<int64_t>(nextOutSubmit_ - nextOutCredit_), now};
    return true;
}

bool UsbIsoRing::terminalReceipt(std::array<int64_t,11>& out) const {
    if (!terminalReady_ || fd_ >= 0) return false;
    out = terminal_; return true;
}

bool UsbIsoRing::cleanupConfirmed() { return !gPoisonedUsbfs.load() && !gActiveUsbfs.load(); }

void UsbIsoRing::stop() {
    if (fd_ >= 0) {
        for (auto& slot : allocation_->slots) {
            if (slot.pending) (void) sys_.control(fd_, USBDEVFS_DISCARDURB, slot.urb());
        }
        auto& feedback = allocation_->feedback;
        if (feedback.pending) (void) sys_.control(fd_, USBDEVFS_DISCARDURB, feedback.urb());
        auto* implicit = allocation_->implicit.get();
        if (implicit) for (auto& capture : implicit->slots)
            if (capture.slot.pending) (void) sys_.control(fd_, USBDEVFS_DISCARDURB, capture.slot.urb());
        auto pendingAny = [&] { return pending_ != 0 || feedback.pending || (implicit && implicit->pending != 0); };
        // USBFS URB memory is owned by the kernel until its completion is reaped.
        // Closing our dup fd is NOT sufficient: Android owns another reference to
        // the same usbfs file description. Drain cancellation completions first.
        for (int attempt=0; pendingAny() && attempt<128; ++attempt) {
            void* completed = nullptr;
            const int rc = sys_.control(fd_, USBDEVFS_REAPURBNDELAY, &completed);
            if (rc < 0) {
                const int err = sys_.lastError();
                if (err == EAGAIN || err == EINTR) {
                    ::usleep(1000); // bounded ~128ms teardown, never on UI thread
                    continue;
                }
                break;
            }
            bool recognized=false;
            if (feedback.pending && static_cast<void*>(feedback.urb()) == completed) {
                feedback.pending = false;
                feedback.bytes.fill(0);
                recognized = true;
            }
            for (auto& slot : allocation_->slots) {
                if (slot.pending && static_cast<void*>(slot.urb()) == completed) {
                    uint64_t requested = 0; int32_t packetStatus = 0, packetActual = 0;
                    (void)recordOut(slot, requested, packetStatus, packetActual);
                    recognized=true;
                    break;
                }
            }
            if (implicit) for (auto& capture : implicit->slots) {
                if (capture.slot.pending && static_cast<void*>(capture.slot.urb()) == completed) {
                    capture.slot.pending = false;
                    --implicit->pending;
                    std::fill(capture.slot.bytes.begin(), capture.slot.bytes.end(), 0);
                    recognized = true; break;
                }
            }
            if (!recognized) break;
        }
        if (pendingAny()) {
            gPoisonedUsbfs.store(true);
            // Conservatively retain the memory once rather than allow kernel DMA
            // or an ioctl completion to refer to a freed userspace pointer.
            (void)allocation_.release();
        } else {
            // No worker thread in this ring: caller serializes harvest/stop.
            // Only return the claimed streaming interface to alt 0 after every URB is reaped.
            if (implicit) {
                usbdevfs_setinterface inZero{implicit->interfaceIn, 0};
                if (sys_.control(fd_, USBDEVFS_SETINTERFACE, &inZero) < 0 && sys_.lastError() != ENODEV)
                    gPoisonedUsbfs.store(true);
            }
            usbdevfs_setinterface zero{interfaceNumber_, 0};
            if (sys_.control(fd_, USBDEVFS_SETINTERFACE, &zero) < 0 && sys_.lastError() != ENODEV) {
                gPoisonedUsbfs.store(true); // Unconfirmed reset: no more USBFS this process.
            }
        }
        if (sys_.closeFd(fd_) < 0) gPoisonedUsbfs.store(true);
        // Partition all submitted OUT bytes; no clock credit is awarded in teardown.
        const uint64_t reaped = fullOutBytes_ + cancelledOutBytes_ + otherOutBytes_;
        const uint64_t packetClassified = packetOkBytes_ + packetErrorBytes_ + packetRemainderBytes_;
        if (reaped <= submittedPcmBytes_ && completedPcmBytes_ <= fullOutBytes_ &&
            packetClassified <= reaped && packetOkBytes_ >= fullOutBytes_ &&
            packetRemainderBytes_ >= cancelledOutBytes_) {
            terminal_ = {static_cast<int64_t>(submittedPcmBytes_), static_cast<int64_t>(fullOutBytes_),
                static_cast<int64_t>(cancelledOutBytes_), static_cast<int64_t>(otherOutBytes_),
                static_cast<int64_t>(submittedPcmBytes_ - reaped), static_cast<int64_t>(completedPcmBytes_),
                gPoisonedUsbfs.load() ? 0 : 1, static_cast<int64_t>(packetOkBytes_),
                static_cast<int64_t>(packetErrorBytes_), static_cast<int64_t>(packetRemainderBytes_),
                static_cast<int64_t>(submittedPcmBytes_ - packetClassified)};
            terminalReady_ = true;
        } else gPoisonedUsbfs.store(true);
        gActiveUsbfs.store(false);
    }
    allocation_.reset();
    fd_ = -1;
    pending_ = 0;
    endpoint_ = 0;
    maxPacket_ = 0;
    failed_ = false;
    feedbackEndpoint_ = 0;
    feedbackBytes_ = 0;
    feedbackWord_ = 0;
    feedbackSequence_ = 0;
}
}
