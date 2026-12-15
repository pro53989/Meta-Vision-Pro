"""Foreground, paired HTTPS receiver for owner-selected Vanta Lens originals."""
import argparse
import base64
import datetime as dt
import hmac
import http.server
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import ssl
import tempfile

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from media_benchmark import SEED_PRESET, TOPAZ_PRESET, TWO_PASS_PRESET, available_presets, digest, render

PORT = 48716
ROOT = Path(os.environ.get("LOCALAPPDATA", Path.home())) / "MetaVisionPro" / "wifi"
MODES = ("original", "steady-color", "auto-light", "low-light-pro", "cinema-hdr",
         "studio-finish", "studio-4k", "studio-sdr", TOPAZ_PRESET, SEED_PRESET, TWO_PASS_PRESET)
ROUTE = re.compile(r"/([a-z0-9-]+)/([a-f0-9]{64})[.](mp4|mov|mkv|webm|jpg|jpeg|png|heic|heif|webp)")


def pair(root, address):
    ip = ipaddress.IPv4Address(address)
    if not ip.is_private or ip.is_unspecified:
        raise ValueError("Use a private network address")
    root.mkdir(parents=True, exist_ok=True)
    if (root / "pair.json").exists():
        raise FileExistsError("Already paired. Keep the existing pairing or select a new directory.")
    key = ec.generate_private_key(ec.SECP256R1())
    subject = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "Vanta Lens")])
    now = dt.datetime.now(dt.timezone.utc)
    cert = (x509.CertificateBuilder().issuer_name(subject).subject_name(subject)
            .public_key(key.public_key()).serial_number(x509.random_serial_number())
            .not_valid_before(now - dt.timedelta(days=1)).not_valid_after(now + dt.timedelta(days=365))
            .add_extension(x509.SubjectAlternativeName([x509.IPAddress(ip)]), False)
            .sign(key, hashes.SHA256()))
    (root / "private.pem").write_bytes(key.private_bytes(serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    (root / "public.pem").write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    config = dict(host=address, port=PORT, token=secrets.token_hex(32),
                  certificate=base64.b64encode(cert.public_bytes(serialization.Encoding.DER)).decode())
    (root / "pair.json").write_text(json.dumps(config), encoding="ascii")


class LocalServer(http.server.HTTPServer):
    def get_request(self):
        sock, addr = self.socket.accept()
        sock.settimeout(10)
        try:
            if not ipaddress.ip_address(addr[0]).is_private:
                raise OSError("Local clients only")
            return self.context.wrap_socket(sock, server_side=True), addr
        except OSError:
            sock.close()
            raise


class Receiver(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def authorized(self) -> bool:
        return hmac.compare_digest(self.headers.get("Authorization", "").encode(),
                                   self.server.authorization)

    def do_GET(self):
        if not self.authorized():
            self.send_error(403)
            return
        if self.path != "/presets":
            self.send_error(404)
            return
        body = json.dumps({"presets": available_presets(MODES)}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        try:
            self.receive()
        except (OSError, ValueError, RuntimeError) as exc:
            print("Transfer failed:", type(exc).__name__, flush=True)
            self.send_error(422, "Could not process file")

    def receive(self):
        self.connection.settimeout(60)
        if not self.authorized():
            self.send_error(403)
            return
        match = ROUTE.fullmatch(self.path)
        length = int(self.headers.get("Content-Length", "-1"))
        if not match or length <= 0 or "Transfer-Encoding" in self.headers:
            self.send_error(400)
            return
        mode, checksum, extension = match.groups()
        if mode not in MODES:
            self.send_error(400)
            return
        root = self.server.store
        if length > min(32 * 1024**3, shutil.disk_usage(root).free - 1024**3):
            self.send_error(507)
            return
        target = root / (checksum + "." + extension)
        if target.is_symlink():
            raise ValueError("Invalid destination")
        with tempfile.TemporaryDirectory(dir=root) as folder:
            source = Path(folder) / target.name
            with source.open("xb") as output:
                remaining = length
                while remaining:
                    data = self.rfile.read(min(remaining, 262144))
                    if not data:
                        raise IOError("Short upload")
                    output.write(data)
                    remaining -= len(data)
            if digest(source) != checksum:
                self.send_error(422, "Checksum mismatch")
                return
            if not target.exists():
                source.rename(target)
            elif digest(target) != checksum:
                raise ValueError("Archive differs")
            result = target
            if mode != "original":
                try:
                    result = render(target, Path(folder) / "render", mode, False,
                                    lambda message, eta: print(
                                        message + (f" · ~{eta}s in this pass" if eta else ""), flush=True))
                except Exception:
                    self.send_error(422, "Original saved. Render failed. Check source color tags and GPU.")
                    return
            self.send_response(200)
            self.send_header("X-Content-SHA256", digest(result))
            self.send_header("X-Extension", result.suffix[1:])
            self.send_header("Content-Length", str(result.stat().st_size if mode != "original" else 0))
            self.end_headers()
            if mode != "original":
                with result.open("rb") as stream:
                    shutil.copyfileobj(stream, self.wfile, 262144)


def server(root):
    config = json.loads((root / "pair.json").read_text())
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(root / "public.pem", root / "private.pem")
    httpd = LocalServer((config["host"], config["port"]), Receiver)
    httpd.store = root / "originals"
    httpd.store.mkdir(exist_ok=True)
    httpd.authorization = ("Bearer " + config["token"]).encode()
    httpd.context = context
    return httpd


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pair", help="Create private pairing file for this PC LAN address")
    parser.add_argument("--root", type=Path, default=ROOT)
    args = parser.parse_args()
    if args.pair:
        pair(args.root, args.pair)
        print("Pairing saved locally. Keep pair.json private.")
    else:
        with server(args.root) as listener:
            print("Vanta Lens Wi-Fi ready. Keep this window open. Ctrl+C to stop.", flush=True)
            try:
                listener.serve_forever()
            except KeyboardInterrupt:
                pass
