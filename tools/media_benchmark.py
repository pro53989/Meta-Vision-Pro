"""Import camera originals over authorized ADB and compare recording metadata."""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess

PACKAGE = "com.keonyrus.tupovision"
MEDIA_NAME = re.compile(r"[0-9]+-[0-9a-f-]+\.(?:heic|png|mp4)")


def digest(path: Path) -> str:
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def import_originals(directory: Path) -> None:
    directory.mkdir(parents=True, exist_ok=True)
    listing = subprocess.check_output(
        ["adb", "shell", "run-as", PACKAGE, "ls", "files/originals"], text=True
    )
    for filename in listing.splitlines():
        if not MEDIA_NAME.fullmatch(filename):
            continue
        target = directory / filename
        stage = target.with_suffix(target.suffix + ".partial")
        owned = False
        try:
            with stage.open("xb") as output:
                owned = True
                subprocess.run(
                    ["adb", "exec-out", "run-as", PACKAGE, "cat", f"files/originals/{filename}"],
                    stdout=output,
                    check=True,
                )
            checksum = digest(stage)
            if stage.stat().st_size == 0:
                raise ValueError(f"Empty phone file {filename}")
            if target.exists() and digest(target) != checksum:
                raise ValueError(f"Existing original differs: {target}")
            if not target.exists():
                stage.rename(target)
            print(f"{checksum}  {target}")
        finally:
            if owned:
                stage.unlink(missing_ok=True)


def probe(path: Path) -> dict[str, object]:
    response = json.loads(subprocess.check_output(
        ["ffprobe", "-v", "error", "-show_streams", "-show_format", "-of", "json", str(path)],
        text=True,
    ))
    video = next((stream for stream in response["streams"] if stream["codec_type"] == "video"), None)
    if video is None:
        raise ValueError(f"No video stream in {path}")
    fields = (
        "codec_name", "profile", "width", "height", "pix_fmt", "avg_frame_rate",
        "bit_rate", "duration", "nb_frames", "color_space", "color_transfer", "color_primaries",
    )
    return {
        "file": str(path),
        "sha256": digest(path),
        "video": {field: video.get(field) for field in fields},
        "audio": [s["codec_name"] for s in response["streams"] if s["codec_type"] == "audio"],
        "container": {field: response["format"].get(field) for field in ("size", "duration", "bit_rate")},
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    ingest = commands.add_parser("import")
    ingest.add_argument("directory", type=Path)
    compare = commands.add_parser("compare")
    compare.add_argument("custom", type=Path)
    compare.add_argument("native", type=Path)
    args = parser.parse_args()
    if args.command == "import":
        import_originals(args.directory)
    else:
        print(json.dumps({"custom": probe(args.custom), "native": probe(args.native)}, indent=2))


if __name__ == "__main__":
    main()
