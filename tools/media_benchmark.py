"""Import camera originals over authorized ADB and compare recording metadata."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

PACKAGE = "com.keonyrus.tupovision"
MEDIA_NAME = re.compile(r"[0-9]+-[0-9a-f-]+\.(?:heic|jpg|png|webp|mp4|mov|mkv|webm)")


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
        "bit_rate", "duration", "nb_frames", "color_space", "color_transfer", "color_primaries", "color_range",
    )
    return {
        "file": str(path),
        "sha256": digest(path),
        "video": {field: video.get(field) for field in fields},
        "audio": [s["codec_name"] for s in response["streams"] if s["codec_type"] == "audio"],
        "container": {field: response["format"].get(field) for field in ("size", "duration", "bit_rate")},
    }


def enhance(source: Path, directory: Path) -> None:
    """Write a separate denoised and debanded 10-bit HEVC derivative."""
    directory.mkdir(parents=True, exist_ok=True)
    destination = directory / f"{source.stem}-pro10.mp4"
    if destination.exists():
        raise FileExistsError(destination)
    encoders = subprocess.check_output(["ffmpeg", "-hide_banner", "-encoders"], text=True)
    gpu = subprocess.run(
        ["nvidia-smi", "--query-gpu=name", "--format=csv,noheader"],
        capture_output=True, text=True, check=False,
    ) if shutil.which("nvidia-smi") else None
    use_nvenc = gpu is not None and gpu.returncode == 0 and bool(gpu.stdout.strip()) and "hevc_nvenc" in encoders
    codec = ["-c:v", "hevc_nvenc", "-cq", "20"] if use_nvenc else ["-c:v", "libx265", "-crf", "19"]
    pixel_format = "p010le" if use_nvenc else "yuv420p10le"
    with tempfile.TemporaryDirectory(dir=directory) as temp:
        staged = Path(temp) / destination.name
        subprocess.run([
            "ffmpeg", "-nostdin", "-v", "error", "-i", str(source),
            "-map", "0:v:0", "-map", "0:a?", "-vf", f"hqdn3d,deband,format={pixel_format}",
            *codec, "-profile:v", "main10", "-tag:v", "hvc1", "-c:a", "copy",
            "-movflags", "+faststart", str(staged),
        ], check=True)
        report = probe(staged)
        staged.rename(destination)
    print(json.dumps({"encoder": codec[1], "file": str(destination), "video": report["video"]}, indent=2))


TOPAZ_PRESET = "topaz-proteus-4k"
STUDIO_PRESETS = ("studio-finish", "studio-4k", "studio-sdr")
PRESETS = ("original", "steady-color", "auto-light", "low-light-pro", "cinema-hdr",
           "pro-log", "cinema-4k", *STUDIO_PRESETS, TOPAZ_PRESET)


def audio_stream_hashes(path: Path) -> bytes:
    return subprocess.check_output([
        "ffmpeg", "-nostdin", "-v", "error", "-i", str(path), "-map", "0:a",
        "-c:a", "copy", "-f", "streamhash", "-",
    ])


def local_topaz() -> tuple[Path, Path] | None:
    if os.name != "nt":
        return None
    install = Path(os.environ.get("ProgramFiles", r"C:\Program Files"))
    data = Path(os.environ.get("ProgramData", r"C:\ProgramData"))
    vendor = Path("Topaz Labs LLC") / "Topaz Video AI"
    executable = install / vendor / "ffmpeg.exe"
    models = data / vendor / "models"
    if not executable.is_file() or not (models / "prob-4.json").is_file():
        return None
    if not any(models.glob("prob-v4-*.tz")):
        return None
    return executable, models


def render_topaz(source: Path, directory: Path, original: dict, preview: bool) -> Path:
    installation = local_topaz()
    if installation is None:
        raise ValueError("Topaz Video AI with cached Proteus models is required")
    executable, models = installation
    video = original["video"]
    tags = tuple(video[key] for key in ("color_primaries", "color_transfer", "color_space", "color_range"))
    if tags != ("bt709", "bt709", "bt709", "tv"):
        raise ValueError("Topaz Proteus 4K requires limited-range Rec.709 SDR. Use Studio 4K for HLG.")
    factor = 3840 / max(video["width"], video["height"])
    width = round(video["width"] * factor / 2) * 2
    height = round(video["height"] * factor / 2) * 2
    directory.mkdir(parents=True, exist_ok=True)
    suffix = "-preview" if preview else ""
    target = directory / f"{source.stem}-{TOPAZ_PRESET}{suffix}.mp4"
    if target.exists():
        raise FileExistsError(target)
    environment = dict(os.environ, TVAI_MODEL_DIR=str(models), TVAI_MODEL_DATA_DIR=str(models))
    filters = (f"tvai_up=model=prob-4:scale=0:w={width}:h={height}:device=0:vram=0.65:download=0"
               ":estimate=8:compression=0.15:details=0.12:noise=0.05:blend=0.1"
               f",scale=w={width}:h={height}:flags=lanczos,format=p010le")
    with tempfile.TemporaryDirectory(dir=directory) as temp:
        staged = Path(temp) / target.name
        subprocess.run([
            str(executable), "-nostdin", "-v", "error", "-i", str(source),
            *(["-t", "8"] if preview else []),
            "-map", "0:v:0", "-map", "0:a?", "-vf", filters, "-fps_mode", "passthrough",
            "-c:v", "hevc_nvenc", "-preset", "p6", "-tune", "hq", "-rc", "vbr", "-cq", "16", "-b:v", "0",
            "-profile:v", "main10", "-tag:v", "hvc1", "-colorspace", "bt709",
            "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv",
            "-c:a", "copy", "-movflags", "+faststart", str(staged),
        ], check=True, env=environment, cwd=executable.parent, timeout=900)
        report = probe(staged)
        encoded = report["video"]
        if (encoded["width"], encoded["height"], encoded["profile"]) != (width, height, "Main 10"):
            raise ValueError("Unexpected Topaz export dimensions or bit depth")
        if tuple(encoded[key] for key in ("color_primaries", "color_transfer", "color_space", "color_range")) != tags:
            raise ValueError("Topaz output color tags changed")
        if digest(source) != original["sha256"] or report["audio"] != original["audio"]:
            raise ValueError("Original or audio verification failed")
        if not preview:
            if video["nb_frames"] and encoded["nb_frames"] != video["nb_frames"]:
                raise ValueError("Topaz output frame count changed")
            if original["audio"] and audio_stream_hashes(source) != audio_stream_hashes(staged):
                raise ValueError("Topaz output audio payload changed")
        staged.rename(target)
    return target


def preserve(source: Path, directory: Path) -> Path:
    directory.mkdir(parents=True, exist_ok=True)
    checksum = digest(source)
    target = directory / f"{checksum[:16]}-{source.name}"
    with tempfile.TemporaryDirectory(dir=directory) as temp:
        staged = Path(temp) / target.name
        shutil.copyfile(source, staged)
        if digest(staged) != checksum:
            raise IOError("Imported copy failed SHA-256 verification")
        if not target.exists():
            staged.rename(target)
        elif digest(target) != checksum:
            raise IOError("Existing original has a different hash")
    return target


def scene_lift(source: Path, transform: str) -> float:
    command = [
        "ffmpeg", "-nostdin", "-v", "error", "-init_hw_device", "vulkan=gpu",
        "-filter_hw_device", "gpu", "-i", str(source), "-t", "8", "-an", "-vf",
        f"{transform},fps=2,scale=160:-2,format=yuv420p,signalstats,"
        "metadata=print:key=lavfi.signalstats.YAVG:file=-",
        "-f", "null", "-",
    ]
    log = subprocess.check_output(command, text=True)
    levels = [float(value) for value in re.findall(r"lavfi\.signalstats\.YAVG=([\d.]+)", log)]
    if not levels:
        raise ValueError("Could not measure scene luminance")
    return max(0.0, min(0.22, (95 - sorted(levels)[len(levels) // 2]) / 300))


def steady_commands(source: Path, script: Path, preview: bool) -> None:
    """Bounded channel gains for a relatively fixed subject, resetting on major cuts."""
    import numpy as np
    command = ["ffmpeg", "-v", "error", "-nostdin", "-i", str(source),
               *(["-t", "8"] if preview else []), "-an", "-vf",
               "fps=6,scale=80:48:flags=area,format=rgb24", "-f", "rawvideo", "-"]
    reference = previous = None
    gain = np.ones(3)
    samples = 0
    with subprocess.Popen(command, stdout=subprocess.PIPE) as decoder, script.open("w", encoding="ascii") as out:
        assert decoder.stdout
        while data := decoder.stdout.read(80 * 48 * 3):
            rgb = np.frombuffer(data, dtype=np.uint8).reshape(-1, 3).astype(float)
            usable = rgb[(rgb.min(axis=1) > 12) & (rgb.max(axis=1) < 242)]
            if len(usable) < 192:
                reference = None
                gain = np.ones(3)
            else:
                center = np.mean(usable, axis=0)
                if reference is None or previous is None or np.mean(abs(rgb - previous)) > 46:
                    reference = center
                    gain = np.ones(3)
                desired = np.clip(reference / np.maximum(center, 12), .78, 1.28)
                # Keep bright channels from being amplified into clipping.
                limit = 252 / np.maximum(np.percentile(rgb, 99.5, axis=0), 1)
                gain = np.minimum(.65 * gain + .35 * desired, np.maximum(1, limit))
            previous = rgb
            commands = [f"colorchannelmixer {k} {v:.6f}" for k, v in zip(("rr", "gg", "bb"), gain)]
            out.write(f"{samples/6:.6f} " + ", ".join(commands) + ";\n")
            samples += 1
        if decoder.wait() or not samples:
            raise ValueError("No usable color measurements")


def render(source: Path, directory: Path, preset: str, preview: bool) -> Path:
    source, directory = source.resolve(), directory.resolve()
    if preset == "original":
        return preserve(source, directory)
    original = probe(source)
    if preset == TOPAZ_PRESET:
        return render_topaz(source, directory, original, preview)
    video = original["video"]
    assert isinstance(video, dict)
    signal = tuple(video[key] for key in ("color_primaries", "color_transfer", "color_space", "color_range"))
    hlg = signal[:3] == ("bt2020", "arib-std-b67", "bt2020nc")
    sdr = signal[:3] == ("bt709", "bt709", "bt709")
    if not (hlg or sdr) or signal[3] != "tv":
        raise ValueError(f"Unsupported or ambiguous input tags {signal}. Preserve the original and verify its input color space.")
    if preset == "pro-log":
        target = preserve(source, directory)
        recipe = target.with_suffix(target.suffix + ".resolve.json")
        setup = {
            "media": target.name,
            "input_color_space": "Rec.2100 HLG" if hlg else "Rec.709 Standard (BT.709 transfer)",
            "timeline_color_space": "DaVinci Wide Gamut / DaVinci Intermediate",
            "output_color_space": "Rec.2100 HLG" if hlg else "Rec.709 Gamma 2.4",
            "notes": "Assign the source input in Resolve Color Management. Source is preserved; the working space transform is applied in Resolve. This package does not contain sensor LOG or a baked LOG export.",
        }
        with recipe.open("w", encoding="utf-8") as output:
            json.dump(setup, output, indent=2)
        return target
    if preset == "cinema-hdr" and not hlg:
        raise ValueError("Cinema HDR needs a Rec.2100 HLG original")
    studio = preset in STUDIO_PRESETS
    output_hlg = hlg and preset not in ("low-light-pro", "auto-light", "studio-sdr")
    matrix, primaries, transfer = ("bt2020nc", "bt2020", "arib-std-b67") if output_hlg else ("bt709", "bt709", "bt709")
    transform = (
        f"libplacebo=colorspace={matrix}:color_primaries={primaries}:color_trc={transfer}"
        ":range=tv:peak_detect=true:contrast_recovery=0.35:deband=true:deband_grain=0"
    )
    output_size = None
    if preset in ("cinema-4k", "studio-4k"):
        width, height = int(video["width"]), int(video["height"])
        factor = 3840 / max(width, height)
        output_size = (round(width * factor / 2) * 2, round(height * factor / 2) * 2)
        transform += f":w={output_size[0]}:h={output_size[1]}:upscaler=ewa_lanczos"
    if studio:
        # Keep texture in native clips and use stronger temporal filtering on the heavily compressed stream.
        low_bitrate = int(video.get("bit_rate") or 0) < 2_000_000
        denoise = "hqdn3d=1.25:0.9:3.2:2.0" if low_bitrate else "hqdn3d=0.55:0.45:1.8:1.4"
        transform += ":deband_iterations=2:deband_threshold=3.0" if low_bitrate else ":deband_threshold=2.0"
    else:
        denoise = "hqdn3d=1.8:1.4:4:3"
    filters = ["format=yuv420p10le", denoise, transform, "format=yuv420p10le"]
    if preset in ("low-light-pro", "auto-light"):
        lift = scene_lift(source, transform)
        if preset == "auto-light" and lift < .035:
            return preserve(source, directory)
        # Raise lower midtones while anchoring legal black and tapering to zero at highlights.
        x = "clip((val-64)/876,0,1)"
        chroma_gain = 1 + min(0.10, lift / 2)
        chroma = f"clip(512+(val-512)*{chroma_gain:.5f},64,960)"
        filters.append(f"lutyuv=y='val+876*{lift:.5f}*{x}*pow(1-{x},3)*6':u='{chroma}':v='{chroma}'")
    filters.append("format=p010le")
    directory.mkdir(parents=True, exist_ok=True)
    suffix = "-preview" if preview else ""
    target = directory / f"{source.stem}-{preset}{suffix}.mp4"
    if target.exists():
        raise FileExistsError(target)
    before = digest(source)
    with tempfile.TemporaryDirectory(dir=directory) as temp:
        staged = Path(temp) / target.name
        if preset == "steady-color":
            steady_commands(source, Path(temp) / "grade.txt", preview)
            filters = ["zscale=matrix=gbr:range=full", "format=gbrp16le",
                       "sendcmd=f=grade.txt", "colorchannelmixer",
                       f"zscale=matrix={matrix}:range=limited", "format=yuv420p10le", "format=p010le"]
        rate_control = ["-preset", "p7", "-tune", "hq", "-rc", "vbr", "-cq", "16", "-b:v", "0",
                        "-spatial-aq", "1", "-temporal-aq", "1", "-rc-lookahead", "20"] if studio else ["-cq", "19"]
        subprocess.run([
            "ffmpeg", "-nostdin", "-v", "error", "-init_hw_device", "vulkan=gpu",
            "-filter_hw_device", "gpu", "-i", str(source), *(["-t", "8"] if preview else []),
            "-map", "0:v:0", "-map", "0:a?", "-vf", ",".join(filters),
            "-fps_mode", "passthrough",
            "-c:v", "hevc_nvenc", "-profile:v", "main10", *rate_control, "-tag:v", "hvc1",
            "-colorspace", matrix, "-color_primaries", primaries, "-color_trc", transfer,
            "-color_range", "tv", "-c:a", "copy", "-movflags", "+faststart", str(staged),
        ], check=True, cwd=temp)
        report = probe(staged)
        encoded = report["video"]
        assert isinstance(encoded, dict)
        if tuple(encoded[key] for key in ("color_primaries", "color_transfer", "color_space", "color_range")) != (primaries, transfer, matrix, "tv"):
            raise ValueError("Encoded color tags do not match the requested transform")
        if encoded["profile"] != "Main 10" or digest(source) != before:
            raise ValueError("Derivative bit depth or source verification failed")
        if report["audio"] != original["audio"]:
            raise ValueError("Derivative audio streams differ from source")
        if output_size and (encoded["width"], encoded["height"]) != output_size:
            raise ValueError("Unexpected output dimensions")
        if studio and not preview:
            source_frames, result_frames = video["nb_frames"], encoded["nb_frames"]
            if source_frames and result_frames and source_frames != result_frames:
                raise ValueError("Video frame count changed")
            if original["audio"] and audio_stream_hashes(source) != audio_stream_hashes(staged):
                raise ValueError("Audio payload changed")
        staged.rename(target)
    return target


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    ingest = commands.add_parser("import")
    ingest.add_argument("directory", type=Path)
    compare = commands.add_parser("compare")
    compare.add_argument("custom", type=Path)
    compare.add_argument("native", type=Path)
    benchmark = commands.add_parser("benchmark", help="Compare native and both DAT recordings in one report")
    benchmark.add_argument("native", type=Path)
    benchmark.add_argument("dat_1_0_1", type=Path)
    benchmark.add_argument("dat_1_1_1", type=Path)
    process = commands.add_parser("pro10")
    process.add_argument("source", type=Path)
    process.add_argument("directory", type=Path)
    native = commands.add_parser("import-native")
    native.add_argument("source", type=Path)
    native.add_argument("directory", type=Path)
    presets = commands.add_parser("render")
    presets.add_argument("preset", choices=PRESETS)
    presets.add_argument("source", type=Path)
    presets.add_argument("directory", type=Path)
    presets.add_argument("--preview", action="store_true")
    args = parser.parse_args()
    if args.command == "import":
        import_originals(args.directory)
    elif args.command == "pro10":
        enhance(args.source, args.directory)
    elif args.command == "import-native":
        print(preserve(args.source, args.directory))
    elif args.command == "render":
        print(render(args.source, args.directory, args.preset, args.preview))
    elif args.command == "benchmark":
        clips = {
            "native": args.native,
            "dat_1_0_1": args.dat_1_0_1,
            "dat_1_1_1": args.dat_1_1_1,
        }
        report = {label: probe(path) for label, path in clips.items()}
        if len({entry["sha256"] for entry in report.values()}) != len(clips):
            parser.error("Benchmark requires three distinct recordings")
        print(json.dumps(report, indent=2))
    else:
        print(json.dumps({"custom": probe(args.custom), "native": probe(args.native)}, indent=2))


if __name__ == "__main__":
    main()
