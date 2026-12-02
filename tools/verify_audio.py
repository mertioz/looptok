"""Compare a source recording with the audio exported by LoopTok. Requires FFmpeg."""

import argparse
import json
import subprocess
from pathlib import Path


def audio_format(path, audio_only=False):
    raw = subprocess.check_output([
        "ffprobe", "-v", "error", "-show_entries",
        "stream=codec_type,codec_name,profile,sample_rate,channels",
        "-of", "json", str(path),
    ])
    streams = json.loads(raw)["streams"]
    audio = [stream for stream in streams if stream["codec_type"] == "audio"]
    if not audio or (audio_only and len(streams) != 1):
        raise ValueError(f"Unexpected tracks in {path}")
    return audio[0]


def digest(path, codec):
    result = subprocess.check_output([
        "ffmpeg", "-nostdin", "-v", "error", "-i", str(path),
        "-map", "0:a:0", "-c:a", codec, "-f", "hash", "-hash", "sha256", "-",
    ])
    return result.decode("ascii").strip().split("=", 1)[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("export", type=Path)
    args = parser.parse_args()
    original = audio_format(args.source)
    exported = audio_format(args.export, audio_only=True)
    if original != exported:
        raise SystemExit(f"Audio formats differ: {original} / {exported}")
    print(f"{original['codec_name']} {original.get('profile', '')}, "
          f"{original['sample_rate']} Hz, {original['channels']} channel(s)")
    for label, codec in [("Encoded audio", "copy"), ("Decoded PCM", "pcm_f32le")]:
        reference = digest(args.source, codec)
        if digest(args.export, codec) != reference:
            raise SystemExit(f"{label} differs")
        print(f"{label} SHA-256: {reference}")


if __name__ == "__main__":
    main()
