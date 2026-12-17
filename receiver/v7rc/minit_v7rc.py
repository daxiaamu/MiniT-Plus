import errno
import network
import socket
import time

import uasyncio as asyncio


PORT = 6188
FRAME_MS = 350
MAX_PWM = 800
MOTOR = "MOTOR"
STOCK = "BEHAVIOR"
PHONE = "MINIT_V7RC"


def drive_values(packet):
    # V7RC vehicle mode: CH1 steering, CH2 throttle. CH3/4 stay unused.
    if len(packet) != 20 or packet[:3] != b"SRV" or packet[-1:] != b"#":
        return None
    payload = packet[3:-1]
    if any(byte < 48 or byte > 57 for byte in payload):
        return None
    steering, throttle = int(payload[:4]), int(payload[4:8])
    if not (1000 <= steering <= 2000 and 1000 <= throttle <= 2000):
        return None
    steer = steering - 1500 if abs(steering - 1500) > 45 else 0
    speed = throttle - 1500 if abs(throttle - 1500) > 45 else 0
    right, left = speed - steer, speed + steer
    peak = max(500, abs(right), abs(left))
    return -int(right * MAX_PWM / peak), int(left * MAX_PWM / peak)


class V7rcDrive:
    blocked_position = 1

    def __init__(self, configuration):
        self.configuration = configuration
        self.controller = None
        self.listener = None
        self.ap = None
        self.old_ssid = None
        self.running = True
        self.peer = None
        self.neutral_count = 0
        self.last_packet = 0
        self.last_remote = None
        self.switch_position = None
        self.manual = False
        self.driving = False

    def _stop_motors(self):
        if not self.driving:
            return
        self.driving = False
        manager = self.controller.dev_manager
        if manager.request_permission(MOTOR, PHONE):
            try:
                self.controller.motors.stop(1)
            finally:
                try:
                    self.controller.motors.stop(2)
                finally:
                    manager.set_device_permission(MOTOR, STOCK)

    def cancel(self):
        self.peer = None
        self.neutral_count = 0
        self._stop_motors()

    def observe_remote(self, controller, setting, raw):
        if setting is not self.configuration:
            self.cancel()
            return
        if self.controller is None:
            controller.dev_manager.add_permission(MOTOR, PHONE)
            self.controller = controller
        self.last_remote = time.ticks_ms()
        sender = setting["sender"]
        mid, deadzones = sender["mid_values"], sender["deadzones"]
        channels = sender["m1"] + sender["m2"]
        self.manual = any(abs(raw[index] - mid[index]) > deadzones[index]
                          for index, direction in channels)
        switch = raw[0] - mid[0]
        position = 0 if abs(switch) <= deadzones[0] else (1 if switch > 0 else -1)
        if self.manual or position != self.switch_position:
            self.cancel()
        self.switch_position = position

    def _phone_allowed(self, now):
        if self.last_remote is not None and time.ticks_diff(now, self.last_remote) >= FRAME_MS:
            self.last_remote = None
            self.manual = False
            self.cancel()
            return False
        sender = self.configuration["sender"]
        if (self.controller is None or self.manual or
                self.blocked_position is not None and self.switch_position == self.blocked_position):
            return False
        if not sender["m1"] or not sender["m2"]:
            return False
        permission = PHONE if self.driving else STOCK
        return self.controller.dev_manager.request_permission(MOTOR, permission)

    def _apply(self, peer, outputs, now):
        if self.peer is not None and self.peer != peer:
            return
        if outputs == (0, 0):
            self._stop_motors()
            self.peer = peer
            self.last_packet = now
            self.neutral_count = min(2, self.neutral_count + 1)
            return
        if self.neutral_count < 2:
            self.cancel()
            return
        if not self.driving:
            if not self.controller.dev_manager.set_device_permission(MOTOR, PHONE):
                self.cancel()
                return
            self.driving = True
        self.last_packet = now
        self.controller.motors.set_speed(1, outputs[0])
        self.controller.motors.set_speed(2, outputs[1])

    def tick(self, inhibit=False):
        now = time.ticks_ms()
        allowed = not inhibit and self._phone_allowed(now)
        if self.peer is not None and time.ticks_diff(now, self.last_packet) >= FRAME_MS:
            allowed = False
        if not allowed:
            self.cancel()
        for _ in range(8):
            try:
                # One extra byte makes truncated oversize datagrams invalid too.
                packet, peer = self.listener.recvfrom(21)
            except OSError as error:
                if error.args and error.args[0] == errno.EAGAIN:
                    return
                raise
            if allowed:
                outputs = drive_values(packet)
                if outputs is not None:
                    self._apply(peer, outputs, now)
        # Discard a burst and require neutral before accepting new movement.
        self.cancel()

    def _listen(self, ssid, password, refresh_dhcp=False):
        ap = network.WLAN(network.AP_IF)
        if not ssid:
            ssid = "ESP_" + ap.config("mac")[-3:].hex().upper()
        options = {"essid": ssid, "password": password, "authmode": network.AUTH_WPA2_PSK}
        if ap.active():
            original = ap.config("essid")
            default_ssid = "ESP_" + ap.config("mac")[-3:].hex().upper()
            if original != default_ssid or ap.config("authmode") or ap.isconnected():
                raise RuntimeError("AP in use")
            # Keep the factory AP enabled and leave the shared radio channel alone.
            self.old_ssid = original
        else:
            options["channel"] = network.WLAN(network.STA_IF).config("channel")
        self.ap = ap
        if refresh_dhcp and self.old_ssid:
            # Generate an AP-start event for the network interface just attached by MicroPython.
            options["channel"] = ap.config("channel")
            ap.active(False)
        ap.config(**options)
        if refresh_dhcp or not self.old_ssid:
            ap.active(True)
        if refresh_dhcp:
            time.sleep_ms(100)
        addressing = ap.ifconfig()
        host = addressing[0]
        if not host or host == "0.0.0.0":
            raise RuntimeError("No AP address")
        self.listener = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.listener.setblocking(False)
        self.listener.bind((host, PORT))
        print("[V7RC] Ready", ssid, host, PORT)

    async def run(self, stock, controller_class, previous, wrapped, ssid, password):
        try:
            self._listen(ssid, password)
            while self.running and stock.setting is self.configuration:
                self.tick()
                await asyncio.sleep_ms(20)
        except Exception as error:
            print("[V7RC] Stopped", error)
        finally:
            try:
                self.cancel()
            finally:
                if controller_class.handler is wrapped:
                    controller_class.handler = previous
                stock.minit_v7rc = None
                self.close_network()

    def close_network(self):
        if self.listener is not None:
            self.listener.close()
            self.listener = None
        if self.old_ssid:
            self.ap.config(essid=self.old_ssid, password="", authmode=0)
        elif self.ap is not None:
            self.ap.active(False)
        self.ap = None
        self.old_ssid = None


def start(stock, controller_class, ssid, password):
    if getattr(stock, "minit_v7rc", None) is not None:
        return
    drive = V7rcDrive(stock.setting)
    previous = controller_class.handler

    def wrapped(controller, setting, index, remote_data):
        if drive.running:
            try:
                drive.observe_remote(controller, setting, remote_data)
            except Exception as error:
                drive.running = False
                drive.cancel()
                print("[V7RC] RC error", error)
        return previous(controller, setting, index, remote_data)

    controller_class.handler = wrapped
    stock.minit_v7rc = drive
    try:
        asyncio.create_task(drive.run(stock, controller_class, previous, wrapped, ssid, password))
    except Exception:
        controller_class.handler = previous
        stock.minit_v7rc = None
        raise
