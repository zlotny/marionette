#!/usr/bin/env bash
set -e
cd "$(dirname "$0")/.."
root=$PWD
ndk=$(sed -n 's/^sdk.dir=//p' local.properties)/ndk/$(sed -n 's/.*ndkVersion = "\(.*\)"/\1/p' app/build.gradle.kts)
bin=$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin
src=build/echo/webrtc-audio-processing
mkdir -p build/echo
[[ -d $src ]] || git clone -q https://gitlab.freedesktop.org/pulseaudio/webrtc-audio-processing.git $src
git -C $src checkout -q d0569cfa50c1858ee279d77b3fc8870be6902441
cp app/src/main/cpp/echo_jni.cpp $src/examples/
grep -q echo_jni $src/examples/meson.build || cat >> $src/examples/meson.build <<'MESON'

shared_library('echo',
  'echo_jni.cpp',
  install: false,
  include_directories: top_incdir,
  gnu_symbol_visibility: 'hidden',
  link_args: ['-static-libstdc++', '-Wl,--gc-sections', '-Wl,-z,max-page-size=16384'],
  dependencies: [audio_processing_dep, absl_dep]
)
MESON
cat > build/echo/android.ini <<INI
[binaries]
c = '$bin/aarch64-linux-android29-clang'
cpp = '$bin/aarch64-linux-android29-clang++'
ar = '$bin/llvm-ar'
strip = '$bin/llvm-strip'

[built-in options]
c_args = ['-fPIC']
cpp_args = ['-fPIC']

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
INI
cd $src
[[ -d build-android ]] || meson setup build-android --cross-file $root/build/echo/android.ini -Dbuildtype=release -Ddefault_library=static -Dforce_fallback_for=abseil-cpp
ninja -C build-android examples/libecho.so
mkdir -p $root/app/src/main/jniLibs/arm64-v8a
$bin/llvm-strip --strip-unneeded -o $root/app/src/main/jniLibs/arm64-v8a/libecho.so build-android/examples/libecho.so
