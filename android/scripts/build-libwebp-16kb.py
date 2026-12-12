#!/usr/bin/env python3
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
from pathlib import Path

DEFAULT_URL = "https://github.com/webmproject/libwebp/archive/refs/tags/v1.6.0.tar.gz"
EXPECTED_TARBALL_SHA256 = "93a852c2b3efafee3723efd4636de855b46f9fe1efddd607e1f42f60fc8f2136"
PAGE_16KB = 0x4000

TARGETS = [
    ("sharpyuv", "libsharpyuv.so"),
    ("webp", "libwebp.so"),
    ("webpdecoder", "libwebpdecoder.so"),
    ("webpdemux", "libwebpdemux.so"),
    ("libwebpmux", "libwebpmux.so"),
]

ALLOWED_NEEDED = {"libc.so", "libm.so", "libdl.so", "libsharpyuv.so", "libwebp.so"}

REQUIRED_LIBAVCODEC_WEBP_SYMBOLS = {
    "WebPAnimEncoderAdd",
    "WebPAnimEncoderAssemble",
    "WebPAnimEncoderDelete",
    "WebPAnimEncoderNewInternal",
    "WebPAnimEncoderOptionsInitInternal",
    "WebPCleanupTransparentArea",
    "WebPConfigInitInternal",
    "WebPEncode",
    "WebPFree",
    "WebPMemoryWrite",
    "WebPMemoryWriterClear",
    "WebPMemoryWriterInit",
    "WebPPictureFree",
    "WebPPictureInitInternal",
    "WebPValidateConfig",
}


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def verify_elf(path: Path, expected_soname: str) -> dict:
    load_out = subprocess.run(
        ["readelf", "-lW", str(path)],
        capture_output=True,
        text=True,
        check=True,
    ).stdout
    dyn_out = subprocess.run(
        ["readelf", "-dW", str(path)],
        capture_output=True,
        text=True,
        check=True,
    ).stdout
    syms_out = subprocess.run(
        ["readelf", "--dyn-syms", "-W", str(path)],
        capture_output=True,
        text=True,
        check=True,
    ).stdout

    loads = []
    for line in load_out.splitlines():
        s = line.strip()
        if not s.startswith("LOAD "):
            continue
        parts = s.split()
        if len(parts) < 8:
            continue
        offset = int(parts[1], 16)
        vaddr = int(parts[2], 16)
        align = int(parts[-1], 16)
        if align < PAGE_16KB or (vaddr % PAGE_16KB) != (offset % PAGE_16KB):
            raise RuntimeError(
                f"{path.name}: LOAD segment failed 16 KB check "
                f"(offset={hex(offset)}, vaddr={hex(vaddr)}, align={hex(align)})"
            )
        loads.append({"offset": hex(offset), "vaddr": hex(vaddr), "align": hex(align)})
    if not loads:
        raise RuntimeError(f"{path.name}: no LOAD segments found")

    soname = None
    needed = []
    for line in dyn_out.splitlines():
        if "(SONAME)" in line:
            m = re.search(r"Library soname:\s*\[([^\]]+)\]", line)
            if m:
                soname = m.group(1)
        elif "(NEEDED)" in line:
            m = re.search(r"Shared library:\s*\[([^\]]+)\]", line)
            if m:
                needed.append(m.group(1))

    if soname != expected_soname:
        raise RuntimeError(
            f"{path.name}: expected SONAME '{expected_soname}', got '{soname}'"
        )
    unexpected = [lib for lib in needed if lib not in ALLOWED_NEEDED]
    if unexpected:
        raise RuntimeError(f"{path.name}: unexpected NEEDED libs: {unexpected}")

    exported_syms = set()
    for line in syms_out.splitlines():
        parts = line.split()
        if len(parts) >= 8 and "UND" not in parts and ("GLOBAL" in parts or "WEAK" in parts):
            exported_syms.add(parts[-1].split("@")[0])

    min_align = min(int(l["align"], 16) for l in loads)
    return {
        "name": path.name,
        "bytes": path.stat().st_size,
        "sha256": sha256_file(path),
        "soname": soname,
        "needed": needed,
        "minAlignHex": hex(min_align),
        "exportedSymbols": exported_syms,
    }


def strip_version_properties(cmake_lists: Path) -> None:
    text = cmake_lists.read_text(encoding="utf-8")
    pattern = re.compile(
        r"set_target_properties\(\s*\$\{TARGET_NAME\}\s+PROPERTIES\s+VERSION\s+[^\)]+?\)",
        re.DOTALL,
    )
    new_text, count = pattern.subn(
        "# Unversioned Android SONAME patched by build-libwebp-16kb.py",
        text,
    )
    if count == 0:
        raise RuntimeError(f"Could not locate set_target_properties VERSION/SOVERSION block in {cmake_lists}")
    cmake_lists.write_text(new_text, encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Build 16 KB-aligned libwebp 1.6.0 arm64-v8a shared libraries using Android NDK."
    )
    parser.add_argument(
        "--ndk",
        type=Path,
        default=Path(os.environ.get("ANDROID_HOME", "/opt/android-sdk")) / "ndk/27.3.13750724",
        help="Path to Android NDK root",
    )
    parser.add_argument(
        "--out",
        type=Path,
        default=Path(__file__).resolve().parents[1] / "native-patches/arm64-v8a",
        help="Output directory for verified stripped .so files and MANIFEST.json",
    )
    parser.add_argument("--tarball", type=Path, default=None, help="Optional local libwebp tarball")
    parser.add_argument("--url", default=DEFAULT_URL, help="Source tarball URL")
    args = parser.parse_args()

    toolchain = args.ndk / "build/cmake/android.toolchain.cmake"
    llvm_strip = args.ndk / "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
    if not toolchain.is_file():
        raise FileNotFoundError(f"NDK toolchain file not found: {toolchain}")
    if not llvm_strip.is_file():
        raise FileNotFoundError(f"NDK llvm-strip not found: {llvm_strip}")

    with tempfile.TemporaryDirectory(prefix="libwebp-16kb-") as td:
        tmp = Path(td)
        tarball_path = args.tarball if args.tarball is not None else tmp / "libwebp-v1.6.0.tar.gz"
        if args.tarball is None:
            print(f"Downloading {args.url} ...")
            urllib.request.urlretrieve(args.url, tarball_path)

        tarball_sha256 = sha256_file(tarball_path)
        print(f"Tarball SHA-256: {tarball_sha256}")
        if EXPECTED_TARBALL_SHA256 is not None and tarball_sha256 != EXPECTED_TARBALL_SHA256:
            raise RuntimeError(
                f"Tarball SHA-256 mismatch: expected {EXPECTED_TARBALL_SHA256}, got {tarball_sha256}"
            )

        src_extract = tmp / "src"
        src_extract.mkdir()
        with tarfile.open(tarball_path, "r:gz") as tf:
            tf.extractall(src_extract, filter="data")

        src_roots = [p for p in src_extract.iterdir() if p.is_dir()]
        if len(src_roots) != 1:
            raise RuntimeError(f"Expected 1 extracted source root, got {src_roots}")
        src_dir = src_roots[0]

        # Ensure unversioned Android SONAMEs (e.g., libwebp.so instead of libwebp.so.7)
        strip_version_properties(src_dir / "CMakeLists.txt")

        build_dir = tmp / "build"
        build_dir.mkdir()
        cmake_cmd = [
            "cmake",
            "-S",
            str(src_dir),
            "-B",
            str(build_dir),
            "-G",
            "Ninja",
            f"-DCMAKE_TOOLCHAIN_FILE={toolchain}",
            "-DANDROID_ABI=arm64-v8a",
            "-DANDROID_PLATFORM=android-29",
            "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
            "-DCMAKE_BUILD_TYPE=Release",
            "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384",
            "-DCMAKE_PLATFORM_NO_VERSIONED_SONAME=ON",
            "-DBUILD_SHARED_LIBS=ON",
            "-DWEBP_BUILD_CWEBP=OFF",
            "-DWEBP_BUILD_DWEBP=OFF",
            "-DWEBP_BUILD_GIF2WEBP=OFF",
            "-DWEBP_BUILD_IMG2WEBP=OFF",
            "-DWEBP_BUILD_VWEBP=OFF",
            "-DWEBP_BUILD_WEBPINFO=OFF",
            "-DWEBP_BUILD_ANIM_UTILS=OFF",
            "-DWEBP_BUILD_EXTRAS=OFF",
            "-DWEBP_BUILD_LIBWEBPMUX=ON",
            "-DWEBP_BUILD_WEBPMUX=OFF",
        ]
        subprocess.run(cmake_cmd, check=True)
        subprocess.run(
            ["cmake", "--build", str(build_dir), "--target", *[t[0] for t in TARGETS]],
            check=True,
        )

        args.out.mkdir(parents=True, exist_ok=True)
        all_webp_mux_symbols: set[str] = set()
        manifest_files = []

        for _, so_name in TARGETS:
            built_candidates = [
                p for p in build_dir.rglob(so_name) if p.is_file() and not p.is_symlink()
            ]
            if not built_candidates:
                raise FileNotFoundError(f"Built shared library not found: {so_name}")
            built = built_candidates[0]
            dest = args.out / so_name
            shutil.copy2(built, dest)
            subprocess.run([str(llvm_strip), "--strip-unneeded", str(dest)], check=True)
            os.chmod(dest, 0o644)

            info = verify_elf(dest, expected_soname=so_name)
            if so_name in {"libwebp.so", "libwebpmux.so"}:
                all_webp_mux_symbols |= info["exportedSymbols"]
            manifest_files.append(
                {
                    "name": info["name"],
                    "bytes": info["bytes"],
                    "sha256": info["sha256"],
                    "soname": info["soname"],
                    "needed": info["needed"],
                    "minAlignHex": info["minAlignHex"],
                }
            )

        missing_syms = sorted(REQUIRED_LIBAVCODEC_WEBP_SYMBOLS - all_webp_mux_symbols)
        if missing_syms:
            raise RuntimeError(
                f"Missing libavcodec required WebP symbols in built libraries: {missing_syms}"
            )

        manifest = {
            "library": "libwebp",
            "version": "1.6.0",
            "license": "BSD-3-Clause",
            "sourceUrl": args.url,
            "tarballSha256": tarball_sha256,
            "abi": "arm64-v8a",
            "androidPlatform": "android-29",
            "ndkVersion": args.ndk.name,
            "linkerFlags": "-Wl,-z,max-page-size=16384",
            "verifiedLibavcodecSymbols": sorted(REQUIRED_LIBAVCODEC_WEBP_SYMBOLS),
            "files": manifest_files,
        }
        manifest_path = args.out / "MANIFEST.json"
        manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
        print(f"Wrote 5 verified 16 KB-aligned libraries and {manifest_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
