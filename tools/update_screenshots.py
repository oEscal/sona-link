#!/usr/bin/env python3
"""Copy native fixture renders; --check validates the committed README gallery."""
import argparse
from pathlib import Path
import re
import shutil

ROOT = Path(__file__).resolve().parents[1]
SOURCES = {
    "phone-light": "app/build/ui-previews/connected-light.png",
    "phone-dark": "app/build/ui-previews/disconnect-dark.png",
    "phone-devices": "app/build/ui-previews/connected-devices-dark.png",
    "phone-quick-settings-preview": "app/build/ui-previews/phone-quick-settings-preview.png",
}
for name in ("firmware-banner", "firmware-details", "firmware-notification"):
    SOURCES[name] = f"app/build/ui-previews/{name}.png"
for name in ("widget-active-anc", "widget-active-cinema", "watch-home", "watch-noise", "watch-listening", "watch-devices",
             *(f"widget-{area}-{size}" for area in ("noise", "listening", "devices") for size in ("small", "large"))):
    SOURCES[name] = f"wear/build/ui-previews/{name}.png"

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if not args.check:
        for name, source in SOURCES.items():
            path = ROOT / source
            if not path.is_file():
                raise SystemExit(f"Missing render {source}; run the rendering tests first")
        for name, source in SOURCES.items():
            shutil.copyfile(ROOT / source, ROOT / "screenshots" / f"{name}.png")
            if name.startswith("widget-") and name.endswith(("-small", "-large")):
                destination = ROOT / "wear/src/main/res/drawable-nodpi"
                destination.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(ROOT / source, destination / f"{name.replace('-', '_')}.png")
    readme = (ROOT / "README.md").read_text()
    for name in SOURCES:
        relative = f"screenshots/{name}.png"
        path = ROOT / relative
        if not path.is_file() or path.read_bytes()[:8] != b"\x89PNG\r\n\x1a\n":
            raise SystemExit(f"Missing/invalid PNG: {relative}")
        if f'href="{relative}"' not in readme:
            raise SystemExit(f"Missing clickable thumbnail: {relative}")
        if not re.search(r'<img src="' + re.escape(relative) + r'"[^>]*alt="[^"]+"', readme):
            raise SystemExit(f"Missing image alt text: {relative}")
        if name.startswith("widget-") and name.endswith(("-small", "-large")):
            resource = ROOT / "wear/src/main/res/drawable-nodpi" / f"{name.replace('-', '_')}.png"
            if not resource.is_file() or resource.read_bytes() != path.read_bytes():
                raise SystemExit(f"Widget picker preview differs from gallery: {resource}")
    print(f"Validated {len(SOURCES)} clickable gallery images with alt text")

if __name__ == "__main__":
    main()
