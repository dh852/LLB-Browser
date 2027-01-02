#!/bin/bash
# Builds the sound decoders of FFmpeg that films need and phones often lack (Dolby, DTS and others) for the player of files.
# FFmpeg is taken without any part under the GPL, so its licence is LGPL 2.1; the glue around it is from androidx.media3 (Apache 2.0).
# Usage: build-ffmpeg.sh <folder for work> <Android NDK> <android.jar> <abi>...
# EXTRA_JARS: guava and checker-qual, for example from the cache of Gradle.
# Gives app/libs/ffmpeg-sound.jar and app/src/main/jniLibs/<abi>/libffmpegJNI.so (or $OUT/<abi>).
set -euo pipefail
WORK=$1 NDK=$2 PLATFORM=$3; shift 3
APP=$(cd "$(dirname "$0")/../app" && pwd)
OUT=${OUT:-$APP/src/main/jniLibs}
MEDIA3=1.11.2
API=26
mkdir -p "$WORK"; cd "$WORK"
[ -d media3 ] || git clone -q --depth 1 -b $MEDIA3 https://github.com/androidx/media.git media3
[ -d ffmpeg ] || git clone -q --depth 1 -b release/6.0 https://github.com/FFmpeg/FFmpeg.git ffmpeg
MODULE=$WORK/media3/libraries/decoder_ffmpeg/src/main
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
DECODERS="ac3 eac3 dca truehd mlp mp2 mp3 alac flac vorbis opus pcm_mulaw pcm_alaw amrnb amrwb"

for ABI in "$@"; do
  case $ABI in
    arm64-v8a) TARGET=aarch64-linux-android MORE="--arch=aarch64 --cpu=armv8-a" LINK="-Wl,-Bsymbolic" ;;
    armeabi-v7a) TARGET=armv7a-linux-androideabi MORE="--arch=arm --cpu=armv7-a" LINK="" ;;
    x86) TARGET=i686-linux-android MORE="--arch=x86 --cpu=i686 --disable-asm" LINK="" ;;
    x86_64) TARGET=x86_64-linux-android MORE="--arch=x86_64 --disable-asm" LINK="" ;;
  esac
  mkdir -p "build-$ABI"; cd "build-$ABI"
  ../ffmpeg/configure --target-os=android --enable-cross-compile $MORE --cc="$BIN/$TARGET$API-clang" --cxx="$BIN/$TARGET$API-clang++" --nm="$BIN/llvm-nm" --ar="$BIN/llvm-ar" \
    --ranlib="$BIN/llvm-ranlib" --strip="$BIN/llvm-strip" --enable-static --disable-shared --enable-pic --disable-doc --disable-programs --disable-everything --disable-avdevice \
    --disable-avformat --disable-swscale --disable-postproc --disable-avfilter --disable-symver --enable-swresample --disable-v4l2-m2m --disable-vulkan \
    $(for one in $DECODERS; do echo "--enable-decoder=$one"; done) > configure.log
  make -j"$(nproc)" > make.log 2>&1
  mkdir -p "$OUT/$ABI"
  # Phones of 2025 and later have memory pages of 16 KB.
  "$BIN/$TARGET$API-clang++" -shared -fPIC -O2 -std=c++17 -static-libstdc++ -fvisibility=hidden -I../ffmpeg -I. "$MODULE/jni/ffmpeg_jni.cc" \
    libswresample/libswresample.a libavcodec/libavcodec.a libavutil/libavutil.a -llog -landroid -lm $LINK -Wl,-z,max-page-size=16384 -Wl,--gc-sections -s -o "$OUT/$ABI/libffmpegJNI.so"
  cd ..
done

# The glue is compiled against the libraries that the app takes anyway.
mkdir -p jars classes; cd jars
for NAME in common decoder exoplayer; do
  [ -f $NAME.jar ] || { curl -sfo $NAME.aar "https://dl.google.com/dl/android/maven2/androidx/media3/media3-$NAME/$MEDIA3/media3-$NAME-$MEDIA3.aar"; unzip -qp $NAME.aar classes.jar > $NAME.jar; }
done
[ -f annotation.jar ] || curl -sfo annotation.jar https://dl.google.com/dl/android/maven2/androidx/annotation/annotation-jvm/1.9.1/annotation-jvm-1.9.1.jar
cd ..
rm -rf classes/*
# The renderer for pictures is an experiment that is not needed.
javac -nowarn -source 11 -target 11 -d classes -cp "$PLATFORM:$(printf '%s:' jars/*.jar)${EXTRA_JARS:-}" $(find "$MODULE/java" -name '*.java' ! -name 'Experimental*' ! -name package-info.java)
mkdir -p "$APP/libs"
jar --create --file "$APP/libs/ffmpeg-sound.jar" --date=2026-01-01T00:00:00Z -C classes .
