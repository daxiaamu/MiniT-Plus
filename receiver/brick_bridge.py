"""CB1 input bridge for CyberBrick's standard 6 + 4 receiver loop."""
import errno
import network
import socket
import time
from brick_settings import AP_NAME, AP_PASSWORD


def decode(data):
    if len(data) > 64 or data[:4] != b"CB1:":
        return
    fields = data.split(b":")
    try:
        seq = int(fields[1])
        if seq < 1 or seq > 2147483647:
            return
        if len(fields) == 3 and fields[2] == b"STOP":
            return seq, None
        if len(fields) != 9:
            return
        values = [int(v) for v in fields[2:]]
        if 0 <= values[6] <= 15 and all(-1000 <= v <= 1000 for v in values[:6]):
            return seq, values
    except (ValueError, OverflowError):
        return


def channels(sender, values):
    # handler() performs the receiver's normal dead-zone and direction processing.
    out = []
    for i in range(6):
        mid = sender["mid_values"][i]
        if not 0 < mid < 4095:
            out.append(0)  # unconfigured slot
            continue
        delta = values[i]
        span = mid if delta < 0 else 4095-mid
        out.append(mid + int(delta*span/1000))
    # Official K1..K4 are active low.
    out.extend([0 if values[6] & (1 << i) else 1 for i in range(4)])
    return out


class BrickBridge:
    def __init__(self):
        self.sock = None
        self.failed = False
        self.setting = None
        self.reset()

    def reset(self):
        self.peer = self.sample = None
        self.last = self.seq = self.center = 0

    def _open(self):
        ap = network.WLAN(network.AP_IF)
        channel = network.WLAN(network.STA_IF).config("channel")
        name = AP_NAME
        if ap.active():
            current = ap.config("essid")
            factory = "ESP_" + ap.config("mac")[-3:].hex().upper()
            if current != factory or ap.isconnected() or ap.config("authmode"):
                raise RuntimeError("AP in use")
            channel = ap.config("channel")
            name = name or current
            ap.active(False)
        if not name:
            name = "ESP_" + ap.config("mac")[-3:].hex().upper()
        ap.config(essid=name, password=AP_PASSWORD, authmode=network.AUTH_WPA2_PSK, channel=channel)
        ap.active(True)
        time.sleep_ms(100)
        host = ap.ifconfig()[0]
        if not host or host == "0.0.0.0":
            raise RuntimeError("no AP address")
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.setblocking(False)
        self.sock.bind((host, 6188))

    def accept(self, data, peer, now, sender):
        if self.peer and self.peer != peer:
            return
        packet = decode(data)
        if not packet:
            return
        seq, values = packet
        if seq <= self.seq:
            return
        if values is None:
            self.reset()
            return
        if self.center < 2:
            if any(values):
                return
            self.center += 1
        self.peer, self.last, self.seq = peer, now, seq
        if self.center >= 2:
            self.sample = channels(sender, values)
            self.sock.sendto(("CB1:%d" % seq).encode(), peer)

    def select(self, setting, physical):
        # Physical transmitter always wins, even if its controls are at centre.
        if self.failed:
            return physical
        try:
            if setting is not self.setting:
                self.reset()
                self.setting = setting
            if not setting or not setting.get("sender"):
                self.reset()
                return physical
            if not self.sock:
                self._open()
            now = time.ticks_ms()
            inhibit = physical is not None or (self.peer and time.ticks_diff(now, self.last) >= 350)
            if inhibit:
                self.reset()
            for _ in range(8):
                try:
                    data, peer = self.sock.recvfrom(65)
                except OSError as exc:
                    if exc.args and exc.args[0] == errno.EAGAIN:
                        # The official handler modifies the list in place.
                        return list(self.sample) if self.sample is not None else physical
                    raise
                if not inhibit:
                    self.accept(data, peer, now, setting["sender"])
            self.reset()  # discard bursts
        except Exception as exc:
            self.reset()
            self.failed = True
            print("[BrickPilot] bridge disabled", exc)
            if self.sock:
                self.sock.close()
        return physical
