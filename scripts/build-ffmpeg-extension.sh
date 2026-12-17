#!/bin/bash
# Build the Media3 FFmpeg AUDIO extension AAR for Zayn Play (v1.0.29 item 7).
#
# WHY THIS SCRIPT EXISTS (route decision, 2026-11-28):
#   Samim's phone has no hardware E-AC-3 decoder: an E-AC-3 5.1 track fails
#   with ERROR_CODE_DECODER_INIT_FAILED / NO_UNSUPPORTED_TYPE
#   (verify-1.0.30/log-2026-11-28-2309-eac3.txt line 92). The fix is
#   ExoPlayer's FFmpeg audio extension (FfmpegAudioRenderer, software
#   fallback behind hardware MediaCodec). There is NO prebuilt artifact:
#     - Google Maven + Maven Central: androidx.media3:media3-decoder-ffmpeg
#       AND media3-exoplayer-ffmpeg, version 1.4.1 — both HTTP 404
#       (verified 2026-11-28 via dl.google.com + repo1.maven.org).
#     - io.github.anilbeesetti:nextlib-media3ext — earliest published
#       version is 1.7.1-0.9.0; no 1.4.1 build exists.
#     - io.github.darkstar085:nextlib-extended-media3ext 1.0.0/1.1.0 —
#       targets Media3 1.11.1 + kotlin-stdlib 2.2.10 (per its POM);
#       incompatible with the frozen 1.4.1 / Kotlin 1.9.24 toolchain.
#   So the extension is built from the OFFICIAL sources (Route A):
#   androidx/media at tag 1.4.1 + FFmpeg n6.0.1, NDK r26b — exactly the
#   recipe in libraries/decoder_ffmpeg/README.md at that tag.
#
# WHAT IT BUILDS:
#   - FFmpeg 6.0.1, audio decoders ONLY, via the module's build_ffmpeg.sh
#     (--disable-everything + one --enable-decoder per decoder below;
#     NO --enable-gpl / --enable-version3 / --enable-nonfree, so the
#     result is LGPL). Decoder names are the official ones from
#     developer.android.com/media/media3/exoplayer/supported-formats
#     (FFmpeg library table): vorbis opus flac alac pcm_mulaw
#     pcm_alaw mp3 amrnb amrwb aac ac3 eac3 dca (DTS) mlp truehd.
#     The first 7 (E-AC-3, AC-3, DTS, AAC, MP3, Opus, Vorbis) are
#     Samim's decision 2026-11-28. v2.1.84 codec audit added the
#     rest of the official table after proving the gaps: TrueHD
#     (mlp+truehd — no phone hardware-decodes it), multichannel
#     FLAC (platform FLAC is stereo/48kHz only), ALAC, AMR and
#     mu-law/A-law PCM had NO decoder path at all, so such tracks
#     were unselectable. Still LGPL (no --enable-gpl).
#     Claim ONLY these decoders — the gate checks the built APK's
#     libffmpegJNI.so for their symbols.
#   - One AAR, :lib-decoder-ffmpeg:assembleRelease, containing exactly
#     ONE native lib per ABI (libffmpegJNI.so, statically linking
#     libavcodec/libavutil/libswresample) for all 4 ABIs:
#     armeabi-v7a, arm64-v8a, x86, x86_64.
#
# OUTPUT: app/libs/lib-decoder-ffmpeg-release.aar (relative to the repo
#   root this script is run from; override with OUTPUT_AAR). The app's
#   build.gradle.kts depends on that file and FAILS the build if it is
#   missing or lacks any ABI, so a broken extension build can never
#   silently ship a decoder-less APK.
#
# REQUIREMENTS: git, bash, JDK 17, Android SDK (ANDROID_HOME set, as on
#   the CI runner) with NDK r26b (26.2.11394342) + CMake 3.22.1 installed
#   (the CI workflow installs them via sdkmanager first). ANDROID_ABI=26
#   (= the app's minSdk; the README requires it not exceed minSdk).
#   Network to github.com (media + FFmpeg checkouts) and Google Maven
#   (the media repo's own Gradle build). Takes a while: FFmpeg configures
#   + makes 4 ABIs, then the media repo builds the AAR.
#
# USAGE (CI): bash scripts/build-ffmpeg-extension.sh
#   Env overrides: FFMPEG_BUILD_DIR (default $RUNNER_TEMP or /tmp),
#   OUTPUT_AAR (default <repo>/app/libs/lib-decoder-ffmpeg-release.aar).
set -euo pipefail

MEDIA3_TAG="1.4.1"
FFMPEG_TAG="n6.0.1"          # FFmpeg 6.0.1 (release/6.0 patch release)
NDK_VERSION="26.2.11394342"  # NDK r26b — the version Media3 1.4.1 was tested with
ANDROID_ABI="26"             # = app minSdk (README: must not exceed minSdk)
HOST_PLATFORM="linux-x86_64"
# Official decoder names (developer.android.com supported-formats, FFmpeg table).
ENABLED_DECODERS=(vorbis opus flac alac pcm_mulaw pcm_alaw mp3 amrnb amrwb aac ac3 eac3 dca mlp truehd)

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD_DIR="${FFMPEG_BUILD_DIR:-${RUNNER_TEMP:-/tmp}/zaynplay-ffmpeg-extension}"
OUTPUT_AAR="${OUTPUT_AAR:-$REPO_ROOT/app/libs/lib-decoder-ffmpeg-release.aar}"

ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$ANDROID_HOME" ]; then
  echo "ANDROID_HOME (or ANDROID_SDK_ROOT) is not set" >&2
  exit 1
fi
NDK_PATH="$ANDROID_HOME/ndk/$NDK_VERSION"
if [ ! -d "$NDK_PATH/toolchains/llvm/prebuilt/$HOST_PLATFORM/bin" ]; then
  echo "NDK r26b not found at $NDK_PATH" >&2
  echo "Install it first: sdkmanager \"ndk;$NDK_VERSION\" \"cmake;3.22.1\"" >&2
  exit 1
fi

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR"
MEDIA_DIR="$BUILD_DIR/media"
FFMPEG_DIR="$BUILD_DIR/ffmpeg"

echo "Cloning androidx/media @ $MEDIA3_TAG ..."
git clone --depth 1 --branch "$MEDIA3_TAG" https://github.com/androidx/media.git "$MEDIA_DIR"
echo "Cloning FFmpeg @ $FFMPEG_TAG (GitHub mirror of git.ffmpeg.org) ..."
git clone --depth 1 --branch "$FFMPEG_TAG" https://github.com/FFmpeg/FFmpeg.git "$FFMPEG_DIR"

FFMPEG_MODULE_PATH="$MEDIA_DIR/libraries/decoder_ffmpeg/src/main"
ln -s "$FFMPEG_DIR" "$FFMPEG_MODULE_PATH/jni/ffmpeg"

echo "Building FFmpeg ($FFMPEG_TAG) for 4 ABIs, decoders: ${ENABLED_DECODERS[*]} ..."
cd "$FFMPEG_MODULE_PATH/jni"
./build_ffmpeg.sh "$FFMPEG_MODULE_PATH" "$NDK_PATH" "$HOST_PLATFORM" "$ANDROID_ABI" "${ENABLED_DECODERS[@]}"

# CI-FIX (2026-11-29, run 46175925208): the Gradle/CMake half of this build
# must use the SAME NDK + API level as build_ffmpeg.sh above (r26b / API 26).
# Media3 1.4.1 declares NO ndkVersion anywhere in its build files, so its
# AGP 8.3.2 auto-installed its default NDK 25.1.8937393 (AGP 8.3.0 release
# notes: default NDK 25.1.8937393); and its minSdk is 19
# (constants.gradle -> common_library_config.gradle), so CMake linked
# libffmpegJNI.so for android-21 (64-bit floor) — whose libc has NO `stderr`
# symbol, while the API-26 FFmpeg static libs reference it
# (libavutil/log.c). Link failed: `ld: error: undefined symbol: stderr`.
# The clone is scratch (re-cloned every run), so patch the cloned module's
# build file here. Two settings are required: ndkVersion picks the
# r26b toolchain, minSdk 26 makes CMake target android-26 (the app's own
# minSdk; this AAR is consumed only by this app). AGP derives the CMake
# platform from minSdk, so no explicit platform flag is needed.
# SECOND CI-FIX (2026-11-29, run 46176773922, job 141077148937): the first
# fix also appended an explicit platform flag under the top-level
# android native-build cmake block — that is NOT a valid method at that
# DSL level in AGP 8.3.2 (it accepts only path/version there), so Gradle
# failed at configuration with "Could not find method ...() ...
# on object of type ...CmakeOptions$AgpDecorated" before any compile.
# The flag is therefore REMOVED, in any form and at any level — minSdk 26
# alone drives the platform. Values come from $NDK_VERSION /
# $ANDROID_ABI above (single source of truth) — no hardcoded second copy.
MEDIA_BUILD_GRADLE="$MEDIA_DIR/libraries/decoder_ffmpeg/build.gradle"
cat >> "$MEDIA_BUILD_GRADLE" <<EOF
// --- Zayn Play CI fix (2026-11-29): match build_ffmpeg.sh (NDK r26b, API 26). ---
android {
    ndkVersion '$NDK_VERSION'
    defaultConfig {
        minSdk $ANDROID_ABI
    }
}
EOF
grep -q "ndkVersion '$NDK_VERSION'" "$MEDIA_BUILD_GRADLE" || { echo "FFmpeg module patch did not apply" >&2; exit 1; }
grep -q "minSdk $ANDROID_ABI" "$MEDIA_BUILD_GRADLE" || { echo "FFmpeg module patch did not apply" >&2; exit 1; }

echo "Building :lib-decoder-ffmpeg:assembleRelease (Media3 $MEDIA3_TAG) ..."
cd "$MEDIA_DIR"
./gradlew :lib-decoder-ffmpeg:assembleRelease --stacktrace

# THIRD CI-FIX (2026-11-29, run 46177451445): Media3 1.4.1 redirects its
# build directory — its root gradle.properties sets `buildDir=buildout`
# (verified via raw.githubusercontent.com/androidx/media/1.4.1), so the
# AAR lands in .../decoder_ffmpeg/buildout/outputs/aar/, NOT
# .../decoder_ffmpeg/build/outputs/aar/. The previous run proved it:
# :lib-decoder-ffmpeg:assembleRelease BUILD SUCCESSFUL, then the guard
# failed looking under `build/`. Check `buildout` first (the real
# location), fall back to `build` (plain-Gradle default) so the script
# still works if Media3 ever drops the redirect; fail fast if neither
# has the AAR. Explicit two-path check only — no `find`, so a stale or
# unrelated AAR can never be picked up by accident.
MODULE_DIR="$MEDIA_DIR/libraries/decoder_ffmpeg"
AAR=""
for candidate in "$MODULE_DIR/buildout/outputs/aar/lib-decoder-ffmpeg-release.aar" \
                 "$MODULE_DIR/build/outputs/aar/lib-decoder-ffmpeg-release.aar"; do
  if [ -f "$candidate" ]; then
    AAR="$candidate"
    break
  fi
done
if [ -z "$AAR" ]; then
  echo "AAR not produced at $MODULE_DIR/buildout/outputs/aar/lib-decoder-ffmpeg-release.aar (nor at $MODULE_DIR/build/outputs/aar/lib-decoder-ffmpeg-release.aar)" >&2
  exit 1
fi
mkdir -p "$(dirname "$OUTPUT_AAR")"
cp "$AAR" "$OUTPUT_AAR"

echo "Verifying $OUTPUT_AAR contains libffmpegJNI.so for all 4 ABIs ..."
for abi in armeabi-v7a arm64-v8a x86 x86_64; do
  unzip -l "$OUTPUT_AAR" "jni/$abi/libffmpegJNI.so" > /dev/null || {
    echo "MISSING jni/$abi/libffmpegJNI.so in the AAR" >&2
    exit 1
  }
  echo "  ok jni/$abi/libffmpegJNI.so"
done
ls -l "$OUTPUT_AAR"
echo "FFmpeg audio extension AAR ready: $OUTPUT_AAR"
