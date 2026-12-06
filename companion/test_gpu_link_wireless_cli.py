# SPDX-License-Identifier: Apache-2.0
import socket
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import gpu_link_wireless_cli as cli
import opos_gpu_link as app

MODEL_ARGS = ["--model", "Local Model", "--server", "http://127.0.0.1:1/v1/chat/completions"]


class WirelessCliTest(unittest.TestCase):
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
