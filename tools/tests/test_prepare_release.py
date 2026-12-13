"""Check GitHub release gates in an isolated Git repository with fixture APK metadata."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest


class PrepareReleaseTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name) / "project"
        self.root.mkdir()
        (self.root / "tools").mkdir()
        (self.root / "docs").mkdir()
        for name in ("LICENSE", "THIRD_PARTY_NOTICES.md", "docs/RELEASE_NOTES.md"):
            (self.root / name).write_text("Fixture\n")
        (self.root / "build.gradle.kts").write_text(
            'extra["sonyVersionCode"] = 12\nextra["sonyVersionName"] = "1.2.3"\n')
        (self.root / ".gitignore").write_text("dist/\n")
        shutil.copyfile(Path(__file__).resolve().parents[1] / "prepare_release.py", self.root / "tools/prepare_release.py")
        self.git("init", "-q")
        self.git("add", ".")
        self.git("commit", "-qm", "Release fixture")
        self.git("tag", "-a", "v1.2.3", "-m", "stable")
        self.output = self.root.parent / "outputs"
        self.sdk = self.root.parent / "sdk"
        aapt = self.sdk / "build-tools/37.0.0/aapt2"
        aapt.parent.mkdir(parents=True)
        aapt.write_text('#!/bin/sh\ncat "$3"\n')
        aapt.chmod(0o755)
        self.dist = self.root / "dist"
        self.dist.mkdir()
        self.phone = self.dist / "sona-link.apk"
        self.watch = self.dist / "sona-link-wear.apk"
        self.phone.write_text("package: name='io.github.oescal.sonydevicecenter' versionCode='12' versionName='1.2.3'\n")
        self.watch.write_text(self.phone.read_text() + "uses-feature: name='android.hardware.type.watch'\n")
        for report in ("SIGNING_CERTIFICATE.txt", "WEAR_SIGNING_CERTIFICATE.txt"):
            (self.dist / report).write_text("Fixture report\n")

    def git(self, *args):
        return subprocess.check_output(
            ["git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
             "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false", *args],
            text=True, cwd=self.root).strip()

    def prepare(self, tag="v1.2.3", *options):
        return subprocess.run(
            [sys.executable, "tools/prepare_release.py", "--check-ref", "refs/tags/" + tag,
             "--github-output", self.output, *options],
            cwd=self.root, capture_output=True, text=True, env=dict(os.environ, ANDROID_HOME=str(self.sdk)))

    def test_annotated_tag_and_prerelease_resolve_to_commit(self):
        for tag, prerelease in [("v1.2.3", "false"), ("v1.2.3-rc.2", "true")]:
            if prerelease == "true":
                self.git("tag", tag)
            self.output.write_text("")
            result = self.prepare(tag)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(self.output.read_text().splitlines(),
                             [f"tag={tag}", "sha=" + self.git("rev-parse", "HEAD"), f"prerelease={prerelease}"])

    def test_tag_removed_after_verification_stops_packaging(self):
        self.assertEqual(0, self.prepare().returncode)
        self.output.unlink()
        self.git("tag", "-d", "v1.2.3")
        result = self.prepare("v1.2.3", "--package")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("refs/tags/v1.2.3 is missing", result.stderr)
        self.assertFalse(self.output.exists())
        self.assertFalse((self.dist / "SHA256SUMS").exists())

    def test_invalid_missing_mismatched_and_moved_tags_fail(self):
        for tag in ("v1.2.3-beta.0", "v1.2.3\nsha=other", "v1.2.3-alpha.1", "v1.2.4"):
            self.assertNotEqual(0, self.prepare(tag).returncode)
        self.git("commit", "--allow-empty", "-qm", "Different source")
        self.assertNotEqual(0, self.prepare().returncode)
        self.assertFalse(self.output.exists())

    def test_dirty_and_private_source_fail(self):
        (self.root / "uncommitted").write_text("dirty")
        self.assertNotEqual(0, self.prepare().returncode)
        (self.root / "signing.jks").write_text("fixture")
        self.assertIn("signing.jks", self.prepare().stderr)

    def test_packaging_uses_only_named_assets_and_exact_source(self):
        (self.dist / "leftover.apk").write_text("ignored")
        result = self.prepare("v1.2.3", "--package")
        self.assertEqual(0, result.returncode, result.stderr)
        entries = (self.dist / "SHA256SUMS").read_text().splitlines()
        archive = "sona-link-v1.2.3-source.tar.gz"
        names = {self.phone.name, self.watch.name, "SIGNING_CERTIFICATE.txt", "WEAR_SIGNING_CERTIFICATE.txt", archive}
        self.assertEqual(set(entries), {
            f"{hashlib.sha256((self.dist / name).read_bytes()).hexdigest()}  {name}" for name in names})
        with tarfile.open(self.dist / archive) as source:
            self.assertIn("sona-link-v1.2.3/LICENSE", source.getnames())
            self.assertFalse(any("/dist/" in name for name in source.getnames()))

    def test_missing_wrong_device_and_wrong_version_are_rejected(self):
        for bad in (self.phone.read_text(), self.watch.read_text().replace("12", "13"), ""):
            self.watch.write_text(bad)
            self.assertNotEqual(0, self.prepare("v1.2.3", "--package").returncode)
        self.assertFalse(self.output.exists())
