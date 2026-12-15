"""Create a private synthetic HEVC/AAC fixture for Android StudioProbe."""
import json
from pathlib import Path
import struct
import subprocess
import sys
import tempfile


def fixture(path):
    with tempfile.TemporaryDirectory() as folder:
        video = Path(folder) / "bars.hevc"
        audio = Path(folder) / "tone.aac"
        subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i",
                        "testsrc2=size=320x240:rate=15:duration=3", "-c:v", "libx265",
                        "-x265-params", "log-level=error:bframes=0:keyint=15:repeat-headers=1",
                        "-f", "hevc", str(video)], check=True)
        subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i",
                        "sine=frequency=650:sample_rate=16000:duration=3", "-ac", "1", "-c:a", "aac",
                        "-b:a", "48k", "-f", "adts", str(audio)], check=True)
        packets = []
        for stream in (video, audio):
            data = stream.read_bytes()
            info = subprocess.check_output(["ffprobe", "-v", "error", "-show_packets",
                                            "-of", "json", str(stream)])
            for i, packet in enumerate(json.loads(info)["packets"]):
                offset = int(packet["pos"])
                is_audio = stream == audio
                payload = data[offset + (7 if is_audio else 0):offset + int(packet["size"])]
                pts = 1000 + i * 64000 if is_audio else i * 1000000 // 15
                packets.append((pts, is_audio, payload))
        with path.open("wb") as output:
            output.write(struct.pack(">i", len(packets)))
            for pts, is_audio, payload in sorted(packets):
                output.write(struct.pack(">?qi", is_audio, pts, len(payload)))
                output.write(payload)


if __name__ == "__main__":
    fixture(Path(sys.argv[1]))
