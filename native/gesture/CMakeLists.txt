cmake_minimum_required(VERSION 3.22)
project(bentobar_gesture C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_C_EXTENSIONS OFF)

add_compile_options(-Wall -Wextra -Werror)

add_library(gb_gesture_core STATIC
    gesture_engine.c
)
target_include_directories(gb_gesture_core PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})
target_link_libraries(gb_gesture_core m)

if(ANDROID)
    option(GB_BUILD_DAEMON "Build standalone gb_gesture_d CLI binary" OFF)

    add_library(gb_gesture SHARED
        evdev_reader.c
        trigger_uinput.c
        trigger_wmshell.c
        trigger_keycombo.c
        jni_bridge.c
    )
    target_link_libraries(gb_gesture PRIVATE gb_gesture_core log m)
    target_link_options(gb_gesture PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections)

    if(GB_BUILD_DAEMON)
        add_executable(gb_gesture_d
            evdev_reader.c
            trigger_uinput.c
            trigger_wmshell.c
            trigger_keycombo.c
            main.c
        )
        target_link_libraries(gb_gesture_d PRIVATE gb_gesture_core m)
        target_link_options(gb_gesture_d PRIVATE -pie -Wl,-z,max-page-size=16384 -Wl,--gc-sections)
    endif()
else()
    enable_testing()

    add_executable(test_gesture_engine test_gesture_engine.c)
    target_compile_definitions(test_gesture_engine PRIVATE
        FIXTURES_DIR="${CMAKE_CURRENT_SOURCE_DIR}/fixtures"
    )
    target_link_libraries(test_gesture_engine PRIVATE gb_gesture_core m)
    add_test(NAME gesture_engine_tests COMMAND test_gesture_engine)

    add_executable(gb_gesture_d
        evdev_reader.c
        trigger_uinput.c
        trigger_wmshell.c
        trigger_keycombo.c
        main.c
    )
    target_link_libraries(gb_gesture_d PRIVATE gb_gesture_core pthread m)
endif()
