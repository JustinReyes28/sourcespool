#!/usr/bin/env python3
import argparse
import hashlib
import io
import json
import os
import re
import stat
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ANDROID_SYSTEM_NDK_LIBS = {
    "libc.so",
    "libm.so",
    "libdl.so",
    "libz.so",
    "liblog.so",
    "libandroid.so",
    "libOpenSLES.so",
    "libmediandk.so",
    "libjnigraphics.so",
    "libEGL.so",
    "libGLESv1_CM.so",
    "libGLESv2.so",
    "libGLESv3.so",
    "libvulkan.so",
    "libaaudio.so",
    "libcamera2ndk.so",
    "libnativewindow.so",
    "libsync.so",
    "libneuralnetworks.so",
    "libbinder_ndk.so",
    "libstdc++.so",
}

PAGE_16KB = 0x4000
ELF_MAGIC = b"\x7fELF"
ZIP_MAGIC = b"PK\x03\x04"


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def is_elf_file(path: Path) -> bool:
    if path.is_symlink() or not path.is_file():
        return False
    try:
        with path.open("rb") as fh:
            return fh.read(4) == ELF_MAGIC
    except OSError:
        return False


def is_zip_bytes(data: bytes) -> bool:
    return data[:4] == ZIP_MAGIC


def extract_zip_preserving_links(zip_bytes: bytes, dest_dir: Path) -> tuple[list[str], set[str]]:
    names: list[str] = []
    symlinks: set[str] = set()
    with zipfile.ZipFile(io.BytesIO(zip_bytes)) as zf:
        for info in zf.infolist():
            if info.is_dir():
                (dest_dir / info.filename).mkdir(parents=True, exist_ok=True)
                continue
            target = (dest_dir / info.filename).resolve()
            if not str(target).startswith(str(dest_dir.resolve())):
                raise RuntimeError(f"Unsafe zip path: {info.filename}")
            target.parent.mkdir(parents=True, exist_ok=True)
            mode = (info.external_attr >> 16) & 0o170000
            if mode == stat.S_IFLNK:
                link_target = zf.read(info.filename).decode("utf-8", errors="replace")
                if target.exists() or target.is_symlink():
                    target.unlink()
                os.symlink(link_target, target)
                symlinks.add(info.filename)
            else:
                data = zf.read(info.filename)
                target.write_bytes(data)
            names.append(info.filename)
    return names, symlinks


def inspect_elf(path: Path) -> dict:
    load_proc = subprocess.run(
        ["readelf", "-lW", str(path)],
        capture_output=True,
        text=True,
        check=True,
    )
    dyn_proc = subprocess.run(
        ["readelf", "-dW", str(path)],
        capture_output=True,
        text=True,
        check=True,
    )

    loads = []
    for line in load_proc.stdout.splitlines():
        stripped = line.strip()
        if not stripped.startswith("LOAD "):
            continue
        parts = stripped.split()
        # LOAD Offset VirtAddr PhysAddr FileSiz MemSiz Flg Align...
        if len(parts) < 8:
            continue
        offset = int(parts[1], 16)
        vaddr = int(parts[2], 16)
        align = int(parts[-1], 16)
        vaddr_offset_ok = (vaddr % PAGE_16KB) == (offset % PAGE_16KB)
        align_ok = align >= PAGE_16KB
        loads.append(
            {
                "offset": hex(offset),
                "vaddr": hex(vaddr),
                "align": hex(align),
                "alignBytes": align,
                "alignOk": align_ok,
                "vaddrOffsetModuloOk": vaddr_offset_ok,
            }
        )

    needed = []
    soname = None
    for line in dyn_proc.stdout.splitlines():
        if "(NEEDED)" in line:
            match = re.search(r"Shared library:\s*\[([^\]]+)\]", line)
            if match:
                needed.append(match.group(1))
        elif "(SONAME)" in line:
            match = re.search(r"Library soname:\s*\[([^\]]+)\]", line)
            if match:
                soname = match.group(1)

    min_align = min((seg["alignBytes"] for seg in loads), default=0)
    passed_16kb = bool(loads) and all(
        seg["alignOk"] and seg["vaddrOffsetModuloOk"] for seg in loads
    )
    return {
        "soname": soname,
        "minAlignBytes": min_align,
        "minAlignHex": hex(min_align) if min_align else "0x0",
        "passed16Kb": passed_16kb,
        "loadCount": len(loads),
        "loads": loads,
        "needed": needed,
    }


def inspect_ytdlp_zipapp(raw_bytes: bytes) -> dict:
    info = {
        "present": True,
        "bytes": len(raw_bytes),
        "sha256": sha256_bytes(raw_bytes),
        "version": None,
        "ejsFiles": [],
        "hasEjsSupport": False,
    }
    try:
        with zipfile.ZipFile(io.BytesIO(raw_bytes)) as zf:
            names = zf.namelist()
            if "yt_dlp/version.py" in names:
                ver_text = zf.read("yt_dlp/version.py").decode("utf-8", errors="replace")
                m = re.search(r"__version__\s*=\s*['\"]([^'\"]+)['\"]", ver_text)
                if m:
                    info["version"] = m.group(1)
            ejs_hits = [
                n
                for n in names
                if "yt_dlp_ejs" in n or "/ejs" in n.lower() or "ejs/" in n.lower()
            ]
            info["ejsFiles"] = sorted(ejs_hits)[:50]
            info["ejsFileCount"] = len(ejs_hits)
            info["hasEjsSupport"] = any("yt_dlp_ejs" in n for n in names)
    except Exception as exc:
        info["error"] = str(exc)
    return info


def audit_apk(apk_path: Path) -> dict:
    if not apk_path.is_file():
        raise FileNotFoundError(f"APK not found: {apk_path}")

    apk_bytes = apk_path.stat().st_size
    apk_sha256 = sha256_bytes(apk_path.read_bytes())

    arm64_entries = []
    abis_found = set()
    provided_libs = set(ANDROID_SYSTEM_NDK_LIBS)
    elf_records = []
    ytdlp_info = {"present": False}
    uses_legacy_extract_check = []
    nested_symlinks: dict[str, set[str]] = {}

    with tempfile.TemporaryDirectory(prefix="sourcespool-apk-audit-") as tmp:
        tmp_dir = Path(tmp)
        with zipfile.ZipFile(apk_path) as apk_zip:
            for zinfo in apk_zip.infolist():
                if zinfo.filename.startswith("lib/") and not zinfo.is_dir():
                    parts = zinfo.filename.split("/")
                    if len(parts) >= 2:
                        abis_found.add(parts[1])

                if zinfo.filename == "res/raw/ytdlp":
                    ytdlp_info = inspect_ytdlp_zipapp(apk_zip.read(zinfo.filename))

                if zinfo.filename.startswith("lib/arm64-v8a/") and not zinfo.is_dir():
                    raw = apk_zip.read(zinfo.filename)
                    rel_name = zinfo.filename[len("lib/arm64-v8a/") :]
                    uses_legacy_extract_check.append(
                        {
                            "name": rel_name,
                            "compressType": zinfo.compress_type,
                            "compressedBytes": zinfo.compress_size,
                            "uncompressedBytes": zinfo.file_size,
                        }
                    )
                    arm64_entries.append(
                        {
                            "name": rel_name,
                            "compressedBytes": zinfo.compress_size,
                            "uncompressedBytes": zinfo.file_size,
                            "sha256": sha256_bytes(raw),
                            "isZipArchive": is_zip_bytes(raw),
                        }
                    )

                    out_path = tmp_dir / "top" / rel_name
                    out_path.parent.mkdir(parents=True, exist_ok=True)
                    out_path.write_bytes(raw)
                    provided_libs.add(Path(rel_name).name)

                    if is_zip_bytes(raw):
                        nested_dir = tmp_dir / "nested" / rel_name
                        nested_dir.mkdir(parents=True, exist_ok=True)
                        nested_names, symlinks = extract_zip_preserving_links(raw, nested_dir)
                        nested_symlinks[rel_name] = symlinks
                        for n in nested_names:
                            base = Path(n).name
                            if ".so" in base:
                                provided_libs.add(base)

        # Scan top-level arm64-v8a binaries
        top_root = tmp_dir / "top"
        if top_root.exists():
            for path in sorted(top_root.rglob("*")):
                if is_elf_file(path):
                    rel = path.relative_to(top_root).as_posix()
                    meta = inspect_elf(path)
                    if meta["soname"]:
                        provided_libs.add(meta["soname"])
                    elf_records.append(
                        {
                            "container": "apk/lib/arm64-v8a",
                            "path": rel,
                            "bytes": path.stat().st_size,
                            **meta,
                        }
                    )

        # Scan nested zip binaries (libpython.zip.so, libffmpeg.zip.so, etc.)
        nested_root = tmp_dir / "nested"
        if nested_root.exists():
            for container_dir in sorted(nested_root.iterdir()):
                if not container_dir.is_dir():
                    continue
                for path in sorted(container_dir.rglob("*")):
                    if is_elf_file(path):
                        rel = path.relative_to(container_dir).as_posix()
                        meta = inspect_elf(path)
                        if meta["soname"]:
                            provided_libs.add(meta["soname"])
                        elf_records.append(
                            {
                                "container": container_dir.name,
                                "path": rel,
                                "bytes": path.stat().st_size,
                                **meta,
                            }
                        )

    failing_16kb = [
        {
            "container": rec["container"],
            "path": rec["path"],
            "minAlignHex": rec["minAlignHex"],
            "minAlignBytes": rec["minAlignBytes"],
        }
        for rec in elf_records
        if not rec["passed16Kb"]
    ]

    missing_needed = []
    for rec in elf_records:
        missing = [lib for lib in rec["needed"] if lib not in provided_libs]
        if missing:
            missing_needed.append(
                {
                    "container": rec["container"],
                    "path": rec["path"],
                    "missingLibs": missing,
                }
            )

    qjs_record = next(
        (rec for rec in elf_records if rec["container"] == "apk/lib/arm64-v8a" and rec["path"] == "libqjs.so"),
        None,
    )
    ffmpeg_libcxx_record = next(
        (
            rec
            for rec in elf_records
            if rec["container"] == "libffmpeg.zip.so" and rec["path"] == "usr/lib/libc++_shared.so"
        ),
        None,
    )

    symlink_counts = {k: len(v) for k, v in sorted(nested_symlinks.items())}
    ffmpeg_symlinks = nested_symlinks.get("libffmpeg.zip.so", set())
    avcodec_symlink_preserved = "usr/lib/libavcodec.so.61" in ffmpeg_symlinks
    key_symlinks_preserved = bool(ffmpeg_symlinks) and avcodec_symlink_preserved
    ffmpeg_libcxx_ok = ffmpeg_libcxx_record is not None and ffmpeg_libcxx_record["passed16Kb"]

    arm64_uncompressed_bytes = sum(e["uncompressedBytes"] for e in arm64_entries)
    blockers = []
    if failing_16kb:
        blockers.append(
            f"{len(failing_16kb)} ELF binaries fail 16 KB page-size alignment (0x4000)"
        )
    if missing_needed:
        blockers.append(
            f"{len(missing_needed)} ELF binaries declare missing DT_NEEDED shared libraries"
        )
    if not ffmpeg_libcxx_ok:
        blockers.append(
            "libffmpeg.zip.so does not contain a 16 KB-aligned usr/lib/libc++_shared.so"
        )
    if not key_symlinks_preserved:
        blockers.append(
            "Nested zip symlinks (including usr/lib/libavcodec.so.61 in libffmpeg.zip.so) are not preserved"
        )
    if qjs_record is None:
        blockers.append("QuickJS runtime libqjs.so is missing from lib/arm64-v8a")
    if not ytdlp_info.get("hasEjsSupport"):
        blockers.append("Bundled yt-dlp zipapp lacks yt_dlp_ejs package")

    return {
        "apkPath": str(apk_path),
        "apkBytes": apk_bytes,
        "apkSha256": apk_sha256,
        "abisFound": sorted(abis_found),
        "arm64UncompressedBytes": arm64_uncompressed_bytes,
        "arm64Entries": arm64_entries,
        "quickJs": {
            "present": qjs_record is not None,
            "passed16Kb": qjs_record["passed16Kb"] if qjs_record else False,
            "minAlignHex": qjs_record["minAlignHex"] if qjs_record else None,
        },
        "ffmpegSelfContainedLibcxx": {
            "present": ffmpeg_libcxx_record is not None,
            "passed16Kb": ffmpeg_libcxx_record["passed16Kb"] if ffmpeg_libcxx_record else False,
            "minAlignHex": ffmpeg_libcxx_record["minAlignHex"] if ffmpeg_libcxx_record else None,
        },
        "symlinkCounts": symlink_counts,
        "keySymlinksPreserved": {
            "libffmpegZipHasSymlinks": bool(ffmpeg_symlinks),
            "libavcodecSo61Symlink": avcodec_symlink_preserved,
            "passed": key_symlinks_preserved,
        },
        "ytDlpZipapp": ytdlp_info,
        "elfBinaryCount": len(elf_records),
        "elf16KbPassedCount": sum(1 for r in elf_records if r["passed16Kb"]),
        "elf16KbFailedCount": len(failing_16kb),
        "failing16Kb": failing_16kb,
        "missingNeededCount": len(missing_needed),
        "missingNeeded": missing_needed,
        "blockers": blockers,
    }


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Audit built arm64-v8a APK for 16 KB page alignment, DT_NEEDED libs, QuickJS, and yt-dlp EJS."
    )
    parser.add_argument("apk", type=Path, help="Path to built APK")
    parser.add_argument("--json-out", type=Path, default=None, help="Optional JSON report path")
    parser.add_argument(
        "--strict",
        action="store_true",
        help="Exit non-zero if any native compatibility or EJS blocker is detected",
    )
    args = parser.parse_args()

    report = audit_apk(args.apk)
    if args.json_out is not None:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    print(f"APK: {report['apkPath']} ({report['apkBytes']:,} bytes)")
    print(f"ABIs: {', '.join(report['abisFound'])}")
    print(f"arm64-v8a uncompressed payload: {report['arm64UncompressedBytes']:,} bytes")
    print(
        f"ELF binaries audited: {report['elfBinaryCount']} "
        f"(16KB-OK={report['elf16KbPassedCount']}, 16KB-FAIL={report['elf16KbFailedCount']})"
    )
    print(
        f"QuickJS libqjs.so: present={report['quickJs']['present']}, "
        f"16KB-OK={report['quickJs']['passed16Kb']} ({report['quickJs']['minAlignHex']})"
    )
    print(
        f"libffmpeg.zip.so libc++_shared.so: present={report['ffmpegSelfContainedLibcxx']['present']}, "
        f"16KB-OK={report['ffmpegSelfContainedLibcxx']['passed16Kb']} "
        f"({report['ffmpegSelfContainedLibcxx']['minAlignHex']})"
    )
    print(
        f"Nested symlinks: {report['symlinkCounts']}, "
        f"keySymlinksPreserved={report['keySymlinksPreserved']['passed']}"
    )
    print(
        f"yt-dlp zipapp: version={report['ytDlpZipapp'].get('version')}, "
        f"hasEjsSupport={report['ytDlpZipapp'].get('hasEjsSupport')}"
    )
    if report["failing16Kb"]:
        print("16 KB alignment failures:")
        for item in report["failing16Kb"]:
            print(f"  - [{item['container']}] {item['path']} (minAlign={item['minAlignHex']})")
    if report["missingNeeded"]:
        print("Missing DT_NEEDED libraries:")
        for item in report["missingNeeded"]:
            print(
                f"  - [{item['container']}] {item['path']} -> missing {', '.join(item['missingLibs'])}"
            )
    if report["blockers"]:
        print("Blockers:")
        for b in report["blockers"]:
            print(f"  * {b}")

    if args.strict and report["blockers"]:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
