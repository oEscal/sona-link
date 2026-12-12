"""Exercise signer validation and the release boundary without a real keystore/SDK."""

import base64
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))
from verify_signer import fingerprint, verify

DIGEST = "ab" * 32


class SignerChecksTest(unittest.TestCase):
    def test_build_tools_labels_case_and_colon_fingerprint(self):
        for label in ("Signer #1", "V2 Signer"):
            for newline in ("\n", "\r\n"):
                report = newline.join((
                    "Number of signers: 1",
                    f"{label} certificate SHA-256 digest: {DIGEST.upper()}",
                    "",
                ))
                verify(report, ":".join(["AB"] * 32))

    def test_wrong_missing_or_multiple_signers_are_rejected(self):
        reports = (
            f"Number of signers: 1\nSigner #1 certificate SHA-256 digest: {'cd' * 32}\n",
            f"Number of signers: 2\nSigner #1 certificate SHA-256 digest: {DIGEST}\n",
            "Number of signers: 1\n",
            f"Signer #1 certificate SHA-256 digest: {DIGEST}\n",
            f"Number of signers: 1\nSigner #1 certificate SHA-256 digest: {DIGEST}\n"
            f"Signer #2 certificate SHA-256 digest: {'cd' * 32}\n",
        )
        for report in reports:
            with self.subTest(report=report), self.assertRaises(ValueError):
                verify(report, DIGEST)

    def test_invalid_fingerprint_is_rejected(self):
        for value in ("", "not-a-fingerprint", "ab" * 31, "ab" * 33, "gg" * 32):
            with self.subTest(value=value), self.assertRaises(ValueError):
                fingerprint(value)


class ReleaseScriptTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="sony release checks ")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name) / "project with spaces"
        (self.root / "tools/tests").mkdir(parents=True)
        (self.root / "tools/tests/test_fixture.py").write_text(
            "import unittest\nclass FixtureTest(unittest.TestCase):\n    def test_fixture(self): pass\n"
        )
        shutil.copyfile(TOOLS / "build_release.sh", self.root / "tools/build_release.sh")
        shutil.copyfile(TOOLS / "verify_signer.py", self.root / "tools/verify_signer.py")
        shutil.copyfile(TOOLS.parent / "build.sh", self.root / "build.sh")
        (self.root / "build.sh").chmod(0o755)
        self.sdk = self.root / "SDK with spaces"
        apksigner = self.sdk / "build-tools/37.0.0/apksigner"
        apksigner.parent.mkdir(parents=True)
        apksigner.write_text('''#!/usr/bin/env python3
import os
import sys
if os.environ.get("TEST_SIGNATURE_INVALID"):
    sys.exit(1)
assert sys.argv[1:4] == ["verify", "--verbose", "--print-certs"]
print("Verifies")
print("Number of signers: 1")
digest = os.environ.get("TEST_WEAR_SIGNER_DIGEST", os.environ["TEST_SIGNER_DIGEST"]) if "wear-release" in sys.argv[-1] else os.environ["TEST_SIGNER_DIGEST"]
print("Signer #1 certificate SHA-256 digest: " + digest)
''')
        apksigner.chmod(0o755)
        aapt = apksigner.with_name("aapt2")
        aapt.write_text("""#!/usr/bin/env python3
import os
import sys
assert sys.argv[1:3] == ["dump", "resources"]
if not os.environ.get("TEST_NO_CAPABILITY"):
    print('resource 0x7f030000 array/android_wear_capabilities')
    print('  () (array) size=1')
    print('    ["sony_phone_v1"]')
""")
        aapt.chmod(0o755)
        gradle = self.root / "gradlew"
        gradle.write_text('''#!/usr/bin/env python3
import os
from pathlib import Path
import sys
root = Path(__file__).parent
(root / "tasks.txt").write_text("\\n".join(sys.argv[1:]))
if os.environ.get("TEST_BUILD_FAILURE"):
    sys.exit(1)
if os.environ.get("TEST_SKIP_APK"):
    sys.exit(0)
assert os.environ["SONY_RELEASE_KEY_PASSWORD"] == os.environ.get("TEST_KEY_PASSWORD", os.environ["SONY_RELEASE_STORE_PASSWORD"])
assert Path(os.environ["SONY_RELEASE_STORE_FILE"]).read_bytes() == b"test keystore"
(root / "store-path.txt").write_text(os.environ["SONY_RELEASE_STORE_FILE"])
output = root / "app/build/outputs/apk/release/app-release.apk"
output.parent.mkdir(parents=True, exist_ok=True)
output.write_bytes(b"mock signed APK")
if not os.environ.get("TEST_SKIP_WEAR_APK"):
    output = root / "wear/build/outputs/apk/release/wear-release.apk"
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(b"mock signed watch APK")
    mapping = root / "wear/build/outputs/mapping/release/mapping.txt"
    mapping.parent.mkdir(parents=True, exist_ok=True)
    names = ["io.github.oescal.sonydevicecenter.wear." + x + "Widget" for x in ("Noise", "Listening", "Devices")]
    mapping.write_text("".join(f"{name} -> {name}:\\n" for name in names if not os.getenv("TEST_MERGED") or "Noise" not in name))
''')
        gradle.chmod(0o755)
        self.keystore = Path(self.temporary.name) / "key with spaces.p12"
        self.keystore.write_bytes(b"test keystore")
        self.environment = {
            key: value for key, value in os.environ.items()
            if not key.startswith(("SONY_RELEASE_", "TEST_"))
        }
        self.environment.update({
            "ANDROID_HOME": str(self.sdk),
            "SONY_RELEASE_STORE_FILE": str(self.keystore),
            "SONY_RELEASE_STORE_PASSWORD": "test store password",
            "SONY_RELEASE_KEY_ALIAS": "test key",
            "SONY_RELEASE_CERT_SHA256": DIGEST,
            "TEST_SIGNER_DIGEST": DIGEST,
        })

    def run_release(self, *arguments):
        return subprocess.run(
            ["bash", str(self.root / "tools/build_release.sh"), *arguments],
            cwd=self.temporary.name, env=self.environment,
            text=True, capture_output=True,
        )

    def test_missing_wear_capability_blocks_export(self):
        self.environment["TEST_NO_CAPABILITY"] = "1"
        result = self.run_release()
        self.assertNotEqual(0, result.returncode)
        self.assertIn("sony_phone_v1", result.stderr)
        self.assertFalse((self.root / "dist/sony-device-center.apk").exists())

    def test_success_exports_verified_apk_report_and_checksum(self):
        import hashlib

        self.environment["SONY_RELEASE_STORE_FILE"] = self.keystore.name
        result = self.run_release("--offline")
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        directory = self.root / "dist"
        self.assertEqual(b"mock signed APK", (directory / "sony-device-center.apk").read_bytes())
        self.assertIn(DIGEST, (directory / "SIGNING_CERTIFICATE.txt").read_text())
        self.assertIn(DIGEST, (directory / "WEAR_SIGNING_CERTIFICATE.txt").read_text())
        self.assertEqual(b"mock signed watch APK", (directory / "sony-device-center-wear.apk").read_bytes())
        self.assertEqual(
            hashlib.sha256(b"mock signed APK").hexdigest() + "  sony-device-center.apk\n" +
            hashlib.sha256(b"mock signed watch APK").hexdigest() + "  sony-device-center-wear.apk\n",
            (directory / "SHA256SUMS").read_text(),
        )
        tasks = (self.root / "tasks.txt").read_text()
        for task in (":sony-protocol:test", ":app:testDebugUnitTest", ":app:lintRelease", ":app:assembleRelease",
                     ":wear-shared:test", ":wear:testDebugUnitTest", ":wear:lintRelease", ":wear:assembleRelease", "--offline"):
            self.assertIn(task, tasks)

    def test_base64_keystore_and_explicit_key_password_are_supported_and_cleaned(self):
        del self.environment["SONY_RELEASE_STORE_FILE"]
        self.environment["SONY_RELEASE_KEYSTORE_BASE64"] = base64.b64encode(b"test keystore").decode()
        self.environment["SONY_RELEASE_KEY_PASSWORD"] = "different password"
        self.environment["TEST_KEY_PASSWORD"] = "different password"
        result = self.run_release()
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertFalse(Path((self.root / "store-path.txt").read_text()).exists())

    def test_failed_checks_leave_no_old_final_outputs_and_preserve_unrelated_files(self):
        for failure, value in (
            ("TEST_BUILD_FAILURE", "1"),
            ("TEST_SIGNATURE_INVALID", "1"),
            ("TEST_SIGNER_DIGEST", "cd" * 32),
            ("TEST_WEAR_SIGNER_DIGEST", "cd" * 32),
            ("TEST_SKIP_WEAR_APK", "1"),
            ("TEST_MERGED", "1"),
        ):
            with self.subTest(failure=failure):
                directory = self.root / "dist"
                directory.mkdir(exist_ok=True)
                for name in ("sony-device-center.apk", "sony-device-center-wear.apk", "SIGNING_CERTIFICATE.txt",
                             "WEAR_SIGNING_CERTIFICATE.txt", "SHA256SUMS", "keep.txt"):
                    (directory / name).write_text("old output")
                previous = self.environment.get(failure)
                self.environment[failure] = value
                result = self.run_release()
                if previous is None:
                    del self.environment[failure]
                else:
                    self.environment[failure] = previous
                self.assertNotEqual(0, result.returncode)
                self.assertEqual(["keep.txt"], sorted(path.name for path in directory.iterdir()))

    def test_bad_configuration_stops_before_gradle(self):
        variants = (
            {"SONY_RELEASE_STORE_PASSWORD": ""},
            {"SONY_RELEASE_CERT_SHA256": "invalid"},
            {"SONY_RELEASE_STORE_FILE": "/does/not/exist.p12"},
            {"SONY_RELEASE_KEYSTORE_BASE64": "dGVzdA=="},  # Both keystore inputs.
            {"SONY_RELEASE_STORE_FILE": "", "SONY_RELEASE_KEYSTORE_BASE64": "invalid%%%"},
            {"SONY_RELEASE_STORE_FILE": "", "SONY_RELEASE_KEYSTORE_BASE64": ""},
            {"ANDROID_HOME": "/does/not/exist"},
        )
        original = self.environment.copy()
        for values in variants:
            with self.subTest(values=list(values)):
                self.environment = original | values
                result = self.run_release()
                self.assertNotEqual(0, result.returncode)
                self.assertFalse((self.root / "tasks.txt").exists())
                self.assertNotIn("test store password", result.stderr)

    def test_an_old_build_apk_is_never_exported_if_gradle_does_not_build(self):
        output = self.root / "app/build/outputs/apk/release/app-release.apk"
        output.parent.mkdir(parents=True)
        output.write_bytes(b"old APK")
        self.environment["TEST_SKIP_APK"] = "1"
        result = self.run_release()
        self.assertNotEqual(0, result.returncode)
        self.assertIn("did not produce", result.stderr)
        self.assertFalse((self.root / "dist/sony-device-center.apk").exists())

    def test_help_requires_no_credentials(self):
        self.environment = {key: value for key, value in self.environment.items() if not key.startswith("SONY_RELEASE_")}
        result = self.run_release("--help")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("dist/sony-device-center.apk", result.stdout)


if __name__ == "__main__":
    unittest.main()
