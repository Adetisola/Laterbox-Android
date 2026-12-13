#!/usr/bin/env python3
"""Publish Laterbox Debug (internal flavor) artifacts to Adetisola/Laterbox-Dist-Staging."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

DEFAULT_STAGING_REPO = "Adetisola/Laterbox-Dist-Staging"
PUBLIC_STABLE_REPO = "Adetisola/Laterbox"
DEBUG_APPLICATION_ID = "com.laterbox.app.debug"

ABI_APK_MAP = {
    "armeabi-v7a": "Laterbox-Debug-ARM32.apk",
    "arm64-v8a": "Laterbox-Debug-ARM64.apk",
    "universal": "Laterbox-Debug-Universal.apk",
}


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest().lower()


def _github_request(url: str, token: str | None = None, method: str = "GET", data: bytes | None = None, content_type: str | None = None) -> tuple[int, bytes]:
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "Laterbox-Debug-Publisher",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if content_type:
        headers["Content-Type"] = content_type
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, resp.read()
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read()


def _fetch_latest_version_code_via_atom(repo: str) -> int | None:
    """Fallback when unauthenticated GitHub REST API is rate-limited (403)."""
    import re

    atom_url = f"https://github.com/{repo}/releases.atom"
    status, body = _github_request(atom_url, token=None)
    if status < 200 or status >= 300:
        return None
    text = body.decode("utf-8", errors="replace")
    tags = re.findall(r"/releases/tag/([A-Za-z0-9._-]+)", text)
    seen: set[str] = set()
    for tag in tags:
        if tag in seen:
            continue
        seen.add(tag)
        manifest_url = f"https://github.com/{repo}/releases/download/{tag}/debug-manifest.json"
        m_status, m_body = _github_request(manifest_url, token=None)
        if 200 <= m_status < 300:
            manifest = json.loads(m_body.decode("utf-8"))
            vcode = manifest.get("version_code")
            if isinstance(vcode, int) and vcode > 0:
                return vcode
    return None


def fetch_latest_staging_version_code(repo: str, token: str | None = None) -> int | None:
    if repo.strip().lower() == PUBLIC_STABLE_REPO.lower():
        raise ValueError(f"Refusing to publish Laterbox Debug to stable repo {PUBLIC_STABLE_REPO}")
    url = f"https://api.github.com/repos/{repo}/releases?per_page=10"
    status, body = _github_request(url, token=token)
    if status == 404:
        return None
    if status == 403 and not token:
        fallback_vcode = _fetch_latest_version_code_via_atom(repo)
        if fallback_vcode is not None:
            return fallback_vcode
    if status < 200 or status >= 300:
        raise RuntimeError(f"Failed to query staging releases ({status}): {body.decode('utf-8', errors='replace')}")
    releases = json.loads(body.decode("utf-8"))
    if not isinstance(releases, list):
        return None
    for release in releases:
        if not isinstance(release, dict) or release.get("draft"):
            continue
        for asset in release.get("assets", []):
            if asset.get("name") == "debug-manifest.json":
                dl_url = asset.get("browser_download_url")
                if not dl_url:
                    continue
                m_status, m_body = _github_request(dl_url, token=token)
                if 200 <= m_status < 300:
                    manifest = json.loads(m_body.decode("utf-8"))
                    vcode = manifest.get("version_code")
                    if isinstance(vcode, int):
                        return vcode
    return None


def assert_monotonic_version_code(new_version_code: int, latest_existing_version_code: int | None) -> None:
    if latest_existing_version_code is not None and new_version_code <= latest_existing_version_code:
        raise ValueError(
            f"Non-monotonic version_code: new={new_version_code} <= existing={latest_existing_version_code}. "
            "Aborting to prevent out-of-order downgrade on staging."
        )


def build_debug_manifest(
    *,
    repo: str,
    tag: str,
    version_code: int,
    version_name: str,
    git_commit_sha: str,
    build_timestamp_utc: str,
    signing_cert_sha256: str,
    release_notes: str,
    artifacts_dir: Path,
) -> tuple[dict[str, Any], list[tuple[str, str]]]:
    assets_meta: dict[str, Any] = {}
    checksum_lines: list[tuple[str, str]] = []

    for abi, filename in ABI_APK_MAP.items():
        apk_path = artifacts_dir / filename
        if not apk_path.is_file():
            raise FileNotFoundError(f"Missing required Laterbox Debug APK: {apk_path}")
        digest = sha256_file(apk_path)
        size_bytes = apk_path.stat().st_size
        download_url = f"https://github.com/{repo}/releases/download/{tag}/{filename}"
        assets_meta[abi] = {
            "name": filename,
            "download_url": download_url,
            "sha256": digest,
            "size_bytes": size_bytes,
        }
        checksum_lines.append((digest, filename))

    manifest = {
        "schema_version": 1,
        "channel": "internal",
        "application_id": DEBUG_APPLICATION_ID,
        "version_code": version_code,
        "version_name": version_name,
        "tag_name": tag,
        "git_commit_sha": git_commit_sha,
        "build_timestamp_utc": build_timestamp_utc,
        "signing_cert_sha256": signing_cert_sha256.replace(":", "").lower(),
        "release_notes": release_notes,
        "assets": assets_meta,
    }
    return manifest, checksum_lines


def write_manifest_and_checksums(artifacts_dir: Path, manifest: dict[str, Any], checksum_lines: list[tuple[str, str]]) -> tuple[Path, Path]:
    manifest_path = artifacts_dir / "debug-manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    all_lines = list(checksum_lines)
    all_lines.append((sha256_file(manifest_path), "debug-manifest.json"))
    checksums_path = artifacts_dir / "checksums.sha256"
    checksums_path.write_text(
        "".join(f"{digest}  {name}\n" for digest, name in all_lines),
        encoding="utf-8",
    )
    return manifest_path, checksums_path


def publish_staging_release(
    *,
    repo: str,
    tag: str,
    version_name: str,
    release_notes: str,
    artifacts_dir: Path,
    token: str,
) -> dict[str, Any]:
    if repo.strip().lower() == PUBLIC_STABLE_REPO.lower():
        raise ValueError(f"Refusing to publish Laterbox Debug to stable repo {PUBLIC_STABLE_REPO}")

    create_url = f"https://api.github.com/repos/{repo}/releases"
    payload = json.dumps({
        "tag_name": tag,
        "name": f"Laterbox Debug {version_name}",
        "body": release_notes,
        "draft": False,
        "prerelease": True,
    }).encode("utf-8")
    status, body = _github_request(create_url, token=token, method="POST", data=payload, content_type="application/json")
    if status not in (200, 201):
        raise RuntimeError(f"Failed to create staging release ({status}): {body.decode('utf-8', errors='replace')}")

    release = json.loads(body.decode("utf-8"))
    upload_base = release["upload_url"].split("{")[0]

    upload_files = list(ABI_APK_MAP.values()) + ["debug-manifest.json", "checksums.sha256"]
    if (artifacts_dir / "delta-manifest.json").is_file():
        upload_files.append("delta-manifest.json")
    for patch_pattern in ("*.patch", "*.bsdiff"):
        for patch_file in sorted(artifacts_dir.glob(patch_pattern)):
            if patch_file.name not in upload_files:
                upload_files.append(patch_file.name)
    for filename in upload_files:
        file_path = artifacts_dir / filename
        content_type = (
            "application/vnd.android.package-archive"
            if filename.endswith(".apk")
            else "application/json"
            if filename.endswith(".json")
            else "text/plain"
            if filename.endswith(".sha256")
            else "application/octet-stream"
        )
        up_url = f"{upload_base}?name={filename}"
        up_status, up_body = _github_request(
            up_url,
            token=token,
            method="POST",
            data=file_path.read_bytes(),
            content_type=content_type,
        )
        if up_status not in (200, 201):
            raise RuntimeError(f"Failed to upload {filename} ({up_status}): {up_body.decode('utf-8', errors='replace')}")
    return release


def main() -> int:
    parser = argparse.ArgumentParser(description="Publish Laterbox Debug staging release.")
    parser.add_argument("--repo", default=DEFAULT_STAGING_REPO)
    parser.add_argument("--tag", required=True)
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--git-commit-sha", required=True)
    parser.add_argument("--build-timestamp-utc", required=True)
    parser.add_argument("--signing-cert-sha256", required=True)
    parser.add_argument("--release-notes", default="")
    parser.add_argument("--artifacts-dir", type=Path, required=True)
    parser.add_argument("--check-monotonic-only", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    token = os.environ.get("DISTRIBUTION_TOKEN") or os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN") or ""
    latest_vcode = fetch_latest_staging_version_code(args.repo, token=token or None)
    assert_monotonic_version_code(args.version_code, latest_vcode)

    if args.check_monotonic_only:
        print(f"Monotonic check passed: new={args.version_code} > existing={latest_vcode}")
        return 0

    manifest, checksum_lines = build_debug_manifest(
        repo=args.repo,
        tag=args.tag,
        version_code=args.version_code,
        version_name=args.version_name,
        git_commit_sha=args.git_commit_sha,
        build_timestamp_utc=args.build_timestamp_utc,
        signing_cert_sha256=args.signing_cert_sha256,
        release_notes=args.release_notes,
        artifacts_dir=args.artifacts_dir,
    )
    write_manifest_and_checksums(args.artifacts_dir, manifest, checksum_lines)

    if args.dry_run:
        print(json.dumps(manifest, indent=2))
        return 0

    if not token:
        raise RuntimeError("Missing DISTRIBUTION_TOKEN / GH_TOKEN / GITHUB_TOKEN for staging release publish.")

    release = publish_staging_release(
        repo=args.repo,
        tag=args.tag,
        version_name=args.version_name,
        release_notes=args.release_notes,
        artifacts_dir=args.artifacts_dir,
        token=token,
    )
    print(f"Published Laterbox Debug release: {release.get('html_url')}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
