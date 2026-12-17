"""Build a local CyberBrick overlay. No device access or firmware distribution."""
import argparse
import ast
from pathlib import Path
import secrets
import shutil


def patch(text):
    if "phone_drive" in text or "brick_bridge" in text or "async def slave_init():" not in text:
        raise ValueError("Use the original receiver backup, not an existing overlay")
    init = "    bbl_controller = BBL_Controller()\n"
    read = "                rc_data = rc_module.rc_slave_data()\n"
    dispatch = "                if rc_data and setting and rc_data != EMPTY_DATA:\n"
    if any(text.count(anchor) != 1 for anchor in (init, read, dispatch)) or read+dispatch not in text:
        raise ValueError("Receiver entry layout does not match the supported RC control loop")
    text = text.replace(init,init+"""
    bridge = None
    try:
        from brick_bridge import BrickBridge
        bridge = BrickBridge()
    except Exception as exc:
        print("[Mini T] bridge unavailable", exc)
""")
    text = text.replace(read,read+"""                if bridge is not None:
                    physical = rc_data if rc_data and rc_data != EMPTY_DATA else None
                    rc_data = bridge.select(setting, physical) if rc_index else physical
""")
    ast.parse(text)
    return text


def main():
    p = argparse.ArgumentParser()
    p.add_argument("stock", type=Path)
    p.add_argument("out", type=Path)
    p.add_argument("--ssid", default="")
    args = p.parse_args()
    if len(args.ssid.encode()) > 32:
        p.error("SSID too long")
    patched = patch(args.stock.read_text(encoding="utf-8"))
    args.out.mkdir(parents=True, exist_ok=False)
    shutil.copyfile(args.stock, args.out / "rc_main.original.py")
    shutil.copyfile(Path(__file__).with_name("brick_bridge.py"), args.out / "brick_bridge.py")
    (args.out / "rc_main.py").write_text(patched, encoding="utf-8")
    (args.out / "brick_settings.py").write_text(
        "AP_NAME = %r\nAP_PASSWORD = %r\n" % (args.ssid, secrets.token_hex(10)), encoding="utf-8")
    print("Local files only. Keep brick_settings.py and original firmware private.")


if __name__ == "__main__":
    main()
