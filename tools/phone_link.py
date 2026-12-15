"""Reconnect a previously selected Android device without storing its serial or IP."""
import hashlib
import ipaddress
import re
import subprocess
import time


def fingerprint(serial):
    if not serial or serial.lower() in {"unknown", "null"}:
        raise ValueError("Phone identity unavailable")
    return hashlib.sha256(serial.encode()).hexdigest()


def endpoints(services, target):
    for line in services.splitlines():
        parts = line.split()
        if len(parts) != 3 or parts[1] != "_adb-tls-connect._tcp":
            continue
        name, _, address = parts
        if not name.startswith("adb-") or "-" not in name[4:]:
            continue
        serial = name[4:].rsplit("-", 1)[0]
        if not serial or serial.lower() in {"unknown", "null"} or fingerprint(serial) != target:
            continue
        host, _, port = address.rpartition(":")
        try:
            ip = ipaddress.IPv4Address(host)
        except ValueError:
            continue
        if (ip.is_private and not ip.is_loopback and not ip.is_unspecified and
                re.fullmatch(r"[0-9]{1,5}", port) and 0 < int(port) <= 65535):
            yield address


class PhoneLink:
    def __init__(self, adb, root):
        self.adb = adb
        self.pin = root / ".phone-link"
        self.next_attempt = 0
        self.last_transport = None

    def call(self, *args):
        return subprocess.check_output([self.adb, *args], text=True, timeout=8,
                                       stderr=subprocess.PIPE).strip()

    def remember(self, serial=None):
        selector = ["-s", serial] if serial else []
        identity = self.call(*selector, "shell", "getprop", "ro.serialno")
        self.pin.write_text(fingerprint(identity), encoding="ascii")

    def verified(self, target, transport):
        try:
            identity = self.call("-t", transport, "shell", "getprop", "ro.serialno")
            return fingerprint(identity) == target
        except (ValueError, subprocess.SubprocessError):
            return False

    def find(self, target, wireless):
        for row in self.call("devices", "-l").splitlines():
            parts = row.split()
            if len(parts) < 3 or parts[1] != "device":
                continue
            # Ignore unrelated phones, legacy network listeners and emulators.
            name = parts[0]
            if name not in wireless and fingerprint(name) != target:
                if not (name.endswith("._adb-tls-connect._tcp") and
                        name.startswith("adb-") and
                        fingerprint(name[4:].split(".")[0].rsplit("-", 1)[0]) == target):
                    continue
            match = re.search(r"transport_id:([0-9]+)", row)
            if not match:
                continue
            transport = match.group(1)
            if self.verified(target, transport):
                return transport
        return None

    def resolve(self):
        target = self.pin.read_text(encoding="ascii").strip()
        if not re.fullmatch("[0-9a-f]{64}", target):
            raise ValueError("Invalid saved phone. Run remember again.")
        if self.last_transport and self.verified(target, self.last_transport):
            return [self.adb, "-t", self.last_transport]
        try:
            wireless = list(endpoints(self.call("mdns", "services"), target))
        except subprocess.SubprocessError:
            wireless = []
        transport = self.find(target, wireless)
        if not transport and time.monotonic() >= self.next_attempt:
            self.next_attempt = time.monotonic() + 10
            for address in wireless:
                self.call("connect", address)
                transport = self.find(target, wireless)
                if transport:
                    break
        if not transport:
            raise ConnectionError("Waiting for the saved phone")
        self.last_transport = transport
        return [self.adb, "-t", transport]
