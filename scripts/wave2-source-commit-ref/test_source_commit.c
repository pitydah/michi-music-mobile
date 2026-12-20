#include "source_commit.h"
#include "stream_scheduler.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

static unsigned checks;
#define CHECK(x) do { if (!(x)) { fprintf(stderr, "FAIL line %d: %s\n", __LINE__, #x); return 1; } ++checks; } while (0)
typedef struct {
    bool pins[8], arm, interlock;
    uint64_t now;
    int fail_sense, fail_drive, cut_after, ticks;
    uint32_t word, words[2], nbits, writes, commits, starts, faults, latches;
    uint16_t last_a, last_b;
    uint64_t start_at, latch_at, commit_at;
    bool bus_bad;
} fake_board;
static bool drv(void *v, mw2p_pin p, bool value) {
    fake_board *f=v;
    if (f->fail_drive == (int)p) return false;
    bool old=f->pins[p];
    if (p==MW2P_CS && old && !value) { f->word=0; f->nbits=0; }
    if (p==MW2P_CLK && !old && value) {
        if (f->pins[MW2P_CS] || !f->pins[MW2P_LDAC]) f->bus_bad=true;
        f->word=(f->word<<1) | f->pins[MW2P_SDI]; ++f->nbits;
    }
    if (p==MW2P_CS && !old && value) {
        if (f->nbits!=18u || f->pins[MW2P_CLK] || !f->pins[MW2P_LDAC]) f->bus_bad=true;
        f->words[f->writes%2u]=f->word; ++f->writes;
    }
    if (p==MW2P_START && !old && value) {++f->starts;f->start_at=f->now;}
    if (p==MW2P_LDAC && old && !value) {
        if (f->writes!=2u*(f->latches+1u) || !f->pins[MW2P_CS] || f->pins[MW2P_CLK] ||
            f->words[0]>>16!=1u || f->words[1]>>16!=2u || f->starts!=1u || f->start_at>=f->now) f->bus_bad=true;
        f->last_a=(uint16_t)f->words[0];f->last_b=(uint16_t)f->words[1];f->latch_at=f->now; ++f->latches;
    }
    if (p==MW2P_COMMIT && !old && value) {
        if (f->latches!=f->commits+1u || !f->pins[MW2P_LDAC] || f->latch_at>=f->now) f->bus_bad=true;
        ++f->commits;f->commit_at=f->now;
    }
    if (p==MW2P_FAULT && !old && value) ++f->faults;
    f->pins[p]=value;return true;
}
static bool sns(void *v, mw2p_pin p, bool *out) {fake_board *f=v;*out=f->pins[p]^(f->fail_sense==(int)p);return true;}
static bool inter(void *v) {return ((fake_board*)v)->interlock;}
static bool arm(void *v) {return ((fake_board*)v)->arm;}
static uint64_t us(void *v) {return ((fake_board*)v)->now;}
static void delay(void *v,uint32_t n) {fake_board *f=v;f->now+=n;if(++f->ticks==f->cut_after)f->interlock=false;}
static const uint8_t scope[32]={1,2,3};
static void cold(mw2p_reference *r,fake_board *f) {
    memset(r,0,sizeof *r);memset(f,0,sizeof *f);
    f->pins[MW2P_CS]=f->pins[MW2P_LDAC]=f->interlock=true;
    f->fail_sense=f->fail_drive=f->cut_after=-1;
}
static bool setup(mw2p_reference *r,fake_board *f,uint32_t n) {
    cold(r,f);mw2p_io io={f,drv,sns,inter,arm,us,delay};
    return mw2p_init(r,io,17,scope,n);
}
static bool begin(mw2p_reference *r,fake_board *f,uint32_t n) {
    if(!setup(r,f,n))return false;
    f->arm=true;return mw2p_arm(r,17,scope);
}
static bool stream_setup(mw2p_stream *s,fake_board *f,uint32_t n) {
    memset(s,0,sizeof *s);cold(&s->ref,f);
    mw2p_io io={f,drv,sns,inter,arm,us,delay};
    if (!mw2p_stream_init(s,io,17,scope,n)) return false;
    mw2p_stream_active(s,true); f->arm=true;
    return mw2p_stream_arm(s,17,scope);
}
static int stream_tests(void) {
    mw2p_stream s; fake_board f; uint8_t pcm[36]={0};
    unsigned before=checks;
    CHECK(stream_setup(&s,&f,257));
    // Feed 32 original frames before start; then 8 per millisecond, final 1.
    for (unsigned j=0;j<4;++j) {CHECK(mw2p_stream_receive(&s,17,pcm,32));CHECK(mw2p_stream_step(&s));}
    CHECK(s.scheduled&&f.commits==0&&s.ref.used==32);
    for (unsigned j=0;j<257;++j) {
        if(j>=8 && j%8==0 && s.received<257) {
            size_t count=257-s.received; if(count>8)count=8;
            CHECK(mw2p_stream_receive(&s,17,pcm,count*4));
        }
        f.now=s.next_due; CHECK(mw2p_stream_step(&s));
        CHECK(f.commits==j+1&&f.latches==j+1&&s.ref.committed==j+1&&!f.bus_bad);
        if(s.ref.state!=MW2P_DONE){CHECK(mw2p_stream_step(&s));CHECK(f.now<s.next_due);}
    }
    CHECK(s.ref.state==MW2P_DONE&&s.received==257&&s.ref.sealed&&s.ref.used==0);
    CHECK(mw2p_stream_receive(&s,17,NULL,0));CHECK(mw2p_stream_step(&s));
    CHECK(!mw2p_stream_receive(&s,17,pcm,4));CHECK(!mw2p_stream_step(&s)&&f.commits==257);
    for(unsigned i=0;i<10;++i){
        CHECK(stream_setup(&s,&f,64));
        switch(i){
        case 0: CHECK(!mw2p_stream_receive(&s,18,pcm,4));break;
        case 1: CHECK(!mw2p_stream_receive(&s,17,pcm,3));break;
        case 2: CHECK(!mw2p_stream_receive(&s,17,pcm,40));break;
        case 3: CHECK(!mw2p_stream_receive(&s,17,NULL,4));break;
        case 4: mw2p_stream_active(&s,false);mw2p_stream_active(&s,true);break;
        case 5: f.now=MW2P_STREAM_START_TIMEOUT_US+1;break;
        case 6: for(unsigned j=0;j<32;++j)CHECK(mw2p_stream_receive(&s,17,pcm,4));CHECK(!mw2p_stream_receive(&s,17,pcm,4));break;
        case 7: f.interlock=false;break;
        case 8: f.arm=false;break;
        case 9: mw2p_stream_fault(&s);break;
        }
        CHECK(!mw2p_stream_step(&s)&&s.ref.state==MW2P_FAILED&&f.commits==0&&f.faults==1);
    }
    CHECK(stream_setup(&s,&f,1));CHECK(mw2p_stream_receive(&s,17,pcm,4));CHECK(mw2p_stream_step(&s));
    CHECK(s.scheduled&&f.commits==0);CHECK(mw2p_stream_step(&s)&&s.ref.state==MW2P_DONE&&f.commits==1);
    mw2p_stream_active(&s,false);CHECK(!mw2p_stream_step(&s)&&f.commits==1);
    CHECK(stream_setup(&s,&f,32));for(unsigned j=0;j<4;++j){CHECK(mw2p_stream_receive(&s,17,pcm,32));CHECK(mw2p_stream_step(&s));}
    f.now=s.next_due+3;CHECK(!mw2p_stream_step(&s)&&f.commits==0);
    CHECK(stream_setup(&s,&f,64));for(unsigned j=0;j<4;++j){CHECK(mw2p_stream_receive(&s,17,pcm,32));CHECK(mw2p_stream_step(&s));}
    for(unsigned j=0;j<32;++j){f.now=s.next_due;CHECK(mw2p_stream_step(&s));}
    f.now=s.next_due;CHECK(!mw2p_stream_step(&s)&&f.commits==32&&s.ref.state==MW2P_FAILED);
    printf("MW2P_STREAM_SCHEDULER_HOST=%u/%u PASS (simulated clock and GPIO)\n",checks-before,checks-before);
    return 0;
}
#ifdef MW2P_TEST_TINYUSB
#include "tinyusb_ingress.h"
#include "tusb.h"
static uint16_t fifo_bytes; static uint8_t fifo[36]; static bool short_read;
static uint8_t last_ctrl_buf[16]; static uint16_t last_ctrl_len;
uint8_t tud_speed_get(void){return TUSB_SPEED_FULL;}
uint16_t tud_audio_available(void){return fifo_bytes;}
uint16_t tud_audio_read(void *out,uint16_t n){if(short_read)return 0;memcpy(out,fifo,n);fifo_bytes-=n;return n;}
bool tud_audio_buffer_and_schedule_control_xfer(uint8_t rh, const tusb_control_request_t *r, void *data, uint16_t len){
    (void)rh; (void)r;
    if(!data || len > sizeof(last_ctrl_buf)) return false;
    memcpy(last_ctrl_buf, data, len); last_ctrl_len = len; return true;
}
static int ingress_tests(void){
    mw2p_stream s; fake_board f;unsigned before=checks;
    memset(&s,0,sizeof s);cold(&s.ref,&f);mw2p_io io={&f,drv,sns,inter,arm,us,delay};
    CHECK(mw2p_stream_init(&s,io,17,scope,9));CHECK(mw2p_tinyusb_bind(&s,0,1,1));CHECK(!mw2p_tinyusb_bind(&s,0,1,1));
    tud_mount_cb();tusb_control_request_t req={0,1,1,0};CHECK(tud_audio_set_itf_cb(0,&req));
    /* B02: feedback params match 8 kHz FS fixed-frequency method; never advance PCM commits. */
    audio_feedback_params_t fb={0}; tud_audio_feedback_params_cb(0,1,&fb);
    CHECK(fb.method==AUDIO_FEEDBACK_METHOD_FREQUENCY_FIXED && fb.sample_freq==8000u && fb.frequency.mclk_freq==2048000u && f.commits==0);
    /* B02: clock entity GET CUR / RANGE return exact 8000 Hz; SET 8000 succeeds. */
    tusb_control_request_t gcur={AUDIO_CS_REQ_CUR,(uint16_t)(MW2P_CLOCK_ENTITY_ID<<8),(uint16_t)(AUDIO_CS_CTRL_SAM_FREQ<<8),4};
    CHECK(tud_audio_get_req_entity_cb(0,&gcur) && last_ctrl_len==4u);
    CHECK(last_ctrl_buf[0]==0x40u && last_ctrl_buf[1]==0x1fu && last_ctrl_buf[2]==0u && last_ctrl_buf[3]==0u);
    tusb_control_request_t grng={AUDIO_CS_REQ_RANGE,(uint16_t)(MW2P_CLOCK_ENTITY_ID<<8),(uint16_t)(AUDIO_CS_CTRL_SAM_FREQ<<8),14};
    CHECK(tud_audio_get_req_entity_cb(0,&grng) && last_ctrl_len==14u && last_ctrl_buf[0]==1u);
    uint8_t rate_8k[4]={0x40,0x1f,0x00,0x00};
    CHECK(tud_audio_set_req_entity_cb(0,&gcur,rate_8k));
    CHECK(mw2p_tinyusb_configured_sample_rate_hz()==8000u);
    f.arm=true;CHECK(mw2p_stream_arm(&s,17,scope));
    fifo_bytes=32;CHECK(tud_audio_rx_done_post_read_cb(0,32,0,1,1));CHECK(mw2p_stream_step(&s)&&!s.scheduled);
    fifo_bytes=4;CHECK(tud_audio_rx_done_post_read_cb(0,4,0,1,1));CHECK(mw2p_stream_step(&s)&&s.scheduled);
    for(unsigned j=0;j<9;++j){f.now=s.next_due;CHECK(mw2p_stream_step(&s)&&f.commits==j+1);}
    CHECK(s.ref.state==MW2P_DONE&&s.received==9);CHECK(tud_audio_rx_done_post_read_cb(0,0,0,1,1));
    /* B02: non-8kHz SET sample rate fails closed and faults stream. */
    uint8_t rate_48k[4]={0x80,0xbb,0x00,0x00};
    CHECK(!tud_audio_set_req_entity_cb(0,&gcur,rate_48k));
    fifo_bytes=8;CHECK(!tud_audio_rx_done_post_read_cb(0,4,0,1,1));CHECK(!mw2p_stream_step(&s)&&f.commits==9);
    req.wValue=0;CHECK(tud_audio_set_itf_close_EP_cb(0,&req));tud_umount_cb();tud_resume_cb();
    CHECK(!mw2p_stream_step(&s)&&s.ref.state==MW2P_FAILED);CHECK(!mw2p_tinyusb_bind(&s,0,1,1));
    printf("MW2P_TINYUSB_RX_HOST=%u/%u PASS (stub FIFO and GPIO)\n",checks-before,checks-before);return 0;
}
#endif
int main(void) {
    mw2p_reference r;fake_board f;
    uint8_t pcm[12]={0,0,0,0, 0,0x80,0xff,0x7f, 0,0,0,0};
    CHECK(setup(&r,&f,3));CHECK(r.state==MW2P_READY&&f.starts==0&&f.commits==0&&f.pins[MW2P_HEALTHY]);
    CHECK(mw2p_poll(&r,17));f.arm=true;CHECK(mw2p_arm(&r,17,scope));
    CHECK(mw2p_tick(&r,17)&&!f.starts&&!f.commits);
    CHECK(mw2p_source_packet(&r,17,pcm,8));CHECK(!r.sealed&&r.used==2&&f.latches==0);
    CHECK(mw2p_tick(&r,17));CHECK(f.starts==1&&f.commits==1&&f.latches==1&&r.committed==1&&!f.bus_bad);
    CHECK(f.last_a==0x8000&&f.last_b==0x8000&&f.latch_at==110u&&f.start_at<f.latch_at&&f.commit_at>f.latch_at);
    f.now=r.last_tick+125;CHECK(mw2p_tick(&r,17));CHECK(f.last_a==0&&f.last_b==0xffff&&f.latches==2&&f.starts==1&&!f.bus_bad);
    CHECK(mw2p_source_packet(&r,17,pcm+8,4));CHECK(r.sealed&&r.used==1);
    f.now=r.last_tick+125;CHECK(mw2p_tick(&r,17));CHECK(r.state==MW2P_DONE&&r.committed==3&&f.commits==3&&f.latches==3&&!f.bus_bad);
    CHECK(mw2p_poll(&r,17)&&f.pins[MW2P_HEALTHY]);f.interlock=false;CHECK(!mw2p_poll(&r,17)&&r.state==MW2P_FAILED&&!f.pins[MW2P_HEALTHY]);
    CHECK(!mw2p_arm(&r,17,scope)&&f.faults==1&&f.commits==3);
    for (unsigned i=0;i<12;++i) {
        CHECK(begin(&r,&f,2));
        switch(i){
        case 0: CHECK(!mw2p_source_packet(&r,18,pcm,4));break;
        case 1: CHECK(!mw2p_source_packet(&r,17,pcm,3));break;
        case 2: CHECK(!mw2p_source_packet(&r,17,pcm,12));break;
        case 3: CHECK(!mw2p_source_packet(&r,17,NULL,4));break;
        case 4: CHECK(!mw2p_arm(&r,17,scope));break;
        case 5: f.arm=false;CHECK(!mw2p_tick(&r,17));break;
        case 6: CHECK(mw2p_source_packet(&r,17,pcm,4));f.fail_sense=MW2P_SDI;CHECK(!mw2p_tick(&r,17));break;
        case 7: CHECK(mw2p_source_packet(&r,17,pcm,4));f.fail_drive=MW2P_LDAC;CHECK(!mw2p_tick(&r,17));break;
        case 8: CHECK(mw2p_source_packet(&r,17,pcm,4));f.cut_after=20;CHECK(!mw2p_tick(&r,17));break;
        case 9: CHECK(mw2p_source_packet(&r,17,pcm,4));f.fail_drive=MW2P_COMMIT;CHECK(!mw2p_tick(&r,17)&&f.latches==1);break;
        case 10: CHECK(mw2p_source_packet(&r,17,pcm,8));CHECK(!mw2p_source_packet(&r,17,pcm,4));break;
        case 11: mw2p_abort(&r);break;
        }
        CHECK(r.state==MW2P_FAILED&&f.commits==0&&r.committed==0&&!f.pins[MW2P_HEALTHY]&&f.faults==1);
        f.arm=f.interlock=true;CHECK(!mw2p_tick(&r,17)&&!mw2p_source_packet(&r,17,pcm,4)&&f.commits==0);
    }
    for(unsigned i=0;i<3;++i){
        CHECK(begin(&r,&f,3));CHECK(mw2p_source_packet(&r,17,pcm,i==0?4:8));CHECK(mw2p_tick(&r,17));
        f.now=r.last_tick+(i==1?100:i==2?140:125);CHECK(!mw2p_tick(&r,17));
        CHECK(f.commits==1&&r.state==MW2P_FAILED&&f.faults==1);
    }
    CHECK(setup(&r,&f,1));f.arm=true;uint8_t wrong[32]={2};CHECK(!mw2p_arm(&r,17,wrong)&&f.starts==0);
    CHECK(setup(&r,&f,1));CHECK(!mw2p_source_packet(&r,17,pcm,4)&&f.starts==0);
    CHECK(!setup(&r,&f,0));CHECK(!setup(&r,&f,MW2P_REF_MAX_FRAMES+1u));
    // FIFO wraps in a long finite run without accepting invented or duplicate commits.
    CHECK(begin(&r,&f,1025));uint8_t frame[4];
    for(uint32_t n=0;n<1025;++n){
        uint16_t a=(uint16_t)(n*313u),b=(uint16_t)(~a);
        frame[0]=(uint8_t)a;frame[1]=(uint8_t)(a>>8);frame[2]=(uint8_t)b;frame[3]=(uint8_t)(b>>8);
        if(n)f.now=r.last_tick+125;
        CHECK(mw2p_source_packet(&r,17,frame,4));CHECK(mw2p_tick(&r,17));
        CHECK(f.last_a==(uint16_t)(a^0x8000u)&&f.last_b==(uint16_t)(b^0x8000u));
        CHECK(f.commits==n+1u&&f.latches==n+1u&&r.committed==n+1u&&!f.bus_bad);
    }
    CHECK(r.state==MW2P_DONE&&f.starts==1&&r.used==0&&mw2p_poll(&r,17));
    printf("MW2P_AD5545_SOURCE_COMMIT_HOST=%u/%u PASS (simulated GPIO, no physical proof)\n",checks,checks);
    if(stream_tests()) return 1;
#ifdef MW2P_TEST_TINYUSB
    return ingress_tests();
#else
    return 0;
#endif
}
