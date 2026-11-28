#!/bin/bash
# Runs inside the codex-wake container. Cross-builds codex-code-mode-host for 32-bit ARM
# Android with V8 compiled from source (rusty_v8 publishes no armv7 prebuilt).
# Log: /build/codemode.log, exit code: /build/codemode.exit, output: /build/out-codemode/.
set -euo pipefail
# V8's armv7 snapshot tools are built and run as 32-bit x86 programs.
[ -e /lib/ld-linux.so.2 ] || { echo "needs i386 libc: as root, dpkg --add-architecture i386;" \
    "apt-get update; apt-get install -y libc6:i386 libgcc-s1:i386 libstdc++6:i386"; exit 2; }
REG=/build/cargo/registry/src/index.crates.io-1949cf8c6b5b557f
SRC=/src/codex-rs
VEND=/src/v8-armv7
N=/work/android-ndk-r27d
L=$N/toolchains/llvm/prebuilt/linux-x86_64/bin
T=armv7-linux-androideabi

# 1. Local copy of the v8 crate. Its Android cross block maps every arch other than
#    x86_64/aarch64 to "unknown", overriding the correct ARM block above it.
[ -d $VEND ] || cp -a $REG/v8-152.2.0 $VEND
cd $VEND
if ! grep -q '} else if target_arch == "arm" {' build.rs; then
    perl -0pi -e 's/(    \} else if target_arch == "aarch64" \{\n      "arm64"\n)(    \} else \{\n      "unknown")/$1    } else if target_arch == "arm" {\n      "arm"\n$2/' build.rs
fi
grep -q '} else if target_arch == "arm" {' build.rs
# cppgc allows at most 2 * sizeof(void*) alignment: 8 on 32-bit, so the 16-byte path cannot
# exist there. Without it a 16-aligned request returns null, as one above 16 already does.
if ! grep -q 'UINTPTR_MAX > 0xFFFFFFFFu' src/binding.cc; then
    perl -0pi -e 's/(class alignas\(16\) RustObjButAlign16 : public RustObj \{\};\n)/#if UINTPTR_MAX > 0xFFFFFFFFu\n$1#endif\n/; s/(  if \(alignment <= 16\) \{\n    return cppgc::MakeGarbageCollected<RustObjButAlign16>\(\n        heap->GetAllocationHandle\(\), cppgc::AdditionalBytes\(size\)\);\n  \}\n)/#if UINTPTR_MAX > 0xFFFFFFFFu\n$1#endif\n/' src/binding.cc
fi
[ "$(grep -c 'UINTPTR_MAX > 0xFFFFFFFFu' src/binding.cc)" = 2 ]
# Current Rust stores TypeId as pointers, so on 32-bit it is 4-aligned. It is only a HashMap
# key here (context.rs), so its alignment does not matter; the size check stays.
grep -q 'align_of::<TypeId>() == align_of::<usize>()' src/isolate.rs ||
    perl -0pi -e 's/(      \|\| align_of::<TypeId>\(\) == align_of::<u128>\(\)\n)/$1      || align_of::<TypeId>() == align_of::<usize>()\n/' src/isolate.rs
grep -q 'align_of::<TypeId>() == align_of::<usize>()' src/isolate.rs
# Chromium's Android GN files expect what gclient would have written: an NDK at
# third_party/android_toolchain/ndk and android_ndk_version in gclient_args.gni.
# build.rs downloads r26c to third_party/android_ndk and runs no gclient.
mkdir -p third_party/android_toolchain
[ -e third_party/android_toolchain/ndk ] || ln -s ../android_ndk third_party/android_toolchain/ndk
grep -q '^android_ndk_version' build/config/gclient_args.gni ||
    echo 'android_ndk_version = "r26c"' >> build/config/gclient_args.gni
# The crate ships build/android without these test-runner dependency lists; GN reads them
# while loading //v8/tools, though nothing native depends on them.
for f in apk_operations devil_chromium pylib/results/presentation/test_results_presentation \
         resource_sizes test_runner test_wrapper/logdog_wrapper; do
    [ -e build/android/$f.pydeps ] || { mkdir -p "$(dirname build/android/$f)"; : > build/android/$f.pydeps; }
done
# ICU wants third_party/icu/android/icudtl.dat, which the crate does not ship. Codex
# replaces ICU data at startup (v8_init.rs, set_common_data_78), so the smallest set will do.
# The x86 snapshot toolchain wants common/ as well.
for d in android common; do
    [ -e third_party/icu/$d/icudtl.dat ] || {
        mkdir -p third_party/icu/$d
        cp third_party/icu/flutter_desktop/icudtl.dat third_party/icu/$d/icudtl.dat; }
done
# Host build tools (x64) need their own sysroot; build.rs fetches only i386 and arm.
ls -d build/linux/debian_*_amd64-sysroot >/dev/null 2>&1 ||
    python3 build/linux/sysroot_scripts/install-sysroot.py --arch=amd64

# 2. Use it, and drop the V8 sandbox on 32-bit ARM (it needs 64-bit pointer compression).
cd $SRC
grep -q '^v8 = { path = "../v8-armv7" }' Cargo.toml ||
    sed -i 's|^# Experiment: omitted unused rusty_v8 git override on armv7$|&\nv8 = { path = "../v8-armv7" }|' Cargo.toml
grep -q '^v8 = { path = "../v8-armv7" }' Cargo.toml
python3 - <<'EOF'
p = "code-mode-runtime/Cargo.toml"
s = open(p).read()
old = 'v8 = { workspace = true, features = ["v8_enable_sandbox"] }\n'
if "no V8 sandbox there" not in s:
    s = s.replace(old, "")
    s += '''
# 32-bit ARM has no pointer compression, so no V8 sandbox there. Code cells still run;
# plugin UI isolates refuse to start without it (ui/mod.rs).
[target.'cfg(not(all(target_os = "android", target_arch = "arm")))'.dependencies]
v8 = { workspace = true, features = ["v8_enable_sandbox"] }

[target.'cfg(all(target_os = "android", target_arch = "arm"))'.dependencies]
v8 = { workspace = true }
'''
    open(p, "w").write(s)
EOF

# 3. Same toolchain as the release codex binary.
export CARGO_HOME=/build/cargo RUSTUP_TOOLCHAIN=1.100.0 CARGO_TARGET_DIR=/build/target-armv7
export CARGO_PROFILE_RELEASE_DEBUG=0 CARGO_INCREMENTAL=0 RUST_MIN_STACK=8388608
# Chromium builds V8 for API 29 (default_min_sdk_version): native ELF TLS and strtod_l. So this
# binary links at 29 and needs Android 10+; codex itself stays at 24. The A10e runs Android 11.
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$L/armv7a-linux-androideabi29-clang"
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_RUSTFLAGS="-C link-arg=-Wl,--enable-new-dtags,-rpath=/data/data/com.termux/files/usr/lib"
export CC_armv7_linux_androideabi="$L/armv7a-linux-androideabi24-clang"
export CXX_armv7_linux_androideabi="$L/armv7a-linux-androideabi24-clang++"
export AR_armv7_linux_androideabi="$L/llvm-ar"
export ANDROID_NDK_HOME="$N" ANDROID_NDK_ROOT="$N" OPENSSL_DIR=/work/termux-openssl OPENSSL_NO_VENDOR=1
export V8_FROM_SOURCE=1 PRINT_GN_ARGS=1
# Temporal is built from Chromium-vendored Rust crates (ICU4X, temporal_rs) that the crate
# does not ship. Code mode works without it; only the `Temporal` global goes missing.
export EXTRA_GN_ARGS="v8_enable_temporal_support=false"
# Chromium's libc++ headers need libclang 21+ (Debian 13 has 19). From apt.llvm.org, as root:
#   llvm-toolchain-trixie-21 main; apt-get install libclang1-21 libclang-common-21-dev
export LIBCLANG_PATH=/usr/lib/llvm-21/lib
[ -e $LIBCLANG_PATH/libclang-21.so.1 ] || { echo "needs libclang 21 in $LIBCLANG_PATH"; exit 2; }
# build.rs gives bindgen no Android headers.
export BINDGEN_EXTRA_CLANG_ARGS_armv7_linux_androideabi="--sysroot=$N/toolchains/llvm/prebuilt/linux-x86_64/sysroot"

start=$(date +%s)
echo "code-mode-host build start $(date -u) jobs=${JOBS:=4}"
timeout 28800 cargo build --release --offline --target $T -p codex-code-mode-host \
    --bin codex-code-mode-host -j "$JOBS"
echo "compiled in $(( $(date +%s) - start ))s"
mkdir -p /build/out-codemode
"$L/llvm-strip" --strip-all -o /build/out-codemode/codex-code-mode-host \
    $CARGO_TARGET_DIR/$T/release/codex-code-mode-host
"$L/llvm-readelf" -h -d /build/out-codemode/codex-code-mode-host |
    grep -E "Class|Machine|NEEDED|RUNPATH"
ls -l /build/out-codemode/
