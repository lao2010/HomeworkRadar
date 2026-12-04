#!/usr/bin/env python3
"""Generate all launcher mipmap PNGs from the source JPG (black background art).

Usage: python3 scripts/gen_icons.py <source.jpg> [res_dir]
Writes PNGs under <res_dir>/mipmap-{density}/...
Legacy launcher/round: full-bleed squares (48/72/96/144/192 px).
Adaptive foreground: 108dp canvas (108/162/216/324/432 px), art centered at 66/108.
"""
import sys
from pathlib import Path

from PIL import Image

LEGACY = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
ADAPTIVE = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}


def main() -> None:
    src_path = sys.argv[1]
    res_dir = Path(sys.argv[2]) if len(sys.argv) > 2 else Path("app/src/main/res")
    src = Image.open(src_path).convert("RGB")

    for d, s in LEGACY.items():
        out = res_dir / f"mipmap-{d}"
        out.mkdir(parents=True, exist_ok=True)  # git 不跟踪空目录，CI 上目录不存在
        img = src.resize((s, s), Image.LANCZOS)
        img.save(out / "ic_launcher.png")
        img.save(out / "ic_launcher_round.png")

    for d, s in ADAPTIVE.items():
        out = res_dir / f"mipmap-{d}"
        out.mkdir(parents=True, exist_ok=True)
        canvas = Image.new("RGBA", (s, s), (0, 0, 0, 0))
        inner = round(s * 66 / 108)
        art = src.resize((inner, inner), Image.LANCZOS)
        off = (s - inner) // 2
        canvas.paste(art, (off, off))
        canvas.save(out / "ic_launcher_foreground.png")

    print("icons generated")


if __name__ == "__main__":
    main()
