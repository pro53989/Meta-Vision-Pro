"""Wi-Fi and USB job bridge and restricted local-agent handoff for Meta Vision Pro."""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
import threading
from phone_link import PhoneLink
from datetime import datetime, timezone

from media_benchmark import PRESETS, SEED_PRESET, TOPAZ_PRESET, TWO_PASS_PRESET, digest, local_topaz, probe, render
import seedvr2_local

PACKAGE = "com.keonyrus.tupovision"
PHONE_ROOT = "files/agent_jobs"
ID = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
MEDIA = re.compile(r"source\.(mp4|mov|mkv|webm|heic|jpg|png|webp)")
RESULT = re.compile(r"result\.(mp4|mov|mkv|webm|heic|jpg|png|webp)")
DENY = ("command", "read_file", "write_file", "mcp", "read_url", "execute_url", "download_url")
MAX_JSON = 256 * 1024


def local_json(path: Path, value: object) -> None:
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=path.parent, delete=False) as output:
        json.dump(value, output, indent=2, ensure_ascii=False)
        scratch = Path(output.name)
    try:
        scratch.replace(path)
    finally:
        scratch.unlink(missing_ok=True)


def tool_paths() -> dict[str, str | None]:
    programs = Path(os.environ.get("ProgramFiles", "/opt"))
    candidates = {
        "DaVinci Resolve": programs / "Blackmagic Design/DaVinci Resolve/Resolve.exe",
        "Topaz Video AI": programs / "Topaz Labs LLC/Topaz Video AI/Topaz Video AI.exe",
    }
    return {
        "FFmpeg": shutil.which("ffmpeg"),
        "FFprobe": shutil.which("ffprobe"),
        **{name: str(path) if path.is_file() else None for name, path in candidates.items()},
    }


def executable(name: str) -> str | None:
    direct = shutil.which(name)
    if direct or name != "agy":
        return direct
    for candidate in (
        Path(os.environ.get("LOCALAPPDATA", ".")) / "agy/bin/agy.exe",
        Path.home() / ".gemini/bin/agy.exe",
    ):
        if candidate.is_file():
            return str(candidate)
    return None


def invoke(command: list[str], **kwargs: object) -> subprocess.CompletedProcess[str]:
    # npm exposes Codex through a cmd shim on Windows. Only fixed arguments and validated
    # workspace paths are used with that shim. Model prompts are always passed over stdin.
    if os.name == "nt" and Path(command[0]).suffix.lower() == ".cmd":
        command = [os.environ.get("COMSPEC", "cmd.exe"), "/d", "/c", *command]
    return subprocess.run(command, text=True, encoding="utf-8", errors="replace", **kwargs)


def codex_policy() -> list[str]:
    return [
        "-c", 'default_permissions="mvp_handoff"',
        "-c", 'permissions.mvp_handoff.filesystem={":minimal"="read"}',
        "-c", "permissions.mvp_handoff.network.enabled=false",
        "-c", 'web_search="disabled"',
    ]


def detect() -> dict[str, object]:
    agents: dict[str, dict[str, object]] = {}
    for label, command, auth in (
        ("codex", "codex", ["login", "status"]),
        ("antigravity", "agy", ["usage", "--json"]),
    ):
        program = executable(command)
        state: dict[str, object] = {"installed": bool(program), "authenticated": False, "available": False}
        if program:
            try:
                check = invoke([program, *auth], capture_output=True, timeout=12)
                if label == "codex":
                    authenticated = check.returncode == 0 and "logged in" in (check.stdout + check.stderr).lower()
                else:
                    authenticated = check.returncode == 0 and json.loads(check.stdout).get("status") == "SUCCESS"
                state["authenticated"] = authenticated
                state["available"] = authenticated and label == "antigravity"
                if authenticated and label == "codex":
                    # This Windows sandbox cannot enforce the required deny-by-default read profile.
                    if os.name == "nt":
                        state["reason"] = "Strict Codex filesystem restrictions are unsupported on this Windows host"
                        agents[label] = state
                        continue
                    # Decline when a user profile could start additional tools outside the job.
                    if (Path.home() / ".codex" / "config.toml").is_file() or os.environ.get("CODEX_HOME"):
                        state["reason"] = "Codex requires an isolated, preconfigured runtime profile for workspace dispatch"
                        agents[label] = state
                        continue
                    # Validate the restrictive profile on the actual host before offering dispatch.
                    scratch = Path(__file__).resolve()
                    if not re.fullmatch(r"[A-Za-z0-9 :_./\\-]+", str(scratch)):
                        state["reason"] = "Sandbox probe path contains unsupported characters"
                    else:
                        code = "import pathlib; pathlib.Path(" + repr(str(scratch)) + ").read_bytes()"
                        probe_run = invoke(
                            [program, "sandbox", *codex_policy(), "--", "python", "-c", code],
                            capture_output=True, timeout=12,
                        )
                        denied = (probe_run.stderr + probe_run.stdout).lower()
                        # A failed sandbox setup is deliberately different from a denied file read.
                        state["available"] = "permissionerror:" in denied and probe_run.returncode != 0
                        if not state["available"]:
                            state["reason"] = "Strict filesystem restrictions could not be verified on this host"
            except (ValueError, OSError, subprocess.TimeoutExpired):
                state["reason"] = "Authentication or sandbox probe unavailable"
        agents[label] = state
    supported = set(PRESETS)
    if not local_topaz():
        supported.difference_update((TOPAZ_PRESET, TWO_PASS_PRESET))
    if not seedvr2_local.available():
        supported.difference_update((SEED_PRESET, TWO_PASS_PRESET))
    presets = tuple(preset for preset in PRESETS if preset in supported)
    return {"agents": agents, "tools": {name: bool(path) for name, path in tool_paths().items()}, "presets": presets}


class Phone:
    def __init__(self, adb: str, serial: str | None) -> None:
        self.command = [adb] + (["-s", serial] if serial else [])

    def read(self, path: str) -> bytes:
        return subprocess.check_output(
            [*self.command, "exec-out", "run-as", PACKAGE, "cat", path], stderr=subprocess.PIPE, timeout=20
        )

    def names(self, path: str) -> list[str]:
        result = subprocess.run(
            [*self.command, "shell", "run-as", PACKAGE, "ls", "-1", path],
            capture_output=True, text=True, timeout=12,
        )
        return result.stdout.splitlines() if result.returncode == 0 else []

    def pull(self, path: str, output: Path) -> None:
        with output.open("wb") as stream:
            subprocess.run([*self.command, "exec-out", "run-as", PACKAGE, "cat", path],
                           stdout=stream, stderr=subprocess.PIPE, check=True, timeout=900)

    def send(self, path: str, file: Path) -> None:
        # On Windows adb shell can treat a binary 0x1a as EOF and still return success.
        # Stream ASCII into private storage, then verify before replacing any prior file.
        if not re.fullmatch(r"files/agent_jobs/(?:[a-z0-9-]+/)?[a-z0-9_.-]+", path) or ".." in path:
            raise ValueError("Invalid bridge destination")
        stage = path + ".partial"
        remote = f"run-as {PACKAGE} sh -c 'base64 -d > {stage} && sha256sum {stage}'"
        checksum = hashlib.sha256()
        with file.open("rb") as source, subprocess.Popen(
            [*self.command, "shell", "-T", remote], stdin=subprocess.PIPE,
            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
        ) as transfer:
            timeout = threading.Timer(900, transfer.kill)
            timeout.start()
            try:
                while chunk := source.read(3 * 16384):
                    checksum.update(chunk)
                    transfer.stdin.write(base64.b64encode(chunk) + b"\n")
                output, _ = transfer.communicate()
                if transfer.returncode or output.split()[:1] != [checksum.hexdigest().encode()]:
                    raise OSError("Incomplete transfer. Previous phone copy preserved.")
            finally:
                timeout.cancel()
        subprocess.run([*self.command, "shell", "run-as", PACKAGE, "mv", stage, path],
                       check=True, capture_output=True, timeout=15)


def status(job: Path, phone: Phone, phase: str, message: str, **details: object) -> None:
    value = {"phase": phase, "message": message, "updated": time.time_ns(), **details}
    local_json(job / "status.json", value)
    phone.send(f"{PHONE_ROOT}/{job.name}/status.json", job / "status.json")


def append_history(job: Path, event: dict[str, object]) -> None:
    with (job / "history.jsonl").open("a", encoding="utf-8") as history:
        history.write(json.dumps({"at": datetime.now(timezone.utc).isoformat(), **event}, ensure_ascii=False) + "\n")


def ingest(root: Path, phone: Phone, job_id: str) -> tuple[Path, Path]:
    phone_job = f"{PHONE_ROOT}/{job_id}"
    raw = phone.read(f"{phone_job}/task.json")
    if len(raw) > MAX_JSON:
        raise ValueError("Task manifest exceeds limit")
    request = json.loads(raw)
    if not isinstance(request, dict):
        raise ValueError("Invalid task manifest")
    name, instructions, checksum = (request.get(key) for key in ("media", "instructions", "sha256"))
    if not isinstance(name, str) or not MEDIA.fullmatch(name):
        raise ValueError("Invalid original filename")
    if not isinstance(instructions, str) or not 0 < len(instructions.strip()) <= 8000:
        raise ValueError("Invalid instructions")
    if not isinstance(checksum, str) or not re.fullmatch(r"[0-9a-f]{64}", checksum):
        raise ValueError("Invalid original hash")
    job = root / job_id
    if job.is_symlink() or job.resolve().parent != root:
        raise ValueError("Job directory leaves the workspace")
    job.mkdir(exist_ok=True)
    source = job / name
    if source.is_symlink() or source.resolve().parent != job:
        raise ValueError("Original leaves the workspace")
    if not (job / "task.json").exists():
        status(job, phone, "transferring", "Copying original to PC")
        if not source.exists():
            with tempfile.TemporaryDirectory(dir=job) as stage:
                partial = Path(stage) / name
                phone.pull(f"{phone_job}/{name}", partial)
                if digest(partial) != checksum:
                    raise ValueError("Original SHA-256 mismatch")
                partial.rename(source)
        if digest(source) != checksum:
            raise ValueError("Stored original SHA-256 mismatch")
        try:
            metadata = probe(source)
            metadata.pop("file", None)
        except (subprocess.CalledProcessError, ValueError, FileNotFoundError):
            metadata = {"bytes": source.stat().st_size, "sha256": checksum}
        local_json(job / "metadata.json", metadata)
        (job / "TASK.md").write_text(instructions + "\n", encoding="utf-8")
        local_json(job / "task.json", {"media": name, "instructions": instructions, "sha256": checksum})
        append_history(job, {"phase": "imported", "sha256": checksum})
        status(job, phone, "ready", "Original verified on PC")
    else:
        stored = json.loads((job / "task.json").read_text(encoding="utf-8"))
        if stored != {"media": name, "instructions": instructions, "sha256": checksum}:
            raise ValueError("Task manifest changed after import")
    return job, source


def prompt(job: Path) -> str:
    task = (job / "TASK.md").read_text(encoding="utf-8")
    metadata = json.loads((job / "metadata.json").read_text(encoding="utf-8"))
    history = job / "history.jsonl"
    previous = history.read_text(encoding="utf-8")[-12000:] if history.exists() else ""
    return (
        "Propose one media processing plan. Do not call tools. Use only the supplied task context. "
        "The owner will approve any processing. Return JSON with keys preset and summary. "
        f"Preset must be one of {', '.join(PRESETS)}. For a still or unsupported signal choose original. "
        "Topaz Proteus 4K is a local preset for verified Rec.709 SDR. Other Topaz work and Resolve work are manual handoffs. "
        "Keep the summary under 1200 characters.\n"
        + json.dumps({"instructions": task, "technical_metadata": metadata, "prior_handoff": previous,
                      "available_pc_tools": [name for name, path in tool_paths().items() if path]}, ensure_ascii=False)
    )


def plan(agent: str, job: Path) -> dict[str, str]:
    schema = {
        "type": "object", "additionalProperties": False, "required": ["preset", "summary"],
        "properties": {"preset": {"type": "string", "enum": list(PRESETS)}, "summary": {"type": "string"}},
    }
    with tempfile.TemporaryDirectory(dir=job) as temp:
        work = Path(temp)
        if agent == "antigravity":
            program = executable("agy")
            settings = json.dumps({"permissions": {"deny": [f"{name}(*)" for name in DENY]}})
            # Process argv contains only static policy and schema; task data goes to stdin.
            args = ["--mode=plan", "--disable-slash-commands", "--settings", settings,
                    "--output-format", "json", "--json-schema", json.dumps(schema), "--print-timeout", "90s"]
        elif agent == "codex":
            program = executable("codex")
            schema_file = work / "schema.json"
            local_json(schema_file, schema)
            if os.name == "nt" and not re.fullmatch(r"[A-Za-z0-9 :_./\\-]+", str(schema_file)):
                raise ValueError("Workspace path is incompatible with the local Codex command shim")
            args = ["-a", "never", *codex_policy(), "--disable", "shell_tool", "exec",
                    "--ephemeral", "--skip-git-repo-check", "--output-schema", str(schema_file),
                    "-o", str(work / "answer.json"), "-"]
        else:
            raise ValueError("Unknown agent")
        capabilities = detect()["agents"]
        if not program or not capabilities[agent]["available"]:
            raise ValueError(f"{agent} is unavailable under the required restrictions")
        result = invoke([program, *args], input=prompt(job), cwd=work, capture_output=True, timeout=120)
        if result.returncode:
            raise RuntimeError(f"{agent} stopped. Check authentication and local CLI policy")
        if agent == "antigravity":
            envelope = json.loads(result.stdout)
            if str(envelope.get("status")).upper() != "SUCCESS":
                raise RuntimeError("Antigravity did not complete the plan")
            answer = envelope.get("response")
            answer = json.loads(answer) if isinstance(answer, str) else answer
        else:
            answer = json.loads((work / "answer.json").read_text(encoding="utf-8"))
        if not isinstance(answer, dict) or answer.get("preset") not in PRESETS or not isinstance(answer.get("summary"), str):
            raise ValueError("Agent returned an unsupported plan")
        return {"preset": answer["preset"], "summary": answer["summary"][:1200]}


def requests(job: Path, source: Path, phone: Phone) -> None:
    phone_job = f"{PHONE_ROOT}/{job.name}"
    handled = job / "requests"
    handled.mkdir(exist_ok=True)
    names = [name for name in phone.names(f"{phone_job}/requests")
             if name.endswith(".json") and ID.fullmatch(name[:-5])]
    for name in sorted(names):
        marker = handled / name
        if marker.exists():
            continue
        raw = phone.read(f"{phone_job}/requests/{name}")
        if len(raw) > MAX_JSON:
            continue
        request = json.loads(raw)
        if not isinstance(request, dict):
            continue
        # Persist before doing work. If interrupted, create a fresh request to retry.
        local_json(marker, request)
        try:
            if request.get("action") == "plan":
                agent = request.get("agent")
                if agent not in ("codex", "antigravity"):
                    raise ValueError("Unknown agent")
                status(job, phone, "planning", f"{agent} is preparing a plan")
                proposal = {"id": name[:-5], "agent": agent, **plan(agent, job)}
                local_json(job / "proposal.json", proposal)
                append_history(job, {"phase": "proposed", **proposal})
                status(job, phone, "approval", "Review the processing plan", proposal=proposal)
            elif request.get("action") in ("render", "render-preset"):
                if request["action"] == "render-preset":
                    preset = request.get("preset")
                    if preset not in PRESETS:
                        raise ValueError("Unsupported processing preset")
                elif request.get("proposal") == "original":
                    preset = "original"
                else:
                    proposal = json.loads((job / "proposal.json").read_text(encoding="utf-8"))
                    if request.get("proposal") != proposal["id"]:
                        raise ValueError("Approval does not match the current plan")
                    preset = proposal["preset"]
                checksum = json.loads((job / "task.json").read_text(encoding="utf-8"))["sha256"]
                if digest(source) != checksum:
                    raise ValueError("Original changed; processing stopped")
                status(job, phone, "processing", f"Running approved {preset} preset")

                def progress(message, eta):
                    try:
                        status(job, phone, "processing", message, eta_seconds=eta)
                    except (OSError, subprocess.SubprocessError):
                        # The local render can finish when the phone goes offline.
                        print(f"Workspace: {message}", flush=True)

                result = render(source, job / "outputs" / name[:-5], preset, False, progress)
                if digest(source) != checksum or not RESULT.fullmatch("result" + result.suffix.lower()):
                    raise ValueError("Original verification or result format failed")
                result_name = "result" + result.suffix.lower()
                result_hash = digest(result)
                append_history(job, {"phase": "rendered", "preset": preset, "sha256": result_hash})
                status(job, phone, "returning", "Copying completed media to phone")
                phone.send(f"{phone_job}/{result_name}", result)
                status(job, phone, "complete", "Result ready to save", result=result_name, sha256=result_hash)
            else:
                raise ValueError("Unknown workspace request")
        except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
            message = str(error) if isinstance(error, (ValueError, RuntimeError)) else "The local operation failed"
            append_history(job, {"phase": "error", "message": message[:300]})
            status(job, phone, "error", message[:300])


def heartbeat(command):
    subprocess.run([*command, "shell", "run-as", PACKAGE, "mkdir", "-p", PHONE_ROOT],
                   check=True, capture_output=True, timeout=8)
    subprocess.run([*command, "shell", "run-as", PACKAGE, "touch", PHONE_ROOT + "/.online"],
                   check=True, capture_output=True, timeout=8)


def pulse(command, stopped):
    # Long renders should not make a connected PC appear offline.
    while not stopped.wait(10):
        try:
            heartbeat(command)
        except (OSError, subprocess.SubprocessError):
            continue


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("doctor", "remember", "connect", "watch", "open-tool", "return-media"))
    parser.add_argument("--job", help="Workspace job ID for operator handoff")
    parser.add_argument("--tool", choices=("DaVinci Resolve", "Topaz Video AI"))
    parser.add_argument("--media", type=Path, help="Completed media inside the job directory")
    parser.add_argument("--root", type=Path, default=Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "MetaVisionPro" / "jobs")
    parser.add_argument("--serial", help="ADB device to use when multiple phones are connected")
    args = parser.parse_args()
    if args.command == "doctor":
        print(json.dumps(detect(), indent=2))
        return
    adb = shutil.which("adb")
    if not adb:
        parser.error("ADB is unavailable")
    root = args.root.resolve()
    root.mkdir(parents=True, exist_ok=True)
    phone = Phone(adb, args.serial)
    link = PhoneLink(adb, root)
    if args.command == "remember":
        link.remember(args.serial)
        print("Saved local phone fingerprint. Use connect or watch to reconnect.")
        return
    pinned = not args.serial and link.pin.is_file()
    if args.command == "connect" or (pinned and args.command == "return-media"):
        if pinned:
            phone.command = link.resolve()
        elif not args.serial:
            parser.error("Select your authorized phone once with remember")
        if args.command == "connect":
            subprocess.run([*phone.command, "shell", "run-as", PACKAGE, "pwd"],
                           capture_output=True, check=True, timeout=8)
            print("Vanta Lens connected.")
            return
    if args.command in ("open-tool", "return-media"):
        if not args.job or not ID.fullmatch(args.job):
            parser.error("Provide a valid workspace job ID")
        job = root / args.job
        if job.is_symlink() or job.resolve().parent != root or not (job / "task.json").is_file():
            parser.error("Workspace job does not exist")
        if args.command == "open-tool":
            tool = tool_paths().get(args.tool)
            if not tool:
                parser.error("Select an installed desktop tool with --tool")
            subprocess.Popen([tool], cwd=job)
            print(f"Opened {args.tool}. Job folder: {job}")
        else:
            if not args.media:
                parser.error("Provide a completed file with --media")
            media = args.media.resolve()
            name = "result" + media.suffix.lower()
            if job not in media.parents or not media.is_file() or not RESULT.fullmatch(name):
                parser.error("Completed media must be a supported file inside the job folder")
            manifest = json.loads((job / "task.json").read_text(encoding="utf-8"))
            if digest(job / manifest["media"]) != manifest["sha256"]:
                parser.error("The stored original has changed")
            phone.send(f"{PHONE_ROOT}/{job.name}/{name}", media)
            checksum = digest(media)
            append_history(job, {"phase": "manual_return", "sha256": checksum})
            status(job, phone, "complete", "Result ready to save", result=name, sha256=checksum)
        return
    if os.name == "nt":
        import msvcrt
        # Hold the handle for the entire watch loop, even when the phone is away.
        lease = (root / ".bridge.lock").open("a+b")
        try:
            msvcrt.locking(lease.fileno(), msvcrt.LK_NBLCK, 1)
        except OSError:
            print("Vanta Lens Bridge is already running.")
            return
    print("Vanta Lens | Waiting for phone via Wi-Fi or USB. Ctrl-C to stop.", flush=True)
    connected = None
    stopped = threading.Event()
    next_discovery = 0.0
    recovered: set[str] = set()
    while True:
        try:
            if pinned:
                phone.command = link.resolve()
            if connected != phone.command:
                stopped.set()
                heartbeat(phone.command)
                stopped = threading.Event()
                threading.Thread(target=pulse, args=(phone.command.copy(), stopped), daemon=True).start()
                connected = phone.command.copy()
                next_discovery = 0
                print("Phone connected. Watching workspace.", flush=True)
            if time.monotonic() >= next_discovery:
                local_json(root / "capabilities.json", detect())
                phone.send(f"{PHONE_ROOT}/capabilities.json", root / "capabilities.json")
                next_discovery = time.monotonic() + 60
            for job_id in phone.names(PHONE_ROOT):
                if not ID.fullmatch(job_id):
                    continue
                try:
                    job, source = ingest(root, phone, job_id)
                    if job_id not in recovered:
                        state = job / "status.json"
                        if state.exists() and json.loads(state.read_text(encoding="utf-8")).get("phase") in (
                            "planning", "processing", "returning",
                        ):
                            append_history(job, {"phase": "interrupted"})
                            status(job, phone, "error", "Previous operation was interrupted. Submit it again to retry.")
                        recovered.add(job_id)
                    requests(job, source, phone)
                except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
                    print(f"Job {job_id}: {type(error).__name__}", flush=True)
        except (OSError, subprocess.SubprocessError):
            if connected:
                print("Waiting for phone. Reconnecting automatically.", flush=True)
            stopped.set()
            connected = None
        time.sleep(2 if connected else 5)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
