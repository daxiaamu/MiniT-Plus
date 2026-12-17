"""Run V7RC in the receiver loop while retaining the stock RC controls."""

from minit_settings import AP_NAME, AP_PASSWORD
from minit_v7rc import MOTOR, PHONE, V7rcDrive


class UsbDrive(V7rcDrive):
    blocked_position = None

    def __init__(self, controller):
        super().__init__(None)
        controller.dev_manager.add_permission(MOTOR, PHONE)
        self.controller = controller

    def update(self, configuration, raw):
        if not self.running:
            return
        try:
            changed = configuration is not self.configuration
            if changed:
                self.reset_input()
                self.configuration = configuration
            if not configuration:
                return
            if self.listener is None:
                self._listen(AP_NAME, AP_PASSWORD, refresh_dhcp=True)
            if raw:
                previous_position = self.switch_position
                if self.last_remote is None:
                    print("[Mini T] Physical remote online")
                self.observe_remote(self.controller, configuration, raw)
                changed = changed or previous_position != self.switch_position
            elif self.last_remote is not None:
                self.reset_input()
                print("[Mini T] Physical remote offline")
                changed = True
            self.tick(inhibit=changed)
        except Exception as error:
            print("[Mini T] Phone drive stopped:", error)
            self.shutdown()

    def reset_input(self):
        self.cancel()
        self.last_remote = None
        self.switch_position = None
        self.manual = False

    def shutdown(self):
        self.running = False
        try:
            self.reset_input()
        except Exception as error:
            print("[Mini T] Motor release error:", error)
        try:
            self.close_network()
        except Exception as error:
            print("[Mini T] Wi-Fi release error:", error)

    def _apply(self, peer, outputs, now):
        was_driving = self.driving
        super()._apply(peer, outputs, now)
        if self.driving and not was_driving:
            print("[Mini T] Phone tracks start", outputs)

    def _stop_motors(self):
        was_driving = self.driving
        super()._stop_motors()
        if was_driving:
            print("[Mini T] Phone tracks stop")
