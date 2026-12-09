#pragma once
#include <cstdint>
#include <limits>
#include <memory>
#include <mutex>

namespace wave2 {
// Single process-wide JNI handle. USBFS already permits only one native reap
// owner. Keep the lock across the complete ring operation (including stop),
// and never expose a pointer value as a Java long. Tokens are never reused.
template<class Resource> class UsbfsHandleSlot final {
    std::mutex mutex_;
    std::unique_ptr<Resource> live_;
    int64_t last_ = 0;
public:
    class Locked final {
        UsbfsHandleSlot& slot_;
        std::unique_lock<std::mutex> guard_;
        friend class UsbfsHandleSlot;
        explicit Locked(UsbfsHandleSlot& slot): slot_(slot), guard_(slot.mutex_) {}
    public:
        Locked(const Locked&) = delete;
        Locked& operator=(const Locked&) = delete;
        bool available() const { return !slot_.live_ && slot_.last_ < std::numeric_limits<int64_t>::max(); }
        int64_t install(std::unique_ptr<Resource> resource) {
            if (!resource || !available()) return 0;
            slot_.live_ = std::move(resource);
            return ++slot_.last_;
        }
        Resource* get(int64_t token) const {
            return token > 0 && token == slot_.last_ ? slot_.live_.get() : nullptr;
        }
        bool close(int64_t token) {
            if (!get(token)) return false;
            slot_.live_.reset(); // destructor/URB drain under the same lock
            return true;
        }
    };
    Locked lock() { return Locked(*this); }
};
}
