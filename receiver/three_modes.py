"""Convert the original Mini T independent-track project to three driving modes."""
import argparse
from copy import deepcopy
import json
from pathlib import Path


def motor(number, direction):
    return {"receiver": 1, "actuator": "MOTOR%d" % number, "direction": direction}


def convert(original):
    result = deepcopy(original)
    ch = result["sender"]["channels"]
    receiver = result["receiver_1"]
    if (result["type"] != "firmware_config" or len(ch) != 10
            or [c.get("device") for c in ch[:7]] != [
                "three_way_switch", "joystick", "joystick", "joystick_s",
                "joystick", "joystick", "button"]
            or not all(receiver[key]["en"] for key in ("MOTOR1", "MOTOR2", "PWM1", "PWM2"))
            or receiver["PWM1"]["type"] != "speed" or receiver["PWM2"]["type"] != "angle"):
        raise ValueError("Expected the Mini T switch, tracks and turret layout")
    right, left = motor(1, "positive"), motor(2, "negative")
    expected = [[], [], [left], [], [], [right], [], [], [], []]
    if ([c.get("controls", []) for c in ch] != expected or receiver["CODE"]["data"]
            or any(c.get("event") for i, c in enumerate(ch) if i not in (3, 6))
            or any(e["actuator"] != name or e["receiver"] != 1
                   for i, name in ((3, "PWM1"), (6, "PWM2")) for e in ch[i]["event"])):
        raise ValueError("Refusing to overwrite existing events, code or custom drive mappings")
    ch[2]["controls"] = [right, left]
    ch[4]["controls"] = [motor(1, "negative"), motor(2, "negative")]
    ch[5]["controls"] = []
    receiver["CODE"]["en"] = True
    modes = [
        ("gt_mid", "Left - single stick", [[2, 1], [1, -1]], [[2, -1], [1, -1]]),
        ("eq_mid", "Center - throttle and steering", [[2, 1], [4, -1]], [[2, -1], [4, -1]]),
        ("lt_mid", "Right - independent tracks", [[5, 1]], [[2, -1]]),
    ]
    ch[0]["event"] = []
    for index, (trigger, name, m1, m2) in enumerate(modes, 1):
        ch[0]["event"].append({"type": trigger, "actuator": "CODE",
                               "set_value": [index], "receiver": 1})
        code = ("import rc_main\nconfig = rc_main.setting\n"
                "if config and 'sender' in config:\n"
                "    sender = config['sender']\n"
                f"    sender['m1'] = {m1}\n    sender['m2'] = {m2}")
        receiver["CODE"]["data"].append({"effect": index, "effect_name": name, "code": code})
    result["config_name"] = "Mini T - Three drive modes"
    return result


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("original", type=Path)
    p.add_argument("output", type=Path)
    args = p.parse_args()
    try:
        project = convert(json.loads(args.original.read_text(encoding="utf-8-sig")))
        args.output.parent.mkdir(parents=True, exist_ok=True)
        with args.output.open("x", encoding="utf-8") as output:
            json.dump(project, output, ensure_ascii=False, indent=2)
    except (KeyError, ValueError, TypeError, AttributeError, OSError) as exc:
        p.error(str(exc))


if __name__ == "__main__":
    main()
