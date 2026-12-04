#include "wave2_usbfs_handle_slot.h"
#include <atomic>
#include <cstdlib>
#include <future>
#include <chrono>
#include <iostream>
#include <thread>
using namespace std::chrono_literals;
static unsigned checks=0;
static void expect(bool condition,const char* label) {
    if(!condition) { std::cerr<<label<<'\n';std::abort(); } ++checks;
}
struct Resource { std::atomic<unsigned>& destroyed; explicit Resource(std::atomic<unsigned>& count):destroyed(count){} ~Resource(){++destroyed;} };
int main() {
    wave2::UsbfsHandleSlot<Resource> slot;
    std::atomic<unsigned> destroyed{0};int64_t last=0;
    for(unsigned i=0;i<256;++i) {
        auto locked=slot.lock();
        expect(locked.available()&&!locked.get(last),"empty slot");
        const auto token=locked.install(std::make_unique<Resource>(destroyed));
        expect(token>last&&locked.get(token),"unique positive token");
        expect(!locked.get(last)&&!locked.close(last)&&!locked.get(-1),"stale/invalid handle denied");
        expect(!locked.available(),"single live resource");
        expect(locked.close(token)&&!locked.close(token)&&destroyed==i+1,"exact close once");
        last=token;
    }
    int64_t live;
    {auto locked=slot.lock();live=locked.install(std::make_unique<Resource>(destroyed));}
    std::future<bool> closing;std::promise<void> attempted;
    {
        auto locked=slot.lock();
        closing=std::async(std::launch::async,[&]{attempted.set_value();auto guard=slot.lock();return guard.close(live);});
        attempted.get_future().wait();
        expect(closing.wait_for(30ms)==std::future_status::timeout,"close cannot destroy resource during locked call");
        expect(locked.get(live)&&destroyed==256,"live resource retained during native operation");
    }
    expect(closing.get()&&destroyed==257,"close after operation");
    {auto locked=slot.lock();expect(!locked.get(live)&&!locked.close(live),"late operation cannot access freed resource");}
    std::cout<<"MEGA_WAVE_USBFS_HANDLE_SLOT="<<checks<<'/'<<checks<<" PASS\n";
}
