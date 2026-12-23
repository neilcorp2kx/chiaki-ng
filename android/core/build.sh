#!/bin/bash
# Builds libchiaki-core-jni.so and its dependencies for one ABI.
# Usage: build.sh deps|lib <arm64-v8a|x86_64>
# Environment: CORE_DEMO=ON (test clips instead of a console, see src/demo.hpp), WORK (build directory), CORE_DIR (chiaki-ng-core), CURL_DIR,
#   ANDROID_NDK, CMAKE (3.24 or newer), NINJA, JOBS
set -euo pipefail
STEP=$1 ABI=$2
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
: "${WORK:?}" "${CORE_DIR:?}" "${ANDROID_NDK:?}"
CURL_DIR=${CURL_DIR:-$REPO/third-party/curl}
CMAKE=${CMAKE:-cmake} NINJA=${NINJA:-ninja} JOBS=${JOBS:-8} API=24
OPENSSL=openssl-3.5.10 OPUS=opus-1.5.2
OPUS_SHA256=65c1d2f78b9f2fb20082c38cbe47c951ad5839345876e46941612ee87f9a7ce1
OPENSSL_SHA256=809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03
# Newer than the app's own Oboe: its error thread shares ownership of the stream.
OBOE=oboe-1.10.0
OBOE_SHA256=0e4245f8860c4287040a5d76501c588490bcc9cb57614c486c0c201a5dde3e9f
case $ABI in
	arm64-v8a) OPENSSL_TARGET=android-arm64 ;;
	x86_64) OPENSSL_TARGET=android-x86_64 ;;
	*) echo "unsupported ABI $ABI" >&2; exit 1 ;;
esac
OUT=$WORK/$ABI PREFIX=$WORK/$ABI/prefix
mkdir -p "$OUT" "$PREFIX"
TOOLCHAIN=(-G Ninja "-DCMAKE_MAKE_PROGRAM=$NINJA" "-DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake"
	"-DANDROID_ABI=$ABI" "-DANDROID_PLATFORM=android-$API" -DANDROID_STL=c++_shared -DCMAKE_BUILD_TYPE=Release
	"-DCMAKE_FIND_ROOT_PATH=$PREFIX" -DBUILD_SHARED_LIBS=OFF -DBUILD_TESTING=OFF)

deps()
{
	cd "$OUT"
	curl -fsSL -o "$OBOE.tar.gz" "https://github.com/google/oboe/archive/refs/tags/${OBOE#oboe-}.tar.gz"
	echo "$OBOE_SHA256  $OBOE.tar.gz" | sha256sum -c -
	tar xf "$OBOE.tar.gz"

	curl -fsSLO "https://github.com/xiph/opus/releases/download/v1.5.2/$OPUS.tar.gz"
	echo "$OPUS_SHA256  $OPUS.tar.gz" | sha256sum -c -
	tar xf "$OPUS.tar.gz"
	"$CMAKE" -S "$OPUS" -B opus "${TOOLCHAIN[@]}" "-DCMAKE_INSTALL_PREFIX=$PREFIX"
	"$CMAKE" --build opus -j "$JOBS" --target install

	local url=https://github.com/openssl/openssl/releases/download/$OPENSSL
	curl -fsSLO "$url/$OPENSSL.tar.gz"
	echo "$OPENSSL_SHA256  $OPENSSL.tar.gz" | sha256sum -c -
	tar xf "$OPENSSL.tar.gz"
	(
		cd "$OPENSSL"
		export ANDROID_NDK_ROOT=$ANDROID_NDK PATH=$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH
		./Configure "$OPENSSL_TARGET" "-D__ANDROID_API__=$API" no-shared no-tests no-apps no-docs "--prefix=$PREFIX" --libdir=lib
		make -j "$JOBS" build_libs
		make install_dev
	)

	# CA fallback: verify against SSL_CERT_FILE, which the app points at the system certificates.
	"$CMAKE" -S "$CURL_DIR" -B curl "${TOOLCHAIN[@]}" "-DCMAKE_INSTALL_PREFIX=$PREFIX" \
		-DBUILD_CURL_EXE=OFF -DCURL_USE_OPENSSL=ON "-DOPENSSL_ROOT_DIR=$PREFIX" -DOPENSSL_USE_STATIC_LIBS=ON \
		-DCURL_CA_FALLBACK=ON -DCURL_CA_BUNDLE=none -DCURL_CA_PATH=none \
		-DCURL_USE_LIBPSL=OFF -DCURL_USE_LIBSSH2=OFF -DUSE_NGHTTP2=OFF -DUSE_LIBIDN2=OFF -DCURL_BROTLI=OFF -DCURL_ZSTD=OFF \
		-DBUILD_LIBCURL_DOCS=OFF -DBUILD_MISC_DOCS=OFF -DENABLE_CURL_MANUAL=OFF
	"$CMAKE" --build curl -j "$JOBS" --target install
}

lib()
{
	export PKG_CONFIG_LIBDIR=$PREFIX/lib/pkgconfig
	# The NDK has zlib but no zlib.pc, which libcurl.pc requires.
	printf 'Name: zlib\nDescription: NDK zlib\nVersion: 1.3\nLibs: -lz\n' > "$PKG_CONFIG_LIBDIR/zlib.pc"
	sed -i -E 's/^(supported_(protocols|features)=)"(.*)"$/\1\3/' "$PKG_CONFIG_LIBDIR/libcurl.pc"
	# FindCURL looks for the protocols WS and WSS, which it does not know, among the features.
	grep -qE '^supported_features=.* WSS$' "$PKG_CONFIG_LIBDIR/libcurl.pc" ||
		sed -i -E 's/^supported_features=.*/& WS WSS/' "$PKG_CONFIG_LIBDIR/libcurl.pc"
	"$CMAKE" -S "$HERE" -B "$OUT/lib" "${TOOLCHAIN[@]}" "-DCORE_DIR=$CORE_DIR" "-DOBOE_DIR=$OUT/$OBOE" \
		"-DOPENSSL_ROOT_DIR=$PREFIX" -DOPENSSL_USE_STATIC_LIBS=ON -DCURL_NO_CURL_CMAKE=ON "-DCORE_DEMO=${CORE_DEMO:-OFF}"
	"$CMAKE" --build "$OUT/lib" -j "$JOBS" --target chiaki-core-jni
	mkdir -p "$REPO/android/app/src/main/jniLibs/$ABI"
	"$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded \
		-o "$REPO/android/app/src/main/jniLibs/$ABI/libchiaki-core-jni.so" "$OUT/lib/libchiaki-core-jni.so"
}

"$STEP"
