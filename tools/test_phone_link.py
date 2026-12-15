import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock

from phone_link import PhoneLink, endpoints, fingerprint


class PhoneLinkTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.link = PhoneLink("adb", Path(directory.name))
        self.link.pin.write_text(fingerprint("test-phone"))
        self.service = "adb-test-phone-random _adb-tls-connect._tcp 192.168.1.7:35230"

    def test_discovery_filters_other_devices_and_services(self):
        services = [self.service, self.service.replace("test-phone", "other"),
                    self.service.replace("tls-connect", "tls-pairing"),
                    self.service.replace("_adb-tls-connect", "_adb"),
                    self.service.replace("192.168.1.7", "127.0.0.1"),
                    self.service.replace("35230", "65536")]
        self.assertEqual(list(endpoints("\n".join(services), fingerprint("test-phone"))),
                         ["192.168.1.7:35230"])

    def test_reconnect_verify_and_reuse(self):
        self.link.call = Mock(side_effect=[self.service, "", "connected",
            "192.168.1.7:35230 device transport_id:5", "test-phone", "test-phone"])
        self.assertEqual(self.link.resolve(), ["adb", "-t", "5"])
        self.link.call.assert_any_call("connect", "192.168.1.7:35230")
        self.assertEqual(self.link.resolve(), ["adb", "-t", "5"])

    def test_reject_identity_mismatch(self):
        self.link.call = Mock(side_effect=[self.service, "192.168.1.7:35230 device transport_id:5",
                                           "other", "connected", "", ])
        with self.assertRaises(ConnectionError):
            self.link.resolve()

    def test_usb_fallback(self):
        self.link.call = Mock(side_effect=["", "test-phone device transport_id:2", "test-phone"])
        self.assertEqual(self.link.resolve(), ["adb", "-t", "2"])


if __name__ == "__main__":
    unittest.main()
