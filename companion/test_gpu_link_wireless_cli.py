# SPDX-License-Identifier: Apache-2.0
import errno
import socket
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import gpu_link_wireless_cli as cli
import opos_gpu_link as app
from gpu_link_network_discovery import LocalSubnet
from gpu_link_network_pin import PairingStoreError
from gpu_link_wireless_listener import Binding
from gpu_link_wireless_pair import CODE, CONFIRM_YES

MODEL_ARGS = ["--model", "Local Model", "--server", "http://127.0.0.1:1/v1/chat/completions"]
BINDING = Binding("192.168.1.2", LocalSubnet("192.168.1.0/24", "en0", "wifi"))


class WirelessCliTest(unittest.TestCase):
    def test_wireless_version_check_only_allows_python_310_or_newer(self):
        argv = [*MODEL_ARGS, "--wireless", "--wireless-interface", "en0"]
        with patch.object(cli.sys, "version_info", (3, 9, 6)), patch.object(cli, "serve") as serve, \
                patch("sys.stderr") as stderr:
            self.assertEqual(app.main(argv, data_dir=Path(".")), 2)
            serve.assert_not_called()
        self.assertEqual("".join(call.args[0] for call in stderr.write.call_args_list),
                         "GPU Link: Wireless mode needs Python 3.10 or newer; this is Python 3.9. "
                         "Start it with a newer python3.\n")
        with patch.object(cli.sys, "version_info", (3, 10, 0)), patch.object(cli, "serve", return_value=0) as serve:
            self.assertEqual(app.main(argv, data_dir=Path(".")), 0)
            serve.assert_called_once()

    def test_default_dispatches_to_usb_without_starting_wireless(self):
        self.assertFalse(app.arguments(MODEL_ARGS).wireless)
        with patch.object(app, "resolve_launch_adb", side_effect=app.CompanionError("USB entry")) as adb, \
                patch.object(cli, "run") as wireless:
            self.assertEqual(app.main(MODEL_ARGS, data_dir=Path(".")), 2)
        adb.assert_called_once()
        wireless.assert_not_called()

    def test_opt_in_dispatches_before_usb_setup(self):
        with patch.object(app, "resolve_launch_adb") as adb, patch.object(cli, "run", return_value=0) as wireless:
            self.assertEqual(app.main([*MODEL_ARGS, "--wireless", "--wireless-interface", "en0",
                                       "--wireless-port", "47868"], data_dir=Path(".")), 0)
        adb.assert_not_called()
        args = wireless.call_args.args[0]
        self.assertEqual((args.wireless_interface, args.wireless_port), ("en0", 47868))
        defaults = app.arguments([*MODEL_ARGS, "--wireless", "--wireless-interface", "en0"])
        self.assertEqual(defaults.wireless_port, 47867)

    def test_listener_dispatches_session_to_existing_worker_and_stops(self):
        args = app.arguments([*MODEL_ARGS, "--wireless", "--wireless-interface", "en0"])
        args.data_dir = Path(".")
        session = Mock()
        session.stop.is_set.return_value = False
        session.interrupted = False
        with patch.object(cli, "WirelessListener") as constructor, patch.object(cli, "InterfacePoll"), \
                patch.object(cli, "Identity"), patch.object(cli, "system_advertiser"), \
                patch.object(cli, "AnswerWorker") as worker, patch("builtins.print"):
            listener = constructor.return_value

            def poll(_binding):
                if listener.poll.call_count == 1:
                    constructor.call_args.args[3](session)
                else:
                    raise KeyboardInterrupt

            listener.poll.side_effect = poll
            with patch.object(socket, "socket", side_effect=AssertionError("unexpected socket")):
                self.assertEqual(cli.run(args), 130)
        worker.assert_called_once()
        self.assertIs(worker.call_args.args[0], session)
        worker.return_value.run.assert_called_once_with(session.stop)
        listener.close.assert_called_once()

    def test_serve_retries_binding_on_next_interface_poll(self):
        args = app.arguments([*MODEL_ARGS, "--wireless", "--wireless-interface", "en0"])
        args.data_dir = Path(".")
        listener, admitted = Mock(), Mock()
        listener.getsockname.return_value = (BINDING.address, args.wireless_port)
        listener.bind.side_effect = [OSError(errno.EADDRNOTAVAIL, "gone"), OSError(errno.EADDRINUSE, "busy"), None]
        listener.accept.side_effect = [
            ConnectionAbortedError(), ConnectionResetError(), OSError(errno.EMFILE, "limit"),
            (admitted, (BINDING.address, 0)), TimeoutError(), KeyboardInterrupt(),
        ]
        now = 0
        events = Mock()
        events.interface.return_value = BINDING

        def sleep(seconds):
            nonlocal now
            now += seconds
            events.sleep(seconds)

        with patch.object(cli, "InterfacePoll", return_value=events.interface), patch.object(cli, "Identity"), \
                patch.object(cli, "system_advertiser"), patch.object(socket, "socket", return_value=listener), \
                patch.object(cli.time, "monotonic", side_effect=lambda: now), patch.object(cli.time, "sleep", sleep), \
                patch.object(cli.WirelessListener, "_admit") as admit:
            with self.assertRaises(KeyboardInterrupt):
                cli.serve(args, Mock(), events.emit)

        self.assertEqual(events.interface.call_count, 3)
        self.assertEqual(events.sleep.call_count, 2)
        self.assertEqual(listener.bind.call_count, 3)
        self.assertEqual(listener.accept.call_count, 6)
        admit.assert_called_once_with(listener, BINDING, admitted, BINDING.address)
        messages = [call.args[0] for call in events.emit.call_args_list]
        self.assertIn(f"Wireless bind failed at {BINDING.address} (EADDRNOTAVAIL).", messages)
        self.assertIn(f"Wireless bind failed at {BINDING.address} (EADDRINUSE).", messages)
        self.assertEqual(sum("listener ready" in message for message in messages), 1)
        self.assertIn("listener ready", messages[-1])

    def test_openssl_failure_prints_only_the_last_stderr_line(self):
        argv = [*MODEL_ARGS, "--wireless", "--wireless-interface", "en0"]
        create = cli.Identity.load_or_create
        runner = Mock(side_effect=subprocess.CalledProcessError(
            1, ["openssl"], stderr="earlier diagnostic\ncurve initialization failed\n",
        ))
        with tempfile.TemporaryDirectory() as directory, patch.object(cli, "InterfacePoll"), \
                patch.object(cli.Identity, "load_or_create", side_effect=lambda path: create(path, runner)), \
                patch("sys.stderr") as stderr:
            self.assertEqual(app.main(argv, data_dir=Path(directory)), 2)
        runner.assert_called_once()
        self.assertEqual(runner.call_args.kwargs["stderr"], subprocess.PIPE)
        self.assertEqual("".join(call.args[0] for call in stderr.write.call_args_list),
                         "GPU Link: Could not create the wireless identity: curve initialization failed\n")

    def test_pair_dispatches_with_a_saved_usb_selection_and_never_calls_adb(self):
        with patch.object(app, "resolve_launch_adb") as adb, patch.object(app, "KeyStore") as keys, \
                patch.object(cli, "pair_phone", return_value=0) as pair:
            argv = ["--wireless-pair", "--wireless-interface", "en0", "--serial", "TESTPHONE"]
            self.assertEqual(app.main(argv, data_dir=Path(".")), 0)
        adb.assert_not_called()
        self.assertEqual(keys.call_args.args[1], "TESTPHONE")
        self.assertEqual(pair.call_args.args[3](), keys.return_value.load.return_value)
        keys.return_value.load.assert_called_once_with()

    def test_pair_requires_an_existing_usb_record_before_starting_listener(self):
        args = app.arguments(["--wireless-pair", "--wireless-interface", "en0", "--serial", "TESTPHONE"])
        with patch.object(cli, "WirelessListener") as listener:
            self.assertEqual(cli.pair_phone(args, Mock(), Mock(), Mock(return_value=None)), 2)
        listener.assert_not_called()

    def test_pair_reports_a_store_failure(self):
        args = app.arguments(["--wireless-pair", "--wireless-interface", "en0", "--serial", "TESTPHONE"])
        args.data_dir = Path(".")
        pairings, emit, session = Mock(), Mock(), Mock()
        pairings.save.side_effect = PairingStoreError("private error detail")
        create = cli.PairingWindow

        def window(*args):
            window = create(*args)
            with patch("gpu_link_wireless_pair.read_line", return_value=CONFIRM_YES):
                with self.assertRaises(PairingStoreError):
                    window.enrol(session, b"certificate", Mock(pin="ab" * 32), pairings, lambda *_: True)
            window.finished.set()
            return window

        with patch.object(cli, "InterfacePoll", return_value=Mock(return_value=BINDING)), \
                patch.object(cli.Identity, "load_or_create", return_value=Mock(pin="cd" * 32)), \
                patch.object(cli, "PairingWindow", side_effect=window), patch.object(cli, "WirelessListener"), \
                patch.object(cli, "system_advertiser"), patch("builtins.print"):
            self.assertEqual(cli.pair_phone(args, pairings, emit, Mock(return_value=bytes(32))), 2)
        session.socket.sendall.assert_called_once_with(CODE)
        self.assertEqual(emit.call_args.args, ("Could not save the pairing (PairingStoreError).",))

    def test_pair_rejects_missing_or_ambiguous_usb_selection(self):
        argv = ["--wireless-pair", "--wireless-interface", "en0"]
        with patch("sys.stderr"):
            for serials in ([], ["--serial", "TESTPHONE1", "--serial", "TESTPHONE2"]):
                with self.subTest(serials=serials), self.assertRaises(SystemExit):
                    app.arguments([*argv, *serials])
