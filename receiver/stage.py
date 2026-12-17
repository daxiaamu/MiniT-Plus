"""Build a local overlay from a stock Mini T backup. Never talks to a board."""
import argparse
import ast
from pathlib import Path
import secrets
import shutil


def patch(text):
    if "phone_drive" in text or "brick_bridge" in text or "async def slave_init():" not in text:
        raise ValueError("Expected an unmodified RC slave entry point")
    anchors = [
        ("    bbl_controller = BBL_Controller()\n", """
    phone_drive = None
    try:
        from minit_usb_drive import UsbDrive
        phone_drive = UsbDrive(bbl_controller)
    except Exception as exc:
        print("[Mini T] unavailable", exc)
""", False),
        ("                if conf_update_flag is True:\n                    bbl_controller.reinit()\n",
         """                if conf_update_flag is True:
                    if phone_drive:
                        phone_drive.reset_input()
                    bbl_controller.reinit()
""", True),
        ("                rc_data = rc_module.rc_slave_data()\n",
         """                if phone_drive:
                    phone_drive.update(setting, rc_data if rc_data != EMPTY_DATA else None)
""", False),
        ('                logger.error(f"[MAIN]CRTL_TASK: {e}")\n',
         """                if phone_drive:
                    phone_drive.shutdown()
""", "before"),
    ]
    for anchor, code, replace in anchors:
        if text.count(anchor) != 1:
            raise ValueError("Unsupported stock entry layout")
        if replace == "before":
            code += anchor
        elif not replace:
            code = anchor + code
        text = text.replace(anchor, code)
    ast.parse(text)
    return text


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("stock", type=Path, help="Your original app/rc_main.py backup")
    parser.add_argument("out", type=Path, help="A new local directory")
    parser.add_argument("--ssid", default="", help="Leave empty to retain the factory ESP_ name")
    parser.add_argument("--variant", choices=("tp1", "v7rc"), default="tp1",
                        help="Enhanced TP1 or the original Mini T Follow V7RC drive")
    args = parser.parse_args()
    if len(args.ssid.encode()) > 32:
        parser.error("SSID too long")
    entry = patch(args.stock.read_text(encoding="utf-8"))
    args.out.mkdir(parents=True, exist_ok=False)
    shutil.copyfile(args.stock, args.out / "rc_main.original.py")
    source = Path(__file__).parent
    if args.variant == "v7rc":
        source /= "v7rc"
        shutil.copyfile(source / "minit_v7rc.py", args.out / "minit_v7rc.py")
    shutil.copyfile(source / "minit_usb_drive.py", args.out / "minit_usb_drive.py")
    (args.out / "rc_main.py").write_text(entry, encoding="utf-8")
    settings = "AP_NAME = %r\nAP_PASSWORD = %r\n" % (args.ssid, secrets.token_hex(10))
    (args.out / "minit_settings.py").write_text(settings, encoding="utf-8")
    print("Local overlay only. Keep the backup and minit_settings.py private.")


if __name__ == "__main__":
    main()
