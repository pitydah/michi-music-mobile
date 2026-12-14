#include "wave2_usbfs_ring.h"
#include <algorithm>
#include <cerrno>
#include <cstdlib>
#include <deque>
#include <iostream>
#include <string>
#include <vector>
#include <chrono>
#include <thread>

using wave2::UsbIsoRing;
struct FakeUsbFs : wave2::UsbFsSystem {
    int duplicateCalls=0, closed=0, discarded=0, submits=0, speed=3, altZero=0;
    int altError=EIO;
    int completionBudget=-1, inputFrames=6, shortInput=-1, denyAfter=-1;
    int malformedMetadata=0, packetMix=0;
    bool cancelledZero=false, cancelledPartial=false;
    bool cancelInputOnDiscard=false;
    int discardInputError=0, lastDiscardError=0;
    std::vector<usbdevfs_urb*> cancelledInput;
    bool flatInput=false;
    bool implicitMode=false, reorderIn=false, failInput=false;
    bool cannotDup=false, denySubmit=false, failReap=false, complete=false,
         badCompletion=false, badLastPacket=false, unknownCompletion=false, invalidFeedbackLength=false, failAlt=false;
    std::vector<char> teardown;
    std::deque<usbdevfs_urb*> waiting;
    int duplicate(int fd) override { ++duplicateCalls; return !cannotDup && fd>=0 ? 99 : -1; }
    int control(int fd, unsigned long request, void* arg) override {
        if (fd != 99 && request != USBDEVFS_GET_SPEED) std::abort();
        if (request == USBDEVFS_GET_SPEED) return speed;
        if (request == USBDEVFS_SUBMITURB) {
            if (denySubmit || (denyAfter>=0 && submits>=denyAfter)) return -1;
            auto* urb = static_cast<usbdevfs_urb*>(arg);
            if (urb->type != USBDEVFS_URB_TYPE_ISO ||
                (urb->endpoint != 1 && urb->endpoint != 0x81 && !(implicitMode && urb->endpoint == 0x82)) ||
                (urb->endpoint == 0x81 && urb->iso_frame_desc[0].length != 4) ||
                urb->number_of_packets < 1 || urb->number_of_packets > 8 ||
                (urb->endpoint == 0x81 && urb->number_of_packets != 1) ||
                urb->flags != USBDEVFS_URB_ISO_ASAP) std::abort();
            unsigned sum=0;
            for (int i=0;i<urb->number_of_packets;++i) {
                if (!urb->iso_frame_desc[i].length) std::abort();
                sum += urb->iso_frame_desc[i].length;
            }
            if (sum != static_cast<unsigned>(urb->buffer_length)) std::abort();
            waiting.push_back(urb);
            ++submits;
            return 0;
        }
        if (request == USBDEVFS_REAPURBNDELAY) {
            lastDiscardError=0;
            if (failReap) return -1;
            if (!complete || waiting.empty() || completionBudget == 0) return -1;
            if (completionBudget > 0) --completionBudget;
            if (reorderIn && waiting.size() >= 2) std::swap(waiting[0],waiting[1]);
            auto* urb = waiting.front(); waiting.pop_front();
            if (badCompletion) urb->iso_frame_desc[0].status=static_cast<unsigned>(-EPIPE);
            else {
                for (int i=0;i<urb->number_of_packets;++i)
                    urb->iso_frame_desc[i].actual_length=urb->iso_frame_desc[i].length;
                urb->actual_length=urb->buffer_length;
                if (badLastPacket) urb->iso_frame_desc[urb->number_of_packets-1].status=static_cast<unsigned>(-EILSEQ);
            }
            if (cancelledZero || cancelledPartial) {
                urb->status = -ECONNRESET; urb->actual_length = 0;
                for (int i=0;i<urb->number_of_packets;++i) {
                    auto& d = urb->iso_frame_desc[i]; d.status = static_cast<unsigned>(-ECONNRESET);
                    d.actual_length = cancelledPartial && i == 0 ? d.length / 2 : 0;
                    urb->actual_length += static_cast<int>(d.actual_length);
                }
            }
            teardown.push_back('R');
            if (urb->endpoint == 0x81) {
                // 16.16 feedback: 48kHz / 8000 microframes = 6 samples/uframe.
                auto* ptr = static_cast<uint8_t*>(urb->buffer);
                ptr[0]=0; ptr[1]=0; ptr[2]=6; ptr[3]=0;
                if (invalidFeedbackLength) urb->iso_frame_desc[0].actual_length=3;
            }
            if (urb->endpoint == 0x82) {
                urb->actual_length=0;
                for (int i=0;i<urb->number_of_packets;++i) {
                    auto& d=urb->iso_frame_desc[i];
                    d.actual_length=static_cast<unsigned>((flatInput || i%2==0?inputFrames:inputFrames-1)*4);
                    if (i==urb->number_of_packets-1 && shortInput>=0) d.actual_length=static_cast<unsigned>(shortInput);
                    if (i==urb->number_of_packets-1 && failInput) d.status=static_cast<unsigned>(-EILSEQ);
                    urb->actual_length+=static_cast<int>(d.actual_length);
                }
                std::fill_n(static_cast<uint8_t*>(urb->buffer),urb->buffer_length,0x55);
            }
            auto canceled = std::find(cancelledInput.begin(),cancelledInput.end(),urb);
            if (canceled != cancelledInput.end()) {
                cancelledInput.erase(canceled); urb->status=-ECONNRESET; urb->actual_length=0;
                for(int i=0;i<urb->number_of_packets;++i) {
                    auto& d=urb->iso_frame_desc[i];d.status=static_cast<unsigned>(-ECONNRESET);d.actual_length=0;
                }
            }
            // Mixed packet status/length in one OUT URB, independently of URB status.
            if (packetMix && urb->endpoint == 1 && urb->number_of_packets == 3) {
                auto* d = urb->iso_frame_desc;
                d[0].actual_length=d[0].length;
                d[1].status=static_cast<unsigned>(-EILSEQ);
                d[1].actual_length=5;
                d[2].actual_length=7;
                urb->error_count=1;
                urb->actual_length=static_cast<int>(d[0].actual_length+5+7);
                if (packetMix==2) { d[2].actual_length=d[2].length+1; urb->actual_length=static_cast<int>(d[0].actual_length+5+d[2].actual_length); }
                if (packetMix==3) ++urb->actual_length;
                if (packetMix==4) d[1].status=1;
                if (packetMix==5) urb->error_count=4;
            }
            // Corrupt only after the fake driver has populated the real completion.
            switch (malformedMetadata) {
                case 1: urb->number_of_packets=0; break;
                case 2: urb->iso_frame_desc[0].length+=1; break;
                case 3: urb->endpoint=0x8f; break;
                case 4: urb->buffer=nullptr; break;
                case 5: urb->buffer_length+=1; break;
                case 6: urb->type=static_cast<unsigned char>(USBDEVFS_URB_TYPE_ISO + 1); break;
                default: break;
            }
            *static_cast<void**>(arg) = unknownCompletion ? reinterpret_cast<void*>(0x12) : urb;
            return 0;
        }
        if (request == USBDEVFS_DISCARDURB) {
            ++discarded; teardown.push_back('D'); lastDiscardError=0;
            auto* u=static_cast<usbdevfs_urb*>(arg);
            if ((u->endpoint & 0x80) != 0) {
                if(discardInputError){lastDiscardError=discardInputError;return -1;}
                if(cancelInputOnDiscard && std::find(cancelledInput.begin(),cancelledInput.end(),u)==cancelledInput.end())cancelledInput.push_back(u);
            }
            return 0;
        }
        if (request == USBDEVFS_SETINTERFACE) {
            auto* alt = static_cast<usbdevfs_setinterface*>(arg);
            if ((alt->interface != 2 && !(implicitMode && alt->interface == 3)) || alt->altsetting != 0 || !waiting.empty()) std::abort();
            ++altZero; teardown.push_back('A'); return failAlt ? -1 : 0;
        }
        std::abort();
    }
    int closeFd(int fd) override { if(fd!=99) std::abort(); ++closed; teardown.push_back('C'); waiting.clear(); return 0; }
    int lastError() const override { return lastDiscardError ? lastDiscardError : (failAlt ? altError : (failReap ? EIO : EAGAIN)); }
};

int main(int argc, char** argv) {
    int checked=0;
    auto expect=[&](bool ok,const char* name) {if(!ok){std::cerr<<"FAILED "<<name<<'\n'; std::exit(1);}++checked;};
    if (argc > 1 && std::string(argv[1]) == "terminal") {
        using Receipt = std::array<int64_t,11>;
        std::vector<uint8_t> pcm(256,7);
        for (int scenario=0;scenario<10;++scenario) {
            FakeUsbFs fs; UsbIsoRing r(fs); Receipt receipt{};
            expect(r.open(41,1,256,2) && r.configureFrameBytes(4),"terminal open");
            expect(!r.terminalReceipt(receipt),"not terminal while live");
            expect(r.submit(pcm.data(),64) && r.submit(pcm.data(),128),"terminal submissions");
            fs.complete=true; Receipt expected{192,192,0,0,0,0,1,192,0,0,0};
            switch (scenario) {
                case 0: break;
                case 1: fs.cancelledZero=true; expected={192,0,192,0,0,0,1,0,0,192,0}; break;
                case 2: fs.cancelledPartial=true; expected={192,0,0,192,0,0,1,0,96,96,0}; break;
                case 3: fs.malformedMetadata=2; expected={192,0,0,192,0,0,1,0,0,0,192}; break;
                case 4: fs.completionBudget=1; expect(r.harvest(),"poll one"); fs.completionBudget=-1; fs.cancelledZero=true; expected={192,64,128,0,0,64,1,64,0,128,0}; break;
                case 5: fs.reorderIn=true; fs.completionBudget=1; expect(r.harvest() && r.completedPcmBytes()==0,"hole before close"); fs.completionBudget=-1; fs.cancelledZero=true; expected={192,128,64,0,0,0,1,128,0,64,0}; break;
                case 6: fs.badCompletion=true; expect(!r.harvest(),"failed completion before stop"); expected={192,0,0,192,0,0,1,0,0,192,0}; break;
                case 7: expect(r.harvest(),"all before stop"); expected[5]=192; break;
                case 8: fs.malformedMetadata=4; expected={192,0,0,192,0,0,1,0,0,0,192}; break;
                case 9: fs.completionBudget=1; expected={192,64,0,0,128,0,0,64,0,0,128}; break;
            }
            r.stop(); expect(r.terminalReceipt(receipt) && receipt==expected,"terminal exact partition");
            r.stop(); Receipt again{}; expect(r.terminalReceipt(again) && again==receipt,"idempotent receipt");
            if (scenario!=9) {
                expect(r.open(41,1,256,2) && !r.terminalReceipt(again),"new lease clears receipt");
                r.stop(); expect(r.terminalReceipt(again) && again==Receipt{0,0,0,0,0,0,1,0,0,0,0},"empty lease receipt");
            } else expect(!UsbIsoRing::cleanupConfirmed(),"unreaped retains quarantine");
        }
        std::cout << "MEGA_WAVE_USBFS_TERMINAL=" << checked << "/" << checked << " PASS\n"; return 0;
    }
    if (argc > 1 && std::string(argv[1]) == "packet-ledger") {
        using Receipt = std::array<int64_t,11>;
        const unsigned lengths[3]{24,32,40}; std::vector<uint8_t> pcm(96,7);
        for (int mode=1; mode<=5; ++mode) for (bool harvestFirst : {false,true}) {
            FakeUsbFs fs; UsbIsoRing r(fs); Receipt receipt{};
            expect(r.open(41,1,256,2) && r.configureFrameBytes(4),"packet open");
            expect(r.submitBatch(pcm.data(),pcm.size(),lengths,3),"packet batch");
            fs.packetMix=mode; fs.complete=true;
            if (harvestFirst) expect(!r.harvest() && r.completedPcmBytes()==0,"mixed never grants contiguous credit");
            r.stop();
            Receipt expected{96,0,0,96,0,0,1,0,0,0,96};
            if (mode==1) expected={96,0,0,96,0,0,1,31,5,60,0};
            expect(r.terminalReceipt(receipt) && receipt==expected,"packet partition exact");
            r.stop(); Receipt again{};
            expect(r.terminalReceipt(again) && again==receipt,"no double count");
        }
        std::cout << "MEGA_WAVE_USBFS_PACKET_LEDGER=" << checked << "/" << checked << " PASS\n"; return 0;
    }
    if (argc > 1 && std::string(argv[1]) == "implicit") {
        FakeUsbFs fs; fs.implicitMode=true; UsbIsoRing r(fs);
        std::vector<uint8_t> pcm(256,0x3c); unsigned lengths[8]{};
        expect(r.open(41,1,256,2),"implicit open");
        expect(!r.armImplicit(2,0x82,32,8,4,4,44100,125),"same interface rejected");
        expect(!r.armImplicit(3,0x02,32,8,4,4,44100,125),"OUT direction rejected");
        expect(!r.armImplicit(3,0x82,16,8,4,4,44100,125),"capture capacity rejected");
        expect(r.armImplicit(3,0x82,32,8,4,4,44100,125),"arm 16 IN URBs");
        expect(fs.waiting.size()==16 && fs.submits==16 && r.pending()==0,"IN does not count as OUT");
        expect(!r.armFeedback(0x81,4) && !r.configureFixedRate(44100,125,4),"modes mutually exclusive");
        expect(r.implicitPreview(lengths,8)==0,"no nominal substitution before first reap");
        fs.complete=true; fs.completionBudget=1;
        expect(r.implicitPreview(lengths,8)==8,"cadence from one IN completion");
        for(unsigned j=0;j<8;++j) expect(lengths[j]==(j%2==0?24U:20U),"per-packet count");
        unsigned retry[8]{};
        expect(r.implicitPreview(retry,8)==8 && std::equal(lengths,lengths+8,retry),"preview nonconsuming");
        expect(r.completedPcmBytes()==0 && r.acceptedPackets()==0,"IN never credits PCM OUT");
        expect(r.submitBatch(pcm.data(),176,lengths,8),"exact cadence accepted");
        expect(r.implicitPreview(retry,8)==0 && r.pending()==1 && r.acceptedPackets()==8,"consume only successful OUT");
        // Fill OUT ring without reaping OUT: capture completions first, keep them ordered.
        for(unsigned i=1;i<16;++i) {
            auto it=std::find_if(fs.waiting.begin(),fs.waiting.end(),[](auto* u){return u->endpoint==0x82;});
            if(it==fs.waiting.end()) std::abort();
            std::rotate(fs.waiting.begin(),it,it+1); fs.completionBudget=1;
            if(r.implicitPreview(lengths,8)!=8 || !r.submitBatch(pcm.data(),176,lengths,8)) std::abort();
        }
        expect(r.pending()==16,"OUT 16 slots while IN remains armed");
        auto it=std::find_if(fs.waiting.begin(),fs.waiting.end(),[](auto* u){return u->endpoint==0x82;});
        std::rotate(fs.waiting.begin(),it,it+1); fs.completionBudget=1;
        expect(r.implicitPreview(lengths,8)==8,"next cadence while OUT full");
        expect(!r.submitBatch(pcm.data(),176,lengths,8) && r.active(),"backpressure without consuming cadence");
        expect(r.implicitPreview(retry,8)==8 && std::equal(lengths,lengths+8,retry),"same cadence after ring full");
        auto out=std::find_if(fs.waiting.begin(),fs.waiting.end(),[](auto* u){return u->endpoint==1;});
        std::rotate(fs.waiting.begin(),out,out+1); fs.completionBudget=1;
        expect(r.submitBatch(pcm.data(),176,lengths,8),"retry after OUT reap");
        expect(r.completedPcmBytes()==176,"only actual OUT credits bytes");
        fs.completionBudget=-1; r.stop();
        expect(fs.waiting.empty() && fs.altZero==2 && fs.closed==1 && UsbIsoRing::cleanupConfirmed(),"dual drain alt0 close");
        // Wrong cadence must fail before ioctl, not silently replace IN cadence.
        fs.complete=false; expect(r.open(41,1,256,2)&&r.armImplicit(3,0x82,32,8,4,4,44100,125),"mismatch fixture");
        fs.complete=true; fs.completionBudget=1;
        expect(r.implicitPreview(lengths,8)==8,"mismatch ready");
        lengths[0]=20;
        expect(!r.submitBatch(pcm.data(),172,lengths,8) && !r.active() && r.fault()[0]==7,"wrong cadence rejected terminal");
        fs.completionBudget=-1; r.stop(); expect(UsbIsoRing::cleanupConfirmed(),"mismatch cleaned");
        // Malformed IN, reordered IN, overflow; none may advance OUT.
        for(int scenario=0;scenario<3;++scenario) {
            fs.complete=false; fs.completionBudget=-1;
            expect(r.open(41,1,256,2)&&r.armImplicit(3,0x82,32,8,4,4,44100,125),"bad IN fixture");
            fs.complete=true;
            fs.shortInput=scenario==0?3:-1; fs.reorderIn=scenario==1;
            if(scenario!=2) expect(r.implicitPreview(lengths,8)==-1 && !r.active(),"malformed/reordered IN terminal");
            else { expect(r.implicitPreview(lengths,8)==8,"queue bounded initial");
                   expect(r.implicitPreview(lengths,8)==-1 && !r.active() && r.fault()[1]==-ENOBUFS,"cadence overflow terminal"); }
            expect(r.completedPcmBytes()==0,"bad input no PCM credit");
            fs.shortInput=-1;fs.reorderIn=false;r.stop();expect(UsbIsoRing::cleanupConfirmed(),"bad input cleaned");
        }
        fs.complete=false; expect(r.open(41,1,256,2)&&r.armImplicit(3,0x82,32,8,4,4,44100,125),"terminal fixture");
        fs.complete=true; fs.completionBudget=1;
        expect(r.implicitPreview(lengths,8)==8,"terminal ready");
        unsigned tail=4;
        expect(r.submitBatch(pcm.data(),tail,&tail,1,true),"terminal aligned short");
        fs.completionBudget=-1;
        expect(r.harvest() && r.completedPcmBytes()==4,"sealed IN drains without rearming");
        r.stop();expect(UsbIsoRing::cleanupConfirmed(),"sealed dual close");
        fs.complete=false; fs.completionBudget=-1; fs.flatInput=true; fs.inputFrames=5;
        expect(r.open(41,1,256,2)&&r.armImplicit(3,0x82,32,8,4,4,44100,125),"rate sanity fixture");
        fs.complete=true; fs.completionBudget=8;
        expect(r.implicitPreview(lengths,8)==-1 && r.fault()[1]==-ERANGE,"sustained wrong cadence rejected even if each packet is legal");
        fs.completionBudget=-1; fs.flatInput=false;fs.inputFrames=6;r.stop();expect(UsbIsoRing::cleanupConfirmed(),"rate fault cleanup");
        fs.complete=false; fs.denyAfter=fs.submits+4;
        expect(r.open(41,1,256,2)&&!r.armImplicit(3,0x82,32,8,4,4,44100,125)&&!r.active(),"partial IN arm failure terminal");
        expect(fs.waiting.size()==4,"only accepted input buffers owned by kernel");
        fs.denyAfter=-1;fs.complete=true;r.stop();expect(fs.waiting.empty()&&UsbIsoRing::cleanupConfirmed(),"partial arm drained safely");
        fs.complete=false;expect(r.open(41,1,256,2)&&r.armImplicit(3,0x82,32,8,4,4,44100,125),"startup deadline fixture");
        std::this_thread::sleep_for(std::chrono::milliseconds(510));
        expect(r.implicitPreview(lengths,8)==-1 && r.fault()[1]==-ETIMEDOUT,"no fresh first reap terminal deadline");
        fs.complete=true;r.stop();expect(UsbIsoRing::cleanupConfirmed(),"timeout cleanup");
        fs.complete=false;expect(r.open(41,1,256,2)&&r.armImplicit(3,0x82,32,8,4,4,44100,125),"seal empty fixture");
        expect(r.sealImplicitInput(),"exact-length EOS without terminal batch seals IN");
        fs.complete=true;const int oldSubmits=fs.submits;expect(r.harvest()&&fs.submits==oldSubmits,"seal does not rearm IN");
        r.stop();expect(UsbIsoRing::cleanupConfirmed(),"seal cleanup");
        std::cout << "MEGA_WAVE_USBFS_IMPLICIT=" << checked << "/" << checked << " PASS\n"; return 0;
    }
    if (argc > 1 && std::string(argv[1]) == "sealed-feedback") {
        for (bool implicit : {false,true}) for(int mode=0;mode<5;++mode) {
            FakeUsbFs fs;fs.implicitMode=implicit;fs.cancelInputOnDiscard=mode==0||mode==1;
            UsbIsoRing ring(fs);std::vector<uint8_t> pcm(128,0x33);unsigned lengths[8]{};
            expect(ring.open(41,1,256,2)&&ring.configureFrameBytes(4),"sealed feedback open");
            expect(implicit?ring.armImplicit(3,0x82,32,8,4,4,44100,125):ring.armFeedback(0x81,4),"input armed");
            if(implicit){fs.complete=true;fs.completionBudget=1;expect(ring.implicitPreview(lengths,8)==8,"cadence ready");}
            fs.complete=false;fs.completionBudget=-1;
            if(mode==2)fs.discardInputError=EINVAL; // normal completion wins unlink race
            if(mode==4)fs.discardInputError=ENODEV; // actual bus failure is terminal
            unsigned tail=4;
            bool sealed=ring.submitBatch(pcm.data(),tail,&tail,1,true);
            expect(sealed==(mode!=4),"terminal short OUT and feedback retirement");
            expect(fs.discarded==(mode==4?1:(implicit?16:1)),"cancel only input URBs");
            if(sealed) {
                int retired=fs.discarded;expect(ring.sealInput()&&fs.discarded==retired,"idempotent seal");
                fs.complete=true;
                fs.reorderIn=implicit&&mode==1; // cancelled IN order no longer defines cadence
                if(mode==3)fs.malformedMetadata=3;
                bool harvested=ring.harvest();
                expect(harvested==(mode!=3),"retired completion validation");
                expect(ring.completedPcmBytes()==(mode==3?0u:4u),"only OUT contributes prefix");
            } else expect(!ring.active()&&ring.completedPcmBytes()==0,"disconnect cannot certify PCM");
            fs.discardInputError=0;fs.malformedMetadata=0;fs.complete=true;fs.reorderIn=false;ring.stop();
            expect(fs.waiting.empty()&&UsbIsoRing::cleanupConfirmed(),"all IN and OUT ownership returned before close");
        }
        { FakeUsbFs fs;fs.implicitMode=true;UsbIsoRing ring(fs);
          expect(ring.open(41,1,256,2)&&ring.configureFrameBytes(4)&&ring.armImplicit(3,0x82,32,8,4,4,44100,125),"sealed missing IN fixture");
          expect(ring.sealInput(),"request cancellation");fs.complete=false;
          std::this_thread::sleep_for(std::chrono::milliseconds(510));
          expect(!ring.harvest()&&ring.fault()[1]==-ETIMEDOUT&&ring.completedPcmBytes()==0,"retirement watchdog never certifies PCM");
          fs.complete=true;ring.stop();expect(fs.waiting.empty()&&UsbIsoRing::cleanupConfirmed(),"watchdog retains ownership until close"); }
        std::cout << "MEGA_WAVE_USBFS_SEALED_FEEDBACK=" << checked << "/" << checked << " PASS\n";return 0;
    }
    if (argc > 1 && std::string(argv[1]) == "lifecycle") {
        for(int kind=1;kind<=6;++kind) {
            FakeUsbFs fs; UsbIsoRing r(fs);
            expect(r.open(41,1,256,2)&&r.armFeedback(0x81,4),"feedback lifecycle arm");
            fs.complete=true;fs.malformedMetadata=kind;
            expect(r.feedbackSnapshot()==0&&!r.active()&&r.fault()[0]==4,"malformed feedback metadata terminal");
            r.stop();expect(UsbIsoRing::cleanupConfirmed(),"returned feedback ownership reclaimed");
        }
        for(int kind=1;kind<=6;++kind) {
            FakeUsbFs fs; UsbIsoRing r(fs); std::vector<uint8_t> pcm(64,7);
            expect(r.open(41,1,256,2)&&r.configureFrameBytes(4)&&r.submit(pcm.data(),pcm.size()),"OUT lifecycle arm");
            fs.complete=true;fs.malformedMetadata=kind;
            expect(!r.harvest()&&!r.active()&&r.completedPcmBytes()==0,"malformed OUT metadata no credit");
            r.stop();expect(UsbIsoRing::cleanupConfirmed(),"returned OUT ownership reclaimed");
        }
        { FakeUsbFs fs; UsbIsoRing r(fs);
          expect(r.open(41,1,256,2)&&r.armFeedback(0x81,4),"feedback watchdog arm");
          std::this_thread::sleep_for(std::chrono::milliseconds(510));
          expect(!r.harvest()&&r.fault()[0]==4&&r.fault()[1]==-ETIMEDOUT,"feedback watchdog without OUT");
          fs.complete=true;r.stop();expect(UsbIsoRing::cleanupConfirmed(),"feedback watchdog clean recovery"); }
        std::cout << "MEGA_WAVE_USBFS_LIFECYCLE=" << checked << "/" << checked << " PASS\n"; return 0;
    }
    if (argc > 1 && std::string(argv[1]) == "multi") {
        FakeUsbFs fs; UsbIsoRing r(fs);
        expect(r.open(41,1,3072,2),"multi open");
        expect(r.configureFixedRate(44100,125,4),"native rational 44.1k arm");
        expect(!r.armFeedback(0x81,4),"fixed cannot arm feedback");
        expect(!r.configureFixedRate(48000,125,4),"cannot change rate in lease");
        std::vector<uint8_t> pcm(24576,0x5a);
        unsigned lengths[8]{};
        uint64_t frames=0, intervals=0;
        auto plan=[&](){ unsigned total=0; for(unsigned j=0;j<8;++j){
            const uint64_t a=(intervals+j)*44100/8000, b=(intervals+j+1)*44100/8000;
            lengths[j]=static_cast<unsigned>((b-a)*4); total+=lengths[j]; } return total; };
        for(unsigned i=0;i<16;++i){ unsigned total=plan();
            expect(r.submitBatch(pcm.data(),total,lengths,8),"fixed batch submit");
            expect(fs.waiting.back()->number_of_packets==8,"eight actual ISO descriptors");
            expect(std::equal(pcm.begin(),pcm.begin()+total,static_cast<uint8_t*>(fs.waiting.back()->buffer)),"PCM bytes unchanged");
            intervals+=8; frames+=total/4;
        }
        const auto total=plan();
        expect(!r.submitBatch(pcm.data(),total,lengths,8) && r.active(),"full ring no phase mutation");
        expect(r.pending()==16 && r.acceptedPackets()==128 && r.completedPcmBytes()==0,"16 URBs, 128 intervals, no false reap");
        fs.complete=true;
        expect(r.submitBatch(pcm.data(),total,lengths,8),"retry same phase after reap");
        frames+=total/4; intervals+=8;
        expect(r.harvest() && r.completedPcmBytes()==frames*4 && r.completedPackets()==intervals,"batch accounting exact");
        // 1 second exact accumulated 44.1k, not a rounded per-packet rate.
        while(intervals<8000){unsigned n=plan(); if(!r.submitBatch(pcm.data(),n,lengths,8)) std::abort(); intervals+=8; frames+=n/4;}
        expect(frames==44100 && r.harvest() && r.completedPcmBytes()==176400,"zero arithmetic drift over 8000 intervals");
        unsigned tail=4;
        expect(r.submitBatch(pcm.data(),tail,&tail,1,true) && r.harvest(),"aligned terminal short interval");
        expect(!r.submitBatch(pcm.data(),tail,&tail,1,true) && !r.active(),"terminal sticky");
        r.stop(); expect(UsbIsoRing::cleanupConfirmed(),"multi cleanup confirmed");
        fs.complete=false;
        expect(r.open(41,1,256,2),"new multi fault lease");
        unsigned bad[3]={20,24,20};
        expect(!r.submitBatch(pcm.data(),65,bad,3),"sum mismatch rejected");
        expect(r.submitBatch(pcm.data(),64,bad,3),"valid variable length batch");
        fs.complete=true; fs.badLastPacket=true;
        expect(!r.harvest() && r.completedPcmBytes()==0 && r.fault()[3]==-EILSEQ,"last descriptor failure credits no bytes");
        r.stop(); expect(UsbIsoRing::cleanupConfirmed(),"fault with reaped ownership releases");
        fs.badLastPacket=false;
        expect(r.open(41,1,256,2) && r.configureFixedRate(48000,125,4),"fixed mismatch fixture");
        expect(!r.submitBatch(pcm.data(),64,bad,3) && !r.active() && r.fault()[1]==-EINVAL,"fixed length mismatch terminal before ioctl");
        r.stop(); expect(UsbIsoRing::cleanupConfirmed(),"mismatch releases");
        std::cout << "MEGA_WAVE_USBFS_MULTI=" << checked << "/" << checked << " PASS\n"; return 0;
    }
    if (argc > 1 && std::string(argv[1]) == "host-paced") {
        // USB10: SYNC/ADAPTIVE host pacing is validated by the native ring's own
        // integer phase, not by a JVM floating-rate approximation.
        std::vector<uint8_t> pcm(8*3072,0x42);
        { FakeUsbFs fs; UsbIsoRing r(fs);
          expect(r.open(41,1,3072,2) && r.configureFixedRate(48000,125,4),"host-paced 48k arm");
          unsigned rounded[2]{20,24}; // 44 bytes: a rounded 48k interval, not the exact 48-byte step
          expect(!r.submitBatch(pcm.data(),44,rounded,2) && !r.active() && r.fault()[1]==-EINVAL,
              "rounded JVM cadence rejected by native phase");
          r.stop(); expect(UsbIsoRing::cleanupConfirmed(),"rejected pacing releases ownership"); }
        { FakeUsbFs fs; UsbIsoRing r(fs);
          expect(r.open(41,1,3072,2) && r.configureFixedRate(48000,125,4),"exact host-paced arm");
          unsigned lengths[8]{};
          uint64_t frames=0, intervals=0;
          auto plan=[&](){ for(unsigned j=0;j<8;++j){
              const uint64_t a=(intervals+j)*48000/8000, b=(intervals+j+1)*48000/8000;
              lengths[j]=static_cast<unsigned>((b-a)*4); } return 8u*6u*4u; };
          for(unsigned i=0;i<16;++i){ unsigned total=plan();
              expect(r.submitBatch(pcm.data(),total,lengths,8),"exact interval batch");
              intervals+=8; frames+=total/4; }
          expect(frames==768 && r.pending()==16,"host-paced 16 URBs");
          fs.complete=true;
          expect(r.harvest() && r.completedPcmBytes()==frames*4,"host-paced exact completion");
          while(intervals<8000){unsigned total=plan();
              expect(r.submitBatch(pcm.data(),total,lengths,8),"exact one-second batch");
              intervals+=8; frames+=total/4;}
          expect(frames==48000 && r.harvest() && r.completedPcmBytes()==frames*4,
              "zero drift 48000 frames over 8000 host intervals");
          r.stop(); expect(UsbIsoRing::cleanupConfirmed(),"host-paced cleanup"); }
        std::cout << "MEGA_WAVE_USBFS_HOST_PACED=" << checked << "/" << checked << " PASS\n"; return 0;
    }
    if (argc > 1 && std::string(argv[1]) == "clean-detach") {
        FakeUsbFs detached; UsbIsoRing first(detached), second(detached);
        expect(first.open(41,1,256,2),"open before clean detach");
        std::vector<uint8_t> data(128, 7);
        expect(first.submit(data.data(),data.size()),"outstanding PCM before clean detach");
        detached.complete=true; detached.failAlt=true; detached.altError=ENODEV; first.stop();
        expect(detached.discarded==1 && detached.waiting.empty(),"pending PCM reaped before ENODEV reset");
        expect(UsbIsoRing::cleanupConfirmed(),"ENODEV after clean drain not poison");
        detached.failAlt=false;
        expect(second.open(41,1,256,2),"next lab open allowed"); second.stop();
        std::cout << "MEGA_WAVE_USBFS_CLEAN_DETACH=" << checked << "/" << checked << " PASS\n"; return 0;
    }
    if (argc > 1) {
        FakeUsbFs failed; UsbIsoRing first(failed), second(failed);
        expect(first.open(41,1,256,2),"open before reset failure");
        failed.failAlt=true; first.stop();
        expect(failed.altZero==1 && failed.closed==1,"failed alt0 still closes descriptor");
        expect(!UsbIsoRing::cleanupConfirmed(),"failed alt0 cleanup status is false");
        expect(!second.open(41,1,256,2),"failed reset poisons process");
        std::cout << "MEGA_WAVE_USBFS_ALT0_FAILURE=" << checked << "/" << checked << " PASS\n"; return 0;
    }
    FakeUsbFs sys;
    expect(UsbIsoRing::getSpeed(-1,sys)==0,"invalid speed fd");
    expect(UsbIsoRing::getSpeed(99,sys)==3,"speed returned by USBFS");
    sys.speed=1;
    expect(UsbIsoRing::getSpeed(99,sys)==0,"low speed rejected");
    sys.speed=9;
    expect(UsbIsoRing::getSpeed(99,sys)==0,"unknown speed rejected");
    sys.speed=3;
    UsbIsoRing ring(sys);
    expect(!ring.open(-1,1,256,2),"negative file descriptor");
    expect(!ring.open(41,0,256,2),"control EP disallowed");
    expect(!ring.open(41,0x81,256,2),"IN endpoint disallowed");
    expect(!ring.open(41,1,0,2),"zero packet cap");
    expect(!ring.open(41,1,4000,2),"outsize packet cap");
    sys.cannotDup=true;
    expect(!ring.open(41,1,256,2),"duplicate fd denied");
    sys.cannotDup=false;
    expect(ring.open(41,1,256,2),"open duplicates claimed fd");
    FakeUsbFs competing; UsbIsoRing other(competing);
    expect(!other.open(41,1,256,2) && competing.duplicateCalls==0,"single native owner across rings");
    expect(!ring.open(41,1,256,2) && ring.active(),"active open cannot replace lease");
    expect(sys.duplicateCalls==2,"duplicate only on valid params");
    std::vector<uint8_t> pcm(1024,0x33);
    expect(!ring.submit(nullptr,32),"null PCM rejected");
    expect(!ring.submit(pcm.data(),0),"zero PCM rejected");
    expect(!ring.submit(pcm.data(),257),"packet cap bounded");
    for(int i=0;i<16;i++) expect(ring.submit(pcm.data(),128),"fills bounded ring");
    expect(ring.pending()==16,"16 URBs in flight");
    expect(ring.acceptedPackets()==16,"accepted records submit not DAC");
    expect(ring.completedPcmBytes()==0,"pending URBs are not completed PCM");
    std::array<int64_t,5> clock{};
    expect(ring.clockSnapshot(clock) && clock[0]==2048 && clock[1]==0 && clock[2]==0 && clock[3]==16 && clock[4]>0,
        "atomic host receipt never credits submitted-only PCM");
    const auto prior = clock[4];
    expect(!ring.submit(pcm.data(),128),"bounded backpressure");
    expect(ring.pending()==16,"backpressure does not mutate pending");
    sys.complete=true;
    expect(ring.harvest(),"reap known successes");
    expect(ring.pending()==0,"reap releases slots");
    expect(ring.completedPackets()==16,"all packet receipts verified");
    expect(ring.completedPcmBytes()==2048,"16 x 128 actual OUT bytes completed");
    expect(ring.clockSnapshot(clock) && clock[0]==2048 && clock[1]==2048 && clock[2]>=prior && clock[3]==0 && clock[4]>=clock[2],
        "clock timestamp from actual valid harvest");
    const auto reap = clock[2];
    expect(ring.clockSnapshot(clock) && clock[2]==reap,"idle observation does not fake a fresh reap");
    expect(ring.submit(pcm.data(),128),"new packet after completion");
    expect(ring.pending()==1,"new packet pending");
    sys.teardown.clear(); ring.stop();
    expect(sys.teardown==std::vector<char>({'D','R','A','C'}),"discard drain alt0 close order");
    expect(sys.altZero==1,"alt0 on exact claimed interface");
    expect(UsbIsoRing::cleanupConfirmed(),"clean stop confirms teardown");
    expect(sys.discarded==1,"discard pending on stop");
    expect(sys.closed==1,"close duplicated fd");
    expect(!ring.active(),"session inactive after stop");
    expect(!ring.submit(pcm.data(),64),"submit after stop denied");
    expect(ring.open(41,1,256,2),"reopen after teardown");
    expect(ring.completedPcmBytes()==0,"new session resets completed PCM receipt");
    expect(ring.clockSnapshot(clock) && clock[0]==0 && clock[1]==0 && clock[2]==0 && clock[3]==0,"new ring resets receipt");
    sys.complete=false;
    sys.denySubmit=true;
    expect(!ring.submit(pcm.data(),64),"submit failure propagated");
    expect(!ring.active(),"kernel submission error invalidates session");
    ring.stop();
    sys.denySubmit=false;
    expect(ring.open(41,1,256,2),"open for failed completion");
    expect(ring.submit(pcm.data(),64),"submit for failed completion");
    sys.complete=true;
    sys.badCompletion=true;
    expect(!ring.harvest(),"nonzero ISO packet status fatal");
    expect(!ring.active(),"completion error invalidates");
    expect(ring.fault()[0]==3 && ring.fault()[3]==-EPIPE,"packet errno survives terminal completion");
    expect(ring.completedPcmBytes()==0,"bad packet never credited");
    ring.stop(); sys.badCompletion=false;
    expect(ring.open(41,1,256,2),"open for reap error");
    expect(ring.fault()[0]==0,"new claim clears terminal report");
    sys.complete=false; sys.failReap=true;
    expect(!ring.submit(pcm.data(),64),"fatal reap prevents submit");
    expect(!ring.active(),"fatal ioctl invalidates session");
    expect(ring.fault()[0]==2 && ring.fault()[1]==-EIO,"reap errno preserved");
    sys.failReap=false;
    ring.stop();
    expect(sys.closed==4,"exactly four owned native fds closed");
    // ABI 6: a later URB must not credit a hole or recycle its slot early.
    {
        FakeUsbFs f; UsbIsoRing r(f);
        expect(r.open(41,1,256,2) && r.configureFrameBytes(4),"ordered fixture opens");
        expect(r.submit(pcm.data(),64) && r.submit(pcm.data(),128),"ordered fixture submits");
        f.complete=true; f.completionBudget=1; f.reorderIn=true;
        expect(r.harvest() && r.completedPcmBytes()==0,"later OUT completion cannot credit hole");
        std::array<int64_t,5> snap{};
        expect(r.clockSnapshot(snap) && snap[3]==2 && snap[1]==0,"receipt includes uncredited OUT");
        f.completionBudget=-1; f.reorderIn=false;
        expect(r.harvest() && r.completedPcmBytes()==192,"contiguous prefix credits both once");
        expect(r.sealInput() && !r.submit(pcm.data(),64) && !r.active(),"empty EOS seal blocks later PCM");
        r.stop();
        expect(r.open(41,1,256,2) && r.configureFrameBytes(6),"wire alignment fixture");
        expect(!r.submit(pcm.data(),64) && !r.active(),"misaligned wire data terminal");
        r.stop();
    }
    // IN feedback and PCM must share one USBFS REAPURBNDELAY owner.
    FakeUsbFs feedbackFs;
    UsbIsoRing feedbackRing(feedbackFs);
    expect(feedbackRing.open(41,1,256,2),"feedback ring opens");
    expect(!feedbackRing.armFeedback(1,4),"feedback refuses OUT endpoint");
    expect(!feedbackRing.armFeedback(0x81,5),"feedback refuses invalid word width");
    expect(feedbackRing.armFeedback(0x81,4),"feedback IN submission armed");
    expect(!feedbackRing.armFeedback(0x81,4),"cannot double-arm feedback");
    expect(feedbackRing.feedbackSnapshot()==0,"no feedback before kernel completion");
    feedbackFs.complete=true;
    const auto feedbackWord=feedbackRing.feedbackSnapshot();
    expect((feedbackWord >> 32) != 0,"feedback sequence comes from completions");
    expect(static_cast<uint32_t>(feedbackWord)==0x00060000,"USB feedback raw 16.16 copied");
    std::array<int64_t,2> observation{};
    expect(feedbackRing.feedbackObservation(observation) && observation[0]!=0 && observation[1]>0,"native feedback includes submit time");
    expect(feedbackRing.submit(pcm.data(),128),"PCM can coexist with feedback IN ring");
    expect(feedbackRing.harvest(),"both PCM and feedback completion reaped");
    expect(feedbackRing.completedPcmBytes()==128,"feedback IN must not increase PCM OUT bytes");
    feedbackRing.stop();
    expect(feedbackFs.closed==1,"feedback session owns only duplicated descriptor");
    expect(feedbackRing.feedbackSnapshot()==0,"closed feedback never reports a sample");
    FakeUsbFs brokenFb;
    UsbIsoRing brokenFeedback(brokenFb);
    expect(brokenFeedback.open(41,1,256,2),"bad feedback ring opens");
    expect(brokenFeedback.armFeedback(0x81,4),"bad feedback ring armed");
    brokenFb.complete=true;
    brokenFb.invalidFeedbackLength=true;
    expect(brokenFeedback.feedbackSnapshot()==0,"short feedback is fatal");
    expect(brokenFeedback.fault()[0]==4 && brokenFeedback.fault()[4]==3,"feedback short length diagnostic");
    expect(!brokenFeedback.active(),"malformed IN completion poisons session");
    brokenFeedback.stop();
    expect(ring.open(41,1,256,2),"open for unknown completion");
    sys.complete=false;
    expect(ring.submit(pcm.data(),64),"submit for unknown completion");
    sys.complete=true;
    sys.unknownCompletion=true;
    expect(!ring.harvest(),"unknown URB receipt fatal");
    ring.stop();
    expect(sys.altZero==4,"undrained ownership never resets alternate");
    expect(sys.closed==5,"poison still closes native fd");
    expect(!ring.open(41,1,256,2),"poisoned driver permanently gates new sessions");
    // A corrupt completion cannot establish user-buffer ownership: quarantine
    // pending slots rather than free them while the Java-owned fd is still live.
    std::cout << "MEGA_WAVE_USBFS_NATIVE_CPP=" << checked << '/' << checked << " PASS\n";
}
