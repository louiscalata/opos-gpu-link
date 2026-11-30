# SPDX-License-Identifier: Apache-2.0
"""Tk dialog copy and behavior checks without a display, phone, or model server."""

import http.client
import itertools
import re
import threading
import unittest
from concurrent.futures import Future
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

import opos_gpu_link as link
from tk_test_fakes import FakeTk


class DialogTests(unittest.TestCase):
    FONTS = {"title": "H5 font", "small": "S5 font", "body": "B5 font"}

    def assert_dark_labels(self, labels, secondary=()):
        expected_secondary = set(secondary)
        self.assertEqual([label.options["fg"] for label in labels], [
            link.DIALOG_SECONDARY if index in expected_secondary else link.DIALOG_INK
            for index in range(len(labels))
        ])
        self.assertTrue(all(label.options["bg"] == link.DIALOG_PAPER for label in labels))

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

    def app(self, root, tk, now, args=None, attached=None, *, real_probe=False):
        def dialog_probe(lifetime, probe, completed, **_):
            try:
                result = probe()
            except Exception as error:
                lifetime.error = error
                lifetime.close()
            else:
                completed(result)

        app = SimpleNamespace(
            headless=False, running=True, root=root, tk=tk,
            args=args or SimpleNamespace(), clock=lambda: now[0], dialog_probes=[],
            dialog_probes_lock=threading.Lock(), connect_thread=None, detached_polls=0,
            detached_polls_at_final_check=None,
            link_present=lambda: attached[0] if attached else True,
            _dialog_probe=dialog_probe,
        )
        if real_probe:
            app.dialog_probes_lock = threading.Lock()
            app._dialog_probe = link.Companion._dialog_probe.__get__(app)
        app._wait_connect_dialog = link.Companion._wait_connect_dialog.__get__(app)
        return app

    def check_permission_link_retry(self, action):
        now = [0.0]
        attached = [True]
        tk = FakeTk()

        def wait_window(top):
            now[0] = 1.0
            top.run_after(700)
            attached[0] = False
            action(top, tk)
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        app = self.app(SimpleNamespace(wait_window=wait_window), tk, now, attached=attached)
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"), \
                self.assertRaises(link.RetryLater) as error:
            link.Companion.permission(app)
        self.assertEqual(str(error.exception), link.USB_LINK_UNVERIFIED)

    def test_h5_s5_b5_tokens_and_installed_font_preference(self):
        self.assertEqual((link.TK_H5_PT, link.TK_S5_PT, link.TK_B5_PT), (21, 11, 17))
        self.assertEqual(link.DIALOG_TYPE, {
            "H5": {"size": 21, "weight": "semibold", "leading": 1.15, "tracking": -0.01},
            "S5": {"size": 11, "weight": "normal", "leading": 1.25, "tracking": 0.08, "tnum": True},
            "B5": {"size": 17, "weight": "normal", "leading": 1.35, "tracking": 0.0},
        })
        self.assertEqual((link.DIALOG_PAPER, link.DIALOG_INK, link.DIALOG_SECONDARY,
                          link.DIALOG_STROKE, link.DIALOG_ERROR, link.DIALOG_SUCCESS),
                         ("#000000", "#FFFFFF", "#BFBFBF", "#5C5C5C",
                          "#FF5A52", "#3DDC84"))
        specs = link._dialog_font_specs(
            {"Source Serif 4 Subhead SemiBold", "Source Serif 4 Text", "Inter Medium"},
            "Tk heading", "Tk text")
        self.assertEqual(specs, {"title": ("Source Serif 4 Subhead SemiBold", 21, "normal"),
                                 "small": ("Inter Medium", 11, "normal"),
                                 "body": ("Source Serif 4 Text", 17, "normal")})
        standard_family = link._dialog_font_specs(
            {"Source Serif 4", "Inter"}, "Tk heading", "Tk text")
        self.assertEqual(standard_family["title"], ("Source Serif 4", 21, "bold"))
        self.assertEqual(standard_family["body"], ("Source Serif 4", 17, "normal"))
        semibold_family = link._dialog_font_specs(
            {"Source Serif 4 SemiBold"}, "Tk heading", "Tk text")
        self.assertEqual(semibold_family["title"],
                         ("Source Serif 4 SemiBold", 21, "normal"))
        installed_family = link._dialog_font_specs(
            {"Source Serif 4 Subhead Semibold", "Source Serif 4", "Inter Medium"},
            "Tk heading", "Tk text")
        self.assertEqual(installed_family,
                         {"title": ("Source Serif 4 Subhead Semibold", 21, "normal"),
                          "small": ("Inter Medium", 11, "normal"),
                          "body": ("Source Serif 4", 17, "normal")})
        inter_only = link._dialog_font_specs({"Newsreader", "Inter"}, "Tk heading", "Tk text")
        self.assertEqual(inter_only, {"title": ("Tk heading", 21, "bold"),
                                      "small": ("Inter", 11, "normal"),
                                      "body": ("Tk text", 17, "normal")})
        newsreader_only = link._dialog_font_specs({"Newsreader"}, "Tk heading", "Tk text")
        self.assertEqual(newsreader_only, {"title": ("Tk heading", 21, "bold"),
                                           "small": ("Tk text", 11, "normal"),
                                           "body": ("Tk text", 17, "normal")})
        fallback = link._dialog_font_specs(set(), "Tk heading", "Tk text")
        self.assertEqual(fallback, {"title": ("Tk heading", 21, "bold"),
                                    "small": ("Tk text", 11, "normal"),
                                    "body": ("Tk text", 17, "normal")})

    def test_s5_tracking_matches_android_literal(self):
        java = (Path(__file__).resolve().parents[1] / "android" / "app" / "src" /
                "main" / "java" / "os" / "opos" / "launcher" / "TypeConfig.java")
        source = java.read_text(encoding="utf-8")
        match = re.search(r"\bstatic\s+final\s+float\s+S5_CAPS_TRACKING\s*=\s*"
                          r"([+-]?\d+(?:\.\d+)?)f\s*;", source)
        self.assertIsNotNone(match, "Android S5_CAPS_TRACKING literal is missing")
        self.assertEqual(link.DIALOG_TYPE["S5"]["tracking"], float(match.group(1)))

    def test_identity_lines_only_use_supplied_phone_and_gpu_names(self):
        args = SimpleNamespace(phone_label=" Pixel 9 ",
                               runtime=SimpleNamespace(gpu={"name": "Apple M5 Pro", "backend": "metal"}))
        self.assertEqual(link._permission_identity_lines(args),
                         ["Phone: Pixel 9", "GPU: Apple M5 Pro"])
        self.assertEqual(link._permission_identity_lines(SimpleNamespace()), [])
        generic = SimpleNamespace(phone_label="OPOS phone",
                                  runtime=SimpleNamespace(gpu={"name": "Apple GPU", "backend": "metal"}))
        self.assertEqual(link._permission_identity_lines(generic), [])
        mac = SimpleNamespace(runtime=SimpleNamespace(gpu={"name": "Mac", "backend": "metal"}))
        self.assertEqual(link._permission_identity_lines(mac), [])

        cpu = SimpleNamespace(runtime=SimpleNamespace(gpu={"name": "CPU only", "backend": "cpu"}))
        self.assertEqual(link._permission_identity_lines(cpu), [])

    def test_permission_copy_typography_and_safe_default_after_700_ms(self):
        now = [0.0]
        tk = FakeTk()
        root = SimpleNamespace()

        def wait_window(top):
            self.assertEqual(top.title_text, "Let this phone use your MacBook's GPU?")
            self.assertEqual(top.options["bg"], link.DIALOG_PAPER)
            self.assertEqual([label.options["text"] for label in tk.labels], [
                "Let this phone use your MacBook's GPU?",
                "The phone can use this MacBook's GPU while the cable is plugged in.",
                "This MacBook can see your questions and the answers.",
                "A copy of the model file stays on this MacBook until you remove it.",
                "Unplug to pause. Access ends after 2 minutes unplugged or when you choose Stop GPU Link.",
            ])
            self.assertEqual([label.options["font"] for label in tk.labels],
                             ["H5 font", "B5 font", "B5 font", "B5 font", "S5 font"])
            self.assert_dark_labels(tk.labels, secondary=(4,))
            allow, deny = tk.buttons
            self.assertEqual((allow.options["text"], deny.options["text"]), ("Allow this phone", "Not now"))
            self.assertEqual((allow.options["state"], deny.options["state"]),
                             ("disabled", "normal"))
            self.assertTrue(all(button.options["font"] == "S5 font" for button in tk.buttons))
            self.assert_outlined_buttons(tk.buttons)
            allow.options["command"]()  # Even a direct callback is ignored during debounce.
            self.assertFalse(top.destroyed)
            now[0] = 0.7
            top.run_after(700)
            self.assertEqual((allow.options["state"], deny.options["state"]),
                             ("normal", "normal"))
            self.assertTrue(deny.focused)
            top.bindings["<Return>"](None)
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        root.wait_window = wait_window
        app = self.app(root, tk, now)
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"):
            self.assertFalse(link.Companion.permission(app))

    def test_permission_identity_labels_are_secondary(self):
        tk = FakeTk()
        root = SimpleNamespace()

        def wait_window(top):
            self.assertEqual([label.options["text"] for label in tk.labels[1:3]],
                             ["Phone: Galaxy Z Flip 6", "GPU: Apple M5 Pro"])
            self.assertEqual(len(tk.labels), 7)
            self.assert_dark_labels(tk.labels, secondary=(1, 2, 6))
            self.assert_outlined_buttons(tk.buttons)
            top.bindings["<Escape>"](None)

        root.wait_window = wait_window
        args = SimpleNamespace(phone_label="Galaxy Z Flip 6",
                               runtime=SimpleNamespace(gpu={"name": "Apple M5 Pro",
                                                            "backend": "metal"}))
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"):
            self.assertFalse(link.Companion.permission(self.app(root, tk, [0.0], args=args)))

    def test_connection_permission_retries_before_dialog_when_link_is_unverified(self):
        app = SimpleNamespace(running=True, granted=False, headless=False, link_present=lambda: False)
        on_window = Mock()
        with self.assertRaises(link.RetryLater) as error:
            link.Companion._check_connection_permission(app, on_window)
        self.assertEqual(str(error.exception), link.USB_LINK_UNVERIFIED)
        on_window.assert_not_called()

    def test_permission_retries_when_allow_finds_link_unverified(self):
        self.check_permission_link_retry(lambda top, tk: tk.buttons[0].invoke())

    def test_permission_retries_when_poll_finds_link_unverified(self):
        self.check_permission_link_retry(lambda top, tk: top.run_after(1000))

    def test_allow_supersedes_pending_periodic_attachment_check(self):
        for stale in (False, OSError("USB check failed")):
            with self.subTest(stale=stale):
                now = [0.0]
                tk = FakeTk()
                app = self.app(SimpleNamespace(), tk, now, real_probe=True)
                started, release = threading.Event(), threading.Event()

                def periodic_check():
                    started.set()
                    release.wait(2)
                    if isinstance(stale, OSError):
                        raise stale
                    return stale

                def wait_window(top):
                    now[0] = 1.0
                    top.run_after(700)
                    top.run_after(1000)
                    periodic = app.dialog_probes[0]
                    try:
                        self.assertTrue(started.wait(1))
                        tk.buttons[0].invoke()
                        app.dialog_probes[-1].join(2)
                    finally:
                        release.set()
                        periodic.join(2)
                    top.run_after(100)
                    self.assertFalse(top.destroyed)
                    top.run_after(100)
                    self.assertTrue(top.destroyed)

                app.root.wait_window = wait_window
                checks = iter((periodic_check, lambda: True))
                with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                        patch.object(app, "link_present", side_effect=lambda: next(checks)()):
                    self.assertTrue(link.Companion.permission(app))

    def test_permission_escape_clears_both_timers_after_link_drops(self):
        now = [0.0]
        attached = [True]
        tk = FakeTk()
        root = SimpleNamespace()

        def wait_window(top):
            self.assertEqual(top.pending_after_count(), 2)
            attached[0] = False
            top.bindings["<Escape>"](None)
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"):
            self.assertFalse(link.Companion.permission(self.app(root, tk, now, attached=attached)))

    def test_permission_accepts_allow_after_guard(self):
        for activation in ("click", "return"):
            with self.subTest(activation=activation):
                now = [0.0]
                tk = FakeTk()

                def wait_window(top):
                    now[0] = 0.8
                    top.run_after(700)
                    allow = tk.buttons[0]
                    if activation == "click":
                        allow.invoke()
                    else:
                        allow.focus_set()
                        self.assertEqual(top.bindings["<Return>"](None), "break")
                    self.assertTrue(top.destroyed)
                    self.assertEqual(top.pending_after_count(), 0)

                root = SimpleNamespace(wait_window=wait_window)
                with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                        patch.object(link, "computer_noun", return_value="MacBook"):
                    self.assertTrue(link.Companion.permission(self.app(root, tk, now)))

    def test_pairing_dialog_uses_same_fonts_and_red_timeout(self):
        now = [0.0]
        tk = FakeTk()
        root = SimpleNamespace()

        def wait_window(top):
            self.assertEqual(top.title_text, "Pair this MacBook?")
            self.assertEqual(top.options["bg"], link.DIALOG_PAPER)
            self.assertEqual([label.options["text"] for label in tk.labels],
                             ["Pair this MacBook?",
                              "Compare this code with the phone before you allow.",
                              "Pairing code", "123 456", "60 s left",
                              "If allowed, this MacBook can see your questions and the answers. A model file stays here.",
                              "On the phone, tap Allow this MacBook."])
            self.assertEqual([label.options["font"] for label in tk.labels],
                             ["H5 font", "B5 font", "S5 font", "H5 font", "S5 font", "B5 font", "S5 font"])
            self.assert_dark_labels(tk.labels, secondary=(2, 4, 6))
            self.assertEqual(tk.buttons[0].options["font"], "S5 font")
            self.assertEqual(tk.buttons[0].options["text"], "Not now")
            self.assert_outlined_buttons(tk.buttons)
            self.assertTrue(tk.buttons[0].focused)
            now[0] = 1.1
            top.run_after(1000)
            self.assertEqual(tk.labels[4].options["text"], "59 s left")
            now[0] = 61.0
            top.run_after(1000)
            self.assertEqual(tk.labels[6].options["text"],
                             link.PAIRING_EXPIRED)
            self.assertEqual(tk.labels[6].options["fg"], link.DIALOG_ERROR)
            self.assertEqual(tk.labels[4].options["text"], "Expired")
            self.assertEqual(tk.labels[4].options["fg"], link.DIALOG_ERROR)
            top.run_after(5000)
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        root.wait_window = wait_window
        app = self.app(root, tk, now)
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"), \
                patch.object(link.proto, "code", return_value="123456"), \
                patch.object(link, "authenticated_idle", return_value=False):
            self.assertFalse(link.Companion.wait_for_phone_allow(
                app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0))

    def test_pairing_early_cancel_clears_probe_timer(self):
        now = [0.0]
        tk = FakeTk()
        root = SimpleNamespace()

        def wait_window(top):
            self.assertEqual(top.pending_after_count(), 2)
            top.bindings["<Escape>"](None)
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"), \
                patch.object(link.proto, "code", return_value="123456"), \
                self.assertRaises(link.PairingDismissed):
            link.Companion.wait_for_phone_allow(
                self.app(root, tk, now), SimpleNamespace(label="fixture", key=b"fixture"), 60.0)

    def test_pairing_retries_when_link_cannot_be_verified(self):
        for phone_approved in (False, True):
            with self.subTest(phone_approved=phone_approved):
                attached = [phone_approved]
                tk = FakeTk()

                def signed_idle(pc):
                    attached[0] = False
                    return True

                def wait_window(top):
                    top.run_after(750)
                    self.assertTrue(top.destroyed)
                    self.assertEqual(top.pending_after_count(), 0)

                app = self.app(SimpleNamespace(wait_window=wait_window), tk, [0.0], attached=attached)
                with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                        patch.object(link, "computer_noun", return_value="MacBook"), \
                        patch.object(link.proto, "code", return_value="123456"), \
                        patch.object(link, "authenticated_idle", side_effect=signed_idle) as idle, \
                        self.assertRaises(link.RetryLater) as error:
                    link.Companion.wait_for_phone_allow(app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0)
                self.assertEqual(idle.call_count, int(phone_approved))
                self.assertEqual(str(error.exception), link.USB_LINK_UNVERIFIED)

    def test_usb_drop_during_final_authentication_reports_usb_retry(self):
        for headless, failure in itertools.product(
                (False, True), (OSError("USB dropped"), http.client.BadStatusLine("USB dropped"),
                                http.client.RemoteDisconnected("USB dropped"))):
            with self.subTest(headless=headless, failure=type(failure).__name__):
                attached = [True]
                tk = FakeTk()
                app = self.app(SimpleNamespace(wait_window=lambda top: None), tk, [60.0],
                               attached=attached)
                app.headless = headless
                app.status = SimpleNamespace(set=lambda _: None)

                def authenticate(_pc):
                    attached[0] = False
                    raise failure

                with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                        patch.object(link.proto, "code", return_value="123456"), \
                        patch.object(link, "authenticated_idle", side_effect=authenticate), \
                        self.assertRaises(link.RetryLater) as error:
                    link.Companion.wait_for_phone_allow(
                        app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0)
                self.assertEqual(str(error.exception), link.USB_LINK_UNVERIFIED)
                if not headless:
                    self.assertNotIn("Expired", [label.options["text"] for label in tk.labels])

    def test_pairing_http_error_with_attached_link_remains_retryable(self):
        for headless in (False, True):
            for failure in (http.client.BadStatusLine("bad reply"),
                            http.client.RemoteDisconnected("closed")):
                with self.subTest(headless=headless, failure=type(failure).__name__):
                    tk = FakeTk()
                    app = self.app(SimpleNamespace(wait_window=lambda top: None), tk, [60.0],
                                   attached=[True])
                    app.headless = headless
                    app.status = SimpleNamespace(set=lambda _: None)
                    if not headless:
                        app._dialog_probe = link.Companion._dialog_probe.__get__(app)

                        def wait_window(top):
                            app.dialog_probes[-1].join(1)
                            top.run_after(100)
                            self.assertTrue(top.destroyed)
                            self.assertEqual(top.pending_after_count(), 0)

                        app.root.wait_window = wait_window
                    with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                            patch.object(link.proto, "code", return_value="123456"), \
                            patch.object(link, "authenticated_idle", side_effect=failure), \
                            self.assertRaises(type(failure)):
                        link.Companion.wait_for_phone_allow(
                            app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0)
                    if not headless:
                        self.assertNotIn("Expired", [label.options["text"] for label in tk.labels])

    def test_transient_http_error_before_deadline_keeps_pairing_open(self):
        for headless in (False, True):
            with self.subTest(headless=headless):
                now = [0.0]
                tk = FakeTk()
                app = self.app(SimpleNamespace(), tk, now, attached=[True])
                app.headless = headless
                app.status = SimpleNamespace(set=lambda _: None)
                app.wake = SimpleNamespace(wait=lambda delay: now.__setitem__(0, now[0] + delay),
                                           clear=lambda: None)
                app._dialog_probe = link.Companion._dialog_probe.__get__(app)

                def wait_window(top):
                    top.run_after(750)
                    app.dialog_probes[-1].join(1)
                    top.run_after(100)
                    self.assertFalse(top.destroyed)
                    now[0] = 1.0
                    top.run_after(1000)
                    top.run_after(1000)
                    app.dialog_probes[-1].join(1)
                    top.run_after(100)
                    self.assertTrue(top.destroyed)

                app.root.wait_window = wait_window
                with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                        patch.object(link.proto, "code", return_value="123456"), \
                        patch.object(link, "authenticated_idle", side_effect=[
                            http.client.RemoteDisconnected("temporary"), True]):
                    self.assertTrue(link.Companion.wait_for_phone_allow(
                        app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0))

    def test_persistent_http_error_is_reported_after_deadline(self):
        now = [0.0]
        app = self.app(SimpleNamespace(), FakeTk(), now, attached=[True])
        app.headless = True
        app.status = SimpleNamespace(set=lambda _: None)
        app.wake = SimpleNamespace(wait=lambda delay: now.__setitem__(0, now[0] + delay),
                                   clear=lambda: None)
        with patch.object(link.proto, "code", return_value="123456"), \
                patch.object(link, "authenticated_idle", side_effect=http.client.RemoteDisconnected("offline")) as check:
            with self.assertRaises(http.client.RemoteDisconnected):
                link.Companion.wait_for_phone_allow(app, SimpleNamespace(label="fixture", key=b"fixture"), 2.0)
        self.assertEqual(3, check.call_count)

    def test_unapproved_phone_status_never_counts_as_approval(self):
        now = [0.0]
        app = self.app(SimpleNamespace(), FakeTk(), now, attached=[True])
        app.headless = True
        app.status = SimpleNamespace(set=lambda _: None)
        app.wake = SimpleNamespace(wait=lambda delay: now.__setitem__(0, now[0] + delay),
                                   clear=lambda: None)
        pc = SimpleNamespace(label="fixture", key=b"fixture", hello=lambda: None,
                             status=unittest.mock.Mock(side_effect=[(403, {}), (200, {})]))
        with patch.object(link.proto, "code", return_value="123456"):
            self.assertTrue(link.Companion.wait_for_phone_allow(app, pc, 2.0))
        self.assertEqual(2, pc.status.call_count)

    def test_explicit_pairing_dismissal_after_detach_is_not_retried(self):
        for method in ("button", "escape", "window"):
            with self.subTest(method=method):
                tk = FakeTk()
                app = self.app(SimpleNamespace(), tk, [60.0], attached=[True])

                def wait_window(top):
                    app.detached_polls += 1
                    if method == "button":
                        tk.buttons[0].invoke()
                    elif method == "escape":
                        top.bindings["<Escape>"](None)
                    else:
                        top.protocols["WM_DELETE_WINDOW"]()

                app.root.wait_window = wait_window
                with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                        patch.object(link.proto, "code", return_value="123456"), \
                        patch.object(link, "authenticated_idle", return_value=False):
                    with self.assertRaises(link.PairingDismissed):
                        link.Companion.wait_for_phone_allow(
                            app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0)

    def test_dismissal_while_failing_pairing_probe_runs_stays_dismissed(self):
        tk = FakeTk()
        started, release = threading.Event(), threading.Event()
        attached = [True]
        app = self.app(SimpleNamespace(), tk, [0.0], attached=attached)
        app._dialog_probe = link.Companion._dialog_probe.__get__(app)

        def authenticate(_pc):
            started.set()
            release.wait(2)
            raise http.client.RemoteDisconnected("USB dropped")

        def wait_window(top):
            top.run_after(750)
            self.assertTrue(started.wait(1))
            worker = app.dialog_probes[0]
            try:
                attached[0] = False
                app.detached_polls += 1
                tk.buttons[0].invoke()
                self.assertTrue(top.destroyed)
                self.assertEqual(top.pending_after_count(), 0)
            finally:
                release.set()
                worker.join(2)
            self.assertFalse(worker.is_alive())
            self.assertIsInstance(app.connect_dialog.error, link.PairingDismissed)

        app.root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(link.proto, "code", return_value="123456"), \
                patch.object(link, "authenticated_idle", side_effect=authenticate):
            with self.assertRaises(link.PairingDismissed):
                link.Companion.wait_for_phone_allow(
                    app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0)

    def test_slow_pairing_probe_that_finds_approval_after_expiry_pairs(self):
        now = [0.0]
        tk = FakeTk()
        started, release = threading.Event(), threading.Event()
        app = self.app(SimpleNamespace(), tk, now, real_probe=True)

        def authenticate(_pc):
            started.set()
            release.wait(2)
            return True

        def wait_window(top):
            self.assertIs(app.connect_dialog.top, top)
            now[0] = 58.0
            top.run_after(750)
            self.assertTrue(started.wait(1))
            worker = app.dialog_probes[0]
            try:
                top.run_after(100)
                top.run_after(1000)
                self.assertEqual(tk.labels[4].options["text"], "2 s left")
                now[0] = 60.0
                top.run_after(1000)
                self.assertEqual(tk.labels[4].options["text"], "Time ended")
                self.assertEqual(tk.labels[6].options["text"], "Checking the phone.")
                self.assertEqual(tk.labels[6].options["fg"], link.DIALOG_SECONDARY)
                self.assertIsNone(tk.labels[2].pack_options)
                self.assertIsNone(tk.labels[3].pack_options)
                now[0] = 66.0
                top.run_after(100)
                self.assertFalse(top.destroyed)
                self.assertFalse(top.after_calls.get(5000))
            finally:
                release.set()
                worker.join(2)
            top.run_after(100)
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        app.root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(link.proto, "code", return_value="123456"), \
                patch.object(link, "authenticated_idle", side_effect=authenticate):
            self.assertTrue(link.Companion.wait_for_phone_allow(
                app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0))
        self.assertIsNone(app.connect_dialog)

    def test_pairing_checks_the_phone_once_after_expiry(self):
        for drops_usb in (False, True):
            with self.subTest(drops_usb=drops_usb):
                now = [0.0]
                attached = [True]
                tk = FakeTk()

                def authenticate(_pc):
                    if now[0] < 60:
                        return False
                    attached[0] = not drops_usb
                    return True

                def wait_window(top):
                    now[0] = 59.5
                    top.run_after(750)
                    top.run_after(1000)
                    self.assertEqual(tk.labels[4].options["text"], "1 s left")
                    now[0] = 60.0
                    top.run_after(500)
                    self.assertEqual(tk.labels[4].options["text"], "Time ended")
                    self.assertTrue(top.destroyed)
                    if drops_usb:
                        self.assertEqual(tk.labels[6].options["text"], "Checking the phone.")
                    self.assertEqual(top.pending_after_count(), 0)

                app = self.app(SimpleNamespace(wait_window=wait_window), tk, now, attached=attached)
                with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                        patch.object(link.proto, "code", return_value="123456"), \
                        patch.object(app, "link_present", wraps=app.link_present) as present, \
                        patch.object(link, "authenticated_idle", side_effect=authenticate) as idle:
                    if drops_usb:
                        with self.assertRaises(link.RetryLater) as error:
                            link.Companion.wait_for_phone_allow(
                                app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0)
                        self.assertEqual(str(error.exception), link.USB_LINK_UNVERIFIED)
                    else:
                        self.assertTrue(link.Companion.wait_for_phone_allow(
                            app, SimpleNamespace(label="fixture", key=b"fixture"), 60.0))
                self.assertEqual(idle.call_count, 2)
                self.assertEqual(present.call_count, 3)

    def test_pending_permission_check_ignores_repeat_allow_and_can_be_cancelled(self):
        now = [0.0]
        tk = FakeTk()
        started, release = threading.Event(), threading.Event()
        app = self.app(SimpleNamespace(), tk, now, real_probe=True)

        def attached():
            started.set()
            release.wait(2)
            return True

        def wait_window(top):
            now[0] = 0.7
            top.run_after(700)
            allow, deny = tk.buttons
            allow.invoke()
            self.assertTrue(started.wait(1))
            try:
                self.assertEqual(allow.options["state"], "disabled")
                self.assertEqual(tk.labels[-1].options["text"], "Checking the phone.")
                self.assertEqual(tk.labels[-1].options["fg"], link.DIALOG_SECONDARY)
                allow.options["command"]()
                top.run_after(100)
                deny.invoke()
                self.assertTrue(top.destroyed)
                self.assertEqual(top.pending_after_count(), 0)
            finally:
                release.set()
                for worker in app.dialog_probes:
                    worker.join(2)

        app.root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(app, "link_present", side_effect=attached) as probe:
            self.assertFalse(link.Companion.permission(app))
        probe.assert_called_once_with()

    def test_keyboard_interrupt_propagates_and_future_reports_retry(self):
        result = Future()

        def interrupt():
            raise KeyboardInterrupt

        with self.assertRaises(KeyboardInterrupt):
            link._complete_future(result, interrupt)
        with self.assertRaisesRegex(link.RetryLater, "Connection check interrupted"):
            result.result(timeout=0)

    def test_permission_probe_error_closes_dialog_and_reaches_caller(self):
        now = [0.0]
        tk = FakeTk()
        app = self.app(SimpleNamespace(), tk, now, real_probe=True)

        class JoinedThread(threading.Thread):
            def start(self):
                super().start()
                self.join(2)

        def wait_window(top):
            now[0] = 0.7
            top.run_after(700)
            tk.buttons[0].invoke()
            top.run_after(100)
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        app.root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS), \
                patch.object(app, "link_present", side_effect=OSError("USB check failed")), \
                patch.object(link.threading, "Thread", JoinedThread):
            with self.assertRaisesRegex(OSError, "USB check failed"):
                link.Companion.permission(app)
        self.assertIsNone(app.connect_dialog)

    def test_remove_model_copies_is_styled_and_defaults_to_not_now(self):
        now = [0.0]
        tk = FakeTk()
        root = SimpleNamespace()

        def wait_window(top):
            self.assertEqual(top.title_text, "Remove model copies?")
            self.assertEqual(top.options["bg"], link.DIALOG_PAPER)
            self.assertEqual([label.options["font"] for label in tk.labels],
                             ["H5 font", "B5 font", "S5 font"])
            self.assert_dark_labels(tk.labels, secondary=(2,))
            self.assertEqual([button.options["text"] for button in tk.buttons],
                             ["Remove copies", "Not now"])
            self.assert_outlined_buttons(tk.buttons)
            remove, deny = tk.buttons
            remove.options["command"]()  # The 700 ms guard rejects direct activation.
            self.assertFalse(top.destroyed)
            now[0] = 0.7
            top.run_after(700)
            self.assertTrue(deny.focused)
            top.bindings["<Return>"](None)
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS):
            self.assertFalse(link._confirm_remove_model_copies(
                root, Path("/models"), tk, clock=lambda: now[0]))

    def test_remove_copies_return_uses_focused_button(self):
        now = [0.0]
        tk = FakeTk()
        root = SimpleNamespace()

        def wait_window(top):
            now[0] = 0.8
            top.run_after(700)
            tk.buttons[0].focus_set()
            self.assertEqual(top.bindings["<Return>"](None), "break")
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS):
            self.assertTrue(link._confirm_remove_model_copies(
                root, Path("/models"), tk, clock=lambda: now[0]))

    def test_remove_copies_early_close_clears_timer(self):
        now = [0.0]
        tk = FakeTk()
        root = SimpleNamespace()

        def wait_window(top):
            self.assertEqual(top.pending_after_count(), 1)
            top.protocols["WM_DELETE_WINDOW"]()
            self.assertTrue(top.destroyed)
            self.assertEqual(top.pending_after_count(), 0)

        root.wait_window = wait_window
        with patch.object(link, "_dialog_fonts", return_value=self.FONTS):
            self.assertFalse(link._confirm_remove_model_copies(
                root, Path("/models"), tk, clock=lambda: now[0]))


if __name__ == "__main__":
    unittest.main()
