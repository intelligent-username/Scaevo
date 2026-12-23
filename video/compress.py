import os, subprocess, sys, tempfile
from pathlib import Path

VIDEO_PATH = r""          # optional: hardcode a path here
LIMIT = 1_000_000         # hard limit in bytes
KEEP_AUDIO = False        # portfolio clips usually autoplay muted
AUDIO_BITRATE = 48_000
SIDE = 1280               # longest edge; try 960 if it looks blocky
FPS = 24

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

audio = AUDIO_BITRATE if KEEP_AUDIO else 0
video = int(LIMIT * 0.95 * 8 / duration) - audio
if video < 50_000:
    sys.exit("Video is too long for this size limit. Trim it first.")

scale = (f"scale=w='if(gte(iw,ih),min({SIDE},iw),-2)':"
         f"h='if(gte(iw,ih),-2,min({SIDE},ih))':flags=lanczos")
out = src.with_suffix(".webm")

with tempfile.TemporaryDirectory() as tmp:
    def encode(bitrate, number, speed, extra):
        subprocess.run([
            "ffmpeg", "-y", "-i", str(src),
            "-vf", scale, "-fpsmax", str(FPS), "-pix_fmt", "yuv420p",
            "-c:v", "libvpx-vp9", "-b:v", str(bitrate),
            "-deadline", "good", "-cpu-used", str(speed),
            "-row-mt", "1", "-tile-columns", "1",
            "-threads", str(os.cpu_count() or 12),
            "-auto-alt-ref", "1", "-lag-in-frames", "25", "-g", "240",
            "-pass", str(number), "-passlogfile", str(Path(tmp) / "pass"),
            *extra
        ], check=True)

    encode(video, 1, 4, ["-an", "-f", "null", os.devnull])
    audio_args = ["-c:a", "libopus", "-b:a", str(audio)] if KEEP_AUDIO else ["-an"]

    for attempt in range(3):
        encode(video, 2, 0, audio_args + [str(out)])
        size = out.stat().st_size
        if size <= LIMIT:
            break
        video = int(video * LIMIT / size * 0.95)

status = "Saved" if size <= LIMIT else "Still over the limit"
print(f"{status}: {out} ({size / 1_000_000:.2f} MB)")
