# SPDX-License-Identifier: Apache-2.0
"""Run the companion worker on phones admitted by the wireless listener."""

import http.client
import queue
import subprocess
import sys
import threading
import time

from gpu_link_network_pin import PairingStoreError
from gpu_link_wireless_advertise import system_advertiser
from gpu_link_wireless_interfaces import InterfacePoll
from gpu_link_wireless_listener import DEFAULT_PORT, Identity, WirelessListener
from gpu_link_wireless_store import WirelessPairings
from gpu_link_worker import AnswerWorker, ServerSource, ToolError

INTERFACE_POLL_SECONDS = 2


class FileProtector:
    """Use the companion's per-user file protection for POSIX pairing records."""

    @staticmethod
    def seal(data):
        return data

    open = seal


def add_arguments(parser):
    parser.add_argument("--wireless", action="store_true", help="serve paired phones over Wi-Fi in the terminal")
    parser.add_argument("--wireless-interface", metavar="NAME", help="Wi-Fi interface to listen on")
    parser.add_argument("--wireless-port", type=int, metavar="PORT", help=f"wireless listener port (default {DEFAULT_PORT})")


def validate_arguments(args, parser):
    if not args.wireless:
        if args.wireless_interface is not None or args.wireless_port is not None:
            parser.error("wireless interface and port require --wireless")
        return
    if not args.wireless_interface:
        parser.error("--wireless requires --wireless-interface")
    if args.wireless_port is None:
        args.wireless_port = DEFAULT_PORT
    if not 1 <= args.wireless_port <= 65535:
        parser.error("--wireless-port must be between 1 and 65535")
    if args.serial or args.reset_pairing or args.discover or args.extra_model or args.models_file is not None:
        parser.error("--wireless serves one model and cannot be combined with USB pairing or discovery options")


def serve_session(session, args, emit):
    def source(job):
        return ServerSource(job, args.server, args.model, backend=args.backend)

    try:
        AnswerWorker(session, source, emit=emit).run(session.stop)
    except (ToolError, http.client.HTTPException, OSError):
        emit("Wireless session ended. Waiting for the phone to reconnect.")
    finally:
        session.retire()
        if session.interrupted:
            emit("Wireless answer paused. Retry on the phone to start again.")


def run(args):
    def emit(message):
        print("GPU Link: " + message, flush=True)

    listener = None
    workers = []
    try:
        interface = InterfacePoll(args.wireless_interface)
        identity = Identity.load_or_create(args.data_dir / "wireless-identity")
        identity.server_context(())
        pairings = WirelessPairings(args.data_dir, FileProtector())
        admitted = queue.SimpleQueue()
        listener = WirelessListener(identity, pairings.phones, args.label, admitted.put,
                                    system_advertiser(), port=args.wireless_port)
        emit("Wireless certificate SHA-256 " + identity.pin)
        emit("Waiting for an eligible address on the selected Wi-Fi interface.")
        next_poll = 0
        binding = announced = None
        while True:
            if time.monotonic() >= next_poll:
                binding = interface()
                next_poll = time.monotonic() + INTERFACE_POLL_SECONDS
            if binding is None:
                listener.poll(None)
                if announced is not None:
                    emit("Waiting for an eligible address on the selected Wi-Fi interface.")
                    announced = None
                time.sleep(INTERFACE_POLL_SECONDS)
                continue
            listener.poll(binding)
            if binding != announced:
                emit(f"Wireless listener ready at {binding.address} (port {args.wireless_port}).")
                announced = binding
            workers = [thread for thread in workers if thread.is_alive()]
            while not admitted.empty():
                session = admitted.get_nowait()
                if not session.stop.is_set():
                    thread = threading.Thread(target=serve_session, args=(session, args, emit), daemon=True)
                    thread.start()
                    workers.append(thread)
    except KeyboardInterrupt:
        return 130
    except (OSError, ValueError, ToolError, PairingStoreError, subprocess.SubprocessError) as error:
        print(f"GPU Link: Wireless listener unavailable ({type(error).__name__}).", file=sys.stderr)
        return 2
    finally:
        if listener is not None:
            listener.close()
        deadline = time.monotonic() + 2
        for thread in workers:
            thread.join(max(0, deadline - time.monotonic()))
