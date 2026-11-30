# SPDX-License-Identifier: Apache-2.0
"""Main-window layout checks without opening a display or contacting a phone."""

import http.client
import threading
import time
import unittest
from concurrent.futures import Future
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import opos_gpu_link as link
from tk_test_fakes import FakeTk as DialogTk
from tk_test_fakes import FakeWindow

FONTS = {"title": "H5", "small": "S5", "body": "B5"}


class FakeVar:
    def __init__(self, value):
        self.value = value
        self.traces = []

    def get(self):
        return self.value

    def set(self, value):
        self.value = value
        for callback in self.traces:
            callback("", "", "write")

    def trace_add(self, mode, callback):
        assert mode == "write"
        self.traces.append(callback)


class FakeWidget:
    def __init__(self, parent=None, **options):
        self.parent = parent
        self.options = options
        self.children = []
        self.grid_options = None
        self.column_weights = {}
        self.column_options = {}
        self.row_weights = {}
        self.bindings = {}
        if parent is not None:
            parent.children.append(self)

    def configure(self, **options):
        self.options.update(options)

    def grid(self, **options):
        self.grid_options = options

    def grid_remove(self):
        self.grid_options = None

    def columnconfigure(self, column, *, weight, **options):
        self.column_weights[column] = weight
        self.column_options[column] = options

    def rowconfigure(self, row, *, weight):
        self.row_weights[row] = weight

    def minsize(self, width, height):
        self.minimum = (width, height)

    def bind(self, event, callback):
        self.bindings[event] = callback

    def protocol(self, name, callback):
        self.protocols = {name: callback}


class FakeRoot(FakeWidget):
    def __init__(self):
        super().__init__()
        self.scheduled = []
        self.grab = None
        self.destroyed = False

    def after(self, delay, callback):
        self.scheduled.append((delay, callback))

    def destroy(self):
        self.destroyed = True

    def grab_current(self):
        return self.grab

    def mainloop(self):
        return None


class FakeTk:
    def __init__(self):
        self.labels = []
        self.buttons = []

    def Frame(self, parent, **options):
        return FakeWidget(parent, **options)

    def Label(self, parent, **options):
        label = FakeWidget(parent, **options)
        self.labels.append(label)
        return label

    def Button(self, parent, **options):
        button = FakeWidget(parent, **options)
        self.buttons.append(button)
        return button

    def StringVar(self, *, value):
        return FakeVar(value)


class MainWindowTests(unittest.TestCase):
    def assert_outlined_buttons(self, buttons):
        expected = {
            "fg": link.DIALOG_INK,
            "bg": link.DIALOG_PAPER,
            "activeforeground": link.DIALOG_PAPER,
            "activebackground": link.DIALOG_INK,
            "disabledforeground": link.DIALOG_SECONDARY,
            "relief": "solid",
            "bd": 1,
            "highlightthickness": 1,
            "highlightbackground": link.DIALOG_INK,
            "highlightcolor": link.DIALOG_INK,
        }
        for button in buttons:
            self.assertEqual({key: button.options[key] for key in expected}, expected)

    def window_app(self):
        root, tk = FakeRoot(), FakeTk()
        args = SimpleNamespace(adb="unused", serial="fixture", key_dir=Path("unused"),
                               always_allow=False, server="http://127.0.0.1:18090/v1/chat/completions")
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"):
            app = link.Companion(args, root, tk)
        return app, root, tk

    def test_phone_is_left_computer_is_right_and_status_grows(self):
        root, tk = FakeWidget(), FakeTk()
        status = FakeVar("Waiting for the phone on USB.")
        window = link._build_main_window(
            tk, root, status, "MacBook", FONTS,
            lambda: None, lambda: None, lambda: None,
        )
        phone, computer = window["phone_panel"], window["computer_panel"]
        band = phone.parent
        self.assertIs(computer.parent, band)
        self.assertEqual(phone.grid_options["column"], 0)
        self.assertEqual(window["link_label"].grid_options["column"], 1)
        self.assertEqual(computer.grid_options["column"], 2)
        self.assertEqual((band.column_weights[0], band.column_weights[2]), (1, 1))
        self.assertEqual((band.column_options[0], band.column_options[2]),
                         ({"uniform": "device"}, {"uniform": "device"}))
        self.assertEqual(root.options["bg"], link.DIALOG_PAPER)
        self.assertEqual(band.options["bg"], link.DIALOG_PAPER)
        self.assertEqual((phone.options["bg"], computer.options["bg"]),
                         (link.DIALOG_PAPER, link.DIALOG_PAPER))
        self.assertEqual((phone.options["highlightbackground"],
                          computer.options["highlightbackground"]),
                         (link.DIALOG_STROKE, link.DIALOG_STROKE))
        self.assertEqual(root.minimum, (600, 300))
        self.assertEqual(root.column_weights[0], 1)
        self.assertEqual(root.row_weights[1], 1)
        self.assertEqual(window["status_frame"].grid_options["sticky"], "nsew")
        self.assertEqual(window["status_frame"].options["bg"], link.DIALOG_PAPER)
        self.assertEqual(window["status_frame"].options["highlightbackground"],
                         link.DIALOG_STROKE)
        self.assertEqual(window["status_frame"].row_weights[1], 1)
        self.assertEqual(window["status_label"].grid_options["sticky"], "nsew")
        self.assertEqual(window["status_label"].options["bg"], link.DIALOG_PAPER)
        self.assertEqual(window["status_label"].options["fg"], link.DIALOG_INK)
        self.assertEqual(window["status_frame"].children[0].options["fg"],
                         link.DIALOG_SECONDARY)
        self.assertEqual([child.options.get("text") for child in phone.children], ["Phone"])
        self.assertEqual([child.options.get("text") for child in computer.children], ["MacBook"])
        self.assertEqual((phone.children[0].options["fg"],
                          computer.children[0].options["fg"]),
                         (link.DIALOG_INK, link.DIALOG_INK))
        self.assertEqual(phone.children[0].options["font"], "H5")
        self.assertEqual(window["link_label"].options["width"], 18)
        self.assertEqual(window["link_label"].options["bg"], link.DIALOG_PAPER)
        self.assertEqual(window["link_label"].options["fg"], link.DIALOG_SECONDARY)
        self.assertEqual(window["status_label"].options["font"], "B5")
        self.assertEqual([button.options["text"] for button in tk.buttons], [
            "Try again", "Remove model copies", "Stop GPU Link"])
        self.assertEqual(window["action_buttons"], tk.buttons)
        self.assert_outlined_buttons(tk.buttons)
        self.assertTrue(all(button.grid_options["sticky"] == "ew" for button in tk.buttons))
        self.assertIn("<Configure>", window["status_frame"].bindings)
        window["status_frame"].bindings["<Configure>"](SimpleNamespace(width=600))
        self.assertEqual(window["status_label"].options["wraplength"], 568)
        phone.bindings["<Configure>"](SimpleNamespace(width=200))
        self.assertEqual(phone.children[0].options["wraplength"], 168)

    def test_link_and_status_colors_use_only_the_allowed_states(self):
        self.assertEqual(link._main_window_tone(False, "Phone disconnected; waiting to reconnect"),
                         ("USB-C\nWaiting", link.DIALOG_SECONDARY, link.DIALOG_INK))
        self.assertEqual(link._main_window_tone(True, "Answer in progress"),
                         ("USB-C\nConnected", link.DIALOG_SUCCESS, link.DIALOG_INK))
        self.assertEqual(link._main_window_tone(True, "Model copies could not be removed"),
                         ("USB-C\nConnected", link.DIALOG_SUCCESS, link.DIALOG_ERROR))
        self.assertEqual(link._main_window_tone(True, "Model copies were not removed"),
                         ("USB-C\nConnected", link.DIALOG_SUCCESS, link.DIALOG_ERROR))
        self.assertEqual(link._main_window_tone(False, "Phone service unavailable; retrying"),
                         ("USB-C\nNeeds attention", link.DIALOG_ERROR, link.DIALOG_ERROR))
        self.assertEqual(link._main_window_tone(False, "Phone link interrupted; reconnecting"),
                         ("USB-C\nWaiting", link.DIALOG_SECONDARY, link.DIALOG_INK))
        self.assertEqual(link._main_window_tone(False, "Failed to reach the phone"),
                         ("USB-C\nNeeds attention", link.DIALOG_ERROR, link.DIALOG_ERROR))
        self.assertEqual(link._main_window_tone(True, "Stopping."),
                         ("USB-C\nStopping", link.DIALOG_SECONDARY, link.DIALOG_INK))

    def test_refresh_updates_the_visible_link_and_status(self):
        root, tk = FakeWidget(), FakeTk()
        status = FakeVar("Answer in progress")
        window = link._build_main_window(
            tk, root, status, "MacBook", FONTS,
            lambda: None, lambda: None, lambda: None,
        )
        app = link.Companion.__new__(link.Companion)
        app.online, app.status, app.main_window = True, status, window
        app.window_held_error = None
        app._refresh_main_window()
        self.assertEqual(window["link_state"].get(), "USB-C\nConnected")
        self.assertEqual(window["link_label"].options["fg"], link.DIALOG_SUCCESS)
        status.set("Phone service unavailable; retrying")
        app.online = False
        app._refresh_main_window()
        self.assertEqual(window["link_state"].get(), "USB-C\nNeeds attention")
        self.assertEqual(window["status_label"].options["fg"], link.DIALOG_ERROR)

    def test_paused_phone_keeps_its_normal_tone_beside_a_held_model_error(self):
        root, tk = FakeWidget(), FakeTk()
        status = FakeVar(link.PHONE_PAUSED)
        window = link._build_main_window(
            tk, root, status, "MacBook", FONTS,
            lambda: None, lambda: None, lambda: None,
        )
        gave_up = "Error: Model server stopped. Check its log, then retry."
        app = link.Companion.__new__(link.Companion)
        app.online, app.status, app.main_window = False, status, window
        app.window_held_error = (None, gave_up)
        app._refresh_main_window()
        # The pause and the USB-C indicator stay normal; only the error line is red.
        self.assertEqual(status.get(), link.PHONE_PAUSED)
        self.assertEqual(window["link_state"].get(), "USB-C\nWaiting")
        self.assertEqual(window["link_label"].options["fg"], link.DIALOG_SECONDARY)
        self.assertEqual(window["status_label"].options["fg"], link.DIALOG_INK)
        self.assertEqual(window["error_state"].get(), gave_up)
        self.assertEqual(window["error_label"].options["fg"], link.DIALOG_ERROR)
        self.assertIsNotNone(window["error_label"].grid_options)
        self.assertEqual(window["error_label"].grid_options["row"], 2)
        status.set("Checking the model.")  # replugged: the error line leaves with the pause
        app._refresh_main_window()
        self.assertEqual(window["error_state"].get(), "")
        self.assertIsNone(window["error_label"].grid_options)
        status.set(link.PHONE_PAUSED)
        app.window_held_error = None
        app.window_extra_errors = {}
        app.preflight_answered = False
        app._refresh_main_window()
        self.assertEqual(window["error_state"].get(), "")
        self.assertIsNone(window["error_label"].grid_options)

    def test_status_change_refreshes_colors_without_waiting_for_tick(self):
        root, tk = FakeWidget(), FakeTk()
        args = SimpleNamespace(adb="unused", serial="fixture", key_dir=Path("unused"),
                               always_allow=False)
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"):
            app = link.Companion(args, root, tk)
        app.online = True
        app.status.set("Model copies could not be removed")
        self.assertEqual(app.main_window["link_state"].get(), "USB-C\nConnected")
        self.assertEqual(app.main_window["link_label"].options["fg"], link.DIALOG_SUCCESS)
        self.assertEqual(app.main_window["status_label"].options["fg"], link.DIALOG_ERROR)
        app.online = False
        app.status.set("Phone service unavailable; retrying")
        self.assertEqual(app.main_window["link_state"].get(), "USB-C\nNeeds attention")
        self.assertEqual(app.main_window["link_label"].options["fg"], link.DIALOG_ERROR)

    def test_slow_usb_check_keeps_status_and_stop_button_responsive(self):
        app, root, tk = self.window_app()
        entered, release = threading.Event(), threading.Event()

        def slow_authorized():
            entered.set()
            release.wait(2)
            return False

        try:
            with patch.object(app.bridge, "authorized", side_effect=slow_authorized):
                started = time.monotonic()
                app.tick()
                self.assertLess(time.monotonic() - started, 0.25)
                self.assertTrue(entered.wait(1))
                app.events.put("Checking the phone again.")
                started = time.monotonic()
                app.tick()
                self.assertLess(time.monotonic() - started, 0.25)
                self.assertEqual(app.status.get(), "Checking the phone again.")
                self.assertEqual([delay for delay, _ in root.scheduled], [100, 100])
                tk.buttons[-1].options["command"]()
                self.assertEqual(app.status.get(), "Stopping.")
                self.assertEqual(app.main_window["link_state"].get(), "USB-C\nStopping")
                self.assertEqual(app.main_window["link_label"].options["fg"],
                                 link.DIALOG_SECONDARY)
                self.assertFalse(root.destroyed)
        finally:
            release.set()
            if app.link_probe_thread is not None:
                app.link_probe_thread.join(2)
            if app.window_stop_thread is not None:
                app.window_stop_thread.join(2)
        root.scheduled[-1][1]()
        self.assertTrue(root.destroyed)
        self.assertEqual(app.status.get(), "Stopped.")

    def test_slow_connect_keeps_the_window_responsive_and_stop_waits_for_it(self):
        app, root, _ = self.window_app()
        entered, release = threading.Event(), threading.Event()

        def slow_forward():
            entered.set()
            release.wait(2)
            return 8768

        with patch.object(app, "_window_liveness", return_value=(True, False, False, None)), \
                patch.object(app.bridge, "create_forward", side_effect=slow_forward), \
                patch.object(app.bridge, "remove_own_forward"), \
                patch.object(link, "PC") as phone:
            try:
                app.tick()
                self.assertTrue(entered.wait(1))
                self.assertEqual(app.status.get(), "Connecting to the phone.")
                app.events.put("Checking the phone again.")
                app.tick()
                self.assertEqual(app.status.get(), "Checking the phone again.")
                self.assertTrue(app.connect_thread.is_alive())
                app.stop()
                self.assertEqual(app.status.get(), "Stopping.")
                self.assertTrue(app.window_stop_thread.is_alive())
            finally:
                release.set()
                if app.window_stop_thread is not None:
                    app.window_stop_thread.join(2)
        phone.assert_not_called()
        app._finish_window_stop()
        self.assertTrue(root.destroyed)
        self.assertEqual(app.status.get(), "Stopped.")

    def test_stop_during_saved_pairing_check_skips_launcher_delivery(self):
        app, _, _ = self.window_app()
        app.args.label = "fixture"
        entered, release = threading.Event(), threading.Event()

        def authenticate(_pc):
            entered.set()
            release.wait(2)
            return True

        with patch.object(app.bridge, "create_forward", return_value=8768), \
                patch.object(app.bridge, "remove_own_forward") as remove, \
                patch.object(app.keys, "load", return_value=b"x" * link.proto.KEY_BYTES), \
                patch.object(link, "authenticated_idle", side_effect=authenticate), \
                patch.object(app, "_deliver_app_control") as deliver:
            app._start_window_connect(False)
            try:
                self.assertTrue(entered.wait(1))
                app.stop()
            finally:
                release.set()
                app.connect_thread.join(2)
                if app.window_stop_thread is not None:
                    app.window_stop_thread.join(2)
            deliver.assert_not_called()
            remove.assert_called()

    def test_stop_closes_registered_dialog_and_releases_window_call(self):
        app, root, _ = self.window_app()
        top = FakeWindow(root)
        lifetime = link._DialogLifetime(top)
        results = []

        def wait_window(window):
            self.assertIs(app.connect_dialog, lifetime)
            app.stop()
            self.assertTrue(window.destroyed)
            self.assertEqual(window.pending_after_count(), 0)

        def prompt():
            lifetime.after(100, self.fail)
            app._wait_connect_dialog(lifetime)
            return True

        root.wait_window = wait_window
        with patch.object(app.bridge, "remove_own_forward"):
            app.connect_thread = threading.Thread(
                target=lambda: results.append(app._window_call(prompt)), daemon=True)
            app.connect_thread.start()
            app.events.get(timeout=1)()
            app.window_stop_thread.join(2)
        self.assertEqual(results, [None])
        self.assertIsNone(app.connect_dialog)

    def test_stop_waits_for_pairing_probe_before_removing_the_forward(self):
        app, root, _ = self.window_app()
        app.tk = DialogTk()
        app.bridge.port = 18767
        entered, release = threading.Event(), threading.Event()
        pc = SimpleNamespace(label="fixture", key=b"x" * link.proto.KEY_BYTES)

        def check_usb():
            entered.set()
            release.wait(2)
            return True

        def wait_window(window):
            window.run_after(750)
            self.assertTrue(entered.wait(1))
            app.stop()
            self.assertTrue(window.destroyed)
            self.assertFalse(app.window_stop_done.wait(0.2))
            self.assertEqual(app.status.get(), "Stopping.")
            remove.assert_not_called()

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(app, "link_present", side_effect=check_usb), \
                patch.object(link, "authenticated_idle") as authenticate, \
                patch.object(app.bridge, "_listed", return_value=True), \
                patch.object(app.bridge, "call") as remove, \
                patch.object(app, "_connect", side_effect=lambda _, on_window: on_window(
                    lambda: app.wait_for_phone_allow(pc, app.clock() + 60))):
            app._start_window_connect(False)
            try:
                app.events.get(timeout=1)()
            finally:
                release.set()
                app.connect_thread.join(2)
                if app.window_stop_thread is not None:
                    app.window_stop_thread.join(2)
            authenticate.assert_not_called()
            remove.assert_called_once_with("-s", "fixture", "forward", "--remove", "tcp:18767")
            self.assertIsNone(app.bridge.port)
        app._finish_window_stop()
        self.assertEqual(app.status.get(), "Stopped.")

    def test_connection_prompt_waits_for_model_removal_dialog(self):
        app, root, _ = self.window_app()
        app.tk = DialogTk()
        calls = []

        def wait_window(window):
            self.assertIs(root.grab_current(), window)
            app.events.get(timeout=1)()
            self.assertEqual(calls, [])
            self.assertIs(root.grab_current(), window)
            window.protocols["WM_DELETE_WINDOW"]()

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(app, "_connect", side_effect=lambda _, on_window: on_window(
                    lambda: calls.append(root.grab_current()))):
            app._start_window_connect(False)
            try:
                self.assertFalse(link._confirm_remove_model_copies(root, Path("models"), app.tk))
                root.scheduled[-1][1]()
            finally:
                app.running = False
                app.connect_thread.join(2)
        self.assertEqual(calls, [None])

    def test_pairing_expires_while_model_removal_dialog_holds_grab(self):
        app, root, _ = self.window_app()
        app.tk = DialogTk()
        now = [100.0]
        app.clock = lambda: now[0]
        app.granted = True
        app.args.no_launch = True
        app.args.label = "fixture"

        def wait_window(window):
            if window.title_text == "Remove model copies?":
                app.events.get(timeout=1)()
                enrol.assert_called_once()
                now[0] = 161.0
                window.protocols["WM_DELETE_WINDOW"]()
            else:
                self.assertEqual(app.tk.labels[-3].options["text"], "Time ended")
                self.assertIsNone(app.tk.labels[-4].pack_options)
                self.assertIsNone(app.tk.labels[-5].pack_options)
                self.assertEqual(window.pending_after_count(), 3)
                window.run_after(750)
                app.dialog_probes[-1].join(2)
                window.run_after(100)
                self.assertEqual(idle.call_count, 2)
                self.assertEqual(window.pending_after_count(), 2)
                window.run_after(5000)

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "PC", return_value=SimpleNamespace(
                    label="fixture", key=b"x" * link.proto.KEY_BYTES, hello=lambda: None)), \
                patch.object(link, "authenticated_idle", return_value=False) as idle, \
                patch.object(app, "link_present", return_value=True), \
                patch.object(app.keys, "load", return_value=None), \
                patch.object(app.bridge, "create_forward", return_value=18767), \
                patch.object(app.bridge, "enrol", return_value=(202, "pending")) as enrol, \
                patch.object(app.bridge, "remove_own_forward"):
            app._start_window_connect(False)
            try:
                app.events.get(timeout=1)()
                self.assertFalse(link._confirm_remove_model_copies(root, Path("models"), app.tk))
                root.scheduled[-1][1]()
                app.events.get(timeout=1)()
                self.assertEqual(str(app.connect_result.result(timeout=1)), link.PAIRING_EXPIRED)
            finally:
                app.running = False
                app.connect_thread.join(2)

    def pairing_expiry_after_replug(self, dismiss=None):
        app, root, _ = self.window_app()
        app.tk = DialogTk()
        app.granted = True
        now = [60.0]
        app.clock = lambda: now[0]
        pc = SimpleNamespace(label="fixture", key=b"x" * link.proto.KEY_BYTES)

        def wait_window(window):
            window.run_after(750)
            app.dialog_probes[-1].join(2)
            window.run_after(100)
            self.assertEqual(app.tk.labels[-1].options["text"], link.PAIRING_EXPIRED)
            window.run_after(100)
            now[0] += 1
            window.run_after(100)
            self.assertEqual(app.detached_at, 61.0)
            now[0] += 1
            window.run_after(100)
            self.assertIsNone(app.detached_at)
            self.assertEqual(refresh.call_count, 3)
            if dismiss is None:
                window.run_after(5000)
            else:
                dismiss(window, app.tk)
            self.assertTrue(window.destroyed)
            self.assertEqual(window.pending_after_count(), 0)

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "authenticated_idle", return_value=False), \
                patch.object(app, "link_present", return_value=True), \
                patch.object(app, "_window_liveness", side_effect=[
                    (True, False, False, None), (False, False, False, None),
                    (True, False, False, None)]), \
                patch.object(app, "_refresh_main_window", wraps=app._refresh_main_window) as refresh, \
                patch.object(app, "_connect", side_effect=lambda _, on_window: on_window(
                    lambda: app.wait_for_phone_allow(pc, 60.0))):
            app._start_window_connect(False)
            try:
                app.events.put(app.events.get(timeout=1))
                app.tick()
            finally:
                app.connect_thread.join(2)
        app.tick()
        return app, now

    def test_unplug_and_replug_during_expiry_refreshes_window_and_allows_retry(self):
        app, now = self.pairing_expiry_after_replug()
        self.assertFalse(app.blocked_until_detach)
        self.assertEqual(app.status.get(), link.USB_LINK_UNVERIFIED)
        now[0] = app.next_try
        with patch.object(app, "_window_liveness", return_value=(True, False, False, None)), \
                patch.object(app, "_start_window_connect") as reconnect:
            app.tick()
        reconnect.assert_called_once_with(False)

    def test_dismissing_pairing_after_replug_does_not_restart_it(self):
        for action, dismiss in (
                ("Not now", lambda _window, tk: tk.buttons[0].invoke()),
                ("Escape", lambda window, _tk: window.bindings["<Escape>"](None))):
            with self.subTest(action=action):
                app, now = self.pairing_expiry_after_replug(dismiss)
                self.assertEqual(app.status.get(), "Error: Pairing was not allowed. Replug to try again.")
                self.assertTrue(app.blocked_until_detach)
                attached = (True, False, False, None)
                with patch.object(app, "_window_liveness", side_effect=[
                            attached, (False, False, False, None), attached]), \
                        patch.object(app, "_start_window_connect") as reconnect:
                    app.tick()
                    reconnect.assert_not_called()
                    app.tick()
                    now[0] = app.next_try
                    app.tick()
                    reconnect.assert_called_once_with(False)

    def test_phone_http_error_at_deadline_schedules_retry_while_attached(self):
        app, root, _ = self.window_app()
        app.tk = DialogTk()
        app.granted = True
        now = [60.0]
        app.clock = lambda: now[0]
        pc = SimpleNamespace(label="fixture", key=b"x" * link.proto.KEY_BYTES)

        def wait_window(window):
            app.dialog_probes[-1].join(2)
            window.run_after(100)
            self.assertTrue(window.destroyed)

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "authenticated_idle", side_effect=http.client.BadStatusLine("")), \
                patch.object(app, "link_present", return_value=True), \
                patch.object(app, "_window_liveness", return_value=(True, False, False, None)), \
                patch.object(app, "_connect", side_effect=lambda _, on_window: on_window(
                    lambda: app.wait_for_phone_allow(pc, 60.0))):
            app._start_window_connect(False)
            try:
                app.events.put(app.events.get(timeout=1))
                app.tick()
            finally:
                app.connect_thread.join(2)
            app.tick()
            self.assertEqual(app.status.get(), "Error: Phone service unavailable. Check the phone; retrying.")
            self.assertGreater(app.next_try, now[0])
            now[0] = app.next_try
            with patch.object(app, "_start_window_connect") as reconnect:
                app.tick()
            reconnect.assert_called_once_with(False)

    def check_unplug_seen_before_the_final_check_result(self, phone_approved):
        app, root, _ = self.window_app()
        app.tk = DialogTk()
        app.granted = True
        now = [60.0]
        app.clock = lambda: now[0]
        pc = SimpleNamespace(label="fixture", key=b"x" * link.proto.KEY_BYTES)
        release = threading.Event()
        allowed = []

        def wait_window(window):
            window.run_after(100)
            release.set()
            app.dialog_probes[-1].join(2)
            window.run_after(100)
            self.assertEqual(app.detached_at, 60.0)
            window.run_after(100)
            if not phone_approved:
                self.assertEqual(app.tk.labels[-1].options["text"], link.PAIRING_EXPIRED)
                now[0] += 1
                window.run_after(100)
                self.assertIsNone(app.detached_at)
                window.run_after(5000)

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "authenticated_idle",
                             side_effect=lambda _pc: release.wait(2) and phone_approved), \
                patch.object(app, "link_present", return_value=True), \
                patch.object(app, "_window_liveness", side_effect=[
                    (False, False, False, None), (True, False, False, None)]), \
                patch.object(app, "_connect", side_effect=lambda _, on_window: allowed.append(
                    on_window(lambda: app.wait_for_phone_allow(pc, 60.0)))):
            app._start_window_connect(False)
            try:
                app.events.put(app.events.get(timeout=1))
                app.tick()
            finally:
                app.connect_thread.join(2)
        app.tick()
        return app, allowed

    def test_unplug_seen_before_the_final_check_result_allows_retry(self):
        app, _ = self.check_unplug_seen_before_the_final_check_result(phone_approved=False)
        self.assertFalse(app.blocked_until_detach)
        self.assertEqual(app.status.get(), link.USB_LINK_UNVERIFIED)

    def test_unplug_seen_before_an_approved_final_check_keeps_the_approval(self):
        _, allowed = self.check_unplug_seen_before_the_final_check_result(phone_approved=True)
        self.assertEqual(allowed, [True])

    def test_grant_expires_before_queued_window_work_runs(self):
        app, _, _ = self.window_app()
        app.granted = True
        app.detached_at = 100.0
        app.clock = lambda: 220.0
        granted_on_entry = []
        app.events.put(lambda: granted_on_entry.append(app.granted))
        with patch.object(app, "_window_liveness", return_value=None):
            app.tick()
        self.assertEqual(granted_on_entry, [False])

    def test_grant_deadline_crossed_within_one_queue_drain_asks_again(self):
        app, _, _ = self.window_app()
        app.granted = True
        app.detached_at = 100.0
        now = [219.0]
        app.clock = lambda: now[0]
        app.events.put(lambda: now.__setitem__(0, 220.0))
        app.events.put(app.ensure_permission)
        with patch.object(app, "permission", return_value=True) as permission, \
                patch.object(app, "_window_liveness", return_value=None):
            app.tick()
        permission.assert_called_once_with()

    def test_unplug_seen_after_the_expiry_message_closes_allows_retry(self):
        app, _, _ = self.window_app()
        app.granted = True
        final_check, release = threading.Event(), threading.Event()

        def connect(_forward_ok, on_window):
            app.detached_polls_at_final_check = app.detached_polls
            final_check.set()
            release.wait(2)
            raise link.CompanionError(link.PAIRING_EXPIRED)

        with patch.object(app, "_connect", side_effect=connect), \
                patch.object(app, "_window_liveness", side_effect=[
                    (False, False, False, None), (True, False, False, None)]):
            app._start_window_connect(False)
            try:
                self.assertTrue(final_check.wait(1))
                app.tick()
            finally:
                release.set()
                app.connect_thread.join(2)
            app.tick()
            self.assertFalse(app.blocked_until_detach)
            self.assertEqual(app.status.get(), link.presenter_error(
                link.CompanionError(link.PAIRING_EXPIRED)))
            with patch.object(app, "_start_window_connect") as reconnect:
                app.tick()
        reconnect.assert_called_once_with(False)

    def test_preflight_at_grant_deadline_does_not_start(self):
        app, _, _ = self.window_app()
        app.granted = True
        app.detached_at = 100.0
        app.clock = lambda: 220.0
        with patch.object(link, "model_server_preflight") as preflight:
            app._start_preflight()
        self.assertFalse(app.granted)
        self.assertIsNone(app.preflight_thread)
        preflight.assert_not_called()

    def test_long_unplug_during_connection_setup_needs_fresh_permission(self):
        app, _, _ = self.window_app()
        now = [100.0]
        app.clock = lambda: now[0]
        app.granted = True
        app.connect_thread = threading.current_thread()
        app.connect_result = Future()
        with patch.object(app, "_window_liveness", return_value=(False, False, False, None)):
            app.tick()
        self.assertEqual(app.detached_at, 100.0)
        now[0] = 220.0
        with patch.object(app, "_window_liveness", return_value=(True, True, False, None)):
            app.tick()
        self.assertFalse(app.granted)
        self.assertIsNone(app.detached_at)
        app.session_pc = object()
        app.connect_result.set_result(None)
        with patch.object(app.bridge, "remove_own_forward") as remove:
            app.tick()
        self.assertIsNone(app.session_pc)
        remove.assert_called_once_with()
        self.assertEqual(app.status.get(), "USB link lost. Reconnecting.")
        self.assertEqual(app.next_try, 223.0)

    def test_failed_usb_probe_does_not_start_the_unplug_timer(self):
        app, _, _ = self.window_app()
        now = [100.0]
        app.clock = lambda: now[0]
        app.granted = True
        app.connect_thread = threading.current_thread()
        app.connect_result = Future()
        with patch.object(app, "_window_liveness", side_effect=[
                (False, False, False, OSError("USB check failed")),
                (True, False, False, None)]):
            app.tick()
            self.assertIsNone(app.detached_at)
            now[0] = 221.0
            app.tick()
        self.assertTrue(app.granted)
        self.assertIsNone(app.detached_at)

    def test_setup_probe_cannot_remove_the_new_forward(self):
        app, _, _ = self.window_app()
        app.granted = True
        app.next_try = float("inf")
        app.connect_thread = threading.current_thread()
        app.connect_result = Future()
        started, release = threading.Event(), threading.Event()

        def authorized():
            started.set()
            release.wait(2)
            return True

        with patch.object(app.bridge, "authorized", side_effect=authorized), \
                patch.object(app.bridge, "forward_present", return_value=True) as forward, \
                patch.object(app.bridge, "remove_own_forward") as remove:
            try:
                app.tick()
                self.assertTrue(started.wait(1))
                session = app.session_pc = object()
                app.preflight_thread = SimpleNamespace(join=lambda timeout: None)
                app.preflight_done = threading.Event()
                app.preflight_cancel = threading.Event()
                app.connect_result.set_result(None)
                app.tick()
                self.assertIs(app.session_pc, session)
                release.set()
                app.link_probe_thread.join(2)
                app.tick()
                app.link_probe_thread.join(2)
                app.tick()
            finally:
                release.set()
            self.assertIs(app.session_pc, session)
            self.assertFalse(app.preflight_cancel.is_set())
            remove.assert_not_called()
            forward.assert_called_once_with()

    def test_setup_detach_allows_retry_after_pairing_error(self):
        app, _, _ = self.window_app()
        app.granted = True
        app.clock = lambda: 100.0
        completed = threading.Thread(target=lambda: None)
        completed.start()
        completed.join()
        app.connect_thread = completed
        app.connect_result = Future()
        app.connect_result.set_result(link.CompanionError("Pairing was not allowed."))
        app.link_probe_thread = completed
        app.link_probe_done = threading.Event()
        app.link_probe_done.set()
        app.link_probe_result = (False, False, False, None)

        app.tick()
        self.assertFalse(app.blocked_until_detach)
        self.assertEqual(app.detached_at, 100.0)
        with patch.object(app, "_window_liveness", return_value=(True, False, False, None)), \
                patch.object(app, "_start_window_connect") as connect:
            app.tick()
        connect.assert_called_once_with(False)

    def test_earlier_setup_detach_does_not_override_a_later_decline(self):
        for error in (link.GrantDeclined("Access declined."),
                      link.CompanionError("Pairing was not allowed.")):
            with self.subTest(error=error):
                app, _, _ = self.window_app()
                app.granted = True
                app.connect_thread = threading.current_thread()
                app.connect_result = Future()
                with patch.object(app, "_window_liveness", return_value=(False, False, False, None)):
                    app.tick()
                app.connect_result.set_result(error)
                app.tick()
                self.assertTrue(app.blocked_until_detach)

    def test_connect_probe_runs_at_most_once_a_second(self):
        app, _, _ = self.window_app()
        now = [100.0]
        app.clock = lambda: now[0]
        app.connect_thread = threading.current_thread()
        app.connect_result = Future()
        with patch.object(app, "_window_liveness", return_value=(True, False, False, None)) as probe:
            app.tick()
            now[0] = 100.1
            app.tick()
            now[0] = 101.0
            app.tick()
        self.assertEqual(probe.call_count, 2)

    def test_cached_preflight_waiting_on_grab_does_not_use_expired_grant(self):
        app, root, _ = self.window_app()
        app.session_pc = object()
        app.granted = True
        app.detached_at = 100.0
        app.clock = lambda: 220.0
        root.grab = object()
        with patch.object(link, "model_server_listening", return_value=True), \
                patch.object(link, "model_server_preflight") as preflight, \
                patch.object(app, "_window_liveness", return_value=(False, False, False, None)), \
                patch.object(app.bridge, "remove_own_forward") as remove:
            app._start_window_connect(True)
            app.events.get(timeout=1)()
            app.tick()
            self.assertFalse(app.granted)
            root.grab = None
            root.scheduled[0][1]()
            app.connect_thread.join(2)
            self.assertIsNone(app.preflight_thread)
            preflight.assert_not_called()
            app.tick()
        remove.assert_called_once_with()
        self.assertIsNone(app.session_pc)
        self.assertEqual(app.status.get(), link.USB_LINK_LOST)

    def test_new_session_preflight_waiting_on_grab_rechecks_grant(self):
        app, root, _ = self.window_app()
        app.granted = True
        app.args.no_launch = True
        app.args.label = "fixture"
        with patch.object(app.keys, "load", return_value=b"x" * link.proto.KEY_BYTES), \
                patch.object(app.bridge, "create_forward", return_value=18767), \
                patch.object(link, "authenticated_idle", return_value=True), \
                patch.object(app, "_deliver_app_control"), \
                patch.object(app, "link_present", return_value=True), \
                patch.object(link, "model_server_listening", return_value=True), \
                patch.object(link, "model_server_preflight") as preflight, \
                patch.object(app.bridge, "remove_own_forward") as remove:
            app._start_window_connect(False)
            app.events.get(timeout=1)()
            root.grab = object()
            app.events.get(timeout=1)()
            app.granted = False
            root.grab = None
            root.scheduled[-1][1]()
            app.connect_thread.join(2)
            self.assertIsNone(app.preflight_thread)
            preflight.assert_not_called()
            app.tick()
        remove.assert_called_once_with()
        self.assertIsNone(app.session_pc)
        self.assertEqual(app.status.get(), link.USB_LINK_LOST)

    def test_unknown_tk_grab_defers_connection_callback(self):
        app, root, _ = self.window_app()
        calls = []
        with patch.object(root, "grab_current", side_effect=[KeyError(".native"), None]), \
                patch.object(app, "_connect", side_effect=lambda _, on_window: on_window(
                    lambda: calls.append("prompt"))):
            app._start_window_connect(False)
            try:
                app.events.get(timeout=1)()
                self.assertEqual(calls, [])
                root.scheduled[-1][1]()
                self.assertEqual(calls, ["prompt"])
            finally:
                app.running = False
                app.connect_thread.join(2)

    def test_lost_usb_after_saved_pairing_reports_connection_loss(self):
        app, _, _ = self.window_app()
        app.granted = True
        app.args.no_launch = True
        app.args.label = "fixture"
        with patch.object(app.keys, "load", return_value=b"x" * link.proto.KEY_BYTES), \
                patch.object(app.bridge, "create_forward", return_value=18767), \
                patch.object(link, "authenticated_idle", return_value=True), \
                patch.object(app, "_deliver_app_control"), \
                patch.object(app, "link_present", return_value=False):
            with self.assertRaisesRegex(link.RetryLater, link.USB_LINK_UNVERIFIED):
                app._connect()

    def test_window_prompt_error_returns_to_tick(self):
        app, _, _ = self.window_app()
        window_thread = threading.current_thread()

        def decline():
            self.assertIs(threading.current_thread(), window_thread)
            raise link.GrantDeclined("Access declined.")

        with patch.object(app, "_connect", side_effect=lambda _, on_window: on_window(decline)), \
                patch.object(app.bridge, "remove_own_forward") as remove:
            app._start_window_connect(False)
            app.events.get(timeout=1)()
            app.connect_thread.join(2)
            app.tick()
            self.assertTrue(app.blocked_until_detach)
            self.assertEqual(app.status.get(), "Access declined.")
            remove.assert_called_once_with()

    def test_connect_cleanup_failure_reports_retry(self):
        app, _, _ = self.window_app()
        with patch.object(app, "_connect", side_effect=OSError("Connect failed.")), \
                patch.object(app.bridge, "remove_own_forward", side_effect=OSError("Cleanup failed.")):
            app._start_window_connect(False)
            app.connect_thread.join(2)
            app.tick()
        self.assertEqual(app.status.get(), "Error: Could not remove the USB forward. Retrying.")
        self.assertGreater(app.next_try, app.clock())

    def test_connection_interrupt_is_reported_as_retry(self):
        app, _, _ = self.window_app()
        with patch.object(app, "_connect", side_effect=KeyboardInterrupt), \
                patch.object(app.bridge, "remove_own_forward") as remove:
            app._start_window_connect(False)
            app.connect_thread.join(2)
            app.events.get(timeout=1)()
            self.assertIsInstance(app.connect_result.result(timeout=0), link.RetryLater)
            app.tick()
        self.assertEqual(app.status.get(), "Connection check interrupted.")
        remove.assert_called_once_with()

    def test_connect_cleanup_failure_preserves_connection_error(self):
        for error in (link.GrantDeclined("Access declined."),
                      link.CompanionError("Pairing closed."),
                      link.RetryLater("Model unavailable.", model_server=True)):
            with self.subTest(error=error):
                app, _, _ = self.window_app()
                with patch.object(app, "_connect", side_effect=error), \
                        patch.object(app.bridge, "remove_own_forward", side_effect=OSError("Cleanup failed.")), \
                        patch.object(app, "_note") as note:
                    app._start_window_connect(False)
                    app.events.get(timeout=1)()
                    app.connect_thread.join(2)
                note.assert_called_once_with("Error: Could not remove the USB forward.")
                self.assertIs(app.connect_result.result(timeout=0), error)
                app.tick()
                self.assertEqual(app.blocked_until_detach, not isinstance(error, link.RetryLater))

    def test_tick_cleans_up_liveness_error_after_successful_connect(self):
        app, _, _ = self.window_app()
        app.granted = True
        with patch.object(app, "_connect"), \
                patch.object(app, "_window_liveness", return_value=(True, True, False, OSError())), \
                patch.object(app.bridge, "remove_own_forward") as remove:
            app._start_window_connect(False)
            app.connect_thread.join(2)
            app.tick()
            remove.assert_called_once_with()
        self.assertEqual(app.status.get(), "Error: Phone service unavailable. Check the phone; retrying.")

    def test_exit_with_stuck_connect_reports_incomplete_cleanup(self):
        app, _, _ = self.window_app()
        app.connect_thread = threading.Thread()
        app.worker = SimpleNamespace(is_alive=lambda: True, join=lambda timeout: None)
        app.worker_stop = threading.Event()
        with patch.object(app.connect_thread, "join") as join, \
                patch.object(app.connect_thread, "is_alive", return_value=True), \
                patch.object(app.bridge, "remove_own_forward") as remove:
            app.run()
            join.assert_called_once_with(link.WINDOW_STOP_JOIN_BUDGET)
            self.assertFalse(app.cleanup_ok)
            self.assertTrue(app.worker_stop.is_set())
            remove.assert_not_called()

    def test_late_connector_cleans_its_forward_after_stop(self):
        app, _, _ = self.window_app()
        app.session_pc = object()
        app.granted = True
        app.bridge.port = 18767
        entered, release = threading.Event(), threading.Event()

        def listening(_url):
            entered.set()
            release.wait(2)
            return True

        def remove():
            app.bridge.port = None

        with patch.object(link, "model_server_listening", side_effect=listening), \
                patch.object(app.bridge, "remove_own_forward", side_effect=remove) as cleanup:
            try:
                with patch.object(link, "WINDOW_STOP_JOIN_BUDGET", 0.01):
                    app._start_window_connect(True)
                    self.assertTrue(entered.wait(1))
                    self.assertTrue(app.connect_thread.daemon)
                    app.stop()
                    app.window_stop_thread.join(2)
                    self.assertFalse(app.cleanup_ok)
                    app.run()
                    cleanup.assert_not_called()
                join = app.connect_thread.join

                def finish_connector(timeout):
                    release.set()
                    join(timeout)

                with patch.object(app.connect_thread, "join", side_effect=finish_connector):
                    app.run()
                cleanup.assert_called_once_with()
                self.assertIsNone(app.bridge.port)
                self.assertTrue(app.cleanup_ok)
            finally:
                release.set()
                app.connect_thread.join(2)

    def test_window_call_leaves_a_hung_probe_visible_to_cleanup(self):
        app, _, _ = self.window_app()
        release = threading.Event()
        probe = threading.Thread(target=lambda: release.wait(2), daemon=True)
        probe.start()
        app.dialog_probes.append(probe)
        app.running = False
        try:
            with patch.object(link, "WORKER_STOP_BUDGET", 0.01):
                self.assertIsNone(app._window_call(lambda: None))
            self.assertEqual(app.dialog_probes, [probe])
            self.assertFalse(app._cleanup_done())
        finally:
            release.set()
            probe.join(2)

    def test_stop_does_not_report_stopped_with_a_live_usb_probe(self):
        app, root, _ = self.window_app()
        entered, release = threading.Event(), threading.Event()

        def authorized():
            entered.set()
            release.wait(2)
            return False

        with patch.object(app.bridge, "authorized", side_effect=authorized), \
                patch.object(link, "WORKER_STOP_BUDGET", 0.01):
            app.tick()
            try:
                self.assertTrue(entered.wait(1))
                app.stop()
                self.assertTrue(app.window_stop_done.wait(1))
                app._finish_window_stop()
                self.assertIn("Stop was incomplete", app.status.get())
                self.assertFalse(root.destroyed)
            finally:
                release.set()
                app.link_probe_thread.join(2)

    def test_stopping_disables_actions_and_ignores_late_commands(self):
        app, root, tk = self.window_app()
        with patch.object(link, "_confirm_remove_model_copies") as confirm:
            app.stop()
            self.assertEqual([button.options["state"] for button in tk.buttons],
                             ["disabled", "disabled", "disabled"])
            self.assertEqual(app.status.get(), "Stopping.")
            app.retry()
            app.remove_model_copies()
            app.stop()
        confirm.assert_not_called()
        self.assertEqual(app.status.get(), "Stopping.")
        self.assertEqual(app.main_window["link_state"].get(), "USB-C\nStopping")
        app.window_stop_thread.join(2)
        root.scheduled[-1][1]()
        self.assertTrue(root.destroyed)

    def test_slow_usb_cleanup_does_not_hold_the_stop_button(self):
        app, root, tk = self.window_app()
        app.bridge.port = 18767
        entered, release = threading.Event(), threading.Event()

        def slow_remove():
            entered.set()
            release.wait(2)
            app.bridge.port = None

        try:
            with patch.object(app.bridge, "remove_own_forward", side_effect=slow_remove):
                started = time.monotonic()
                tk.buttons[-1].options["command"]()
                self.assertLess(time.monotonic() - started, 0.25)
                self.assertTrue(entered.wait(1))
                self.assertEqual(app.status.get(), "Stopping.")
                root.scheduled[-1][1]()
                self.assertFalse(root.destroyed)
                release.set()
                app.window_stop_thread.join(2)
                root.scheduled[-1][1]()
        finally:
            release.set()
        self.assertTrue(root.destroyed)
        self.assertEqual(app.status.get(), "Stopped.")

    def test_window_stop_does_not_report_a_second_cleanup_result(self):
        app, root, _ = self.window_app()
        with patch.object(app.bridge, "remove_own_forward") as remove:
            app.stop()
            app.window_stop_thread.join(2)
            root.scheduled[-1][1]()
            app.run()
        remove.assert_called_once_with()
        self.assertTrue(app.cleanup_ok)

    def test_early_window_exit_waits_for_the_stop_owner(self):
        app, root, _ = self.window_app()
        app.bridge.port = 18767
        entered, release, in_mainloop = threading.Event(), threading.Event(), threading.Event()
        calls = []
        failures = []
        run_thread = None

        def slow_remove():
            calls.append(threading.current_thread().name)
            entered.set()
            release.wait(2)
            app.bridge.port = None

        def run_app():
            try:
                app.run()
            except BaseException as error:
                failures.append(error)

        try:
            with patch.object(app.bridge, "remove_own_forward", side_effect=slow_remove), \
                    patch.object(root, "mainloop", side_effect=in_mainloop.set):
                app.stop()
                self.assertTrue(entered.wait(1))
                run_thread = threading.Thread(target=run_app)
                run_thread.start()
                self.assertTrue(in_mainloop.wait(1))
                run_thread.join(0.05)
                self.assertTrue(run_thread.is_alive())
                self.assertEqual(calls, ["opos-link-stop"])
                release.set()
                run_thread.join(2)
                self.assertFalse(run_thread.is_alive())
        finally:
            release.set()
            if run_thread is not None:
                run_thread.join(2)
            if app.window_stop_thread is not None:
                app.window_stop_thread.join(2)
        self.assertEqual(calls, ["opos-link-stop"])
        self.assertEqual(failures, [])
        self.assertTrue(app.cleanup_ok)

    def test_early_window_exit_does_not_race_after_stop_wait_times_out(self):
        app, root, _ = self.window_app()
        app.bridge.port = 18767
        entered, release = threading.Event(), threading.Event()
        calls = []

        def slow_remove():
            calls.append(threading.current_thread().name)
            entered.set()
            release.wait(2)
            app.bridge.port = None

        try:
            with patch.object(app.bridge, "remove_own_forward", side_effect=slow_remove), \
                    patch.object(link, "WINDOW_STOP_JOIN_BUDGET", 0.01):
                app.stop()
                self.assertTrue(entered.wait(1))
                self.assertTrue(app.window_stop_thread.daemon)
                app.run()
                self.assertTrue(app.window_stop_timed_out)
                self.assertFalse(app.cleanup_ok)
                self.assertEqual(calls, ["opos-link-stop"])
        finally:
            release.set()
            if app.window_stop_thread is not None:
                app.window_stop_thread.join(2)
        self.assertEqual(calls, ["opos-link-stop"])

    def test_incomplete_window_stop_keeps_the_failure_result(self):
        app, root, tk = self.window_app()
        app.bridge.port = 18767
        with patch.object(app.bridge, "remove_own_forward") as remove:
            app.stop()
            app.window_stop_thread.join(2)
            root.scheduled[-1][1]()
            self.assertFalse(app.cleanup_ok)
            self.assertEqual(app.status.get(),
                             "Error: Stop was incomplete. Check the USB link and model server.")
            self.assertFalse(root.destroyed)
            self.assertEqual(app.main_window["link_state"].get(), "USB-C\nNeeds attention")
            self.assertEqual(app.main_window["status_label"].options["fg"], link.DIALOG_ERROR)
            self.assertEqual([button.options["state"] for button in tk.buttons],
                             ["disabled", "disabled", "normal"])
            self.assertEqual(tk.buttons[-1].options["text"], "Close window")
            app.run()
        remove.assert_called_once_with()
        self.assertFalse(app.cleanup_ok)
        tk.buttons[-1].options["command"]()
        self.assertTrue(root.destroyed)

    def test_slow_forward_check_is_read_once_off_the_window_thread(self):
        app, root, _ = self.window_app()
        app.online = True
        app.worker = SimpleNamespace(is_alive=lambda: True)
        entered, release = threading.Event(), threading.Event()
        threads = []

        def slow_forward():
            threads.append(threading.current_thread())
            entered.set()
            release.wait(2)
            return True

        try:
            with patch.object(app.bridge, "authorized", return_value=True), \
                    patch.object(app.bridge, "forward_present", side_effect=slow_forward), \
                    patch.object(link, "model_server_listening", return_value=True):
                app.tick()
                self.assertTrue(entered.wait(1))
                started = time.monotonic()
                app.tick()
                self.assertLess(time.monotonic() - started, 0.25)
                release.set()
                app.link_probe_thread.join(2)
                app.tick()
        finally:
            release.set()
        self.assertTrue(app.online)
        self.assertEqual(len(threads), 1)
        self.assertIsNot(threads[0], threading.current_thread())
        self.assertEqual(root.scheduled[-1][0], 1000)

    def test_http_error_during_phone_greeting_retries_and_reschedules_tick(self):
        app, root, _ = self.window_app()
        app.clock = lambda: 10
        app.args.label = "MacBook"
        with patch.object(app, "_window_liveness", return_value=(True, False, False, None)), \
                patch.object(app.bridge, "create_forward", return_value=18767), \
                patch.object(app.bridge, "remove_own_forward") as remove, \
                patch.object(app.keys, "load", return_value=None), \
                patch.object(link.PC, "hello", side_effect=http.client.BadStatusLine("bad reply")):
            app.tick()
            app.connect_thread.join(2)
            app.tick()
        remove.assert_called_once_with()
        self.assertEqual(app.next_try, 13)
        self.assertIn("Phone service unavailable", app.status.get())
        self.assertEqual(root.scheduled, [(100, app.tick), (1000, app.tick)])

    def test_http_error_during_model_advertisement_reschedules_tick(self):
        app, root, _ = self.window_app()
        app.guard_refresh = threading.Event()
        app.guard_refresh.set()
        app.guard_sent_revision = 0
        app.guard_wanted_revision = 1
        app.worker_stop = threading.Event()
        with patch.object(app, "guard_advertise", create=True,
                          side_effect=http.client.BadStatusLine("bad reply")), \
                patch.object(app, "_window_liveness", return_value=None):
            app.tick()
        self.assertTrue(app.worker_stop.is_set())
        self.assertEqual(root.scheduled, [(100, app.tick)])

    def test_finished_model_check_uses_the_background_usb_result(self):
        app, _, _ = self.window_app()
        app.session_pc = object()
        app.preflight_thread = SimpleNamespace(join=lambda timeout: None)
        app.preflight_done = threading.Event()
        app.preflight_done.set()
        app.preflight_cancel = threading.Event()
        app.preflight_result = True
        app._start_worker = lambda pc: setattr(app, "worker", SimpleNamespace(is_alive=lambda: True))
        with patch.object(app.bridge, "authorized", return_value=True), \
                patch.object(app.bridge, "forward_present", return_value=True) as forward:
            app.tick()
            app.link_probe_thread.join(2)
            app.tick()
        self.assertTrue(app.online)
        self.assertEqual(app.status.get(), "Ready for questions on the phone.")
        forward.assert_called_once_with()


if __name__ == "__main__":
    unittest.main()
