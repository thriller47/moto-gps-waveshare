#!/usr/bin/env bash
# Called automatically by the debug Gradle task. Leaves the previous cache,
# frozen AAR and the previously validated production wrapper entirely alone.
set -euo pipefail
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)
OUT=${1:-"$ROOT/platforms/android/app/build/mn06/valhalla-mobile-mn06.aar"}
[[ "$OUT" = /* ]] || OUT="$ROOT/$OUT"
WRAPPER=${MOTO_MN06_WRAPPER_ROOT:-"$HOME/MotoGPS/experiments/valhalla-mobile-street-hint"}
PIN_WRAP=d03c3f51925f9e0211013a6e90a69dd216654810
PIN_ENGINE=abbd278e78696df3ddb40388db770369ba7d7d19
PIN_VCPKG=9eec002df1cd109f8f104cd966a763daf9751489
ABI=arm64-v8a
CACHE="$WRAPPER/build/android/$ABI/wrapper"
die(){ echo "MN06: $*" >&2; exit 2; }
[[ -f "$CACHE/CMakeCache.txt" ]] || die "Configurazione ARM64 originale mancante: $CACHE"
[[ $(git -C "$WRAPPER" rev-parse HEAD) == "$PIN_WRAP" ]] || die "Wrapper non al pin 0.6.6"
[[ $(git -C "$WRAPPER/src/valhalla" rev-parse HEAD) == "$PIN_ENGINE" ]] || die "Engine non al pin abbd278e"
[[ $(git -C "$WRAPPER/vcpkg" rev-parse HEAD) == "$PIN_VCPKG" ]] || die "vcpkg non al pin del bundle"
# Ignore the intentionally different Valhalla submodule in the wrapper root,
# but require exact tracked files in the wrapper, engine and vcpkg.
[[ -z $(git -C "$WRAPPER" status --porcelain --ignore-submodules=all --untracked-files=no) ]] || die "Wrapper modificato"
[[ -z $(git -C "$WRAPPER/src/valhalla" status --porcelain --untracked-files=no) ]] || die "Engine o submodule modificati"
[[ -z $(git -C "$WRAPPER/vcpkg" status --porcelain --untracked-files=no) ]] || die "vcpkg modificato"
if git -C "$WRAPPER/src/valhalla" submodule status --recursive | grep -qE '^[-+U]'; then
  die "Submodule Valhalla non allineati"
fi
cache_value(){ sed -n "s/^${1}:[^=]*=//p" "$CACHE/CMakeCache.txt" | head -n1; }
[[ $(cache_value ANDROID_ABI) == "$ABI" ]] || die "Cache non ARM64"
INSTALLED=$(cache_value VCPKG_INSTALLED_DIR)
[[ -n "$INSTALLED" ]] || INSTALLED="$CACHE/vcpkg_installed"
[[ -f "$INSTALLED/vcpkg/status" && -d "$INSTALLED/arm64-android/lib" ]] ||
  die "Dipendenze vcpkg ARM64 non installate: $INSTALLED"
# Restore the *Linux* NDK environment before any configure. Windows SDK NDK
# cannot be used by Linux vcpkg/clang; check executable and exact NDK revision.
NDK=""
for candidate in "${MOTO_MN06_NDK:-}" "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" \
  "$(cache_value CMAKE_ANDROID_NDK)" "$(cache_value ANDROID_NDK)" \
  "$HOME/android-sdk/ndk/android-ndk-r29" "$HOME/android-sdk/ndk/29.0.14206865"; do
  [[ -n "$candidate" && -f "$candidate/source.properties" ]] || continue
  [[ -x "$candidate/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" ]] || continue
  grep -Eq '^Pkg\.Revision[[:space:]]*=[[:space:]]*29\.0\.14206865[[:space:]]*$' "$candidate/source.properties" || continue
  NDK=$(realpath "$candidate"); break
done
[[ -n "$NDK" ]] || die "NDK Linux r29 (29.0.14206865) non trovato. Impostare MOTO_MN06_NDK."
export ANDROID_NDK_HOME="$NDK" ANDROID_NDK_ROOT="$NDK" VCPKG_ROOT="$WRAPPER/vcpkg"
export VCPKG_MAX_CONCURRENCY=2
LLVM="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
"$LLVM/clang" --version | head -n1
# One persistent *separate* Linux build tree. No manifest-install: vcpkg
# already has its dependencies. A missing package is an explicit error.
BUILD="${MOTO_MN06_BUILD_DIR:-$HOME/motogps-build/MN06-wrapper-arm64}"
[[ $(realpath -m "$BUILD") != "$(realpath "$CACHE")" ]] || die "Non usare la cache originale come output"
mkdir -p "$BUILD" "$(dirname "$OUT")"
# Prevent two Studio/launcher builds using the same CMake cache simultaneously.
exec 9>"$BUILD/.mn06.lock"
flock 9
ORIGINAL="$ROOT/third_party/valhalla-next/maven/io/github/rallista/valhalla-mobile/0.6.6-moto-abbd278e/valhalla-mobile-0.6.6-moto-abbd278e"
ARGS=(
  -S "$WRAPPER/src" -B "$BUILD"
  "-DCMAKE_TOOLCHAIN_FILE=$WRAPPER/vcpkg/scripts/buildsystems/vcpkg.cmake"
  "-DVCPKG_CHAINLOAD_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake"
  "-DVCPKG_OVERLAY_TRIPLETS=$WRAPPER/triplets"
  "-DVCPKG_TARGET_TRIPLET=arm64-android"
  "-DVCPKG_INSTALLED_DIR=$INSTALLED"
  "-DVCPKG_MANIFEST_INSTALL=OFF"
  "-DANDROID_ABI=$ABI" "-DCMAKE_BUILD_TYPE=Release"
  "-DCMAKE_PROJECT_valhalla-mobile_INCLUDE=$HERE/hook.cmake"
  "-DMN06_SOURCE=$HERE" "-DMN06_OUTPUT=$BUILD/mn06-out"
)
# Match the prior Android ABI/API/STL and host triplet if explicitly set.
for key in ANDROID_PLATFORM ANDROID_STL VCPKG_HOST_TRIPLET; do
  value=$(cache_value "$key")
  [[ -z "$value" ]] || ARGS+=("-D$key=$value")
done
echo "MN06: NDK=$NDK"
echo "MN06: vcpkg installed=$INSTALLED (no install)"
echo "MN06: isolated build=$BUILD"
cmake "${ARGS[@]}"
cmake --build "$BUILD" --config Release --target valhalla-wrapper --parallel 2
LIB="$BUILD/mn06-out/libvalhalla-wrapper.so"
[[ -s "$LIB" ]] || die "libvalhalla-wrapper.so non prodotta"
STRIPPED="$BUILD/mn06-out/libvalhalla-wrapper-stripped.so"
cp "$LIB" "$STRIPPED"
"$LLVM/llvm-strip" --strip-unneeded "$STRIPPED"
python3 "$HERE/package_mn06.py" --base "$ORIGINAL.aar" --pom "$ORIGINAL.pom" \
  --native "$STRIPPED" --llvm-bin "$LLVM" --out "$OUT"
