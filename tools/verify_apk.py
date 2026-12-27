"""Check the packaged APK itself, including the raw archive member names and native load segments."""
import argparse
import json
import re
import struct
import zipfile
from pathlib import Path


def check_apk(apk: Path, abi: str):
    with zipfile.ZipFile(apk) as archive:
        if archive.testzip() is not None:
            raise ValueError("Bad ZIP entry")
        native = [s for s in archive.namelist() if s.endswith(".so")]
        if native != [f"lib/{abi}/liblazyroam.so"]:
            raise ValueError(f"Unexpected native payload: {native}")
        for name in archive.namelist():
            if name.lower().endswith((".p12", ".jks", ".map", ".poi", ".keystore", ".gpx", ".db")):
                raise ValueError(f"Unexpected data or signing material: {name}")
        for name in ["assets/licenses.txt", "assets/streets.xml", "assets/cities.json", "assets/overview.bin"]:
            if not archive.getinfo(name).file_size:
                raise ValueError(f"Empty app asset: {name}")
        notices = archive.read("assets/licenses.txt").replace(b"\r\n", b"\n")
        license_text = (Path(__file__).resolve().parents[1] / "LICENSE").read_bytes().replace(b"\r\n", b"\n")
        if b"SPDX-License-Identifier: GPL-3.0-only" not in notices or license_text.strip() not in notices:
            raise ValueError("Missing LazyRoam license or GPLv3 text in the APK")
        if archive.read("assets/overview.bin")[:4] != b"LT01":
            raise ValueError("Unexpected offline basemap format")
        if len(json.loads(archive.read("assets/cities.json"))) < 1000:
            raise ValueError("Incomplete offline city catalog")
        total = sum(archive.getinfo(name).compress_size for name in ("assets/cities.json", "assets/overview.bin"))
        if total > 800 * 1024:
            raise ValueError("Overview data exceeded 800 KiB")
        raw = archive.read(native[0])
        if "debug" not in apk.stem.lower() and re.search(
            rb"(?i)(?:[A-Z]:[\\/]Users[\\/]|/Users/|/home/(?!builder/))", raw
        ):
            raise ValueError("Local home directory found in the release library")
        if raw[:6] != b"\x7fELF\x02\x01":
            raise ValueError("Expected a little-endian 64-bit ELF")
        if struct.unpack_from("<H", raw, 18)[0] != {"arm64-v8a": 183, "x86_64": 62}[abi]:
            raise ValueError("JNI library has a different architecture")
        offset = struct.unpack_from("<Q", raw, 32)[0]
        stride, count = struct.unpack_from("<HH", raw, 54)
        alignment = [struct.unpack_from("<Q", raw, i + 48)[0]
                     for i in range(offset, offset + stride * count, stride)
                     if struct.unpack_from("<I", raw, i)[0] == 1]
        if not alignment or min(alignment) < 16384:
            raise ValueError("ELF LOAD segment is not 16 KiB aligned")
        if b"Java_app_letang_location_Native_call" not in raw:
            raise ValueError("Missing JNI entry")
        print(f"APK contents OK: {abi}, {len(alignment)} aligned LOAD segments, overview {total} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("abi", choices=["arm64-v8a", "x86_64"])
    options = parser.parse_args()
    check_apk(options.apk, options.abi)
