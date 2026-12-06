import json
import tempfile
import unittest
from pathlib import Path

from tools.release.publish_debug_release import (
    ABI_APK_MAP,
    PUBLIC_STABLE_REPO,
    assert_monotonic_version_code,
    build_debug_manifest,
    fetch_latest_staging_version_code,
    write_manifest_and_checksums,
)


class PublishDebugReleaseTest(unittest.TestCase):
    def test_monotonic_version_code_guard(self):
        assert_monotonic_version_code(101, None)
        assert_monotonic_version_code(102, 101)
        with self.assertRaises(ValueError):
            assert_monotonic_version_code(101, 101)
        with self.assertRaises(ValueError):
            assert_monotonic_version_code(100, 101)

    def test_refuses_stable_public_repo(self):
        with self.assertRaises(ValueError):
            fetch_latest_staging_version_code(PUBLIC_STABLE_REPO)

    def test_build_and_write_debug_manifest(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            for fname in ABI_APK_MAP.values():
                (tmp_dir / fname).write_bytes(f"apk-{fname}".encode("utf-8"))

            manifest, checksums = build_debug_manifest(
                repo="Adetisola/Laterbox-Dist-Staging",
                tag="debug-105-abc1234",
                version_code=105,
                version_name="1.0.96-debug.105",
                git_commit_sha="abc1234",
                build_timestamp_utc="2026-12-06T00:00:00Z",
                signing_cert_sha256="68:63:56:87:51:E2:0E:EA:D8:57:6F:69:2B:0B:89:10:26:58:1E:F7:FA:59:AC:58:8A:11:2F:01:3B:13:67:56",
                release_notes="Automated internal build",
                artifacts_dir=tmp_dir,
            )
            self.assertEqual(manifest["channel"], "internal")
            self.assertEqual(manifest["application_id"], "com.laterbox.app.debug")
            self.assertEqual(manifest["version_code"], 105)
            self.assertEqual(len(manifest["assets"]), 3)
            self.assertEqual(len(checksums), 3)

            manifest_path, checksums_path = write_manifest_and_checksums(tmp_dir, manifest, checksums)
            parsed = json.loads(manifest_path.read_text(encoding="utf-8"))
            self.assertEqual(parsed["signing_cert_sha256"], "6863568751e20eead8576f692b0b891026581ef7fa59ac588a112f013b136756")
            self.assertIn("debug-manifest.json", checksums_path.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
