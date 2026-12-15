"""Local ComfyUI SeedVR2 video processor for approved Vanta Lens jobs."""

from __future__ import annotations

import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import time
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import uuid4

SERVER = "http://127.0.0.1:8188"
MODEL = "seedvr2_3b_int8_convrot.safetensors"
VAE = "seedvr2_ema_vae_fp16.safetensors"
CHUNK_FRAMES = 49
CHUNK_OVERLAP = 4


def api(route, body=None):
    request = Request(SERVER + route, data=json.dumps(body).encode() if body is not None else None,
                      headers={"Content-Type": "application/json"})
    with urlopen(request, timeout=8) as response:
        return json.load(response)


def available():
    try:
        loaders = api("/object_info/UNETLoader")
        vaes = api("/object_info/VAELoader")
        return (MODEL in loaders["UNETLoader"]["input"]["required"]["unet_name"][0]
                and VAE in vaes["VAELoader"]["input"]["required"]["vae_name"][0]
                and all(api("/object_info/" + node) for node in
                        ("SeedVR2Conditioning", "SeedVR2TemporalChunk", "VHS_LoadVideoPath", "VHS_VideoCombine")))
    except (OSError, ValueError, KeyError, TypeError):
        return False


def workflow(source, dimensions, rate, begin, count, prefix):
    width, height = dimensions
    graph = {}

    def node(number, kind, **inputs):
        graph[str(number)] = {"class_type": kind, "inputs": inputs}
        return [str(number), 0]

    frames = node(1, "VHS_LoadVideoPath", video=str(source), force_rate=0.0, custom_width=0,
                  custom_height=0, frame_load_cap=count, skip_first_frames=begin, select_every_nth=1,
                  format="None")
    scaled = node(2, "ImageScale", image=frames, upscale_method="lanczos",
                  width=width, height=height, crop="disabled")
    padded = node(3, "SeedVR2Preprocess", resized_images=scaled)
    vae = node(4, "VAELoader", vae_name=VAE)
    model = node(5, "UNETLoader", unet_name=MODEL, weight_dtype="default")
    latent = node(6, "VAEEncodeTiled", pixels=padded, vae=vae, tile_size=512,
                  overlap=128, temporal_size=32, temporal_overlap=8)
    chunks = node(7, "SeedVR2TemporalChunk", latent=latent, temporal_overlap=2,
                  chunking_mode="manual", **{"chunking_mode.frames_per_chunk": 9})
    positive = node(8, "SeedVR2Conditioning", model=model, vae_conditioning=chunks)
    sampled = node(9, "KSampler", model=model, positive=positive, negative=["8", 1],
                   latent_image=chunks, seed=42, steps=1, cfg=1.0, sampler_name="euler",
                   scheduler="simple", denoise=1.0)
    merged = node(10, "SeedVR2TemporalMerge", latents=sampled, temporal_overlap=["7", 1])
    decoded = node(11, "VAEDecodeTiled", samples=merged, vae=vae, tile_size=384,
                   overlap=64, temporal_size=32, temporal_overlap=8)
    corrected = node(12, "SeedVR2PostProcessing", images=decoded, original_resized_images=scaled,
                     color_correction_method="lab")
    node(13, "VHS_VideoCombine", images=corrected, frame_rate=rate, loop_count=0,
         filename_prefix=prefix, format="video/ffv1-mkv", pingpong=False, save_output=False,
         pix_fmt="yuv420p10le", save_metadata=False)
    return graph


def infer(graph, filename):
    prefix = graph["13"]["inputs"]["filename_prefix"]
    try:
        reply = api("/prompt", {"prompt": graph})
    except HTTPError as error:
        detail = error.read(4096).decode(errors="replace")
        raise ValueError(f"ComfyUI rejected the SeedVR2 workflow: {detail[:700]}") from error
    prompt = reply["prompt_id"]
    deadline = time.monotonic() + 1800
    while time.monotonic() < deadline:
        history = api("/history/" + prompt).get(prompt)
        if history:
            if history.get("status", {}).get("status_str") != "success":
                failure = history.get("status", {}).get("messages", [])
                detail = next((item[1].get("exception_message", "") for item in failure
                               if item[0] == "execution_error"), "")
                raise ValueError("SeedVR2 failed on the PC. " + detail[:500])
            files = history.get("outputs", {}).get("13", {}).get("gifs", [])
            match = next((item for item in files if item.get("filename", "").endswith(".mkv")
                          and item.get("filename", "").startswith(prefix)
                          and item.get("type") == "temp"), None)
            if match is None:
                raise ValueError("ComfyUI did not return the lossless SeedVR2 intermediate")
            query = urlencode({key: match.get(key, "") for key in ("filename", "subfolder", "type")})
            with urlopen(SERVER + "/view?" + query, timeout=60) as response, filename.open("xb") as output:
                shutil.copyfileobj(response, output, 262144)
            return
        time.sleep(2)
    raise TimeoutError("SeedVR2 is still running in ComfyUI after the preset timed out")


def run(source, target, dimensions, rate, frames, progress):
    with tempfile.TemporaryDirectory(dir=target.parent) as directory:
        root = Path(directory)
        parts = []
        start = time.monotonic()
        for frame in range(0, frames, CHUNK_FRAMES):
            count = min(CHUNK_FRAMES, frames - frame)
            first = max(0, frame - CHUNK_OVERLAP)
            stop = min(frames, frame + count + CHUNK_OVERLAP)
            lossless = root / f"full-{frame:07}.mkv"
            infer(workflow(source, dimensions, rate, first, stop - first, "vanta_seed_" + uuid4().hex), lossless)
            trimmed = root / f"part-{frame:07}.mkv"
            offset = frame - first
            subprocess.run([
                "ffmpeg", "-nostdin", "-v", "error", "-i", str(lossless), "-an",
                "-vf", f"trim=start_frame={offset}:end_frame={offset + count},setpts=PTS-STARTPTS",
                "-c:v", "ffv1", "-pix_fmt", "yuv420p10le", str(trimmed),
            ], check=True)
            parts.append(trimmed.name)
            lossless.unlink()
            done = frame + count
            eta = max(0, round((time.monotonic() - start) / done * (frames - done)))
            progress(f"SeedVR2 · {done} of {frames} frames", eta)
        manifest = root / "parts.ffconcat"
        manifest.write_text("\n".join(f"file {part}" for part in parts), encoding="ascii")
        subprocess.run([
            "ffmpeg", "-nostdin", "-v", "error", "-f", "concat", "-safe", "1",
            "-i", str(manifest), "-c", "copy", str(target),
        ], check=True)
