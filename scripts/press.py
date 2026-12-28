# /// script
# dependencies = ["pillow>=11"]
# ///
"""Run `uv run scripts/press.py` from the root. Requires ffmpeg with libx264."""
from functools import lru_cache
from math import cos, pi, sin
from pathlib import Path
import subprocess
import zipfile

from PIL import Image, ImageDraw, ImageFont

PRESS = Path("docs/press")
OUT = Path("dist/press")
VIDEO = Path("tarane-site/public/tarane.mp4")
ICON = Path("android/branding/tarane-icon-512.png")
NIGHT, CREAM, PINK, GOLD = "#0B0A1A", "#F7EFE8", "#FF5C8A", "#FFB347"
FPS = 24
SCENES = [
    ("Tarane", "A music player for Android"),
    ("Sing along", "Follow the words in time"),
    ("Take it offline", "Keep your favourites close"),
    ("Start a Jam", "One room, one shared queue"),
    ("Make it yours", "Tune the sound with a 10-band EQ"),
    ("Tarane", "Free and open source  /  Android 8+"),
]


@lru_cache(None)
def font(size, weight="extrabold"):
    return ImageFont.truetype(f"android/app/src/main/res/font/inter_{weight}.ttf", size)


@lru_cache(None)
def background(w, h):
    art = Image.new("RGB", (w, h), NIGHT)
    draw = ImageDraw.Draw(art)
    unit = min(w, h)
    for i in range(150, 0, -1):
        r = unit * i / 100
        x, y = w * .86, h * .34
        a = (1 - i / 150) ** 2
        draw.ellipse((x-r, y-r, x+r, y+r), fill=(11+int(a*110), 10+int(a*20), 26+int(a*85)))
    logo = Image.open(ICON).convert("RGB")
    size = int(unit * .105)
    mask = Image.new("L", (size, size))
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size-1, size-1), size*.25, fill=255)
    art.paste(logo.resize(mask.size, Image.Resampling.LANCZOS), (int(unit*.08), int(unit*.07)), mask)
    draw.text((unit*.21, unit*.12), "TARANE", font=font(int(unit*.035)), anchor="lm", fill=CREAM)
    return art


def frame(w, h, scene, t):
    art = background(w, h).copy()
    draw = ImageDraw.Draw(art)
    u = min(w, h)
    wide = w > h * 1.3
    x, y = (w*.768, h*.49) if wide else (w*.5, h*.394)
    r = min(h*.34, w*.19) if wide else min(h*.19, w*.31)
    for i in range(12):
        radius = r * (1 - i*.052)
        draw.ellipse((x-radius, y-radius, x+radius, y+radius), fill=NIGHT, outline="#603452", width=2)
    for i in range(60):
        angle = 2*pi*i/60
        amplitude = .045 + .08*(1+sin(angle*5+t*4))*.5
        def pt(distance):
            return x+cos(angle)*r*distance, y+sin(angle)*r*distance
        draw.line([pt(1.04), pt(1.04+amplitude)], fill=GOLD if i < 30 else PINK, width=max(2, int(u*.004)))
    draw.ellipse((x-r*.4, y-r*.4, x+r*.4, y+r*.4), fill=PINK)
    for i in range(-4, 5):
        cx = x + i*r*.065
        amp = r * (.07 + .15*(.5+.5*cos(t*5+i*1.3)))
        draw.rounded_rectangle((cx-r*.02, y-amp, cx+r*.02, y+amp), radius=r*.02, fill=NIGHT)
    title, subtitle = SCENES[scene]
    start, top = (u*.083, h*.46) if wide else (w*.5, h*.72)
    anchor = "lm" if wide else "mm"
    for text, dy, scale, color, weight in [
        (title, 0, .138 if wide else .092, CREAM, "extrabold"),
        (subtitle, .139 if wide else .096, .044 if wide else .039, GOLD, "medium"),
    ]:
        size = int(u*scale)
        while font(size, weight).getlength(text) > w*(.48 if wide else .91):
            size -= 1
        draw.text((start, top+dy*u+int(max(0, .32-t)**2*u*.23)), text,
                  font=font(size, weight), anchor=anchor, fill=color)
    draw.text((u*.085, h-u*.088), "github.com/manish0467/tarane", font=font(int(u*.029), "medium"),
              anchor="lm", fill="#CFC1DF")
    return art


def movie(path, w, h, seconds):
    encoder = subprocess.Popen([
        "ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pixel_format", "rgb24",
        "-video_size", f"{w}x{h}", "-framerate", str(FPS), "-i", "-", "-an",
        "-c:v", "libx264", "-threads", "3", "-preset", "veryfast", "-crf", "18",
        "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(path),
    ], stdin=subprocess.PIPE)
    count = seconds*FPS//len(SCENES)
    for i in range(len(SCENES)):
        for j in range(count):
            encoder.stdin.write(frame(w, h, i, j/FPS).tobytes())
    encoder.stdin.close()
    if encoder.wait():
        raise RuntimeError("ffmpeg failed")


def bundle_kit():
    with zipfile.ZipFile("dist/tarane-press.zip", "w", zipfile.ZIP_DEFLATED) as bundle:
        for asset in [*OUT.glob("tarane-*.mp4"), *OUT.glob("card-*.png"), VIDEO, ICON, ICON.with_name("tarane-icon.svg"),
                      OUT/"tarane-transparent.png", PRESS/"banner.png", PRESS/"README.md",
                      Path("TRADEMARK.md"), Path("docs/announcements.md")]:
            bundle.write(asset, asset.name)


if __name__ == "__main__":
    PRESS.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(parents=True, exist_ok=True)
    frame(1600, 650, 0, 1).save(PRESS/"banner.png")
    frame(1280, 720, 0, 1).save(VIDEO.with_suffix(".webp"), quality=92)
    for i in (1, 2, 3):
        frame(1080, 1080, i, 1).save(OUT/f"card-{i}.png")
    movie(VIDEO, 1280, 720, 30)
    movie(OUT/"tarane-square.mp4", 1080, 1080, 15)
    movie(OUT/"tarane-vertical.mp4", 1080, 1920, 15)
    svg = ICON.with_name("tarane-icon.svg").read_text()
    svg = svg.replace('<rect width="108" height="108" fill="url(#bg)"/>', '')
    subprocess.run(["magick", "-background", "none", "svg:-", str(OUT/"tarane-transparent.png")],
                   input=svg.encode(), check=True)
    bundle_kit()
