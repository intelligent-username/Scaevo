import os, subprocess, sys, tempfile
from pathlib import Path

VIDEO_PATH = r""    # optional: hardcode a path here
TARGET_RATIO = 0.5  # output size as a fraction of the original

def valid(text):
    text = text.strip().strip("\"'")
    if not text:
        return None
    p = Path(text)
    return p if p.is_file() and p.suffix.lower() == ".mp4" else None

src = valid(VIDEO_PATH) or (valid(sys.argv[1]) if len(sys.argv) > 1 else None)
while not src:
    src = valid(input("Path to MP4: "))
    if not src:
        print("File not found or not an MP4.")

duration = float(subprocess.check_output([
    "ffprobe", "-v", "error", "-show_entries", "format=duration",
    "-of", "csv=p=0", str(src)
]))
audio = 96_000
video = max(int(src.stat().st_size * 8 * TARGET_RATIO / duration) - audio, 50_000)
out = src.with_suffix(".webm")

with tempfile.TemporaryDirectory() as tmp:
    base = [
        "ffmpeg", "-y", "-hwaccel", "cuda", "-i", str(src),
        "-c:v", "libvpx-vp9", "-b:v", str(video),
        "-deadline", "good", "-row-mt", "1", "-tile-columns", "2",
        "-threads", str(os.cpu_count() or 12),
        "-passlogfile", str(Path(tmp) / "pass")
    ]
    subprocess.run(base + ["-pass", "1", "-cpu-used", "4",
                           "-an", "-f", "null", os.devnull], check=True)
    subprocess.run(base + ["-pass", "2", "-cpu-used", "2",
                           "-c:a", "libopus", "-b:a", str(audio), str(out)], check=True)

print(f"Saved: {out} ({out.stat().st_size / src.stat().st_size:.0%} of original)")