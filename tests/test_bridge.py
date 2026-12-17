import errno
from pathlib import Path
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "receiver"))
with patch.dict(sys.modules, {"brick_settings": SimpleNamespace(AP_NAME="", AP_PASSWORD="test-only"),
                              "network": Mock()}):
    import brick_bridge as bridge

SENDER = {"mid_values": [2200, 2000, 1900, 2048, 2100, 2300]}
NEUTRAL = SENDER["mid_values"] + [1, 1, 1, 1]
PEER = ("192.168.4.6", 31522)
START = [b"CB1:1:0:0:0:0:0:0:0", b"CB1:2:0:0:0:0:0:0:0"]
MOVE = b"CB1:3:-1000:1000:500:0:-500:0:9"


class BridgeTests(unittest.TestCase):
    def setUp(self):
        self.rx = bridge.BrickBridge()
        self.rx.sock = Mock()
        self.now = 0
        self.setting = {"sender": SENDER}
        bridge.time = SimpleNamespace(ticks_ms=lambda: self.now, ticks_diff=lambda a,b: a-b)

    def tick(self, *packets, physical=None, delay=45, peer=PEER):
        self.now += delay
        self.rx.sock.recvfrom.side_effect = [(data,peer) for data in packets] + [OSError(errno.EAGAIN)]
        result = self.rx.select(self.setting, physical)
        self.assertFalse(self.rx.failed)
        return result

    def test_input_model(self):
        self.assertIsNone(self.tick(MOVE))
        self.assertIsNone(self.tick(START[0]))
        self.assertEqual(self.tick(START[1]), NEUTRAL)
        out = self.tick(MOVE)
        self.assertEqual(out, [0,4095,2997,2048,1050,2300,0,1,1,0])
        self.rx.sock.sendto.assert_called_with(b"CB1:3",PEER)
        # The stock handler rewrites the array in place every tick.
        out[0] = 123
        self.assertEqual(self.tick()[0],0)
        self.assertIsNone(self.tick(b"CB1:4:STOP"))

    def test_all_keys(self):
        for mask in range(16):
            out = bridge.channels(SENDER,[0]*6+[mask])
            self.assertEqual(sum((1-value)<<i for i,value in enumerate(out[6:])),mask)

    def test_physical_priority(self):
        self.tick(*START,MOVE)
        self.assertEqual(self.tick(MOVE,physical=NEUTRAL),NEUTRAL)
        self.assertIsNone(self.tick(MOVE))
        self.assertEqual(self.tick(*START),NEUTRAL)

    def test_stale_and_foreign(self):
        self.tick(*START)
        self.assertEqual(self.tick(MOVE,peer=("192.168.4.7",31001)),NEUTRAL)
        self.assertEqual(self.tick(MOVE.replace(b":3:",b":1:")),NEUTRAL)
        self.assertIsNone(self.tick(MOVE,delay=350))
        self.assertIsNone(self.tick(MOVE))

    def test_reload_and_burst(self):
        self.tick(*START,MOVE)
        self.setting = dict(self.setting)
        self.assertIsNone(self.tick(MOVE))
        self.assertIsNone(self.tick(*(START*4)))

    def test_reject_invalid(self):
        for data in (b"SRV1500150015001500#",b"CB1:0:STOP",b"CB1:1:1",
                     b"CB1:1:0:0:0:0:0:0:16",b"CB1:1:1001:0:0:0:0:0:0",
                     b"CB1:1:0:0:0:0:0:0:-1",b"CB1:1:STOP:extra",b"x"*65):
            self.assertIsNone(bridge.decode(data))


if __name__=="__main__":
    unittest.main()
