"""Optional Mini T receiver, installed in the existing 20 ms control loop."""
import errno
import network
import socket
import time
from minit_settings import AP_NAME, AP_PASSWORD

OWNER = "TREADPAD"
STOCK = "BEHAVIOR"
TIMEOUT = 350


def battery_percent():
    # No validated battery sensor in the reference backup.
    return -1


def parse(data):
    """Return seq (-1 for legacy), signed channels, turret speed, press and release."""
    if len(data) == 20 and data[:3] == b"SRV" and data[-1:] == b"#":
        if any(b < 48 or b > 57 for b in data[3:-1]):
            return
        steer, speed = int(data[3:7])-1500, int(data[7:11])-1500
        if abs(steer) <= 500 and abs(speed) <= 500:
            return -1, steer, speed, 0, 0, 86
    elif data[:4] == b"TP1:" and len(data) < 64:
        parts = data.split(b":")
        if len(parts) != 7:
            return
        try:
            seq, steer, speed, turret, down, up = [int(x) for x in parts[1:]]
        except (ValueError, OverflowError):
            return
        if (0 < seq <= 2147483647 and abs(steer) <= 500 and abs(speed) <= 500
                and abs(turret) <= 80 and (down == 0 or 100 <= down <= 160) and 80 <= up <= 95):
            return seq, steer, speed, turret, down, up


def tracks(steer, speed):
    if abs(steer) <= 45:
        steer = 0
    if abs(speed) <= 45:
        speed = 0
    right, left = speed-steer, speed+steer
    k = max(500, abs(right), abs(left))
    return -int(right*800/k), int(left*800/k)


class UsbDrive:
    def __init__(self, controller):
        self.ctrl = controller
        self.manager = controller.dev_manager
        self.manager.add_permission("MOTOR", OWNER)
        self.running = True
        self.sock = None
        self.setting = None
        self.remote = None
        self.peer = None
        self.neutral = self.seq = 0
        self.driving = False
        self.servo = False
        self.spinning = False
        self.release = 0
        self.has_servo = False
        try:
            self.manager.add_permission("SERVO", OWNER)
            self.has_servo = hasattr(controller, "servos")
        except Exception:
            pass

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

    def _own(self, device):
        return self.manager.request_permission(device, OWNER)

    def _take(self, device):
        return (self.manager.request_permission(device, STOCK)
                and self.manager.set_device_permission(device, OWNER))

    def _stop_tracks(self):
        if self.driving and self._own("MOTOR"):
            try:
                self.ctrl.motors.stop(1)
            finally:
                self.ctrl.motors.stop(2)
                self.manager.set_device_permission("MOTOR", STOCK)
        self.driving = False

    def _stop_servos(self):
        if self.servo and self._own("SERVO"):
            try:
                if self.spinning:
                    self.ctrl.servos.set_speed(1, 0)
            finally:
                if self.release:
                    self.ctrl.servos.set_angle(2, self.release)
                self.manager.set_device_permission("SERVO", STOCK)
        self.spinning = self.servo = False
        self.release = 0

    def cancel(self):
        self.peer = None
        self.neutral = self.seq = 0
        try:
            self._stop_tracks()
        finally:
            self._stop_servos()

    def reset_input(self):
        self.remote = None
        self.cancel()

    def shutdown(self):
        self.running = False
        try:
            self.reset_input()
        finally:
            if self.sock:
                self.sock.close()
                self.sock = None

    def _servo_input(self, turret, down, up):
        if not (turret or down):
            self._stop_servos()
            return
        if not self.servo:
            self.servo = bool(self._take("SERVO"))
        if not self.servo or not self._own("SERVO"):
            self.cancel()
            return
        if turret or self.spinning:
            self.spinning = bool(turret)
            self.ctrl.servos.set_speed(1, turret)
        if down:
            self.release = up
            self.ctrl.servos.set_angle(2, down)
        elif self.release:
            self.ctrl.servos.set_angle(2, self.release)
            self.release = 0

    def accept(self, peer, frame, now):
        if self.peer is not None and peer != self.peer:
            return
        seq, steer, speed, turret, down, up = frame
        if seq > 0 and seq <= self.seq:
            return
        right, left = tracks(steer, speed)
        idle = not (right or left or turret or down)
        if seq < 0 and self.seq and not idle:
            return
        aux = self.remote is None and self.has_servo
        if (not idle and self.neutral < 2) or ((turret or down) and not aux):
            self.cancel()
            return
        self.peer, self.last, self.seq = peer, now, max(seq, 0)
        if idle:
            self.neutral = min(2, self.neutral + 1)
        if right or left:
            if not self.driving:
                self.driving = bool(self._take("MOTOR"))
            if not self.driving or not self._own("MOTOR"):
                self.cancel()
                return
            self.ctrl.motors.set_speed(1, right)
            self.ctrl.motors.set_speed(2, left)
        else:
            self._stop_tracks()
        self._servo_input(turret, down, up)
        if seq > 0 and self.peer is not None:
            reply = "TP1:%d:%d:%d" % (seq, battery_percent(), int(aux))
            self.sock.sendto(reply.encode(), peer)

    def update(self, configuration, raw):
        if not self.running:
            return
        try:
            inhibit = configuration is not self.setting
            self.setting = configuration
            if not configuration:
                self.reset_input()
                return
            if self.sock is None:
                self._open()
            now = time.ticks_ms()
            sender = configuration["sender"]
            inhibit = inhibit or not sender["m1"] or not sender["m2"]
            # A physical remote connecting, changing modes or moving overrides the phone.
            position = None
            if raw:
                mid, dz = sender["mid_values"], sender["deadzones"]
                delta = raw[0]-mid[0]
                position = 0 if abs(delta) <= dz[0] else (1 if delta > 0 else -1)
                inhibit = inhibit or any(abs(raw[i]-mid[i]) > dz[i] for i in (1,2,3,4,5))
            inhibit = inhibit or position != self.remote
            self.remote = position
            if self.peer is not None and time.ticks_diff(now, self.last) >= TIMEOUT:
                inhibit = True
            if inhibit:
                self.cancel()
            for _ in range(8):
                try:
                    data, peer = self.sock.recvfrom(65)
                except OSError as exc:
                    if exc.args and exc.args[0] == errno.EAGAIN:
                        return
                    raise
                if not inhibit:
                    frame = parse(data)
                    if frame:
                        self.accept(peer, frame, now)
            self.cancel()
        except Exception as exc:
            print("[Mini T] disabled", exc)
            self.shutdown()
