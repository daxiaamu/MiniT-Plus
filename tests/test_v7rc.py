import asyncio
from pathlib import Path
import sys
import types
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "receiver"))


with patch.dict(sys.modules, {"uasyncio": asyncio, "network": types.ModuleType("network"),
                              "minit_settings": types.SimpleNamespace(AP_NAME="Test", AP_PASSWORD="Test1234")}):
    from v7rc import minit_v7rc as v7rc
    with patch.dict(sys.modules, {"minit_v7rc": v7rc}):
        from v7rc.minit_usb_drive import UsbDrive


NEUTRAL = b"SRV1500150015001500#"
FORWARD = b"SRV1500200015001500#"
RIGHT = b"SRV2000150015001500#"
PHONE = ("192.168.4.2", 2000)


class Controller:
    def __init__(self):
        self.permission = v7rc.STOCK
        self.outputs = [0, 0]
        self.dev_manager = self.motors = self

    def add_permission(self, device, permission):
        return True

    def set_device_permission(self, device, permission):
        self.permission = permission
        return True

    def request_permission(self, device, permission):
        return self.permission == permission

    def set_speed(self, motor, speed):
        self.outputs[motor - 1] = speed

    def stop(self, motor):
        self.set_speed(motor, 0)


class Listener:
    def __init__(self):
        self.queue = []

    def recvfrom(self, length):
        if self.queue:
            packet, peer = self.queue.pop(0)
            return packet[:length], peer
        raise BlockingIOError(11, "would block")


class V7rcTests(unittest.TestCase):
    def setUp(self):
        self.now = 1000
        self.addCleanup(patch.stopall)
        patch.object(v7rc, "time", types.SimpleNamespace(
            ticks_ms=lambda: self.now, ticks_diff=lambda now, before: now - before
        )).start()
        self.config = {"sender": {"m1": [[2, 1], [4, -1]], "m2": [[2, -1], [4, -1]],
                                  "mid_values": [2048] * 6, "deadzones": [200] * 6}}
        self.raw = [2048] * 6 + [1] * 4
        self.control = Controller()
        self.drive = v7rc.V7rcDrive(self.config)
        self.listener = self.drive.listener = Listener()
        self.drive.observe_remote(self.control, self.config, self.raw)

    def send(self, *packets, peer=PHONE):
        self.listener.queue.extend((packet, peer) for packet in packets)
        self.drive.tick()

    def motion(self):
        self.send(NEUTRAL, NEUTRAL, FORWARD)
        self.assertEqual(self.control.outputs, [-800, 800])

    def assertStopped(self):
        self.assertEqual(self.control.outputs, [0, 0])
        self.assertEqual(self.control.permission, v7rc.STOCK)

    def test_mapping_and_frame_validation(self):
        self.assertEqual(v7rc.drive_values(NEUTRAL), (0, 0))
        self.assertEqual(v7rc.drive_values(RIGHT), (800, 800))
        self.assertEqual(v7rc.drive_values(b"SRV1500100015001500#"), (800, -800))
        self.assertIsNone(v7rc.drive_values(FORWARD + b"extra"))
        self.assertIsNone(v7rc.drive_values(b"SRV1500000015001500#"))
        self.assertIsNone(v7rc.drive_values(b"SRV1500+20015001500#"))

    def test_no_start_until_neutral_and_release_stops(self):
        self.send(FORWARD, FORWARD)
        self.assertStopped()
        self.motion()
        self.send(NEUTRAL)
        self.assertStopped()

    def test_link_timeout_and_no_stale_restart(self):
        self.motion()
        self.now += 349
        self.drive.observe_remote(self.control, self.config, self.raw)
        self.drive.tick()
        self.assertEqual(self.control.outputs, [-800, 800])
        self.now += 1
        self.send(FORWARD)
        self.assertStopped()
        self.send(FORWARD)
        self.assertStopped()
        self.motion()

    def test_stock_remote_takes_over_before_next_network_tick(self):
        self.motion()
        self.raw[2] += 201
        self.drive.observe_remote(self.control, self.config, self.raw)
        self.assertStopped()
        self.send(NEUTRAL, NEUTRAL, FORWARD)
        self.assertStopped()
        self.raw[2] -= 201
        self.drive.observe_remote(self.control, self.config, self.raw)
        self.send(FORWARD)
        self.assertStopped()
        self.motion()

    def test_left_detent_blocks_phone(self):
        self.motion()
        self.raw[0] = 4095
        self.drive.observe_remote(self.control, self.config, self.raw)
        self.send(NEUTRAL, NEUTRAL, FORWARD)
        self.assertStopped()

    def test_peer_lock_and_stock_test_permission(self):
        self.motion()
        self.send(NEUTRAL, RIGHT, peer=("192.168.4.3", 2000))
        self.assertEqual(self.control.outputs, [-800, 800])
        self.control.permission = "EVENT"
        self.control.outputs = [300, 0]
        self.send(NEUTRAL, NEUTRAL, FORWARD)
        self.assertEqual(self.control.outputs, [300, 0])
        self.assertEqual(self.control.permission, "EVENT")

    def test_handset_can_rearm_after_physical_remote_switches_off(self):
        self.motion()
        self.now += 200
        self.send(FORWARD)
        self.now += 150
        self.send(FORWARD)
        self.assertStopped()
        self.motion()

    def test_usb_phone_can_drive_alone_and_yields_to_current_remote(self):
        self.drive = UsbDrive(self.control)
        self.drive.listener = self.listener
        self.drive.update(self.config, None)
        self.motion()
        self.listener.queue.extend((packet, PHONE) for packet in (NEUTRAL, NEUTRAL, FORWARD))
        self.raw[2] += 201
        self.drive.update(self.config, self.raw)
        self.assertStopped()
        self.send(FORWARD)
        self.assertStopped()
        self.raw[2] -= 201
        self.drive.update(self.config, self.raw)
        self.motion()
        self.drive.update(self.config, None)
        self.assertStopped()
        self.motion()

    def test_custom_or_in_use_access_point_is_preserved(self):
        access_point = Mock()
        access_point.active.return_value = True
        network = types.SimpleNamespace(AP_IF=1, AUTH_WPA2_PSK=3, WLAN=lambda _: access_point)
        with patch.object(v7rc, "network", network):
            for ssid, security, connected in (("Custom", 0, False), ("ESP_3905E5", 3, False),
                                              ("ESP_3905E5", 0, True)):
                with self.subTest(ssid=ssid, security=security, connected=connected):
                    access_point.config.side_effect = {"essid": ssid, "authmode": security,
                                                       "mac": bytes.fromhex("80F1B23905E5")}.__getitem__
                    access_point.isconnected.return_value = connected
                    with self.assertRaisesRegex(RuntimeError, "AP in use"):
                        self.drive._listen("Test", "Test12345678")
        self.assertIsNone(self.drive.ap)

    def test_default_access_point_restored_if_listener_fails(self):
        access_point = Mock()
        access_point.active.return_value = True
        access_point.isconnected.return_value = False
        access_point.ifconfig.return_value = ("192.168.4.1",)
        config = {"essid": "ESP_3905E5", "authmode": 0, "mac": bytes.fromhex("80F1B23905E5")}
        access_point.config.side_effect = lambda key=None, **kwargs: config.update(kwargs) if kwargs else config[key]
        network = types.SimpleNamespace(AP_IF=1, AUTH_WPA2_PSK=3, WLAN=lambda _: access_point)
        listener = Mock()
        listener.bind.side_effect = OSError("bind failed")
        self.drive.listener = None
        stock = types.SimpleNamespace(setting=self.config, minit_v7rc=self.drive)
        controller_class = types.SimpleNamespace(handler=None)
        sockets = types.SimpleNamespace(AF_INET=2, SOCK_DGRAM=2, socket=lambda *_: listener)
        with patch.object(v7rc, "network", network), patch.object(v7rc, "socket", sockets):
            asyncio.run(self.drive.run(stock, controller_class, None, None, "Test", "Test12345678"))
        access_point.active.assert_called_once_with()
        access_point.config.assert_any_call(essid="Test", password="Test12345678", authmode=3)
        access_point.config.assert_called_with(essid="ESP_3905E5", password="", authmode=0)
        listener.bind.assert_called_once_with(("192.168.4.1", 6188))
        listener.close.assert_called_once_with()
        self.assertIsNone(stock.minit_v7rc)
