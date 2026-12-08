#!/usr/bin/env bash
# Cross-compiles termux/proot (static talloc, unbundled loader) for arm64 and installs it into
# app/src/main/jniLibs/arm64-v8a as libproot.so and libproot-loader.so. Only nativeLibraryDir is
# executable on Android 10+, hence the .so names. Commit the outputs; rerun only to bump versions.
set -euo pipefail

PROOT_COMMIT=c0b2d098469a64a88c0a7e240b1a1dc252988cdb
TALLOC_VERSION=2.4.2
TALLOC_SHA256=85ecf9e465e20f98f9950a52e9a411e14320bc555fa257d87697b7e7a9b1d8a6
API=31

ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=$ROOT/app/src/main/jniLibs/arm64-v8a
WORK=${WORK:-$ROOT/build/proot}
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
NDK=${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* | sort -V | tail -1)}
HOST=$(uname -s | tr A-Z a-z)-x86_64
BIN=$NDK/toolchains/llvm/prebuilt/$HOST/bin
CC=$BIN/aarch64-linux-android$API-clang

mkdir -p "$WORK" "$OUT"
cd "$WORK"

if [ ! -d proot ]; then
    git clone -q https://github.com/termux/proot
fi
git -C proot fetch -q origin "$PROOT_COMMIT"
git -C proot checkout -q -f "$PROOT_COMMIT"
# Upstream relies on an implicit <string.h> that NDK r29+ clang rejects.
sed -i.bak '1i\
#include <string.h>
' proot/src/extension/ashmem_memfd/ashmem_memfd.c

if [ ! -f talloc/talloc.c ]; then
    curl -sSfL -o talloc.tgz "https://download.samba.org/pub/talloc/talloc-$TALLOC_VERSION.tar.gz"
    echo "$TALLOC_SHA256  talloc.tgz" | shasum -a 256 -c -
    mkdir -p talloc && tar xzf talloc.tgz -C talloc --strip-components=1
fi
# talloc.c expects Samba's libreplace; this is the subset it uses.
cat > talloc/replace.h <<'EOF'
#include <errno.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#define HAVE_VA_COPY 1
#define HAVE_CONSTRUCTOR_ATTRIBUTE 1
#define HAVE_INTPTR_T 1
#define _PUBLIC_ __attribute__((visibility("default")))
#define likely(x) __builtin_expect(!!(x), 1)
#define unlikely(x) __builtin_expect(!!(x), 0)
#define discard_const(ptr) ((void *)((uintptr_t)(ptr)))
#define discard_const_p(type, ptr) ((type *)discard_const(ptr))
#define MIN(a, b) ((a) < (b) ? (a) : (b))
EOF
"$CC" -O2 -fPIC -Italloc -DTALLOC_BUILD_VERSION_MAJOR=${TALLOC_VERSION%%.*} -DTALLOC_BUILD_VERSION_MINOR=$(echo $TALLOC_VERSION | cut -d. -f2) -DTALLOC_BUILD_VERSION_RELEASE=${TALLOC_VERSION##*.} -c talloc/talloc.c -o talloc/talloc.o
"$BIN/llvm-ar" rcs talloc/libtalloc.a talloc/talloc.o

# The makefile calls plain `readelf`, which macOS lacks.
mkdir -p tools && ln -sf "$BIN/llvm-readelf" tools/readelf
make -C proot/src clean >/dev/null
# CFLAGS/LDFLAGS go through the environment so the makefile's += still applies.
PATH="$WORK/tools:$PATH" CFLAGS="-I$WORK/talloc" LDFLAGS="-L$WORK/talloc" make -C proot/src proot loader/loader \
    CC="$CC" STRIP="$BIN/llvm-strip" OBJCOPY="$BIN/llvm-objcopy" OBJDUMP="$BIN/llvm-objdump" \
    PROOT_UNBUNDLE_LOADER=/nonexistent HAS_LOADER_32BIT=

install -m 0755 proot/src/proot "$OUT/libproot.so"
install -m 0755 proot/src/loader/loader "$OUT/libproot-loader.so"
"$BIN/llvm-strip" "$OUT/libproot.so" "$OUT/libproot-loader.so"
ls -l "$OUT"/libproot*.so
