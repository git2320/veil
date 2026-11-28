"""Rebuild offline QR test assets: pip install pillow qrcode; python tools/generate_scan_fixtures.py."""
from pathlib import Path

from PIL import Image, ImageFilter, ImageOps
import qrcode

DEST = Path(__file__).resolve().parents[1] / "app/src/androidTest/assets/scan"
DEST.mkdir(parents=True, exist_ok=True)


def qr(text, box=8):
    code = qrcode.QRCode(box_size=box, border=4)
    code.add_data(text)
    code.make(fit=True)
    return code.make_image().convert("RGB")


web = qr("https://example.test/qr")
wifi = qr("WIFI:T:WPA;S:Veil;P:offline-only;;")
web.save(DEST / "single.png")
ImageOps.invert(web.rotate(23, expand=True, fillcolor="white").filter(ImageFilter.GaussianBlur(0.6))).save(DEST / "tilted-inverted.png")
multi = Image.new("RGB", (1000, 700), "white")
multi.paste(web, (48, 80))
multi.paste(wifi, (560, 300))
multi.save(DEST / "multiple.png")
repeated = Image.new("RGB", (1000, 700), "white")
repeated.paste(web, (48, 80))
repeated.paste(web, (560, 300))
repeated.save(DEST / "repeated.png")
large = Image.new("RGB", (10000, 5000), "white")
large.paste(qr("https://large.example.test/hidden", box=1), (8470, 3470))
large.save(DEST / "50mp.png", optimize=True)
exif = Image.Exif()
exif[274] = 6
web.save(DEST / "rotated.jpg", exif=exif, quality=95)
