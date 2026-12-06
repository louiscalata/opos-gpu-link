# SPDX-License-Identifier: Apache-2.0
"""Run the companion worker on phones admitted by the wireless listener."""

import http.client
import os
import queue
import re
import select
import subprocess
import sys
import threading
import time

import gpu_link_qr
from gpu_link_network_pin import PairingStoreError
from gpu_link_wireless_advertise import system_advertiser
from gpu_link_wireless_interfaces import InterfacePoll
from gpu_link_wireless_listener import DEFAULT_PORT, Identity, IdentityCreationError, WirelessListener
from gpu_link_wireless_pair import PairingWindow, base64url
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
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--wireless", action="store_true", help="serve paired phones over Wi-Fi in the terminal")
    mode.add_argument("--wireless-pair", action="store_true", help="pair one USB-paired phone over Wi-Fi")
    mode.add_argument("--wireless-forget", metavar="PHONE", help="revoke a wireless phone by certificate fingerprint")
    mode.add_argument("--wireless-list", action="store_true", help="list wireless phone fingerprints")
    parser.add_argument("--wireless-interface", metavar="NAME", help="Wi-Fi interface to listen on")
    parser.add_argument("--wireless-port", type=int, metavar="PORT", help=f"wireless listener port (default {DEFAULT_PORT})")


def validate_arguments(args, parser):
    serving = args.wireless or args.wireless_pair
    managing = args.wireless_forget is not None or args.wireless_list
    if not serving:
        if args.wireless_interface is not None or args.wireless_port is not None:
            parser.error("wireless interface and port require --wireless or --wireless-pair")
        if args.wireless_forget is not None and not re.fullmatch(r"[0-9a-f]{64}", args.wireless_forget):
            parser.error("--wireless-forget requires the full lowercase phone certificate fingerprint")
    else:
        if not args.wireless_interface:
            parser.error("wireless serving and pairing require --wireless-interface")
        if args.wireless_port is None:
            args.wireless_port = DEFAULT_PORT
        if not 1 <= args.wireless_port <= 65535:
            parser.error("--wireless-port must be between 1 and 65535")
    if not serving and not managing:
        return
    if args.reset_pairing or args.discover or args.extra_model or args.models_file is not None:
        parser.error("wireless options cannot be combined with USB reset, discovery or extra models")
    if args.wireless_pair:
        if len(args.serial or ()) != 1:
            parser.error("--wireless-pair needs one --serial for the existing USB pairing")
    elif args.serial:
        parser.error("only --wireless-pair accepts --serial in wireless mode")


def confirm_owner(code, deadline):
    print(f"GPU Link: Does the phone show {code}? [y/N] ", end="", flush=True)
    ready, _, _ = select.select([sys.stdin], [], [], max(0, deadline - time.monotonic()))
    return bool(ready and os.read(sys.stdin.fileno(), 64).strip().lower() == b"y")


def pair_phone(args, pairings, emit, load_usb_key, *, prompt=confirm_owner):
    usb_key = load_usb_key()
    if usb_key is None:
        emit("No saved USB pairing for the selected phone.")
        return 2
    interface = InterfacePoll(args.wireless_interface)
    binding = interface()
    if binding is None:
        emit("The selected Wi-Fi interface has no eligible address.")
        return 2
    identity = Identity.load_or_create(args.data_dir / "wireless-identity")
    identity.server_context(())
    window = PairingWindow(binding.address, args.wireless_port, identity.pin)

    def confirm(code, deadline):
        return prompt(code, deadline) and load_usb_key() == usb_key

    def enrol(sock, leaf, peer_binding, port):
        return window(sock, leaf, peer_binding, port, usb_key=usb_key, label=args.label,
                      store=pairings, confirm=confirm)

    listener = WirelessListener(identity, pairings.phones, args.label, lambda _session: None,
                                system_advertiser(), port=args.wireless_port,
                                enrolment_open=window.open, on_enrolment=enrol, emit=emit)
    replace_existing = pairings.records.replace_existing
    pairings.records.replace_existing = True
    try:
        listener.poll(binding)
        if listener.listener is None:
            return 2
        link = window.link
        print(link, flush=True)
        print(gpu_link_qr.render(str(link).encode("ascii")), flush=True)
        emit(f"Address {link.address}, port {link.port}, challenge {base64url(link.challenge)}, expiry {link.expiry}.")
        emit(f"Certificate fingerprint {base64url(link.fingerprint)} (comparison prefix {identity.pin[:12]} in hex).")
        next_poll = time.monotonic() + INTERFACE_POLL_SECONDS
        while not window.finished.is_set() and time.monotonic() < window.deadline:
            if time.monotonic() >= next_poll:
                if interface() != binding:
                    emit("Wi-Fi address changed. Open a new pairing window.")
                    return 2
                next_poll = time.monotonic() + INTERFACE_POLL_SECONDS
            listener.poll(binding)
            if listener.listener is None:
                time.sleep(max(0, min(next_poll, window.deadline) - time.monotonic()))
    finally:
        window.cancel()
        pairings.records.replace_existing = replace_existing
        listener.close()
    if window.save_error is not None:
        emit(f"Could not save the pairing ({window.save_error}).")
        return 2
    emit("Wireless phone paired." if window.saved else "Wireless pairing window closed without approval.")
    return 0 if window.saved else 2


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


def serve(args, pairings, emit):
    listener = None
    workers = []
    try:
        interface = InterfacePoll(args.wireless_interface)
        identity = Identity.load_or_create(args.data_dir / "wireless-identity")
        identity.server_context(())
        admitted = queue.SimpleQueue()
        listener = WirelessListener(identity, pairings.phones, args.label, admitted.put,
                                    system_advertiser(), port=args.wireless_port, emit=emit)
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
            ready = listener.listener is not None
            if not ready:
                announced = None
            elif binding != announced:
                emit(f"Wireless listener ready at {binding.address} (port {args.wireless_port}).")
                announced = binding
            workers = [thread for thread in workers if thread.is_alive()]
            while not admitted.empty():
                session = admitted.get_nowait()
                if not session.stop.is_set():
                    thread = threading.Thread(target=serve_session, args=(session, args, emit), daemon=True)
                    thread.start()
                    workers.append(thread)
            if not ready:
                time.sleep(max(0, next_poll - time.monotonic()))
    finally:
        if listener is not None:
            listener.close()
        deadline = time.monotonic() + 2
        for thread in workers:
            thread.join(max(0, deadline - time.monotonic()))


def run(args, *, load_usb_key=None):
    def emit(message):
        print("GPU Link: " + message, flush=True)

    major, minor = sys.version_info[:2]
    if (major, minor) < (3, 10):
        print(f"GPU Link: Wireless mode needs Python 3.10 or newer; this is Python {major}.{minor}. "
              "Start it with a newer python3.", file=sys.stderr)
        return 2

    try:
        pairings = WirelessPairings(args.data_dir, FileProtector())
        if args.wireless_forget is not None:
            removed = pairings.forget(args.wireless_forget)
            emit("Wireless phone revoked." if removed else "No wireless pairing for that fingerprint.")
            return 0
        if args.wireless_list:
            for pin in sorted(pairings.phones()):
                print(pin, flush=True)
            return 0
        if args.wireless_pair:
            return pair_phone(args, pairings, emit, load_usb_key)
        return serve(args, pairings, emit)
    except KeyboardInterrupt:
        return 130
    except IdentityCreationError as error:
        print(f"GPU Link: {error}", file=sys.stderr)
        return 2
    except (OSError, ValueError, ToolError, PairingStoreError, subprocess.SubprocessError) as error:
        print(f"GPU Link: Wireless operation failed ({type(error).__name__}).", file=sys.stderr)
        return 2
