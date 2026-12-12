#!/usr/bin/env python3
import argparse
import hashlib
import io
import json
import os
import stat
import sys
import zipfile
from pathlib import Path

PATCHED_WEBP_LIBS = (
    "libsharpyuv.so",
    "libwebp.so",
    "libwebpdecoder.so",
    "libwebpdemux.so",
    "libwebpmux.so",
)

REMOVE_EXACT = {
    "usr/lib/libgnutls-dane.so",
    "usr/lib/libharfbuzz-cairo.so",
    "usr/lib/libv4l1.so",
    "usr/lib/libv4l2.so",
    "usr/lib/libv4l2rds.so",
    "usr/lib/libv4lconvert.so",
    "usr/lib/v4l1compat.so",
    "usr/lib/v4l2convert.so",
}

REMOVE_PREFIXES = ("usr/lib/libv4l/",)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def should_remove(name: str) -> bool:
    if name in REMOVE_EXACT:
        return True
    return any(name.startswith(prefix) for prefix in REMOVE_PREFIXES)


def clone_zipinfo(src: zipfile.ZipInfo, new_name: str | None = None) -> zipfile.ZipInfo:
    dst = zipfile.ZipInfo(
        filename=new_name or src.filename,
        date_time=src.date_time,
    )
    dst.compress_type = src.compress_type
    dst.create_system = src.create_system
    dst.create_version = src.create_version
    dst.extract_version = src.extract_version
    dst.flag_bits = src.flag_bits
    dst.volume = src.volume
    dst.internal_attr = src.internal_attr
    dst.external_attr = src.external_attr
    dst.comment = src.comment
    dst.extra = src.extra
    return dst


def load_verified_patches(patch_dir: Path) -> dict[str, bytes]:
    manifest_path = patch_dir / "MANIFEST.json"
    if not manifest_path.is_file():
        raise FileNotFoundError(f"Patch manifest not found: {manifest_path}")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    by_name = {entry["name"]: entry for entry in manifest.get("files", [])}

    patches: dict[str, bytes] = {}
    for so_name in PATCHED_WEBP_LIBS:
        entry = by_name.get(so_name)
        if entry is None:
            raise RuntimeError(f"Missing {so_name} in {manifest_path}")
        so_path = patch_dir / so_name
        data = so_path.read_bytes()
        actual = sha256_bytes(data)
        expected = entry["sha256"]
        if actual != expected:
            raise RuntimeError(
                f"{so_path} SHA-256 mismatch: expected {expected}, got {actual}"
            )
        patches[f"usr/lib/{so_name}"] = data
    return patches


def extract_libcxx_from_library_aar(library_aar: Path) -> tuple[zipfile.ZipInfo, bytes]:
    with zipfile.ZipFile(library_aar, "r") as aar_zip:
        py_zip_bytes = aar_zip.read("jni/arm64-v8a/libpython.zip.so")
    with zipfile.ZipFile(io.BytesIO(py_zip_bytes), "r") as py_zip:
        info = py_zip.getinfo("usr/lib/libc++_shared.so")
        data = py_zip.read(info)
        return clone_zipinfo(info), data


def patch_libffmpeg_zip(
    raw_zip_bytes: bytes,
    patches: dict[str, bytes],
    libcxx_info: zipfile.ZipInfo,
    libcxx_bytes: bytes,
) -> bytes:
    buf = io.BytesIO()
    seen_replaced: set[str] = set()
    has_libcxx = False

    with zipfile.ZipFile(io.BytesIO(raw_zip_bytes), "r") as src_zip:
        with zipfile.ZipFile(buf, "w") as dst_zip:
            for info in src_zip.infolist():
                name = info.filename
                if should_remove(name):
                    continue
                if name in patches:
                    new_info = clone_zipinfo(info)
                    new_info.create_system = 3  # Unix
                    new_info.external_attr = (0o100644 << 16)
                    new_info.compress_type = zipfile.ZIP_DEFLATED
                    dst_zip.writestr(new_info, patches[name])
                    seen_replaced.add(name)
                    continue
                if name == "usr/lib/libc++_shared.so":
                    has_libcxx = True
                dst_zip.writestr(clone_zipinfo(info), src_zip.read(info))

            if not has_libcxx:
                dst_zip.writestr(clone_zipinfo(libcxx_info), libcxx_bytes)

    missing_patches = sorted(set(patches.keys()) - seen_replaced)
    if missing_patches:
        raise RuntimeError(f"Expected WebP entries absent in libffmpeg.zip.so: {missing_patches}")

    patched_bytes = buf.getvalue()
    # Self-verify resulting inner archive integrity & symlinks
    with zipfile.ZipFile(io.BytesIO(patched_bytes), "r") as check_zip:
        if check_zip.testzip() is not None:
            raise RuntimeError("Corrupted entry detected in patched libffmpeg.zip.so")
        names = set(check_zip.namelist())
        for required in list(patches.keys()) + ["usr/lib/libc++_shared.so"]:
            if required not in names:
                raise RuntimeError(f"Missing required entry after patch: {required}")
        for name in names:
            if should_remove(name):
                raise RuntimeError(f"Orphan entry still present after patch: {name}")
        avcodec_link = check_zip.getinfo("usr/lib/libavcodec.so.61")
        if ((avcodec_link.external_attr >> 16) & 0o170000) != stat.S_IFLNK:
            raise RuntimeError("Symlink mode lost on usr/lib/libavcodec.so.61")

    return patched_bytes


def patch_aar(ffmpeg_aar: Path, library_aar: Path, patch_dir: Path, out_aar: Path) -> None:
    patches = load_verified_patches(patch_dir)
    libcxx_info, libcxx_bytes = extract_libcxx_from_library_aar(library_aar)

    out_aar.parent.mkdir(parents=True, exist_ok=True)
    tmp_out = out_aar.with_suffix(".aar.tmp")
    patched_inner = False

    with zipfile.ZipFile(ffmpeg_aar, "r") as src_aar:
        with zipfile.ZipFile(tmp_out, "w") as dst_aar:
            for info in src_aar.infolist():
                name = info.filename
                if name.startswith("jni/") and not name.startswith("jni/arm64-v8a/"):
                    continue
                if name == "jni/arm64-v8a/libffmpeg.zip.so":
                    patched_zip_bytes = patch_libffmpeg_zip(
                        src_aar.read(info),
                        patches=patches,
                        libcxx_info=libcxx_info,
                        libcxx_bytes=libcxx_bytes,
                    )
                    new_info = clone_zipinfo(info)
                    new_info.compress_type = info.compress_type
                    dst_aar.writestr(new_info, patched_zip_bytes)
                    patched_inner = True
                else:
                    dst_aar.writestr(clone_zipinfo(info), src_aar.read(info))

    if not patched_inner:
        tmp_out.unlink(missing_ok=True)
        raise RuntimeError(f"jni/arm64-v8a/libffmpeg.zip.so not found in {ffmpeg_aar}")

    os.replace(tmp_out, out_aar)
    print(f"Patched FFmpeg AAR written to {out_aar} ({out_aar.stat().st_size:,} bytes)")


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Patch upstream youtubedl-android FFmpeg AAR with 16 KB-aligned libwebp, libc++_shared.so, and clean DT_NEEDED."
    )
    parser.add_argument("--ffmpeg-aar", type=Path, required=True)
    parser.add_argument("--library-aar", type=Path, required=True)
    parser.add_argument("--patch-dir", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()

    patch_aar(
        ffmpeg_aar=args.ffmpeg_aar,
        library_aar=args.library_aar,
        patch_dir=args.patch_dir,
        out_aar=args.out,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
