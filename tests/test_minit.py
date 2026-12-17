import ast
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "receiver"))
import stage
import stage_brick
from three_modes import convert, motor


STOCK = '''async def slave_init():
    bbl_controller = BBL_Controller()
    async def loop():
        while True:
            try:
                if conf_update_flag is True:
                    bbl_controller.reinit()
                rc_data = rc_module.rc_slave_data()
                if rc_data and setting and rc_data != EMPTY_DATA:
                    bbl_controller.handler(setting, rc_index, rc_data)
            except Exception as e:
                logger.error(f"[MAIN]CRTL_TASK: {e}")
'''


def original():
    devices = ["three_way_switch", "joystick", "joystick", "joystick_s",
               "joystick", "joystick", "button"]
    channels = [{"device": d, "controls": [], "event": []} for d in devices] + [{}, {}, {}]
    channels[2]["controls"] = [motor(2, "negative")]
    channels[5]["controls"] = [motor(1, "positive")]
    channels[6]["event"] = [{"receiver": 1, "actuator": "PWM2", "set_value": [158]}]
    return {"type": "firmware_config", "sender": {"channels": channels},
            "receiver_1": {"MOTOR1": {"en": True}, "MOTOR2": {"en": True},
                           "PWM1": {"en": True, "type": "speed"},
                           "PWM2": {"en": True, "type": "angle"}, "CODE": {"data": []}}}


class MiniTTests(unittest.TestCase):
    def test_switch_preserves_servo_calibration(self):
        before = original()
        after = convert(before)
        self.assertEqual(before, original())
        channels = after["sender"]["channels"]
        self.assertEqual(channels[6], before["sender"]["channels"][6])
        self.assertEqual([e["type"] for e in channels[0]["event"]], ["gt_mid", "eq_mid", "lt_mid"])
        effects = after["receiver_1"]["CODE"]["data"]
        self.assertEqual([e["effect"] for e in effects], [1, 2, 3])
        for effect in effects:
            ast.parse(effect["code"])
        self.assertIn("[1, -1]", effects[0]["code"])
        self.assertIn("[4, -1]", effects[1]["code"])
        self.assertIn("[[5, 1]]", effects[2]["code"])

    def test_refuse_custom_config(self):
        custom, swapped = original(), original()
        custom["sender"]["channels"][0]["event"] = [{"type": "custom"}]
        swapped["receiver_1"]["PWM2"]["type"] = "speed"
        for item in (convert(original()), custom, swapped):
            with self.assertRaises(ValueError):
                convert(item)

    def test_overlay_and_unique_passwords(self):
        with TemporaryDirectory() as root:
            src = Path(root) / "stock.py"
            src.write_bytes(STOCK.encode())
            for variant in ("first", "second"):
                out = Path(root) / variant
                with patch.object(sys, "argv", ["stage", str(src), str(out)]):
                    stage.main()
                    with self.assertRaises(FileExistsError):
                        stage.main()
                self.assertEqual((out / "rc_main.original.py").read_bytes(), src.read_bytes())
                self.assertEqual({p.name for p in out.iterdir()}, {
                    "rc_main.original.py", "rc_main.py", "minit_usb_drive.py", "minit_settings.py"})
                driver = (out / "minit_usb_drive.py").read_text(encoding="utf-8")
                self.assertIn("TP1:", driver)
                for path in out.glob("*.py"):
                    ast.parse(path.read_text(encoding="utf-8"))
            self.assertNotEqual((Path(root)/"first/minit_settings.py").read_bytes(),
                                (Path(root)/"second/minit_settings.py").read_bytes())

    def test_no_double_install(self):
        for bad in (stage.patch(STOCK), stage_brick.patch(STOCK), "unexpected"):
            for generator in (stage, stage_brick):
                with self.assertRaises(ValueError):
                    generator.patch(bad)
