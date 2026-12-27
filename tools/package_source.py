"""Bundle the buildable LazyRoam sources without VCS metadata, local configuration or signing keys."""
import argparse
import hashlib
from pathlib import Path
import shutil
import tomllib
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
VERSION = tomllib.loads((ROOT / "core/Cargo.toml").read_text(encoding="utf-8"))["package"]["version"]
PREFIX = f"LazyRoam-v{VERSION}"
FILES = (
    ".gitattributes", "LICENSE", "NOTICE.md", "README.en.md",
    "docs/GUIDE.md", "docs/BUILDING.md", "docs/images/icon.svg",
    "docs/images/location.png", "docs/images/joystick.png", "docs/images/night.png",
    "docs/images/overlay-lock.png",
    ".gitignore", "README.md", "TEST_REPORT.md", "Cargo.toml", "Cargo.lock", "build.gradle",
    "settings.gradle", "gradle.properties", "gradlew", "gradlew.bat",
    "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties",
    "app/build.gradle", "app/proguard-rules.pro", "app/src/main/AndroidManifest.xml",
    "app/src/main/assets/cities.json", "app/src/main/assets/overview.bin",
    "app/src/main/assets/streets.xml", "app/src/main/assets/licenses.txt", "core/Cargo.toml",
    "examples/park-loop.gpx", "tools/build.ps1", "tools/build_overview.py",
    "tools/emulator_smoke.py", "tools/verify_apk.py", "tools/package_source.py",
)
PATTERNS = (
    "app/src/main/java/**/*.kt", "app/src/test/java/**/*.kt", "app/src/main/res/**/*.xml",
    "core/src/**/*.rs", "core/tests/**/*.rs",
)


def sources():
    paths = {ROOT / name for name in FILES}
    for pattern in PATTERNS:
        matches = set(ROOT.glob(pattern))
        if not matches:
            raise FileNotFoundError(pattern)
        paths.update(matches)
    for path in sorted(paths):
        if not path.is_file() or path.resolve(strict=True) != path:
            raise ValueError(f"Missing or redirected source: {path}")
        name = path.relative_to(ROOT).as_posix()
        if name not in (".gitignore", ".gitattributes") and any(part.startswith(".") for part in name.split("/")):
            raise ValueError(f"Unexpected hidden file: {name}")
        yield name, path


def bundle_release(source):
    from verify_apk import check_apk

    folder = source.parent
    assets = []
    for suffix, abi in (("", "arm64-v8a"), ("-x86_64", "x86_64")):
        apk = folder / f"{PREFIX}{suffix}.apk"
        check_apk(apk, abi)
        digest = hashlib.sha256(apk.read_bytes()).hexdigest()
        if apk.with_suffix(".apk.sha256").read_text(encoding="ascii").split() != [digest, apk.name]:
            raise ValueError(f"Rebuild {abi} to regenerate its checksum")
        assets.append(apk)
    sample = folder / "park-loop.gpx"
    shutil.copyfile(ROOT / "examples/park-loop.gpx", sample)
    assets.extend([source, sample])
    checksums = folder / "SHA256SUMS.txt"
    with checksums.open("w", encoding="ascii", newline="\n") as out:
        for path in assets:
            out.write(f"{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.name}\n")
    print(f"Checksums for {len(assets)} release assets written to {checksums.name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", action="store_true", help="Verify both APKs and prepare release checksums")
    args = parser.parse_args()
    dst = ROOT / "dist"
    dst.mkdir(exist_ok=True)
    output = dst / f"{PREFIX}-source.zip"
    entries = dict(sources())
    with ZipFile(output, "w") as archive:
        for name, path in entries.items():
            info = ZipInfo(f"{PREFIX}/{name}")
            info.create_system = 3
            info.external_attr = (0o100755 if name == "gradlew" else 0o100644) << 16
            archive.writestr(info, path.read_bytes(), compress_type=ZIP_DEFLATED, compresslevel=9)
    with ZipFile(output) as archive:
        if len(archive.infolist()) != len(entries) or archive.testzip() is not None:
            raise ValueError("Source archive is incomplete")
        for name, path in entries.items():
            if archive.read(f"{PREFIX}/{name}") != path.read_bytes():
                raise ValueError(f"Source archive does not match {name}")
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    output.with_suffix(".zip.sha256").write_text(f"{digest}  {output.name}\n", encoding="ascii")
    print(f"Verified {output.name} ({len(entries)} files, {output.stat().st_size:,} bytes)")
    if args.release:
        bundle_release(output)


if __name__ == "__main__":
    main()
