#!/usr/bin/env python3
"""Check an apksigner --verbose --print-certs report against a pinned certificate."""

import os
from pathlib import Path
import re
import sys


def fingerprint(value: str) -> str:
    normalized = value.strip().replace(":", "").lower()
    if not re.fullmatch(r"[0-9a-f]{64}", normalized):
        raise ValueError("Expected certificate fingerprint must contain 64 hex digits")
    return normalized


def verify(report: str, expected: str) -> None:
    expected = fingerprint(expected)
    # Build Tools versions use both "Signer #1" and "V2 Signer" labels.
    digests = {
        value.lower()
        for value in re.findall(
            r"^.*certificate SHA-256 digest: ([0-9a-fA-F]+)\s*$", report, re.M
        )
    }
    if not re.search(r"^Number of signers: 1\s*$", report, re.M) or digests != {expected}:
        raise ValueError("APK signer does not match the expected single release certificate")


if __name__ == "__main__":
    try:
        expected = os.environ["SONY_RELEASE_CERT_SHA256"]
        if len(sys.argv) == 2 and sys.argv[1] == "--check-fingerprint":
            fingerprint(expected)
        elif len(sys.argv) == 2:
            verify(Path(sys.argv[1]).read_text(), expected)
        else:
            raise ValueError("Usage: verify_signer.py REPORT | --check-fingerprint")
    except (ValueError, KeyError, OSError) as error:
        sys.exit(f"Signer verification failed: {error}")
