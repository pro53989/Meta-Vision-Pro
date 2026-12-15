import hashlib
import http.client
import json
from pathlib import Path
import ssl
import tempfile
import threading
import unittest
from unittest.mock import patch

from lens_wifi import pair, server


class ReceiverTests(unittest.TestCase):
    def test_verified_backup_and_authentication(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            pair(root, "127.0.0.1")
            config = json.loads((root / "pair.json").read_text())
            config["port"] = 0
            (root / "pair.json").write_text(json.dumps(config))
            with server(root) as receiver:
                thread = threading.Thread(target=receiver.serve_forever, daemon=True)
                thread.start()
                try:
                    context = ssl.create_default_context(cafile=str(root / "public.pem"))
                    for secret, expected in (("wrong", 403), (config["token"], 200)):
                        with patch("lens_wifi.available_presets", return_value=("original", "studio-4k")):
                            client = http.client.HTTPSConnection(*receiver.server_address, context=context, timeout=5)
                            client.request("GET", "/presets", headers={"Authorization": "Bearer " + secret})
                            reply = client.getresponse()
                            self.assertEqual(reply.status, expected)
                            body = reply.read()
                            if expected == 200:
                                self.assertEqual(json.loads(body), {"presets": ["original", "studio-4k"]})
                            client.close()
                    data = bytes(range(256)) * 2048
                    checksum = hashlib.sha256(data).hexdigest()
                    for secret, content, expected in [
                        ("wrong", data[:12], 403),
                        (config["token"], data[:12], 422),
                        (config["token"], data, 200),
                        (config["token"], data, 200),
                    ]:
                        client = http.client.HTTPSConnection(*receiver.server_address, context=context, timeout=5)
                        client.request("POST", "/original/" + checksum + ".mp4", content,
                                       {"Authorization": "Bearer " + secret})
                        reply = client.getresponse()
                        self.assertEqual(reply.status, expected)
                        reply.read()
                        client.close()
                finally:
                    receiver.shutdown()
                    thread.join(3)
                backup, = (root / "originals").iterdir()
                self.assertEqual(backup.read_bytes(), data)
