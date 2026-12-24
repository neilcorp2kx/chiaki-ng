# chiaki-core-jni: home streaming on chiaki-ng-core. Built by build.sh, not by Gradle:
# the core needs a newer CMake and OpenSSL than the rest of the app.
cmake_minimum_required(VERSION 3.24)
project(chiaki-core-jni LANGUAGES C CXX)

set(CORE_DIR "" CACHE PATH "chiaki-ng-core checkout")
set(OBOE_DIR "" CACHE PATH "oboe checkout")
set(LIBCHIAKING_CRYPTO_OPENSSL ON CACHE BOOL "" FORCE)
set(LIBCHIAKING_CURL ON CACHE BOOL "" FORCE)
set(LIBCHIAKING_CLOUD ON CACHE BOOL "" FORCE)
set(LIBCHIAKING_KAKUSAN OFF CACHE BOOL "" FORCE)

# FindCURL's target for the static libcurl does not name what it needs.
find_package(CURL REQUIRED)
find_package(OpenSSL REQUIRED)
set_property(TARGET CURL::libcurl APPEND PROPERTY INTERFACE_LINK_LIBRARIES OpenSSL::SSL OpenSSL::Crypto z)
set_target_properties(CURL::libcurl PROPERTIES IMPORTED_GLOBAL ON)

add_subdirectory("${CORE_DIR}" core EXCLUDE_FROM_ALL)
add_subdirectory("${OBOE_DIR}" oboe EXCLUDE_FROM_ALL)

add_library(chiaki-core-jni SHARED src/session.cpp src/default_route.cpp src/account.cpp src/cloud.cpp src/trophies.cpp src/games.cpp src/video.cpp src/audio.cpp src/microphone.cpp src/log.cpp)
option(CORE_DEMO "Test builds: play a clip when the host is demo:<file>" OFF)
if(CORE_DEMO)
	target_sources(chiaki-core-jni PRIVATE src/demo.cpp)
	target_compile_definitions(chiaki-core-jni PRIVATE CORE_DEMO=1)
endif()
target_compile_features(chiaki-core-jni PRIVATE cxx_std_23)
target_compile_options(chiaki-core-jni PRIVATE -Wall -Wextra -fvisibility=hidden)
target_link_libraries(chiaki-core-jni PRIVATE
	libchiaking_chiaki_ng libchiaking_default_platform libchiaking_media_opus libchiaking
	oboe android log mediandk)
# Keep our OpenSSL 3 and curl apart from the copies in chiaki-jni
target_link_options(chiaki-core-jni PRIVATE
	-Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,--no-undefined -Wl,-z,max-page-size=16384)
