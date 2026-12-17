import errno
import sys
import unittest
from types import SimpleNamespace
from pathlib import Path
from unittest.mock import Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "receiver"))
sys.modules["minit_settings"] = SimpleNamespace(AP_NAME="", AP_PASSWORD="test-only")
sys.modules["network"] = Mock()
import minit_usb_drive as rc

PEER = ("192.168.4.2", 2222)
ZERO = b"SRV1500150015001500#"
GO = b"SRV1500100015001500#"


class Manager:
    def __init__(self):
        self.owners = {"MOTOR": "BEHAVIOR", "SERVO": "BEHAVIOR"}

    def add_permission(self, name, owner):
        assert name in self.owners

    def request_permission(self, name, owner):
        return self.owners[name] == owner

    def set_device_permission(self, name, owner):
        self.owners[name] = owner
        return True


class ReceiverTests(unittest.TestCase):
    def setUp(self):
        self.hw = SimpleNamespace(dev_manager=Manager(), motors=Mock(), servos=Mock())
        self.rx = rc.UsbDrive(self.hw)
        self.rx.sock = Mock()
        self.cfg = {"sender": dict(mid_values=[2000]*6, deadzones=[100]*6, m1=[1], m2=[1])}
        self.rx.setting = self.cfg
        self.now = 0
        rc.time = SimpleNamespace(ticks_ms=lambda: self.now, ticks_diff=lambda a,b: a-b)

    def tick(self, *packets, raw=None, delay=45, peer=PEER):
        self.now += delay
        self.rx.sock.recvfrom.side_effect = [(data, peer) for data in packets] + [OSError(errno.EAGAIN)]
        self.rx.update(self.cfg, raw)
        self.assertTrue(self.rx.running)

    def test_legacy(self):
        self.tick(GO)
        self.assertFalse(self.rx.driving)
        self.tick(ZERO, GO)
        self.assertFalse(self.rx.driving)
        self.tick(ZERO, ZERO, GO)
        self.assertTrue(self.rx.driving)
        self.hw.motors.set_speed.assert_any_call(1, 800)
        self.hw.motors.set_speed.assert_any_call(2, -800)
        self.tick(ZERO)
        self.assertFalse(self.rx.driving)

    def test_timeout(self):
        self.tick(ZERO, ZERO, GO)
        self.tick(delay=349)
        self.assertTrue(self.rx.driving)
        self.tick(GO, delay=1)
        self.assertFalse(self.rx.driving)
        self.tick(GO)
        self.assertFalse(self.rx.driving)
        self.hw.motors.stop.assert_any_call(2)

    def test_tp1_neutral_handshake_and_pitch_timeout(self):
        for seq in range(1, 6):
            self.tick(("TP1:%d:0:0:0:0:86" % seq).encode())
            self.rx.sock.sendto.assert_called_with(("TP1:%d:-1:1" % seq).encode(), PEER)
        self.hw.motors.set_speed.assert_not_called()
        self.hw.servos.set_speed.assert_not_called()
        self.tick(b"TP1:6:0:-200:45:0:86")
        self.assertTrue(self.rx.driving)
        self.hw.servos.set_speed.assert_called_with(1, 45)
        self.tick(b"TP1:7:0:-200:-45:0:86")
        self.hw.servos.set_speed.assert_called_with(1, -45)
        self.tick(delay=350)
        self.assertFalse(self.rx.driving)
        self.hw.servos.set_speed.assert_called_with(1, 0)

    def test_aux(self):
        self.tick(ZERO, ZERO, b"TP1:1:0:0:0:0:86")
        self.rx.sock.sendto.assert_called_once_with(b"TP1:1:-1:1", PEER)
        self.tick(b"TP1:2:-180:-20:45:158:86")
        self.hw.servos.set_angle.assert_called_once_with(2, 158)
        self.hw.servos.set_speed.assert_called_once_with(1, 45)
        self.tick(b"TP1:1:0:0:0:0:86")
        self.assertTrue(self.rx.driving)
        self.tick(b"TP1:3:0:0:0:0:86")
        self.hw.servos.set_angle.assert_called_with(2, 86)
        self.hw.servos.set_speed.assert_called_with(1, 0)
        self.assertFalse(self.rx.driving)

    def test_remote_priority(self):
        self.tick(ZERO, ZERO, b"TP1:1:0:300:-45:150:86")
        self.tick(raw=[2000]*6)
        self.assertFalse(self.rx.driving)
        self.hw.servos.set_angle.assert_called_with(2, 86)
        self.tick(ZERO, ZERO, GO, raw=[2000]*6)
        self.assertTrue(self.rx.driving)
        self.tick(GO, raw=[2000,2000,2500,2000,2000,2000])
        self.assertFalse(self.rx.driving)

    def test_peer_lock_and_burst(self):
        self.tick(ZERO, ZERO)
        self.tick(GO, peer=("192.168.4.3", 2222))
        self.assertFalse(self.rx.driving)
        self.tick(*([GO]*8))
        self.assertFalse(self.rx.driving)

    def test_bounds(self):
        for data in [b"", ZERO+b"#", b"SRV9999150015001500#", b"TP1:1:0:0:0:180:86",
                     b"TP1:1:0:0:90:0:86", b"TP1:1:0:-501:0:0:86", b"TP1:2:0:0:0:a:86"]:
            self.assertIsNone(rc.parse(data))
        self.assertEqual(rc.tracks(45, -45), (0, 0))
        self.assertEqual(rc.tracks(-250, -250), (0, -800))
        self.assertEqual(rc.tracks(250, -250), (800, 0))

    def test_factory_ssid(self):
        ap = Mock()
        ap.config.side_effect = lambda *a, **kw: dict(essid="ESP_AABBCC", mac=bytes.fromhex("aabbcc"),
                                                      channel=6, authmode=0).get(a[0]) if a else None
        ap.isconnected.return_value = False
        ap.ifconfig.return_value = ("192.168.4.1",)
        rc.network.WLAN.return_value = ap
        rc.time.sleep_ms = lambda n: None
        rc.socket = Mock()
        self.rx._open()
        ap.config.assert_called_with(essid="ESP_AABBCC", password="test-only",
                                     authmode=rc.network.AUTH_WPA2_PSK, channel=6)


if __name__ == "__main__":
    unittest.main()
