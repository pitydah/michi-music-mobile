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

# Optional reference Pico firmware target (MW-T13 / USB12 C07.1).
# Remains OFF by default and fails closed unless MW2P_BOARD_PROFILE_HEADER
# points to an independently reviewed board pin & fixture session header.
option(MW2P_BUILD_REFERENCE_FIRMWARE "Build reference Pico UAC2 fixture executable" OFF)
if(MW2P_BUILD_REFERENCE_FIRMWARE)
    if(NOT MW2P_ENABLE_TINYUSB_INGRESS)
        message(FATAL_ERROR "MW2P_BUILD_REFERENCE_FIRMWARE requires MW2P_ENABLE_TINYUSB_INGRESS=ON")
    endif()
    if(NOT DEFINED MW2P_BOARD_PROFILE_HEADER OR MW2P_BOARD_PROFILE_HEADER STREQUAL "")
        message(FATAL_ERROR "MW2P_BOARD_PROFILE_HEADER must be supplied explicitly (no default GPIO pins)")
    endif()
    add_executable(wave2_source_commit_firmware firmware_main.c usb_descriptors.c)
    target_include_directories(wave2_source_commit_firmware PRIVATE ${CMAKE_CURRENT_LIST_DIR})
    target_compile_definitions(wave2_source_commit_firmware PRIVATE
        "MW2P_BOARD_PROFILE_HEADER=\"${MW2P_BOARD_PROFILE_HEADER}\"")
    target_link_libraries(wave2_source_commit_firmware PRIVATE wave2_source_commit_ref tinyusb_device tinyusb_board)
    pico_add_extra_outputs(wave2_source_commit_firmware)
endif()
