"""Check the shared Android version and package only the verified tag's release files."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
APKS = ("sona-link.apk", "sona-link-wear.apk")
REPORTS = ("SIGNING_CERTIFICATE.txt", "WEAR_SIGNING_CERTIFICATE.txt")
SUFFIX = r"(?:-(?:alpha|beta|rc)\.[1-9][0-9]*)?"
PACKAGE = "io.github.oescal.sonydevicecenter"


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()


def check_source():
    names = git("ls-files", "-z", "--cached", "--others", "--exclude-standard").split("\0")
    for name in filter(None, names):
        path = Path(name)
        if (set(path.parts) & {".gradle", ".idea", ".agents", ".codex", "build", "dist"}
                or path.suffix.lower() in {".apk", ".aab", ".jks", ".p12", ".pfx", ".keystore", ".env"}
                or path.name in {"local.properties", "signing.properties", "keystore.properties", "secrets.properties"}
                or (path.name.startswith(".env") and path.name != ".env.example")):
            raise ValueError(f"Local or generated file in source: {name}")
    for name in ("LICENSE", "THIRD_PARTY_NOTICES.md", "docs/RELEASE_NOTES.md"):
        if not (ROOT / name).read_text().strip():
            raise ValueError(f"Missing content in {name}")
    gradle = (ROOT / "build.gradle.kts").read_text()
    version, = re.findall(r'^extra\["sonyVersionName"\]\s*=\s*"([^"]+)"\s*$', gradle, re.M)
    code, = re.findall(r'^extra\["sonyVersionCode"\]\s*=\s*([1-9][0-9]*)\s*$', gradle, re.M)
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+" + SUFFIX, version) or int(code) > 2_100_000_000:
        raise ValueError("Invalid sonyVersionName or sonyVersionCode")
    return version, code


def check_ref(ref, version):
    suffix = SUFFIX if "-" not in version else ""
    if not re.fullmatch("refs/tags/v" + re.escape(version) + suffix, ref):
        raise ValueError(f"Expected a version tag matching v{version}")
    sha = git("rev-parse", "HEAD")
    try:
        tagged_sha = git("rev-parse", "--verify", "--quiet", ref + "^{commit}")
    except subprocess.CalledProcessError as error:
        raise ValueError(
            f"{ref} is missing or does not resolve to a commit in this checkout. "
            "Check that the tag still exists on GitHub and was fetched."
        ) from error
    if tagged_sha != sha:
        raise ValueError("Tag does not point to the checked-out commit")
    if git("status", "--porcelain"):
        raise ValueError("Commit all source changes before release")
    return ref.removeprefix("refs/tags/"), sha


def check_apk(badging, version, code, watch):
    expected = f"package: name='{PACKAGE}' versionCode='{code}' versionName='{version}'"
    if not badging.startswith(expected):
        raise ValueError("APK package or version differs from the tagged source")
    if ("uses-feature: name='android.hardware.type.watch'" in badging) != watch:
        raise ValueError("Wrong APK for this device type")


def package(tag, sha, version, code):
    dist = ROOT / "dist"
    aapt = Path(os.environ["ANDROID_HOME"]) / "build-tools/37.0.0/aapt2"
    for name in (*APKS, *REPORTS):
        path = dist / name
        if not path.is_file() or path.is_symlink() or not path.stat().st_size:
            raise ValueError(f"Missing or invalid signed release output: {name}")
    for name in APKS:
        badging = subprocess.check_output([aapt, "dump", "badging", dist / name], text=True)
        check_apk(badging, version, code, name == APKS[1])
    archive = f"sona-link-{tag}-source.tar.gz"
    git("archive", "--format=tar.gz", f"--prefix=sona-link-{tag}/",
        f"--output={dist / archive}", sha)
    (dist / "SHA256SUMS").write_text("".join(
        f"{hashlib.sha256((dist / name).read_bytes()).hexdigest()}  {name}\n"
        for name in (*APKS, *REPORTS, archive)
    ))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--check-source", action="store_true")
    mode.add_argument("--check-ref")
    parser.add_argument("--github-output", type=Path)
    parser.add_argument("--package", action="store_true")
    args = parser.parse_args()
    version, code = check_source()
    if args.check_source:
        if args.package or args.github_output:
            parser.error("Packaging and Actions outputs require --check-ref")
        print(f"Checked source for {version} ({code})")
        return
    tag, sha = check_ref(args.check_ref, version)
    if args.package:
        package(tag, sha, version, code)
    if args.github_output:
        with args.github_output.open("a") as out:
            out.write(f"tag={tag}\nsha={sha}\nprerelease={str('-' in tag).lower()}\n")
    print(f"Verified {tag} at {sha}")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        raise SystemExit(f"Release validation failed: {error}") from error
