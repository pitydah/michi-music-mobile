# Add to an independently reviewed Pico SDK DAC-device firmware project.
# Library only: scheduler and ingress contract; board USB descriptors and endpoint binding remain external.
add_library(wave2_source_commit_ref STATIC source_commit.c stream_scheduler.c pico_adapter.c)
target_include_directories(wave2_source_commit_ref PUBLIC ${CMAKE_CURRENT_LIST_DIR})
target_compile_features(wave2_source_commit_ref PUBLIC c_std_11)
target_link_libraries(wave2_source_commit_ref PUBLIC pico_stdlib)
# Enable only for a dedicated fixture with its own reviewed descriptors and
# tusb_config.h. TinyUSB callbacks must not be shared with another audio function.
option(MW2P_ENABLE_TINYUSB_INGRESS "Build reference fixture UAC RX callbacks" OFF)
if(MW2P_ENABLE_TINYUSB_INGRESS)
    target_sources(wave2_source_commit_ref PRIVATE tinyusb_ingress.c)
    target_link_libraries(wave2_source_commit_ref PUBLIC tinyusb_device)
endif()
