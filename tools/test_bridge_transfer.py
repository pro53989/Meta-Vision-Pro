import base64
import hashlib
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from agent_workspace import Phone


class TransferTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.source = Path(self.tmp.name) / "test.mp4"
        self.source.write_bytes(bytes(range(256)) * 512 + b"final")
        self.target = "files/agent_jobs/test/result.mp4"

    @patch("agent_workspace.subprocess.run")
    @patch("agent_workspace.subprocess.Popen")
    def test_windows_eof_bytes_round_trip(self, popen, publish):
        proc = popen.return_value.__enter__.return_value
        proc.stdin = io.BytesIO()
        proc.returncode = 0
        original = self.source.read_bytes()
        proc.communicate.return_value = (hashlib.sha256(original).hexdigest().encode(), None)
        Phone("adb", None).send(self.target, self.source)
        encoded = proc.stdin.getvalue()
        self.assertNotIn(bytes([26]), encoded)
        self.assertEqual(base64.b64decode(encoded), original)
        publish.assert_called_once()

    @patch("agent_workspace.subprocess.run")
    @patch("agent_workspace.subprocess.Popen")
    def test_short_transfer_cannot_replace_existing_result(self, popen, publish):
        proc = popen.return_value.__enter__.return_value
        proc.returncode = 0
        proc.communicate.return_value = (b"incorrect checksum", None)
        with self.assertRaises(OSError):
            Phone("adb", None).send(self.target, self.source)
        publish.assert_not_called()


if __name__ == "__main__":
    unittest.main()
