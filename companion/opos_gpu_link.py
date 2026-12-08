# SPDX-License-Identifier: Apache-2.0
"""Connect this computer's model to an Android phone over USB-C.

This program is deliberately inert until a person starts it on their own computer.
It is not run against a phone by the build or the tests.
"""

from __future__ import annotations

import argparse
import copy
import ctypes
import hashlib
import http.client
import ipaddress
import json
import math
import os
import platform
import queue
import re
import secrets
import shutil
import signal
import socket
import stat
import subprocess
import sys
import threading
import time
from collections.abc import Callable
from concurrent.futures import Future, wait
from pathlib import Path
from typing import TypeVar

import gpu_link_discover
from gpu_link_backend import BACKENDS, LLAMACPP, MLX, add_backend_argument
from gpu_link_backend import MODEL_REPLY_CAP as MODEL_REPLY_CAP
from gpu_link_paths import data_dir as _default_data_dir
from gpu_link_rewrite import RewriteModel, RewriteWorker, rewrite_endpoint
from gpu_link_worker import (
    AnswerWorker,
    GuardRetryBudget,
    LanePC,
    ModelTurnQueue,
    PC,
    RejectedError,
    RetryError,
    ServerSource,
    ToolError,
    endpoint,
    proto,
    server_auth_headers,
    valid_app_control_key,
)

PHONE_PORT = 8767
# Installs the launcher's pairing control key from stdin. adb joins its arguments with
# spaces for the phone's shell, so the quotes stay inside the last argument and the
# phone runs exactly: run-as os.opos.launcher sh -c '...'. The key is never in argv.
APP_CONTROL_SCRIPT = (
    "'umask 077 && mkdir -p files && cat > files/opos-control.tmp"
    " && mv -f files/opos-control.tmp files/opos-control.key'"
)
APP_CONTROL_WARNING = ("Phone app could not get its pairing key; Allow and Forget on the phone "
                       "will not work until it does.")
# A failed key delivery is retried on the same connection: 5 s, 15 s, 60 s, then every 5 min.
APP_CONTROL_RETRY_DELAYS = (5, 15, 60)
APP_CONTROL_RETRY_EVERY = 300
FORBIDDEN_PC_PORTS = {
    1234, 1235, 1236, 8080, 8081, 11434, 11435, 4173, 8765, 8767,
}
SERIAL = re.compile(r"[A-Za-z0-9._:-]{1,128}\Z")
PORT = re.compile(r"[1-9][0-9]{0,4}\Z")
DEFAULT_SERVER = "http://127.0.0.1:1235/v1/chat/completions"
ADB_UNAVAILABLE = "adb is unavailable; install or select Android platform tools"

# Android's H5 + S5 + B5 sizes and optical values. Positive Tk font sizes are
# points; on macOS, 1 pt is roughly 1 px. Tk does not render tracking, so the
# Mac window approximates S5 caps with uppercase text without tracking.
# Tk labels also cannot set tabular figures or a fixed line height.
TK_H5_PT = 21
TK_S5_PT = 11
TK_B5_PT = 17
DIALOG_TYPE = {
    "H5": {"size": TK_H5_PT, "weight": "semibold", "leading": 1.15, "tracking": -0.01},
    "S5": {"size": TK_S5_PT, "weight": "normal", "leading": 1.25, "tracking": 0.08, "tnum": True},
    "B5": {"size": TK_B5_PT, "weight": "normal", "leading": 1.35, "tracking": 0.0},
}
# Match UiPalette's dark theme and the matching values in colors.xml.
DIALOG_PAPER = "#000000"
DIALOG_INK = "#FFFFFF"
DIALOG_SECONDARY = "#BFBFBF"
DIALOG_STROKE = "#5C5C5C"
DIALOG_ERROR = "#FF5A52"
DIALOG_SUCCESS = "#3DDC84"


def _dialog_font_specs(available, heading_fallback, text_fallback):
    """Use installed families, or the platform's Tk heading/default fonts."""
    names = {name.casefold(): name for name in available}

    def pick(candidates, fallback):
        return next((names[name.casefold()] for name in candidates
                     if name.casefold() in names), fallback)

    title = pick(("Source Serif 4 Subhead SemiBold", "Source Serif 4 Subhead",
                  "Source Serif 4 SemiBold", "Source Serif 4",
                  "Source Serif Pro", "Source Serif"), heading_fallback)
    # Tk has no semibold weight. Use the real cut when installed, else bold.
    title_weight = "normal" if "semibold" in title.casefold() else "bold"
    text = pick(("Source Serif 4 Text", "Source Serif 4",
                 "Source Serif Pro", "Source Serif"), text_fallback)
    small = pick(("Inter Medium", "Inter"), text_fallback)
    return {"title": (title, DIALOG_TYPE["H5"]["size"], title_weight),
            "small": (small, DIALOG_TYPE["S5"]["size"], DIALOG_TYPE["S5"]["weight"]),
            "body": (text, DIALOG_TYPE["B5"]["size"], DIALOG_TYPE["B5"]["weight"])}


def _dialog_fonts(root):
    from tkinter import font as tkfont
    specs = _dialog_font_specs(tkfont.families(root),
                               tkfont.nametofont("TkHeadingFont", root=root).actual("family"),
                               tkfont.nametofont("TkDefaultFont", root=root).actual("family"))
    return {role: tkfont.Font(root=root, family=family, size=size, weight=weight)
            for role, (family, size, weight) in specs.items()}


def _dialog_label(tk, parent, text, font, *, color=DIALOG_INK, wraplength=470):
    return tk.Label(parent, text=text, font=font, fg=color, bg=DIALOG_PAPER,
                    justify="left", anchor="w", wraplength=wraplength)


def _dialog_button(tk, parent, text, font, **options):
    return tk.Button(parent, text=text, font=font, fg=DIALOG_INK, bg=DIALOG_PAPER,
                     activeforeground=DIALOG_PAPER, activebackground=DIALOG_INK,
                     disabledforeground=DIALOG_SECONDARY, relief="solid", bd=1,
                     highlightthickness=1, highlightbackground=DIALOG_INK,
                     highlightcolor=DIALOG_INK, **options)


def _build_main_window(tk, root, status, computer_label, fonts, on_retry,
                       on_remove, on_stop):
    """A phone-left, computer-right band above a status row that takes spare space."""
    root.configure(bg=DIALOG_PAPER)
    root.columnconfigure(0, weight=1)
    root.rowconfigure(1, weight=1)
    root.minsize(600, 300)

    band = tk.Frame(root, bg=DIALOG_PAPER)
    band.grid(row=0, column=0, sticky="ew", padx=18, pady=(18, 10))
    band.columnconfigure(0, weight=1, uniform="device")
    band.columnconfigure(2, weight=1, uniform="device")

    def device_panel(column, name):
        panel = tk.Frame(band, bg=DIALOG_PAPER, highlightbackground=DIALOG_STROKE,
                         highlightthickness=1, bd=0)
        panel.grid(row=0, column=column, sticky="nsew")
        panel.columnconfigure(0, weight=1)
        name_label = _dialog_label(tk, panel, name, fonts["title"])
        name_label.grid(row=0, column=0, sticky="ew", padx=12, pady=12)
        panel.bind("<Configure>", lambda event: name_label.configure(
            wraplength=max(100, event.width - 32)))
        return panel

    phone_panel = device_panel(0, "Phone")
    link_state = tk.StringVar(value="USB-C\nWaiting")
    link_label = tk.Label(band, textvariable=link_state, font=fonts["small"],
                          fg=DIALOG_SECONDARY, bg=DIALOG_PAPER, justify="center",
                          anchor="center", width=18)
    link_label.grid(row=0, column=1, sticky="ns", padx=8)
    computer_panel = device_panel(2, computer_label)

    status_frame = tk.Frame(root, bg=DIALOG_PAPER, highlightbackground=DIALOG_STROKE,
                            highlightthickness=1, bd=0)
    status_frame.grid(row=1, column=0, sticky="nsew", padx=18, pady=(0, 10))
    status_frame.columnconfigure(0, weight=1)
    status_frame.rowconfigure(1, weight=1)
    _dialog_label(tk, status_frame, "STATUS", fonts["small"], color=DIALOG_SECONDARY).grid(
        row=0, column=0, sticky="ew", padx=12, pady=(10, 4))
    status_label = tk.Label(status_frame, textvariable=status, font=fonts["body"],
                            fg=DIALOG_INK, bg=DIALOG_PAPER, justify="left", anchor="nw")
    status_label.grid(row=1, column=0, sticky="nsew", padx=12, pady=(0, 12))
    # A held model error gets its own red line, so a normal pause above it keeps its ink.
    error_state = tk.StringVar(value="")
    error_label = tk.Label(status_frame, textvariable=error_state, font=fonts["body"],
                           fg=DIALOG_ERROR, bg=DIALOG_PAPER, justify="left", anchor="nw")

    def wrap(event):
        for label in (status_label, error_label):
            label.configure(wraplength=max(100, event.width - 32))
    status_frame.bind("<Configure>", wrap)

    controls = tk.Frame(root, bg=DIALOG_PAPER)
    controls.grid(row=2, column=0, sticky="ew", padx=18, pady=(0, 18))
    action_buttons = []
    for column, (label, command) in enumerate((
        ("Try again", on_retry),
        ("Remove model copies", on_remove),
        ("Stop GPU Link", on_stop),
    )):
        controls.columnconfigure(column, weight=1)
        button = _dialog_button(tk, controls, label, fonts["small"], command=command)
        button.grid(
            row=0, column=column, sticky="ew", padx=(0 if column == 0 else 4,
                                                   0 if column == 2 else 4))
        action_buttons.append(button)
    return {"phone_panel": phone_panel, "link_label": link_label,
            "link_state": link_state, "computer_panel": computer_panel,
            "status_frame": status_frame, "status_label": status_label,
            "error_state": error_state, "error_label": error_label,
            "action_buttons": action_buttons}


def _status_is_error(message: str) -> bool:
    """Reserve red for a reported failure, not for an unplug or a normal pause."""
    return bool(re.search(
        r"\b(failed|unavailable|rejected|declined|error|refused|unconfirmed)\b"
        r"|\bcould not\b|\bcannot\b|\bnot removed\b|\bstopped; retrying\b",
        message, re.IGNORECASE,
    ))


def _main_window_tone(online: bool, message: str) -> tuple[str, str, str]:
    """Return link words, link ink, and status ink from known runtime state."""
    if message == "Stopping.":
        return "USB-C\nStopping", DIALOG_SECONDARY, DIALOG_INK
    if online:
        return ("USB-C\nConnected", DIALOG_SUCCESS,
                DIALOG_ERROR if _status_is_error(message) else DIALOG_INK)
    if _status_is_error(message):
        return "USB-C\nNeeds attention", DIALOG_ERROR, DIALOG_ERROR
    return "USB-C\nWaiting", DIALOG_SECONDARY, DIALOG_INK


_T = TypeVar("_T")


def _complete_future(result: Future[_T], work: Callable[[], _T]) -> None:
    try:
        value = work()
    except Exception as error:
        result.set_exception(error)
    else:
        result.set_result(value)
    finally:
        if not result.done():
            result.set_exception(RetryLater("Connection check interrupted."))


class _DialogLifetime:
    """Cancel a dialog's pending Tk callbacks before destroying its window.

    ``error`` holds a failure found while the dialog was open; the caller raises it.
    """

    def __init__(self, top):
        self.top = top
        self.pending = set()
        self.closed = False
        self.error: Exception | None = None

    def after(self, delay, callback):
        if self.closed:
            return

        def run():
            self.pending.discard(timer_id)
            if not self.closed:
                callback()

        timer_id = self.top.after(delay, run)
        self.pending.add(timer_id)

    def close(self):
        if self.closed:
            return
        self.closed = True
        for timer_id in tuple(self.pending):
            self.top.after_cancel(timer_id)
        self.pending.clear()
        self.top.destroy()


def _confirm_remove_model_copies(root, models_dir: Path, tk, clock=time.monotonic) -> bool:
    """A styled, guarded confirmation for this companion's marked downloads."""
    top = tk.Toplevel(root)
    top.title("Remove model copies?")
    top.transient(root)
    top.grab_set()
    top.configure(bg=DIALOG_PAPER)
    fonts = _dialog_fonts(root)
    _dialog_label(tk, top, "Remove model copies?", fonts["title"]).pack(
        padx=24, pady=(22, 10), anchor="w")
    _dialog_label(tk, top, f"Remove GPU Link's downloaded model files from {models_dir}?",
                  fonts["body"]).pack(padx=24, pady=(0, 8), anchor="w")
    _dialog_label(tk, top, "A model already running stays loaded.", fonts["small"],
                  color=DIALOG_SECONDARY).pack(
        padx=24, pady=(0, 14), anchor="w")
    choice = {"remove": False}
    unblock = clock() + 0.7
    lifetime = _DialogLifetime(top)

    def finish(remove=False):
        if lifetime.closed or (remove and clock() < unblock):
            return
        choice["remove"] = remove
        lifetime.close()

    remove = _dialog_button(tk, top, "Remove copies", fonts["small"], state="disabled",
                            command=lambda: finish(True))
    deny = _dialog_button(tk, top, "Not now", fonts["small"], state="normal",
                          command=finish)
    remove.pack(side="right", padx=(0, 24), pady=(0, 18))
    deny.pack(side="right", padx=12, pady=(0, 18))
    deny.focus_set()

    def on_return(_event):
        finish(top.focus_get() == remove)
        return "break"

    top.bind("<Escape>", lambda event: finish())
    top.bind("<Return>", on_return)
    top.protocol("WM_DELETE_WINDOW", finish)
    lifetime.after(700, lambda: remove.configure(state="normal"))
    root.wait_window(top)
    return choice["remove"]


def _permission_identity_lines(args):
    """Show only a supplied phone name and an identified, active GPU."""
    lines = []
    phone = getattr(args, "phone_label", None)
    if isinstance(phone, str) and phone.strip() and phone.strip() != "OPOS phone":
        lines.append("Phone: " + phone.strip())
    gpu = getattr(getattr(args, "runtime", None), "gpu", None)
    if isinstance(gpu, dict) and gpu.get("backend") != "cpu":
        name = gpu.get("name")
        if isinstance(name, str) and name.strip() and name.strip() not in {"GPU", "Apple GPU", "Mac"}:
            lines.append("GPU: " + name.strip())
    return lines


MAC_MODEL_ID = "/usr/sbin/sysctl"
MAC_POWER = "/usr/bin/pmset"
_NOUN_CACHE: list[str] = []
_NOUN_LOCK = threading.Lock()


def _quiet_output(argv: list[str]) -> str:
    """One short local query; any failure reads as no answer."""
    try:
        done = subprocess.run(argv, stdin=subprocess.DEVNULL, capture_output=True, text=True,
                              timeout=2, check=False)
    except (OSError, subprocess.SubprocessError, ValueError):
        return ""
    return done.stdout if done.returncode == 0 else ""


def computer_noun(system: str | None = None, model_id: str | None = None,
                  battery: bool | None = None) -> str:
    """Name this computer for people: "MacBook", "Mac" or "PC" (Windows or Linux).

    Apple silicon reports model IDs like "Mac17,9" for laptops and desktops alike, so a
    built-in battery is what marks a MacBook there. This is screen wording only; the wire
    label comes from gpu_link_autosetup.safe_label.
    main() warms the cached default once before any window or worker thread starts.
    """
    if system is None and model_id is None and battery is None:
        with _NOUN_LOCK:
            if not _NOUN_CACHE:
                _NOUN_CACHE.append(_detect_computer_noun(platform.system() or "", None, None))
            return _NOUN_CACHE[0]
    return _detect_computer_noun(system or platform.system() or "", model_id, battery)


def _detect_computer_noun(system: str, model_id: str | None, battery: bool | None) -> str:
    if system != "Darwin":
        noun = "PC"
    else:
        if model_id is None:
            model_id = _quiet_output([MAC_MODEL_ID, "-n", "hw.model"]).strip()
        if model_id.startswith("MacBook"):
            noun = "MacBook"
        else:
            if battery is None:
                battery = "InternalBattery" in _quiet_output([MAC_POWER, "-g", "batt"])
            noun = "MacBook" if battery else "Mac"
    return noun


class CompanionError(Exception):
    """A safe diagnostic that never includes a secret or subprocess output."""


class ForwardOwnershipError(CompanionError):
    """The adb forward could not be verified as a local listener owned by adb."""


class RetryLater(CompanionError):
    """A transport fault that should be retried while the phone is present.

    model_server marks a retry caused by the model server, whose held runtime
    errors then name the cause as the status; other retries keep their own step.
    """

    def __init__(self, message: str = "", *, model_server: bool = False):
        super().__init__(message)
        self.model_server = model_server


class GrantDeclined(CompanionError):
    """The computer's owner did not approve a transient grant."""


class PairingDismissed(GrantDeclined):
    """The computer's owner closed the pairing prompt."""


def valid_usb_serial(serial: str) -> bool:
    """Do not target adb's TCP or emulator transports as the selected phone."""
    return bool(SERIAL.fullmatch(serial)) and not (serial.startswith("emulator-") or
                                                    "._tcp" in serial or
                                                    re.search(r":\d+\Z", serial))


def authorized_devices(adb: str, runner=subprocess.run) -> list[tuple[str, bool]]:
    """List every authorized adb device and whether it has USB transport evidence."""
    try:
        result = runner([adb, "devices", "-l"], stdout=subprocess.PIPE,
                        stderr=subprocess.PIPE, timeout=5, check=False)
    except (OSError, subprocess.TimeoutExpired) as error:
        raise CompanionError(ADB_UNAVAILABLE) from error
    if result.returncode != 0:
        raise CompanionError("adb could not list phones; check Android platform tools")
    found = []
    for line in result.stdout.decode("utf-8", "replace").splitlines():
        fields = line.split()
        if len(fields) >= 2 and fields[1] == "device":
            found.append((fields[0], any(field.startswith("usb:") for field in fields[2:])))
    return found


def select_serial(adb: str, runner=subprocess.run) -> str | None:
    found = authorized_devices(adb, runner)
    if not found:
        return None
    usb_serials = [serial for serial, usb in found if usb and valid_usb_serial(serial)]
    if len(usb_serials) > 1:
        raise CompanionError("More than one authorized USB phone is present; pass --serial")
    if not usb_serials:
        raise CompanionError("No authorized USB phone is present")
    return usb_serials[0]


def _dpapi(data: bytes, encrypt: bool) -> bytes:
    """Protect the Windows user's saved key with DPAPI, without extra packages."""
    if os.name != "nt":
        return data

    class Blob(ctypes.Structure):
        _fields_ = [("size", ctypes.c_ulong), ("data", ctypes.POINTER(ctypes.c_ubyte))]

    source = ctypes.create_string_buffer(data)
    input_blob = Blob(len(data), ctypes.cast(source, ctypes.POINTER(ctypes.c_ubyte)))
    output_blob = Blob()
    crypt = ctypes.windll.crypt32.CryptProtectData if encrypt else ctypes.windll.crypt32.CryptUnprotectData
    crypt.argtypes = [ctypes.POINTER(Blob), ctypes.c_void_p, ctypes.c_void_p,
                      ctypes.c_void_p, ctypes.c_void_p, ctypes.c_ulong, ctypes.POINTER(Blob)]
    crypt.restype = ctypes.c_int
    if not crypt(ctypes.byref(input_blob), None, None, None, None, 1, ctypes.byref(output_blob)):
        raise CompanionError("Windows key protection failed")
    try:
        return ctypes.string_at(output_blob.data, output_blob.size)
    finally:
        free = ctypes.windll.kernel32.LocalFree
        free.argtypes = [ctypes.c_void_p]
        free.restype = ctypes.c_void_p
        free(ctypes.cast(output_blob.data, ctypes.c_void_p))


class KeyStore:
    def __init__(self, directory: Path, serial: str):
        name = hashlib.sha256(serial.encode("utf-8")).hexdigest()[:24] + ".key"
        self.directory = directory
        self.path = directory / name

    def load(self) -> bytes | None:
        try:
            flags = os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_BINARY", 0)
            fd = os.open(self.path, flags)
        except FileNotFoundError:
            return None
        except OSError as error:
            raise CompanionError("Could not open the saved pairing") from error
        with os.fdopen(fd, "rb") as handle:
            info = os.fstat(handle.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_size > 4096:
                raise CompanionError("Saved pairing is not a regular key file")
            if os.name != "nt" and (stat.S_IMODE(info.st_mode) != 0o600 or info.st_uid != os.getuid()):
                raise CompanionError("Saved pairing must be owned by this user with mode 0600")
            stored = handle.read(4097)
        key = _dpapi(stored, False)
        if len(key) != proto.KEY_BYTES:
            raise CompanionError("Saved pairing is invalid; use owner recovery")
        return key

    def save_first_allow(self, key: bytes) -> None:
        if len(key) != proto.KEY_BYTES:
            raise CompanionError("Invalid pairing key")
        self.directory.mkdir(mode=0o700, parents=True, exist_ok=True)
        stored = _dpapi(key, True)
        flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL | getattr(os, "O_BINARY", 0)
        try:
            fd = os.open(self.path, flags, 0o600)
        except FileExistsError as error:
            raise CompanionError("Saved pairing already exists; it was not replaced") from error
        try:
            with os.fdopen(fd, "wb") as handle:
                if os.name != "nt":
                    os.fchmod(handle.fileno(), 0o600)
                handle.write(stored)
                handle.flush()
                os.fsync(handle.fileno())
        except OSError as error:
            self.path.unlink(missing_ok=True)
            raise CompanionError("Could not save approved pairing") from error

    def reset(self) -> bool:
        """Remove only this serial's saved key while its instance lock is held."""
        try:
            info = self.path.lstat()
            if not stat.S_ISREG(info.st_mode):
                raise CompanionError("Saved pairing is not a regular key file")
            if os.name != "nt" and (stat.S_IMODE(info.st_mode) != 0o600 or info.st_uid != os.getuid()):
                raise CompanionError("Saved pairing must be owned by this user with mode 0600")
            self.path.unlink()
            return True
        except FileNotFoundError:
            return False
        except OSError as error:
            raise CompanionError("Could not remove this phone's saved pairing") from error


def parse_enrol_reply(raw: bytes) -> tuple[int, str]:
    if len(raw) > 8192 or b"\r\n\r\n" not in raw:
        raise CompanionError("Phone enrolment reply was incomplete")
    head, body = raw.split(b"\r\n\r\n", 1)
    lines = head.split(b"\r\n")
    match = re.fullmatch(rb"HTTP/1\.[01] ([1-5][0-9]{2}) [\x20-\x7e]*", lines[0])
    if not match:
        raise CompanionError("Phone enrolment reply was invalid")
    lengths = [line.split(b":", 1)[1].strip() for line in lines[1:]
               if line.lower().startswith(b"content-length:")]
    if len(lengths) != 1 or not lengths[0].isdigit() or int(lengths[0]) != len(body):
        raise CompanionError("Phone enrolment reply length was invalid")
    try:
        value = json.loads(body)
    except (ValueError, UnicodeDecodeError) as error:
        raise CompanionError("Phone enrolment reply was invalid") from error
    if not isinstance(value, dict) or set(value) != {"state"} or not isinstance(value["state"], str):
        raise CompanionError("Phone enrolment reply was invalid")
    return int(match.group(1)), value["state"]


def listener_owned_by_adb(port: int, adb: str) -> bool | None:
    """Require a loopback listener owned by the selected adb executable."""
    selected = shutil.which(adb)
    if selected is None:
        return False
    expected = Path(selected).resolve()
    try:
        if sys.platform == "win32":
            script = (
                "$ErrorActionPreference='Stop';"
                f"$p={port};"
                "Get-NetTCPConnection -State Listen -LocalPort $p | ForEach-Object {"
                "$owner=Get-Process -Id $_.OwningProcess;"
                "Write-Output ($_.LocalAddress+'|'+$owner.Path)"
                "}"
            )
            result = subprocess.run(
                ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script],
                capture_output=True, timeout=5, check=False,
            )
            if result.returncode != 0:
                return False
            listeners = [line.split("|", 1) for line in result.stdout.decode(
                "utf-8", "replace").splitlines() if "|" in line]
            return bool(listeners) and all(
                address in ("127.0.0.1", "::1")
                and os.path.normcase(str(Path(path).resolve())) == os.path.normcase(str(expected))
                for address, path in listeners
            )
        result = subprocess.run(
            ["lsof", "-nP", f"-iTCP:{port}", "-sTCP:LISTEN", "-Fpn"],
            capture_output=True, timeout=5, check=False,
        )
        if result.returncode != 0:
            return False
        owners = set()
        pid = None
        for line in result.stdout.decode("utf-8", "replace").splitlines():
            if line.startswith("p") and line[1:].isdigit():
                pid = line[1:]
            elif line.startswith("n") and pid is not None:
                address = line[1:].rsplit(":", 1)[0]
                if address not in ("127.0.0.1", "[::1]"):
                    return False
                owners.add(pid)
        if not owners:
            return False
        for owner in owners:
            binary = subprocess.run(
                ["lsof", "-nP", "-a", "-p", owner, "-d", "txt", "-Fn"],
                capture_output=True, timeout=5, check=False,
            )
            paths = [Path(line[1:]).resolve() for line in binary.stdout.decode(
                "utf-8", "replace").splitlines() if line.startswith("n")]
            if binary.returncode != 0 or expected not in paths:
                return False
        return True
    except subprocess.TimeoutExpired:
        return None
    except (OSError, ValueError):
        return False


class AdbBridge:
    def __init__(self, adb: str, serial: str, runner=subprocess.run,
                 owner_checker=listener_owned_by_adb):
        self.adb, self.serial, self.runner = adb, serial, runner
        self.owner_checker = owner_checker
        self.port: int | None = None
        self.provisional_port: int | None = None

    def call(self, *args: str, input_bytes: bytes | None = None, timeout: int = 5) -> bytes:
        try:
            result = self.runner([self.adb, *args], input=input_bytes, stdout=subprocess.PIPE,
                                 stderr=subprocess.PIPE, timeout=timeout, check=False)
        except (OSError, subprocess.TimeoutExpired) as error:
            raise RetryLater("adb is unavailable or timed out") from error
        if result.returncode != 0:
            raise RetryLater("adb command failed; check device authorization and phone tools")
        return result.stdout

    def authorized(self) -> bool:
        output = self.call("devices", "-l").decode("utf-8", "replace")
        return any(fields[0] == self.serial and fields[1] == "device"
                   and any(field.startswith("usb:") for field in fields[2:])
                   for line in output.splitlines()
                   if len(fields := line.split()) >= 3)

    def _listed(self, port: int) -> bool:
        output = self.call("forward", "--list").decode("utf-8", "replace")
        expected = [self.serial, f"tcp:{port}", f"tcp:{PHONE_PORT}"]
        return any(line.split() == expected for line in output.splitlines())

    def create_forward(self) -> int:
        self.remove_own_forward()
        if self.port is not None or self.provisional_port is not None:
            raise RetryLater("Waiting to clean up the previous adb forward")
        for _ in range(8):
            output = self.call("-s", self.serial, "forward", "tcp:0", f"tcp:{PHONE_PORT}")
            value = output.decode("ascii", "replace").strip()
            if not PORT.fullmatch(value) or int(value) > 65535:
                raise CompanionError("adb did not report a usable forward port")
            port = int(value)
            self.provisional_port = port
            try:
                if not self._listed(port):
                    raise CompanionError("adb forward could not be verified")
                if port in FORBIDDEN_PC_PORTS:
                    self.remove_own_forward()
                    if self.provisional_port is not None:
                        raise RetryLater("Waiting to clean up a reserved local port")
                    continue
                if not self.owner_checker(port, self.adb):
                    raise ForwardOwnershipError(
                        "Could not verify that the selected adb executable owns the forward "
                        "and listens only on this computer. "
                        "Check for lsof on Mac or Linux, or PowerShell on Windows. "
                        "Restart GPU Link or use --adb with the running server's adb executable."
                    )
                self.port, self.provisional_port = port, None
                return port
            except CompanionError:
                self.remove_own_forward()
                raise
        raise CompanionError("adb chose only reserved local ports")

    def forward_present(self) -> bool | None:
        port = self.port
        if port is None:
            return False
        try:
            return self._listed(port) and self.owner_checker(port, self.adb)
        except RetryLater:
            return None

    def remove_own_forward(self) -> None:
        for name in ("port", "provisional_port"):
            port = getattr(self, name)
            if port is None:
                continue
            try:
                if self._listed(port):
                    self.call("-s", self.serial, "forward", "--remove", f"tcp:{port}")
                setattr(self, name, None)
            except CompanionError:
                # Keep ownership recorded and retry when adb becomes available.
                pass

    def launch_models(self) -> None:
        self.call("-s", self.serial, "shell", "am", "start", "-n",
                  "os.opos.launcher/.MainActivity", timeout=8)

    def push_app_control(self, key: str) -> None:
        """Give the launcher its pairing control key; the key travels only on stdin."""
        if not valid_app_control_key(key):
            raise CompanionError("invalid phone app pairing key")
        self.call("-s", self.serial, "shell", "-T", "run-as", "os.opos.launcher",
                  "sh", "-c", APP_CONTROL_SCRIPT,
                  input_bytes=(key + "\n").encode("ascii"), timeout=8)

    def enrol(self, pc: PC) -> tuple[int, str]:
        # The key travels only as stdin to the phone's own loopback nc command.
        raw = self.call("-s", self.serial, "shell", "-T", "nc", "127.0.0.1",
                        str(PHONE_PORT), input_bytes=pc.enrol_request(), timeout=8)
        return parse_enrol_reply(raw)


def authenticated_idle(pc: PC) -> bool:
    """A signed status reply proves saved trust; a pending key never does."""
    pc.hello()
    try:
        status, _ = pc.status(state="idle")
    except RejectedError:
        pc.hello()
        try:
            status, _ = pc.status(state="idle")
        except RejectedError:
            return False
    return status == 200


def model_server_listening(url: str) -> bool:
    """Check local TCP availability while an already checked worker is running."""
    host, port, _ = endpoint(url)
    try:
        with socket.create_connection((host, port), timeout=0.5):
            return True
    except OSError:
        return False


def loopback_host(host: str) -> bool:
    """True only for a loopback literal (endpoint() maps localhost to 127.0.0.1)."""
    try:
        return ipaddress.ip_address(host).is_loopback
    except ValueError:
        return False


def _model_server_get(url: str, paths, timeout: float, limit: int):
    """GET each path in turn on one model-server connection; yields (status, body).

    The connection keeps the configured scheme, and the bearer key never goes over
    plain HTTP to a host that is not loopback. Stops at the first failed request.
    """
    try:
        host, port, parsed = endpoint(url)
    except ToolError:
        return
    if parsed.scheme == "https":
        connection = http.client.HTTPSConnection(host, port, timeout=timeout)
        headers = server_auth_headers()
    else:
        connection = http.client.HTTPConnection(host, port, timeout=timeout)
        headers = server_auth_headers() if loopback_host(host) else {}
    try:
        for path in paths:
            try:
                connection.request("GET", path, headers=headers)
                response = connection.getresponse()
                body = response.read(limit + 1)  # one byte past the cap shows an oversize reply
            except (OSError, http.client.HTTPException, ValueError):
                return
            yield response.status, body
    finally:
        connection.close()


def model_server_answers(url: str, timeout: float = 1.5, *, backend=LLAMACPP) -> bool:
    """True when the model server replies to a small HTTP request in time.

    A stopped or hung server still accepts TCP connections, so listening alone does not
    prove it can stream again. /health is llama.cpp's and answers 200 when ready; only a
    2xx counts. A 2xx alone does not say which server answered; see
    model_server_identified() for that.
    """
    return backend.answers(lambda paths, limit: _model_server_get(url, paths, timeout, limit))


def models_path(path: str) -> str:
    """The OpenAI-style models route beside the configured chat route's path."""
    suffix = "/chat/completions"
    return (path[:-len(suffix)] if path.endswith(suffix) else "/v1") + "/models"


def model_server_identified(url: str, model: str, timeout: float = 1.5, notes=None, *, backend=LLAMACPP) -> bool:
    """Check the expected model before clearing a stale server failure."""
    try:
        _, _, parsed = endpoint(url)
    except ToolError:
        return False
    return backend.identifies(lambda paths, limit: _model_server_get(url, paths, timeout, limit),
                              models_path(parsed.path), model, notes)


def model_server_preflight(url: str, model: str, cancelled=lambda: False,
                           first_event_timeout: float = 90,
                           completion_timeout: float = 10,
                           retry_on_timeout: bool = False, *, backend=LLAMACPP) -> bool | None:
    """Require an exact-model choice finish and SSE DONE from the chat route."""
    host, port, parsed = endpoint(url)
    connection_type = (http.client.HTTPSConnection if parsed.scheme == "https"
                       else http.client.HTTPConnection)
    connection = connection_type(host, port, timeout=2)
    target = parsed.path + ("?" + parsed.query if parsed.query else "")
    request = {
        "model": model,
        "messages": [{"role": "user", "content": "Reply OK."}],
        "stream": True,
        "stream_options": {"include_usage": True},
        "max_tokens": 1,
    }
    effort = os.environ.get("OPOS_GPU_LINK_REASONING_EFFORT", "none").strip()
    if effort and effort != "default":
        request["reasoning_effort"] = effort
    payload = json.dumps(backend.chat_payload(request)).encode()
    watchdog_stop = threading.Event()
    timed_out = threading.Event()
    watchdog = None
    deadline = None
    try:
        connection.connect()  # The two-second limit applies only to TCP connect.
        if cancelled():
            return False
        connection.sock.settimeout(first_event_timeout)
        wire = connection.sock  # HTTPResponse may take ownership and clear connection.sock.
        connection.request("POST", target, payload, {
            "Content-Type": "application/json", "Accept": "text/event-stream",
            "Accept-Encoding": "identity", **server_auth_headers(),
        })
        deadline = [time.monotonic() + first_event_timeout]

        def watch_wait():
            while not watchdog_stop.wait(0.1):
                if cancelled() or time.monotonic() >= deadline[0]:
                    if not cancelled():
                        timed_out.set()
                    try:
                        wire.shutdown(socket.SHUT_RDWR)
                    except (OSError, AttributeError):
                        pass
                    wire.close()
                    connection.close()
                    return

        watchdog = threading.Thread(target=watch_wait, name="opos-preflight-timeout", daemon=True)
        watchdog.start()
        with connection.getresponse() as response:
            if response.status != 200 or response.getheader("Content-Encoding") not in (None, "identity"):
                return False
            if response.getheader("Content-Type", "").split(";", 1)[0].strip() != "text/event-stream":
                return False
            total = 0
            saw_finish = False
            first_event = True
            while time.monotonic() < deadline[0] and total <= 65536 and not cancelled():
                line = response.readline(4097)
                total += len(line)
                if not line:
                    return None if retry_on_timeout and timed_out.is_set() and not cancelled() else False
                if len(line) > 4096 or total > 65536:
                    return False
                if not line.startswith(b"data:"):
                    continue
                event = line[5:].strip()
                if event == b"[DONE]":
                    return saw_finish and not cancelled()
                value = json.loads(event)
                if not isinstance(value, dict):
                    return False
                if first_event:
                    first_event = False
                    deadline[0] = time.monotonic() + completion_timeout
                    wire.settimeout(completion_timeout)
                if "model" in value and value["model"] != model:
                    return False
                if "choices" not in value:
                    if not isinstance(value.get("usage"), dict):
                        return False
                    continue  # A usage-only event cannot prove a finish.
                choices = value["choices"]
                if value.get("model") != model or not isinstance(choices, list):
                    return False
                if not choices:
                    continue
                choice = choices[0]
                if (not isinstance(choice, dict) or type(choice.get("index")) is not int
                        or choice["index"] != 0):
                    return False
                delta = choice.get("delta")
                if not isinstance(delta, dict):
                    return False
                content = delta.get("content")
                if content is not None and not isinstance(content, str):
                    return False
                finish = choice.get("finish_reason")
                if finish is not None and not isinstance(finish, str):
                    return False
                if finish in ("stop", "length"):
                    saw_finish = True
                elif finish is not None:
                    return False
            return None if retry_on_timeout and not cancelled() and (
                timed_out.is_set() or time.monotonic() >= deadline[0]) else False
    except (OSError, ValueError, http.client.HTTPException, TypeError, AttributeError):
        return None if retry_on_timeout and not cancelled() and (
            timed_out.is_set() or deadline is not None and time.monotonic() >= deadline[0]) else False
    finally:
        watchdog_stop.set()
        connection.close()
        if watchdog is not None:
            watchdog.join(1)


class LazyServerSource:
    """Keep a lane warm and responsive while its first SSE preflight loads a model."""

    def __init__(self, job, url, model, checked, checked_lock, retry_budget=None,
                 *, scheduler=None, phone=None, **backend_options):
        self.backend_options = backend_options
        self.job, self.url, self.model = job, url, model
        self.checked, self.checked_lock = checked, checked_lock
        self.retry_budget = retry_budget
        self.scheduler, self.phone = scheduler, phone
        self.stop = threading.Event()
        self.lock = threading.Lock()
        self.source = None
        self.error = False
        self.thread = threading.Thread(target=self._prepare, name="opos-extra-model-preflight", daemon=True)
        self.thread.start()

    @property
    def error_code(self):
        with self.lock:
            return getattr(self.source, "error_code", "server")

    @property
    def warming(self):
        with self.lock:
            return self.source is None and not self.error and not self.stop.is_set()

    def _prepare(self):
        with self.checked_lock:
            ready = self.model in self.checked
        # A scheduled probe holds the shared generation ticket.
        probe_options = ({"first_event_timeout": 5, "completion_timeout": 5}
                         if self.scheduler is not None else {})
        timeouts = 0
        while not ready and not self.stop.is_set():
            ticket = self.scheduler.acquire(self.phone, self.stop) if self.scheduler is not None else None
            if self.scheduler is not None and ticket is None:
                return
            try:
                try:
                    result = model_server_preflight(self.url, self.model, cancelled=self.stop.is_set,
                                                    retry_on_timeout=True,
                                                    **probe_options, **self.backend_options)
                finally:
                    if ticket is not None:
                        self.scheduler.release(ticket)
            except (OSError, ValueError, TypeError, ToolError):
                result = False
            if result is None:
                timeouts += 1
                if self.scheduler is None or timeouts < 3:
                    self.stop.wait(1)
                    continue
            ready = result
            break
        if ready and not self.stop.is_set():
            with self.checked_lock:
                self.checked.add(self.model)
        if self.stop.is_set():
            return
        if not ready:
            with self.lock:
                self.error = True
            return
        try:
            if self.scheduler is not None:
                source = ServerSource(self.job, self.url, self.model, self.retry_budget,
                                      scheduler=self.scheduler, phone=self.phone, **self.backend_options)
            else:
                source = (ServerSource(self.job, self.url, self.model, self.retry_budget, **self.backend_options)
                          if self.retry_budget is not None else
                          ServerSource(self.job, self.url, self.model, **self.backend_options))
        except (OSError, ValueError, TypeError, ToolError):
            with self.lock:
                self.error = True
            return
        with self.lock:
            if self.stop.is_set():
                source.close()
            else:
                self.source = source

    def snapshot(self):
        with self.lock:
            source, error = self.source, self.error
        if source is not None:
            snapshot = source.snapshot()
            if snapshot[-1]:  # the stream failed: do not trust the earlier "model is ready" check
                with self.checked_lock:
                    self.checked.discard(self.model)
            return snapshot
        return self.job["partial"].encode(), False, "stop", None, error

    def close(self):
        self.stop.set()
        with self.lock:
            source = self.source
        if source is not None:
            source.close()
        self.thread.join(4)


class FailedSource:
    """Fail only a lane whose signed offer no longer matches its advertised model."""

    error_code = "model"

    def __init__(self, job):
        self.partial = job["partial"].encode()

    def snapshot(self):
        return self.partial, False, "stop", None, True

    def close(self):
        pass


class AdvertisementRefused(ToolError):
    pass


def advertise_runtime_models(pc, models, runtime=None):
    """Send one signed model snapshot and return its accepted revision."""
    revision = -1
    payload_models = [dict(model) for model in models]
    if runtime is not None:
        with runtime.state_lock:
            for model in payload_models:
                lane = runtime.lane(model["id"])
                if lane is not None:
                    model.update(label=lane["label"], maker=lane["maker"])
            revision = runtime.revision
    advertisement = proto.dumps({"models": payload_models})
    proto.parse_advertise(advertisement)
    try:
        status, value = pc.send("POST", "/v1/advertise", advertisement)
    except RejectedError:
        if not authenticated_idle(pc):
            raise ToolError("saved key not accepted") from None
        try:
            status, value = pc.send("POST", "/v1/advertise", advertisement)
        except RejectedError:
            status, value = 400, {"error": "request"}
    enabled = status == 200 and value.get("accepted") == len(payload_models)
    if not enabled and not (status == 400 and value.get("error") == "request"):
        if status in (403, 404, 405, 422) or (status == 400 and value.get("error") != "state"):
            raise AdvertisementRefused("extra model advertisement refused")
        raise ToolError("extra model advertisement refused")
    return enabled, revision


class RuntimeSource:
    """Observe one terminal owned-lane attempt without changing signed work."""

    def __init__(self, factory, runtime, lane_id, job, ready=lambda: True):
        self.factory, self.runtime, self.lane_id, self.job = factory, runtime, lane_id, job
        self.source, self.ready = None, ready
        self.closed = self.recorded = self.defer_resolution = False
        self.terminal_crash = False
        self.crash_version = runtime.crashes.get(lane_id, 0)
        self.code = None

    @property
    def warming(self):
        return self.source is None or getattr(self.source, "warming", False)

    @property
    def error_code(self):
        return self.code or getattr(self.source, "error_code", "server")

    @property
    def drain_garbled(self):
        return getattr(self.source, "error_code", None) == "garbled"

    def snapshot(self):
        if self.closed:
            return self.job["partial"].encode(), False, "stop", None, False
        if self.runtime.stopping.is_set():
            data = self.source.snapshot()[0] if self.source is not None else self.job["partial"].encode()
            return data, False, "stop", None, False
        self.runtime.resolve_start_failure(self.lane_id)
        if self.source is None:
            if self.lane_id in self.runtime.pending:
                return self.job["partial"].encode(), False, "stop", None, False
            plan = self.runtime.fallback_plan
            lane_status = plan.status(self.lane_id) if plan is not None else None
            if lane_status == "swapping":
                return self.job["partial"].encode(), False, "stop", None, False
            if lane_status == "down":
                if not self.recorded:
                    self.recorded = True
                    status = self.runtime.record_failure(self.lane_id, self.job, "model_start")
                    if status == "fallback_failed":
                        self.code = "fallback_failed"
                    elif status in {"swapping", "start_deferred", "restarting"}:
                        return self.job["partial"].encode(), False, "stop", None, False
                return self.job["partial"].encode(), True, "stop", None, True
            if plan is not None and plan.refuses(self.lane_id, self.job["question"]):
                self.code = "model_start" if lane_status == "server_failed" else "fallback_failed"
                return self.job["partial"].encode(), True, "stop", None, True
            if not self.ready():
                return self.job["partial"].encode(), False, "stop", None, False
            try:
                self.source = self.factory()
            except (OSError, ValueError, TypeError, ToolError):
                self.source = FailedSource(self.job)
                self.source.error_code = "model_start"
            self.crash_version = self.runtime.crashes.get(self.lane_id, 0)
        snapshot = self.source.snapshot()
        if self.recorded and self.defer_resolution and self.lane_id in self.runtime.pending:
            return snapshot[0], False, snapshot[2], snapshot[3], False
        if self.recorded and self.runtime.fallback_plan is not None:
            status = self.runtime.fallback_plan.status(self.lane_id, self.job["question"])
            if status == "fallback_failed":
                self.code = "fallback_failed"
            elif status == "server_failed":
                self.code = "model_start"
        crashed = self.runtime.crashes.get(self.lane_id, 0) != self.crash_version
        if self.runtime.model_backend is MLX and self.source is not None:
            crashed = crashed or any(server.alias == self.lane_id and server.process.poll() is not None
                                     for server in tuple(self.runtime.servers))
            if (crashed and (not snapshot[1] or snapshot[-1])
                    and (not snapshot[-1] or getattr(self.source, "error_code", "server") == "server")):
                self.terminal_crash = True
                if self.code is None:
                    self.code = "server"
        if crashed and not snapshot[1] and not snapshot[-1]:
            snapshot = (*snapshot[:4], True)
        if snapshot[-1] and not self.recorded and not self.closed:
            self.recorded = True
            code = getattr(self.source, "error_code", "server")
            reason = ("crash" if crashed else "garbled" if code == "garbled" else
                      "model_start" if code == "model_start" else
                      "model_start" if isinstance(self.source, LazyServerSource) and self.source.source is None
                      else "stream_error")
            status = self.runtime.record_failure(self.lane_id, self.job, reason)
            if status in {"start_deferred", "restarting"}:
                self.defer_resolution = True
                return snapshot[0], False, snapshot[2], snapshot[3], False
            if status == "fallback_failed":
                self.code = "fallback_failed"
            elif status == "server_failed":
                self.code = "model_start"
        return snapshot

    def close(self):
        self.closed = True
        if self.source is not None:
            self.source.close()


def runtime_server_ready(runtime, lane_id, url, *, allow_terminal=True, **options):
    if runtime is not None:
        runtime.resolve_start_failure(lane_id)
        if lane_id in runtime.pending:
            return False
        plan = runtime.fallback_plan
        status = plan.status(lane_id) if plan is not None else None
        if status == "swapping":
            return False
        if status in {"down", "fallback_failed", "server_failed"}:
            return allow_terminal
    return model_server_answers(url, **options)


WORKER_STOP_BUDGET = 6.0   # one shared deadline for the worker and every lane, not 6 s each
LANE_JOIN_BUDGET = 5.0
WINDOW_STOP_JOIN_BUDGET = 30.0  # includes USB forward checks and removal after worker stop


def join_within(threads, budget, skip=None, clock=time.monotonic):
    """Join several threads against a single shared deadline."""
    deadline = clock() + budget
    for thread in threads:
        if thread is None or thread is skip or not thread.is_alive():
            continue
        thread.join(max(0.0, deadline - clock()))


USB_LINK_UNVERIFIED = "Could not verify the USB link. Retrying. Reconnect the phone if unplugged."
PAIRING_EXPIRED = "Error: Pairing expired. Replug to try again."
USB_LINK_LOST = "USB link lost. Reconnecting."
WAITING_FOR_PHONE = "Waiting for the phone on USB."
MODEL_SERVER_UNAVAILABLE = "Error: Model server unavailable. Start it; GPU Link will retry."
PHONE_PAUSED = "Phone paused. Replug or allow USB access to resume."
RECOVERED_STATUSES = frozenset({"restarted", "fallback"})  # the runtime's own recovery proof


class ConsoleStatus:
    """Print companion-owned status lines to the terminal.

    set() prints a new current status and skips a repeat of it; note() always
    prints its line and leaves the current status (and its dedup) unchanged.
    """

    def __init__(self):
        self.last = None

    def set(self, message: str) -> None:
        if message != self.last:
            print("GPU Link: " + message, flush=True)
            self.last = message

    def note(self, message: str) -> None:
        """Print a separate line and keep the current status as it is."""
        print("GPU Link: " + message, flush=True)


def presenter_error(error: Exception) -> str:
    """Keep expected setup failures to one actionable status line."""
    if isinstance(error, OSError):
        return "Error: Pairing folder is unavailable. Check file access on this computer, then retry."
    message = str(error).strip()
    if not message:
        return "Error: GPU Link stopped. Restart it, then retry."
    if message.startswith("Error:"):
        return message
    if isinstance(error, ForwardOwnershipError):
        return f"Error: {message}"
    if "already running for this phone" in message:
        return "Error: GPU Link is already running for this phone. Stop the other copy, then retry."
    if "More than one authorized USB phone" in message:
        return "Error: More than one USB phone is ready. Unplug the extra phone, then retry."
    if "No authorized USB phone is present" in message:
        return "Error: No USB phone is ready. Connect and allow the phone by USB, then retry."
    if "adb is unavailable" in message or "adb not found" in message:
        return "Error: USB tools are missing. Install Android platform tools, then retry."
    if "adb" in message or "forward" in message:
        return "Error: USB link failed. Check the cable and USB approval, then retry."
    if "directory" in message or "key file" in message:
        return "Error: Pairing folder is unavailable. Check its permissions, then retry."
    if "pairing" in message.lower() or "key" in message.lower():
        return "Error: Pairing could not continue. Check the phone, then retry."
    if message.startswith("Phone enrolment reply"):
        return "Error: Phone did not reply. Check the cable and phone, then retry."
    return "Error: GPU Link stopped. Check setup, then retry."


class InstanceGuard:
    """Hold a per-user, per-phone lock until the companion exits."""

    def __init__(self, directory: Path, serial: str):
        self.fd = None
        directory.mkdir(mode=0o700, parents=True, exist_ok=True)
        if directory.is_symlink() or not directory.is_dir():
            raise CompanionError("Pairing directory must be a local directory")
        name = hashlib.sha256(serial.encode()).hexdigest()[:24] + ".lock"
        flags = os.O_RDWR | os.O_CREAT | getattr(os, "O_NOFOLLOW", 0)
        try:
            fd = os.open(directory / name, flags, 0o600)
            if os.name == "nt":
                import msvcrt
                if os.fstat(fd).st_size == 0:
                    os.write(fd, b"0")
                os.lseek(fd, 0, os.SEEK_SET)
                msvcrt.locking(fd, msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                os.fchmod(fd, 0o600)
                fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
            self.fd = fd
        except (OSError, ValueError) as error:
            if "fd" in locals():
                os.close(fd)
            raise CompanionError("GPU Link is already running for this phone, or its lock is unavailable") from error

    def close(self) -> None:
        if self.fd is not None:
            os.close(self.fd)
            self.fd = None


def runtime_event_line(event: dict) -> str | None:
    """The status line for a model-server event, naming the model when the runtime gave one."""
    model = event.get("model")
    if not (isinstance(model, str) and proto.valid_model_label(model)):
        model = None
    if event.get("backend") == "mlx" and event.get("status") in {"restart_pending", "restart_failed"}:
        action = "stopped. Restarting it." if event["status"] == "restart_pending" else "restart attempt failed."
        return f"Error: Model server for {model} {action}" if model else f"Error: Model server {action}"
    if event.get("status") == "fallback_failed" and event.get("reason") == "file":
        return "Error: The replacement model file is missing or could not be verified."
    if event.get("status") == "fallback_failed" and event.get("reason") == "catalog":
        return "Error: The replacement model is not in the model catalog."
    if event.get("status") == "fallback_failed" and event.get("reason") == "downloads_disabled":
        return "Error: The replacement model is missing, and downloads are disabled."
    if event.get("status") == "fallback_failed" and event.get("reason") == "download":
        return "Error: Could not download the replacement model."
    if event.get("status") == "fallback_failed" and event.get("reason") == "thread":
        return "Error: Could not start replacement setup. Restart GPU Link."
    if event.get("status") == "fallback_failed" and event.get("reason") == "thread_ready":
        return "This answer stopped. Original model remains available."
    if event.get("status") == "fallback_failed" and event.get("reason") == "thread_wait":
        return "Replacement setup did not start. Waiting for model server restart."
    if event.get("status") == "supervisor_error" and event.get("reason") == "restore":
        return "Error: The original model server could not be put back under supervision."
    if event.get("status") == "supervisor_error" and event.get("reason") == "quarantine":
        return "Error: Replacement setup failed. Restart GPU Link."
    named = {
        "restart_pending": "Model server for {} stopped. Restarting it.",
        "restart_failed": "Model server restart attempt for {} failed.",
        "restarted": "Model server for {} restarted.",
        "fallback": "A replacement for {} is ready after recovery.",
        "gave_up": "Error: Model server for {} could not be restarted. Check its log, then retry.",
        "fallback_failed": "Error: The replacement for {} did not start. Check its log.",
    }
    if model is not None and event.get("status") in named:
        return named[event["status"]].format(model)
    return {
        "restart_pending": "Model server stopped. Restarting it.",
        "restart_failed": "Model server restart attempt failed.",
        "restarted": "Model server restarted.",
        "fallback": "A model is ready after recovery.",
        "gave_up": "Error: Model server could not be restarted. Check its log, then retry.",
        "port_busy": "Error: Model port is busy. Free it, then restart GPU Link.",
        "ownership_refused": "Error: Model server changed. Check the running server.",
        "cleanup_failed": "Error: Model server did not stop. Check the running server.",
        "fallback_failed": "Error: The replacement model did not start. Check its log.",
        "supervisor_error": "Error: Model server check failed. Check its log.",
    }.get(event.get("status"))


class Companion:
    def __init__(self, args, root=None, tk=None, headless=False, status=None, window=True):
        self.args, self.root, self.tk, self.headless = args, root, tk, headless
        self.owns_window = window
        self.bridge = AdbBridge(args.adb, args.serial)
        self.keys = KeyStore(args.key_dir, args.serial)
        self.clock = time.monotonic
        self.events = queue.SimpleQueue()
        self.wake = threading.Event()
        # The window's last held model-server error as (lane, line); see _show_held_runtime_errors.
        # Set before the window exists: its first refresh reads it.
        self.window_held_error: tuple[str | None, str] | None = None
        # Each extra lane's newest error with no later recovery, kept when the lead's clears.
        self.window_extra_errors: dict[str, str] = {}
        # Arrival order of the cached errors above (see _next_error_seq).
        self.window_error_seq = 0
        self.window_held_seq = 0
        self.window_extra_seqs: dict[str, int] = {}
        if headless:
            self.status = status if status is not None else ConsoleStatus()
            self.status.set(WAITING_FOR_PHONE)
        else:
            self.status = status if status is not None else tk.StringVar(value=WAITING_FOR_PHONE)
            if window:
                self.main_window = _build_main_window(
                    tk, root, self.status, computer_noun(), _dialog_fonts(root),
                    self.retry, self.remove_model_copies, self.stop,
                )
                root.protocol("WM_DELETE_WINDOW", self.stop)
        self.running = True
        self.online = False
        if not headless:
            self.status.trace_add("write", lambda *_: self._refresh_main_window())
            self._refresh_main_window()
        # Starting a headless process is a grant for this run. --always-allow
        # retains that grant across an extended unplug, without a computer dialog.
        self.granted = bool(headless or args.always_allow)
        self.detached_at: float | None = None
        self.blocked_until_detach = False
        self.worker: threading.Thread | None = None
        self.worker_stop: threading.Event | None = None
        self.lane_workers: tuple[threading.Thread, ...] = ()
        self.next_try = 0.0
        self.pending_key: bytes | None = None
        self.cleanup_ok = True
        self.session_pc: PC | None = None
        self.session_launch_failed = False
        self.app_control_failed = False
        self.app_control_session = 0
        self.app_control_attempts = 0
        self.app_control_next = 0.0
        self.app_control_thread: threading.Thread | None = None
        self.app_control_done: threading.Event | None = None
        self.app_control_result: tuple[int, bool] | None = None
        self.session_endpoint: str | None = None
        self.preflight_thread: threading.Thread | None = None
        self.preflight_done: threading.Event | None = None
        self.preflight_cancel: threading.Event | None = None
        self.preflight_result = False
        # The expected server answered after a failed check (probed off Tk's thread).
        self.preflight_answered = False
        # (error sequence, queued error events) when the identity check started.
        self.preflight_identity_mark = None
        self.preflight_identity_notes: list[str] = []
        self.identity_note_shown = None
        self.retry_delay = 3
        self.extra_checked: set[str] = set()
        self.extra_checked_lock = threading.Lock()
        self.link_probe_thread: threading.Thread | None = None
        self.link_probe_done: threading.Event | None = None
        self.link_probe_result = None
        self.presence_probe_failed = False
        self.forward_probe_failed = False
        self.connect_thread: threading.Thread | None = None
        self.connect_result: Future | None = None
        self.next_connect_probe = 0.0
        self.connect_dialog: _DialogLifetime | None = None
        self.dialog_probes: list[threading.Thread] = []
        self.dialog_probes_lock = threading.Lock()
        self.detached_polls = 0
        self.detached_polls_at_final_check: int | None = None
        self.window_stop_thread: threading.Thread | None = None
        self.window_stop_done: threading.Event | None = None
        self.window_stop_rendered = False
        self.window_stop_timed_out = False

    def _wait_connect_dialog(self, lifetime: _DialogLifetime) -> None:
        self.connect_dialog = lifetime

        def refresh():
            if self.running:
                self._poll_connect_liveness()
                lifetime.after(100, refresh)

        if self.connect_thread is not None:
            lifetime.after(100, refresh)
        try:
            self.root.wait_window(lifetime.top)
        finally:
            self.connect_dialog = None
        if lifetime.error is not None:
            raise lifetime.error

    def _dialog_probe(self, lifetime: _DialogLifetime, probe: Callable[[], _T],
                      completed: Callable[[_T], None], *,
                      current: Callable[[], bool] = lambda: True) -> None:
        result = Future()
        worker = threading.Thread(target=_complete_future, args=(result, probe),
                                  name="opos-dialog-probe", daemon=True)
        with self.dialog_probes_lock:
            self.dialog_probes[:] = [thread for thread in self.dialog_probes if thread.is_alive()]
            worker.start()
            self.dialog_probes.append(worker)

        def poll():
            if not current():
                return
            if result.done():
                try:
                    value = result.result()
                except Exception as error:
                    lifetime.error = error
                    lifetime.close()
                else:
                    completed(value)
            else:
                lifetime.after(100, poll)

        lifetime.after(100, poll)

    def permission(self) -> bool:
        if self.headless:
            return False  # A headless transient grant cannot silently renew.
        noun = computer_noun()
        top = self.tk.Toplevel(self.root)
        top.title(f"Let this phone use your {noun}'s GPU?")
        top.transient(self.root)
        top.grab_set()
        top.configure(bg=DIALOG_PAPER)
        fonts = _dialog_fonts(self.root)
        _dialog_label(self.tk, top, f"Let this phone use your {noun}'s GPU?", fonts["title"]).pack(
            padx=24, pady=(22, 10), anchor="w")
        for line in _permission_identity_lines(self.args):
            _dialog_label(self.tk, top, line, fonts["small"], color=DIALOG_SECONDARY).pack(
                padx=24, pady=(0, 3), anchor="w")
        for index, line in enumerate((
                f"The phone can use this {noun}'s GPU while the cable is plugged in.",
                f"This {noun} can see your questions and the answers.",
                f"A copy of the model file stays on this {noun} until you remove it.",
        )):
            _dialog_label(self.tk, top, line, fonts["body"]).pack(
                padx=24, pady=(10 if index == 0 else 0, 6), anchor="w")
        note = _dialog_label(
            self.tk, top,
            "Unplug to pause. Access ends after 2 minutes unplugged or when you choose Stop GPU Link.",
            fonts["small"], color=DIALOG_SECONDARY)
        note.pack(padx=24, pady=(8, 14), anchor="w")
        choice = {"allowed": False, "checking": False}
        unblock = self.clock() + 0.7
        lifetime = _DialogLifetime(top)

        def link_lost():
            lifetime.error = RetryLater(USB_LINK_UNVERIFIED)
            lifetime.close()

        def checked(attached):
            if not attached:
                link_lost()
                return
            choice["allowed"] = True
            lifetime.close()

        def finish(allowed=False):
            if lifetime.closed or (allowed and (self.clock() < unblock or choice["checking"])):
                return
            if allowed:
                choice["checking"] = True
                allow.configure(state="disabled")
                note.configure(text="Checking the phone.")
                self._dialog_probe(lifetime, self.link_present, checked)
            else:
                lifetime.close()

        def attachment_checked(attached):
            if not attached:
                link_lost()
            else:
                lifetime.after(1000, still_attached)

        def still_attached():
            if not choice["checking"]:
                self._dialog_probe(lifetime, self.link_present, attachment_checked,
                                   current=lambda: not choice["checking"])

        allow = _dialog_button(self.tk, top, "Allow this phone", fonts["small"], state="disabled",
                               command=lambda: finish(True))
        deny = _dialog_button(self.tk, top, "Not now", fonts["small"], state="normal",
                              command=finish)
        allow.pack(side="right", padx=(0, 24), pady=(0, 18))
        deny.pack(side="right", padx=12, pady=(0, 18))
        deny.focus_set()

        def on_return(_event):
            finish(top.focus_get() == allow)
            return "break"

        top.bind("<Escape>", lambda event: finish())
        top.bind("<Return>", on_return)
        top.protocol("WM_DELETE_WINDOW", finish)
        lifetime.after(700, lambda: allow.configure(state="normal"))
        lifetime.after(1000, still_attached)
        self._wait_connect_dialog(lifetime)
        return choice["allowed"]

    def wait_for_phone_allow(self, pc: PC, deadline: float) -> bool:
        """Wait until the phone approves; one check after the deadline settles a late approval."""
        code = proto.code(pc.label, pc.key)

        def check_phone(final: bool, active: Callable[[], bool]) -> bool:
            if not active():
                return False
            present = self.link_present()
            if not active():
                return False
            if not present:
                raise RetryLater(USB_LINK_UNVERIFIED)
            try:
                approved = authenticated_idle(pc)
            except (OSError, ToolError, CompanionError, http.client.HTTPException) as error:
                if not active():
                    return False
                if not self.link_present():
                    raise RetryLater(USB_LINK_UNVERIFIED) from None
                if final and isinstance(error, http.client.HTTPException):
                    raise
                return False
            if not active():
                return False
            if (approved or final) and not self.link_present():
                raise RetryLater(USB_LINK_UNVERIFIED)
            return approved

        if self.headless:
            self.status.set(f"Compare code {code[:3]} {code[3:]} on the phone. Tap Allow there.")
            while self.running:
                final = self.clock() >= deadline
                if check_phone(final, lambda: self.running):
                    return self.running
                if final or not self.running:
                    break
                self.wake.wait(min(1, max(0, deadline - self.clock())))
                self.wake.clear()
            return False
        top = self.tk.Toplevel(self.root)
        noun = computer_noun()
        top.title(f"Pair this {noun}?")
        top.transient(self.root)
        top.grab_set()
        top.configure(bg=DIALOG_PAPER)
        fonts = _dialog_fonts(self.root)
        _dialog_label(self.tk, top, f"Pair this {noun}?", fonts["title"]).pack(
            padx=24, pady=(22, 8), anchor="w")
        _dialog_label(self.tk, top, "Compare this code with the phone before you allow.",
                      fonts["body"]).pack(padx=24, pady=(0, 12), anchor="w")
        code_caption = _dialog_label(self.tk, top, "Pairing code", fonts["small"],
                                     color=DIALOG_SECONDARY)
        code_caption.pack(padx=24, pady=(0, 4), anchor="w")
        code_label = _dialog_label(self.tk, top, f"{code[:3]} {code[3:]}", fonts["title"])
        code_label.pack(padx=24, pady=(0, 6), anchor="w")
        countdown = _dialog_label(self.tk, top, "", fonts["small"],
                                  color=DIALOG_SECONDARY)
        countdown.pack(padx=24, pady=(0, 12), anchor="w")
        _dialog_label(self.tk, top,
                      f"If allowed, this {noun} can see your questions and the answers. A model file stays here.",
                      fonts["body"]).pack(padx=24, pady=(0, 8), anchor="w")
        note = _dialog_label(self.tk, top, f"On the phone, tap Allow this {noun}.",
                             fonts["small"], color=DIALOG_SECONDARY)
        note.pack(padx=24, pady=(0, 14), anchor="w")
        accepted = False
        expired = False
        final_started = False
        probe_active = False
        lifetime = _DialogLifetime(top)

        def dismiss():
            lifetime.error = PairingDismissed("Error: Pairing was not allowed. Replug to try again.")
            lifetime.close()

        def show_expired():
            note.configure(text=PAIRING_EXPIRED, fg=DIALOG_ERROR)
            countdown.configure(text="Expired", fg=DIALOG_ERROR)
            lifetime.after(5000, lifetime.close)

        def update_countdown():
            nonlocal expired
            remaining = deadline - self.clock()
            if remaining <= 0:
                expired = True
                code_caption.pack_forget()
                code_label.pack_forget()
                note.configure(text="Checking the phone.", fg=DIALOG_SECONDARY)
                countdown.configure(text="Time ended", fg=DIALOG_SECONDARY)
                if not probe_active:
                    probe()
            else:
                countdown.configure(text=f"{math.ceil(remaining)} s left")
                lifetime.after(min(1000, math.ceil(remaining * 1000)), update_countdown)

        def phone_checked(phone_approved, final):
            nonlocal accepted, probe_active
            probe_active = False
            if phone_approved:
                self.detached_polls_at_final_check = None
                accepted = self.running
                lifetime.close()
            elif expired and final:
                show_expired()
            elif expired:
                probe()
            else:
                lifetime.after(1000, probe)

        def probe():
            nonlocal final_started, probe_active
            if probe_active or (expired and final_started):
                return
            final = expired
            if final:
                final_started = True
                self.detached_polls_at_final_check = self.detached_polls
            probe_active = True
            self._dialog_probe(lifetime,
                               lambda: check_phone(final, lambda: self.running and not lifetime.closed),
                               lambda result: phone_checked(result, final))

        deny = _dialog_button(self.tk, top, "Not now", fonts["small"], command=dismiss)
        deny.pack(padx=24, pady=(0, 18), anchor="e")
        deny.focus_set()
        top.bind("<Escape>", lambda event: dismiss())
        top.bind("<Return>", lambda event: dismiss())
        top.protocol("WM_DELETE_WINDOW", dismiss)
        update_countdown()
        lifetime.after(750, probe)
        self._wait_connect_dialog(lifetime)
        if not accepted and self.detached_polls_at_final_check not in (None, self.detached_polls):
            raise RetryLater(USB_LINK_UNVERIFIED)
        return accepted

    def link_present(self) -> bool:
        try:
            return self.bridge.authorized() and self.bridge.forward_present()
        except CompanionError:
            return False

    def ensure_permission(self) -> None:
        self._expire_grant()
        if self.granted:
            return
        if self.headless:
            raise GrantDeclined(f"Error: {computer_noun()} access expired. Restart GPU Link to allow access again.")
        self.granted = self.permission()
        if not self.granted:
            raise GrantDeclined(f"Error: {computer_noun()} access was declined. Replug to try again.")

    def _ready_words(self, line: str) -> str:
        """A restarted or replaced lead server never repeated the GPU check; say so."""
        runtime = getattr(self.args, "runtime", None)
        recovered = getattr(runtime, "lead_recovered", None)
        if callable(recovered) and recovered():
            return line + " GPU not rechecked after recovery."
        return line

    def _note(self, line: str) -> None:
        """Print a line without replacing the current status (e.g. a USB recovery step)."""
        note = getattr(self.status, "note", None)
        if callable(note):
            note(line)
        else:  # the window's status shows only the current step; the terminal gets the extra one
            name = getattr(getattr(self, "args", None), "phone_name", None)
            print("GPU Link: " + (f"{name}: " if name else "") + line, flush=True)

    def _set_status(self, line: str) -> None:
        """Set the status; a closed or broken stdout must not stop the recovery that follows."""
        try:
            self.status.set(line)
        except (OSError, ValueError):
            pass

    def _lead_check_lane(self, lane) -> bool:
        """True when an event's lane is the one the model check probes (the lead lane)."""
        lanes = getattr(getattr(self.args, "runtime", None), "lanes", None)
        if lane is None or not lanes:
            return True  # an event without a lane names the model server as a whole
        return lane == lanes[0].get("id")

    def _window_error_line(self) -> str:
        """The held model error the window shows on its own line beside "Phone paused"."""
        held = self.window_held_error
        if held is None or self._status_text() != PHONE_PAUSED:
            return ""
        return held[1]

    def _show_held_runtime_errors(self, replace_status: bool = True, status: str | None = None,
                                  mark=None) -> None:
        """Show model-server errors the runtime holds because no session is listening.

        Until the model check passes no session subscribes, so a watchdog that gave
        up on a server that stays down would otherwise never be reported.

        status is the companion's own status line for this step, if any. With
        replace_status True a held error that applies to the lead model check names
        the cause and is set instead of status (set once, so the window does not
        flash status first); other held lines print as separate lines. With
        replace_status False status stays the step to follow (an unplugged phone, a
        USB step) and every held line prints separately.

        The window's status shows one message at a time (the current step), so a
        separate line reaches only the terminal. The window keeps the last error with
        its lane: while the phone is away it shows on its own error line below "Phone
        paused" (the pause keeps its normal ink), and an error for the lead lane names
        the cause at the next lead model check. It is kept until a session starts or
        the lead server replies after a failed check (see _drop_stale_lead_errors); an
        open port or a reply from some other server does not clear it. Each extra lane's
        newest error is also kept on its own, so clearing the lead's error shows the next
        one instead of dropping it, until that lane recovers ("restarted" or "fallback").
        A recovery is taken from the queue only when it follows an error for its extra
        lane (cached or taken in this pass); other non-error lines wait for the next
        session. The terminal already printed each line, so nothing prints twice.

        Each cached error keeps its arrival sequence (see _next_error_seq), so a passed
        identity check clears only errors that arrived before it started; mark is that
        check's start mark (see _identity_mark), if one is running or finishing.
        """
        take = getattr(getattr(self.args, "runtime", None), "take_held_through_last", None)
        window = not callable(getattr(self.status, "note", None))
        errored = set(self.window_extra_errors)

        def wanted(event):  # called in queue order, so a recovery sees the errors before it
            lane = event.get("lane")
            if (runtime_event_line(event) or "").startswith("Error:"):
                errored.add(lane)
                return True
            if (event.get("status") in RECOVERED_STATUSES and lane in errored
                    and not self._lead_check_lane(lane)):
                errored.discard(lane)  # a later recovery needs a later error of its own
                return True
            return False

        if mark is None:
            mark = getattr(self, "preflight_identity_mark", None)
        held = []
        for event in take(wanted) if callable(take) else ():
            line = runtime_event_line(event)
            if line:
                seq = self._next_error_seq(event, mark) if line.startswith("Error:") else None
                held.append((event.get("lane"), line, event.get("status"), seq))
        cause = None  # (index in held or None for the cached error, line)
        if replace_status:
            cause = next(((index, line) for index, (lane, line, _, _) in reversed(list(enumerate(held)))
                          if line.startswith("Error:") and self._lead_check_lane(lane)), None)
        if window:
            extras = self.window_extra_errors
            seqs = self.window_extra_seqs
            for lane, line, event_status, seq in held:
                if not line.startswith("Error:"):
                    if event_status in RECOVERED_STATUSES and not self._lead_check_lane(lane):
                        self._drop_extra_error(lane)
                    continue
                if not self._lead_check_lane(lane):
                    extras.pop(lane, None)  # newest last, one line per failed extra lane
                    extras[lane] = line
                    seqs[lane] = seq
                if (self._lead_check_lane(lane) or self.window_held_error is None
                        or not self._lead_check_lane(self.window_held_error[0])):
                    self.window_held_error = (lane, line)  # a lead error outranks a later extra-lane one
                    self.window_held_seq = seq
            if replace_status and cause is None and self.window_held_error is not None \
                    and self._lead_check_lane(self.window_held_error[0]):
                cause = (None, self.window_held_error[1])
        if status is not None and not replace_status:
            self._set_status(status)
        for index, (_, line, _, _) in enumerate(held):
            if cause is not None and cause[0] == index:
                continue
            try:
                self._note(line)
            except (OSError, ValueError):
                pass  # diagnostic only (e.g. a closed or broken stdout); recovery must still run
        if cause is not None:
            self._set_status(cause[1])
        elif status is not None and replace_status:
            self._set_status(status)

    def _drop_stale_lead_errors(self, mark=None) -> None:
        """The expected lead server answered after a failed check: its held errors no longer apply.

        "Expected" means model_server_identified() passed (llama.cpp's health body and the
        configured model listed), not just any 2xx on the port.

        Queued errors are read first (the terminal still prints each once) so a stale
        "Model server ... stopped." cannot name the cause of this fresh failure. An
        extra lane's error stays: the lead server answering says nothing about it.

        mark is the identity check's start mark (see _identity_mark): a lead error that
        arrived after the check started stays, since the answer may predate it.
        """
        self._show_held_runtime_errors(replace_status=False, mark=mark)
        held = self.window_held_error
        if held is not None and self._lead_check_lane(held[0]) and (
                mark is None or self.window_held_seq <= mark[0]):
            self._show_next_extra_error()

    def _show_next_extra_error(self) -> None:
        extras = self.window_extra_errors
        if extras:
            lane, line = next(reversed(extras.items()))
            self.window_held_error = (lane, line)
            self.window_held_seq = self.window_extra_seqs.get(lane, 0)
        else:
            self.window_held_error = None

    def _drop_extra_error(self, lane) -> None:
        """An extra lane recovered: forget its error, and show the next one if it was shown."""
        self.window_extra_errors.pop(lane, None)
        self.window_extra_seqs.pop(lane, None)
        held = self.window_held_error
        if held is not None and held[0] == lane:
            self._show_next_extra_error()

    def _clear_window_errors(self) -> None:
        self.window_held_error = None
        self.window_extra_errors.clear()
        self.window_extra_seqs.clear()

    def _next_error_seq(self, event, mark) -> int:
        """The arrival sequence for an error taken from the runtime queue (Tk's thread).

        An error already queued when the identity check started (it is in mark's
        snapshot) counts as arriving before it; any other gets the next number. An
        error Tk takes in the instant the check thread builds its mark gets a later
        number, which only keeps that error longer.
        """
        if mark is not None:
            queued = mark[1]
            if event in queued:
                queued.remove(event)
                return mark[0]
        self.window_error_seq = getattr(self, "window_error_seq", 0) + 1
        return self.window_error_seq

    def _queued_runtime_events(self) -> list:
        """A copy of the runtime's held events, safe from any thread.

        The runtime changes its queue under event_lock (and Tk's thread takes from it),
        so the copy is made under that lock when there is one; without it a concurrent
        change can make the copy raise RuntimeError, so it is retried.
        """
        runtime = getattr(self.args, "runtime", None)
        lock = getattr(runtime, "event_lock", None)
        for _ in range(5):
            try:
                if lock is not None:
                    with lock:
                        return list(getattr(runtime, "held_events", None) or ())
                return list(getattr(runtime, "held_events", None) or ())
            except RuntimeError:
                continue
        return []

    def _identity_mark(self):
        """(error sequence, queued error events) as the identity check starts."""
        queued = [event for event in self._queued_runtime_events()
                  if (runtime_event_line(event) or "").startswith("Error:")]
        return getattr(self, "window_error_seq", 0), queued

    def _stale_errors_to_check(self) -> bool:
        """True when a failed model check could still clear a held lead error.

        That is a cached lead-lane error or an error still queued in the runtime. With
        neither there is nothing a server answer would clear, so the check skips the
        extra health probe.
        """
        held = self.window_held_error
        if held is not None and self._lead_check_lane(held[0]):
            return True
        return any((runtime_event_line(event) or "").startswith("Error:")
                   for event in self._queued_runtime_events())

    def _forget_extra_checks(self) -> None:
        """Drop the "model already verified" cache: LM Studio may have unloaded a model, or the
        phone restarted, since the last session."""
        checked = getattr(self, "extra_checked", None)
        if checked is not None:
            with getattr(self, "extra_checked_lock", threading.Lock()):
                checked.clear()

    def _stop_worker(self) -> None:
        self.generation = getattr(self, "generation", 0) + 1
        if self.worker_stop is not None:
            self.worker_stop.set()
        lanes = tuple(getattr(self, "lane_workers", ()))
        # One shared deadline: the old sequential joins could stall a replug for 6 s x (1 + lanes).
        join_within([self.worker, *lanes], WORKER_STOP_BUDGET, skip=threading.current_thread())
        if self.worker is not None and not self.worker.is_alive() and not any(
                lane.is_alive() for lane in lanes):
            self.worker = None
            self.worker_stop = None
            self.lane_workers = ()
            self._forget_extra_checks()

    def _workers_alive(self) -> bool:
        lanes = tuple(getattr(self, "lane_workers", ()))
        return (self.worker is not None and self.worker.is_alive() and
                all(lane.is_alive() for lane in lanes))

    def _start_worker(self, pc: PC) -> None:
        if not self.running:
            return
        self.generation = getattr(self, "generation", 0) + 1
        generation = self.generation
        self.lane_workers = ()  # never inherit a previous session's (dead) lane threads
        self._forget_extra_checks()
        stop = threading.Event()
        if not hasattr(self, "guard_budgets"):
            self.guard_budgets = {}
        main_budget = self.guard_budgets.setdefault("main", GuardRetryBudget())
        runtime = getattr(self.args, "runtime", None)
        scheduler = getattr(self.args, "scheduler", None)
        phone_name = getattr(self.args, "phone_name", None)
        backend_options = self._backend_options()

        def server_source(job, url, model, budget):
            if scheduler is not None:
                return ServerSource(job, url, model, budget,
                                    scheduler=scheduler, phone=self.args.serial, **backend_options)
            return ServerSource(job, url, model, budget, **backend_options)

        def lazy_source(job, url, model, budget):
            if scheduler is not None:
                return LazyServerSource(job, url, model, self.extra_checked,
                                        self.extra_checked_lock, budget,
                                        scheduler=scheduler, phone=self.args.serial, **backend_options)
            return LazyServerSource(job, url, model, self.extra_checked,
                                    self.extra_checked_lock, budget, **backend_options)
        # Resolve the served model label for every status, including startup,
        # reconnects, a lead-only show, and a later fallback swap.
        def lead_label():
            lane = runtime.lane(self.args.model) if runtime is not None else None
            if lane is None:
                return None
            from gpu_link_autosetup import served_model_label
            return served_model_label(lane.get("lead_label"), lane.get("label"))
        pc.lead_label_source = lead_label
        def source(job):
            if runtime is not None and runtime.lane(self.args.model) is not None:
                def build():
                    lane = runtime.lane(self.args.model)
                    return server_source(job, lane["url"], lane["id"], main_budget)
                return RuntimeSource(build, runtime, self.args.model, job)
            return server_source(job, self.args.server, self.args.model, main_budget)

        def main_ready():
            """Allow a held answer to resume or handle a terminal lane."""
            lane = runtime.lane(self.args.model) if runtime is not None else None
            return runtime_server_ready(runtime, self.args.model,
                                        lane["url"] if lane is not None else self.args.server, **backend_options)
        extra_models = getattr(self.args, "extra_models", [])

        def emit(message):
            if message == "Status ready":
                line = self._ready_words("Ready for questions on the phone.")
            elif message == "Status busy":
                line = "Answer in progress."
            elif message == "Status warming":
                line = "Loading the model."
            elif message == "Status unavailable":
                line = "Error: Model server unavailable. Retrying."
            elif message.startswith("Work received"):
                match = re.search(r"partial (\d+) bytes", message)
                line = "Answer resumed." if match and int(match.group(1)) else "Answer started."
                if phone_name:
                    line = line[:-1] + f" on {phone_name}."
            elif message == "Answer held: model server recovering":
                line = "Answer paused. Waiting for the model server."
            elif message == "Checking held answer again":
                line = "Checking whether the answer can resume."
            elif message.startswith("Answer stopped: chat-completions server error"):
                line = "Error: The model could not finish. Check the model server, then retry."
            elif message.startswith("Answer cancelled"):
                line = "Answer stopped on the phone."
            else:
                return  # No question, answer, token, path, key or raw error in status.
            self.events.put((generation, line))

        revision_lock = threading.Lock()
        advertised_revision = sent_revision = wanted_revision = -1
        refresh_pending = False
        refresh_after = 0.0

        def advertise():
            nonlocal advertised_revision, sent_revision
            enabled, revision = advertise_runtime_models(pc, extra_models, runtime)
            sent_revision = revision
            if enabled:
                advertised_revision = revision
            return enabled

        def refresh_advertisement():
            nonlocal refresh_pending, refresh_after
            if not advertised.is_set() or stop.is_set() or self.generation != generation or pc.epoch is None:
                return
            with revision_lock:
                if not refresh_pending or time.monotonic() < refresh_after:
                    return
                refresh_pending = False
                if wanted_revision <= sent_revision:
                    return
            try:
                if not advertise():
                    stop.set()
            except AdvertisementRefused:
                stop.set()
            except (OSError, ToolError, ValueError, http.client.HTTPException):
                with revision_lock:
                    refresh_pending = True
                    refresh_after = time.monotonic() + 2

        def runtime_event(event):
            nonlocal wanted_revision, refresh_pending
            if stop.is_set() or self.generation != generation:
                # _stop_worker invalidated this session before run() could unlisten:
                # decline, so the runtime holds the event for the next session.
                return False
            self._forget_extra_checks()
            if event["status"] == "fallback" and extra_models:
                revision = event.get("revision")
                wanted = revision if isinstance(revision, int) else runtime.revision
                with revision_lock:
                    wanted_revision = max(wanted_revision, wanted)
                    refresh_pending = True
            line = runtime_event_line(event)
            if line:
                # Not tied to this session: an accepted model-server line must not be
                # dropped by tick() if the session ends before the line is shown.
                self.events.put(line)
            return True

        advertised = threading.Event()

        def phone_restarted(_epoch):
            """A new signing epoch means the phone backend restarted and forgot the advertisement."""
            if not advertised.is_set() or stop.is_set():
                return
            try:
                if not advertise():  # a restarted phone that now refuses the route has no extra models
                    raise ToolError("extra model advertisement refused")
            except (OSError, ToolError, ValueError, http.client.HTTPException):
                self.events.put((generation, "Phone restarted. Reconnecting the models."))
                stop.set()  # the session restarts through the normal reconnect path

        lane_threads = []

        def start_extra_workers():
            if not extra_models or stop.is_set() or self.generation != generation:
                return
            if not hasattr(self, "extra_checked"):
                self.extra_checked, self.extra_checked_lock = set(), threading.Lock()
            pc.on_new_epoch = phone_restarted
            advertised.set()
            for index, model in enumerate(extra_models, 1):
                lane_pc = LanePC(f"{pc.host}:{pc.port}", pc.key, pc.label, f"g{index}")
                lane_budget = self.guard_budgets.setdefault(f"g{index}", GuardRetryBudget())
                def factory(job, ident=model["id"], budget=lane_budget):
                    if job.get("model_id") != ident:
                        return FailedSource(job)
                    if runtime is not None and runtime.lane(ident) is not None:
                        def build():
                            current = runtime.lane(ident)
                            return lazy_source(job, current["url"], current["id"], budget)
                        return RuntimeSource(build, runtime, ident, job,
                                             ready=lambda: advertised_revision >= runtime.revision)
                    return lazy_source(job, getattr(self.args, "model_servers", {}).get(ident, self.args.server),
                                       ident, budget)

                def lane_ready(ident=model["id"]):
                    lane = runtime.lane(ident) if runtime is not None else None
                    url = (lane["url"] if lane is not None else
                           getattr(self.args, "model_servers", {}).get(ident, self.args.server))
                    return runtime_server_ready(runtime, ident, url, allow_terminal=False, **backend_options)

                def lane_run(client=lane_pc, source_factory=factory, server_ready=lane_ready):
                    while not stop.is_set():
                        try:
                            AnswerWorker(client, source_factory, rate=1, emit=emit,
                                         show_text=False, give_up_after=30,
                                         server_ready=server_ready, gate_idle_work=True).run(stop)
                        except (OSError, ToolError, ValueError):
                            self.events.put((generation, "A model stopped. Retrying."))
                        if not stop.is_set():
                            client.epoch = None
                            stop.wait(2)

                lane = threading.Thread(target=lane_run, name=f"opos-gpu-g{index}", daemon=True)
                lane.start()  # started before it is visible to tick(): an unstarted thread reads as dead
                lane_threads.append(lane)
            if self.generation == generation and not stop.is_set():
                self.lane_workers = tuple(lane_threads)  # published whole, never half-built

        def run():
            startup_pending = False
            retry_after = 0.0
            rewrite_thread = None

            def initial_advertisement():
                nonlocal startup_pending, retry_after
                startup_pending = False
                try:
                    return advertise()
                except AdvertisementRefused:
                    if extra_models:
                        self.events.put((generation, "The phone refused the extra computer models."))
                except (OSError, ToolError, ValueError, http.client.HTTPException):
                    startup_pending = True
                    retry_after = time.monotonic() + 2
                return False

            def before_step():
                if not startup_pending:
                    refresh_advertisement()
                    return
                if (not stop.is_set() and self.generation == generation
                        and pc.epoch is not None and time.monotonic() >= retry_after
                        and initial_advertisement()):
                    start_extra_workers()
                    if lane_threads:
                        lead.rate = 1

            try:
                if runtime is not None:
                    runtime.listen(runtime_event)
                accepted = initial_advertisement()
                if startup_pending and not stop.wait(0.25):
                    accepted = initial_advertisement()
                if stop.is_set() or self.generation != generation:
                    return
                if accepted:
                    start_extra_workers()
                rewrite_url = getattr(self.args, "rewrite_url", None)
                rewrite_model = getattr(self.args, "rewrite_model", None)
                if rewrite_url and rewrite_model:
                    rewrite_pc = PC(self.session_endpoint, pc.key, pc.label)
                    rewrite = RewriteWorker(rewrite_pc, RewriteModel(rewrite_url, rewrite_model))
                    rewrite_thread = threading.Thread(target=rewrite.run, args=(stop,),
                                                      name="opos-gpu-rewrite", daemon=True)
                    rewrite_thread.start()
                lead = AnswerWorker(pc, source, rate=1 if lane_threads else 4, emit=emit, show_text=False,
                                    give_up_after=30, server_ready=main_ready, gate_idle_work=runtime is not None)
                lead.before_step = before_step
                lead.run(stop)
            except (OSError, ToolError, ValueError, http.client.HTTPException):
                self.events.put((generation, "Answer stopped. Checking the phone and model server."))
            finally:
                stop.set()
                if runtime is not None:
                    runtime.unlisten(runtime_event)
                pc.on_new_epoch = None
                join_within([*lane_threads, rewrite_thread], LANE_JOIN_BUDGET)
                self.events.put((generation, "Reconnecting if the phone is ready."))

        self.worker_stop = stop
        worker = threading.Thread(target=run, name="opos-gpu-worker", daemon=True)
        self.worker = worker
        worker.start()
        if not self.running:
            stop.set()
            worker.join(6)
            if self.worker is worker and not worker.is_alive():
                self.worker = None
                self.worker_stop = None

    def _window_call(self, work: Callable[[], _T]) -> _T | None:
        result = Future()

        def respond():
            if not self.running:
                return
            try:
                grabbed = self.root.grab_current() is not None
            except KeyError:
                grabbed = True
            if not grabbed:
                _complete_future(result, work)
            else:
                self.root.after(100, respond)

        self.events.put(respond)
        try:
            while self.running:
                if wait((result,), timeout=0.1).done and self.running:
                    return result.result()
            return None
        finally:
            with self.dialog_probes_lock:
                probes = tuple(self.dialog_probes)
            join_within(probes, WORKER_STOP_BUDGET)
            with self.dialog_probes_lock:
                self.dialog_probes[:] = [probe for probe in self.dialog_probes if probe.is_alive()]

    def _start_window_connect(self, forward_ok: bool) -> None:
        result = self.connect_result = Future()
        self.next_connect_probe = 0.0
        self.detached_polls_at_final_check = None

        def run():
            error = None
            try:
                self._connect(forward_ok, on_window=self._window_call)
            except BaseException as caught:
                error = caught if isinstance(caught, Exception) else RetryLater("Connection check interrupted.")
                if error is not caught:
                    error.__cause__ = caught
            finally:
                keeps_session = isinstance(error, RetryLater) and self.session_pc is not None
                try:
                    if not self.running or (error is not None and not keeps_session):
                        self.bridge.remove_own_forward()
                except Exception as cleanup_error:
                    if isinstance(error, CompanionError):
                        try:
                            self._note("Error: Could not remove the USB forward.")
                        except (OSError, ValueError):
                            pass
                    else:
                        error = RetryLater("Error: Could not remove the USB forward. Retrying.")
                        error.__cause__ = cleanup_error
                finally:
                    self.events.put(lambda: result.set_result(error))

        self.connect_thread = threading.Thread(target=run, name="opos-link-connect", daemon=True)
        self.connect_thread.start()

    def _connect(self, forward_ok: bool | None = None, *,
                 on_window: Callable[[Callable[[], object]], object] = lambda work: work()) -> None:
        if self.session_pc is not None and (
                forward_ok if forward_ok is not None else self.bridge.forward_present()):
            if not model_server_listening(self.args.server):
                raise RetryLater(MODEL_SERVER_UNAVAILABLE, model_server=True)
            on_window(self._start_preflight)
            return
        self.session_pc = None
        port = self.bridge.create_forward()
        if not self.running:
            return
        self.session_endpoint = f"127.0.0.1:{port}"
        launch_failed = False

        def open_models_screen() -> bool:
            # Only after the phone service answered. Opening the app while the backend is
            # down (for example after a USB replug killed it) would steal the screen every
            # retry. Also rate limited so a failing preflight cannot make it flicker.
            if not self.running or self.args.no_launch:
                return False
            now = self.clock()
            if now - getattr(self, "last_launch", -1e9) < 60:
                return False
            self.last_launch = now
            try:
                self.bridge.launch_models()
            except RetryLater:
                return True  # The notification can still open the models screen.
            return False

        if not self.running:
            return
        key = self.keys.load()
        if key is None:
            if self.pending_key is None:
                self.pending_key = secrets.token_bytes(proto.KEY_BYTES)
            key = self.pending_key
            pc = PC(f"127.0.0.1:{port}", key, self.args.label)
            pc.hello()
            launch_failed = open_models_screen()
            self._check_connection_permission(on_window)
            if not self.running:
                return
            authenticated = authenticated_idle(pc)
            if not self.running:
                return
            if not authenticated:
                status, state = self.bridge.enrol(pc)
                if not self.running:
                    return
                deadline = self.clock() + 60
                if status != 202 or state != "pending":
                    if status == 403 and state == "closed":
                        raise CompanionError("Error: Pairing is closed. Tap Allow pairing again on the phone.")
                    if status == 409 and state == "enrolled":
                        raise CompanionError("Error: Phone is already paired. Use Forget on the phone, then retry.")
                    raise CompanionError("Error: Phone did not accept pairing. Check the phone, then retry.")
                approved = on_window(lambda: self.wait_for_phone_allow(pc, deadline))
                if not self.running:
                    return
                if not approved:
                    raise CompanionError(PAIRING_EXPIRED if self.clock() >= deadline else
                                         "Error: Pairing was not allowed. Replug to try again.")
            if not self.running:
                return
            self.keys.save_first_allow(key)
            self.pending_key = None
            self._deliver_app_control(pc)
        else:
            pc = PC(f"127.0.0.1:{port}", key, self.args.label)
            if not self.running:
                return
            authenticated = authenticated_idle(pc)
            if not self.running:
                return
            if not authenticated:
                raise CompanionError("Error: Saved pairing was rejected. Tap Forget on the phone, then restart GPU Link with pairing reset for this phone.")
            self._check_connection_permission(on_window)
            if not self.running:
                return
            self._deliver_app_control(pc)
            launch_failed = open_models_screen()
        if not self.running:
            return
        if not self.link_present():
            raise RetryLater(USB_LINK_UNVERIFIED)
        self.session_pc = pc
        self.session_launch_failed = launch_failed
        if not model_server_listening(self.args.server):
            raise RetryLater(MODEL_SERVER_UNAVAILABLE, model_server=True)
        on_window(self._start_preflight)

    def _check_connection_permission(self, on_window: Callable[[Callable[[], object]], object]) -> None:
        if not self.running:
            return
        if not self.granted and not self.headless and not self.link_present():
            raise RetryLater(USB_LINK_UNVERIFIED)
        on_window(self.ensure_permission)

    def _push_app_control_once(self, pc) -> bool:
        """Fetch the launcher key over a proven link and push it; the key is never logged."""
        try:
            self.bridge.push_app_control(pc.app_control())
        except (ToolError, RetryError, CompanionError, OSError, ValueError, http.client.HTTPException):
            return False
        return True

    def _deliver_app_control(self, pc: PC) -> None:
        """Deliver once per connect; a failure never stops answers and is retried later."""
        self.app_control_failed = not self._push_app_control_once(pc)
        # A new session: any retry still running for the old one is ignored when it ends.
        self.app_control_session += 1
        self.app_control_attempts = 0
        self.app_control_next = self.clock() + APP_CONTROL_RETRY_DELAYS[0]

    def _retry_app_control(self) -> None:
        """Retry a failed key delivery off the UI thread while this connection stays online.

        Each attempt uses its own link object so it never shares signing state with the answer
        worker. Attempts stop when the session ends; a reconnect delivers afresh.
        """
        thread = self.app_control_thread
        if thread is not None:
            if not self.app_control_done.is_set():
                return
            thread.join(0)
            session, ok = self.app_control_result or (None, False)
            self.app_control_thread = self.app_control_done = self.app_control_result = None
            if session == self.app_control_session and ok and self.app_control_failed:
                self.app_control_failed = False
                if self.online and self._status_text() == APP_CONTROL_WARNING:
                    self.status.set("Ready for questions on the phone.")
        if not (self.running and self.online and self.app_control_failed
                and self.session_pc is not None
                and self.session_endpoint is not None):
            return
        now = self.clock()
        if now < self.app_control_next:
            return
        attempts = self.app_control_attempts
        self.app_control_attempts = attempts + 1
        delays = APP_CONTROL_RETRY_DELAYS
        self.app_control_next = now + (delays[attempts + 1] if attempts + 1 < len(delays)
                                       else APP_CONTROL_RETRY_EVERY)
        session, endpoint = self.app_control_session, self.session_endpoint
        key, label = self.session_pc.key, self.session_pc.label
        done = threading.Event()
        self.app_control_done = done
        self.app_control_result = None

        def run():
            ok = False
            try:
                pc = PC(endpoint, key, label)
                pc.hello()
                ok = self._push_app_control_once(pc)
            except (ToolError, RetryError, CompanionError, OSError, ValueError,
                    http.client.HTTPException):
                ok = False
            finally:
                self.app_control_result = (session, ok)
                done.set()
                self.wake.set()

        self.app_control_thread = threading.Thread(target=run, name="opos-app-control", daemon=True)
        self.app_control_thread.start()

    def _status_text(self):
        getter = getattr(self.status, "get", None)
        return getter() if callable(getter) else getattr(self.status, "last", None)

    def _identity_model(self):
        runtime = getattr(self.args, "runtime", None)
        lane = runtime.lane(self.args.model) if runtime is not None else None
        return lane.get("listed_model", self.args.model) if lane is not None else self.args.model

    def _backend_options(self):
        backend = BACKENDS.get(getattr(self.args, "backend", None), LLAMACPP)
        return {} if backend is LLAMACPP else {"backend": backend}

    def _start_preflight(self) -> None:
        self._expire_grant()
        if not self.running or not self.granted:
            return
        if self.preflight_thread is not None:
            return  # One in-flight request per attachment session.
        cancel = threading.Event()
        done = threading.Event()
        self.preflight_cancel, self.preflight_done = cancel, done
        self.preflight_result = False
        self.preflight_answered = False
        self.preflight_identity_mark = None
        self.preflight_identity_notes = []
        held_at_start = self._stale_errors_to_check()
        backend_options = self._backend_options()
        self.status.set("Checking the model.")

        def run():
            answered, notes = False, []
            try:
                try:
                    scheduler = getattr(self.args, "scheduler", None)
                    ticket = scheduler.acquire(self.args.serial, cancel) if scheduler is not None else None
                    if scheduler is not None and ticket is None:
                        self.preflight_result = False
                    else:
                        try:
                            self.preflight_result = model_server_preflight(
                                self.args.server, self.args.model, cancelled=cancel.is_set, **backend_options)
                        finally:
                            if ticket is not None:
                                scheduler.release(ticket)
                except (OSError, ValueError, TypeError, ToolError):
                    self.preflight_result = False
                # An open port or any 2xx is no proof: a hung or foreign listener still
                # accepts TCP and may answer HTTP. Only the expected server answering after
                # a failed check shows the held cause went stale. Whether anything is held
                # is decided now, after the check: the watchdog may have queued a lead
                # error while it ran (and the server recovered since). The start-time
                # answer still counts, in case Tk's thread took that error from the
                # queue and has not cached it yet. The mark is taken first, so the
                # answer clears only errors that arrived before the identity check.
                if not self.preflight_result and not cancel.is_set():
                    self.preflight_identity_mark = self._identity_mark()
                    answered = bool(
                        (held_at_start or self._stale_errors_to_check())
                        and model_server_identified(self.args.server, self._identity_model(), notes=notes,
                                                    **backend_options))
            finally:
                # Always assigned, so an exception in the check cannot leave a stale answer.
                self.preflight_answered = answered
                self.preflight_identity_notes = notes
                done.set()
                self.wake.set()

        self.preflight_thread = threading.Thread(target=run, name="opos-model-preflight", daemon=True)
        self.preflight_thread.start()

    def _note_identity(self, notes) -> None:
        """Print why the identity check could not pass (an oversize reply), once per reason."""
        note = notes[-1] if notes else None
        if note is not None and note != getattr(self, "identity_note_shown", None):
            try:
                self._note(note)
            except (OSError, ValueError):
                pass
        self.identity_note_shown = note

    def _cancel_preflight(self) -> None:
        if getattr(self, "preflight_cancel", None) is not None:
            self.preflight_cancel.set()

    def _link_lost_while_warming(self) -> None:
        """Drop a session whose USB forward vanished before it came online.

        The first loss reconnects in 1 s, so a single blip feels instant. A forward
        that keeps vanishing backs off like any other failed attempt (3/6/10 s)
        instead of recreating it every second.
        """
        self.session_pc = None
        self.bridge.remove_own_forward()
        self.status.set(USB_LINK_LOST)
        losses = getattr(self, "preflight_link_losses", 0) + 1
        self.preflight_link_losses = losses
        if losses == 1:
            self.next_try = self.clock() + 1
            self.retry_delay = 3
        else:
            self._schedule_retry()

    def _schedule_retry(self) -> None:
        self.next_try = self.clock() + self.retry_delay
        self.retry_delay = min(10, self.retry_delay * 2)  # a replug must feel instant

    def _finish_preflight(self, present: bool, forward_ok: bool | None = None) -> None:
        if self.preflight_thread is None or self.preflight_done is None or not self.preflight_done.is_set():
            return
        self.preflight_thread.join(0)
        success = self.preflight_result and not self.preflight_cancel.is_set()
        mark, self.preflight_identity_mark = getattr(self, "preflight_identity_mark", None), None
        self.preflight_thread = None
        self.preflight_done = None
        self.preflight_cancel = None
        if not present or not self.running or self.session_pc is None:
            return
        if forward_ok is None:
            forward_ok = self.bridge.forward_present()
        if success and forward_ok:
            self._start_worker(self.session_pc)
            if self.running:
                self.online = True
                self.forward_probe_failed = False
                self.detached_at = None
                self._clear_window_errors()  # a session runs: the held causes no longer apply
                self.retry_delay = 3
                self.preflight_link_losses = 0
                # The recovery instruction outranks the pairing-key warning: without it
                # the user cannot reach the app at all.
                self.status.set(self._ready_words("Ready. Open GPU Link from the phone notification.")
                                if self.session_launch_failed else
                                APP_CONTROL_WARNING if getattr(self, "app_control_failed", False) else
                                self._ready_words("Ready for questions on the phone."))
            return
        if not forward_ok:
            # The forward disappeared while the one-token check ran, whether it
            # returned true or false. Blame the link, not the model route.
            self._link_lost_while_warming()
            return
        self.preflight_link_losses = 0  # only consecutive link losses back off
        self._note_identity(getattr(self, "preflight_identity_notes", None))
        if self.preflight_answered:
            self._drop_stale_lead_errors(mark)
        # Name the cause instead when the watchdog already gave up on the lead server.
        self._show_held_runtime_errors(
            status="Error: Model check failed. Check the model server and selected model; retrying.")
        self._schedule_retry()

    def _window_liveness(self):
        """Check the phone and model server off Tk's thread, one probe at a time."""
        if self.link_probe_thread is None:
            online = self.online
            check_forward = online or self.preflight_thread is not None or self.session_pc is not None
            done = threading.Event()
            self.link_probe_done = done
            self.link_probe_result = None

            def probe():
                try:
                    present = self.bridge.authorized()
                    forward_ok = present and check_forward and self.bridge.forward_present()
                    server_ok = online and forward_ok and model_server_listening(self.args.server)
                    self.link_probe_result = (present, forward_ok, server_ok, None)
                except Exception as error:
                    self.link_probe_result = (False, False, False, error)
                finally:
                    done.set()

            self.link_probe_thread = threading.Thread(target=probe, name="opos-link-probe", daemon=True)
            self.link_probe_thread.start()
            return None
        if not self.link_probe_done.is_set():
            return None
        self.link_probe_thread.join(0)
        result = self.link_probe_result
        self.link_probe_thread = None
        self.link_probe_done = None
        self.link_probe_result = None
        return result

    def _expire_grant(self) -> None:
        if (self.granted and not getattr(self.args, "always_allow", False)
                and self.detached_at is not None and self.clock() - self.detached_at >= 120):
            self.granted = False

    def _track_detachment(self, present: bool) -> None:
        self._expire_grant()
        if present:
            self.detached_at = None
        elif self.granted and self.detached_at is None:
            self.detached_at = self.clock()

    def _poll_connect_liveness(self) -> None:
        self._expire_grant()
        probe = (self._window_liveness() if self.link_probe_thread is not None
                 or self.clock() >= self.next_connect_probe else None)
        if probe is not None:
            self.next_connect_probe = self.clock() + 1
            if probe[3] is None:
                if not probe[0]:
                    self.detached_polls += 1
                self._track_detachment(probe[0])
        self._refresh_main_window()

    def tick(self) -> None:
        if not self.running:
            return
        delay = 1000
        try:
            delay = self._tick()
        except Exception as error:
            status = f"Error: Connection check interrupted ({type(error).__name__}). Retrying."
            try:
                self.status.set(status)
            except Exception:
                pass
        finally:
            if not self.headless and self.running:
                self.root.after(delay, self.tick)

    def _tick(self) -> int:
        self._expire_grant()
        runtime = getattr(self.args, "runtime", None)
        if runtime is not None:
            runtime.resolve_start_failures()
        while self.running and not self.events.empty():
            event = self.events.get_nowait()
            if callable(event):
                event()
            elif isinstance(event, tuple):
                generation, line = event
                if generation == getattr(self, "generation", 0):
                    self.status.set(line)
            else:
                self.status.set(event)
        if not self.running:
            return 1000
        connecting = not self.headless and self.connect_thread is not None
        completed_probe_detached = False
        probing_presence = False
        try:
            if connecting:
                if not self.connect_result.done():
                    self._poll_connect_liveness()
                    return 100
                if self.link_probe_thread is not None:
                    if not self.link_probe_done.is_set():
                        self._refresh_main_window()
                        return 100
                    probe = self._window_liveness()
                    if probe[3] is None:
                        self._track_detachment(probe[0])
                        completed_probe_detached = not probe[0]
                completed_probe_detached |= (self.detached_polls_at_final_check is not None
                                             and self.detached_polls_at_final_check != self.detached_polls)
                result = self.connect_result
                self.connect_thread = self.connect_result = None
                error = result.result()
                if error is not None:
                    detached_at_final_check = self.detached_polls_at_final_check
                    completed_probe_detached |= (detached_at_final_check is not None
                                                 and detached_at_final_check != self.detached_polls)
                    raise error
                connecting = False
                if not self.granted:
                    self._cancel_preflight()
                    self.session_pc = None
                    raise RetryLater(USB_LINK_LOST)
            probe = None if self.headless else self._window_liveness()
            if not self.headless and probe is None:
                self._refresh_main_window()
                return 100
            probing_presence = True
            if probe is not None and probe[3] is not None:
                raise probe[3]
            present = probe[0] if probe is not None else self.bridge.authorized()
            probing_presence = False
            self.presence_probe_failed = False
            self._track_detachment(present)
            if not present:
                self.last_launch = -1e9  # a real replug may open the models screen again
                self._cancel_preflight()
                self.session_pc = None
                self.bridge.remove_own_forward()
                # Also cover the warming window, when self.online is still False.
                self.preflight_link_losses = 0  # a replug must feel instant again
                self.status.set(PHONE_PAUSED)
                self.next_try = self.clock() + 1
                self.retry_delay = 3
            if (present and not self.online and self.preflight_thread is not None
                    and self.preflight_cancel is not None and not self.preflight_cancel.is_set()
                    and not (probe[1] if probe is not None else self.bridge.forward_present())):
                # Lost USB forward during warmup (phone still listed). Run once
                # per interruption so later ticks do not keep postponing next_try.
                self._cancel_preflight()
                self._link_lost_while_warming()
            forward_ok = self.online and present and (
                probe[1] if probe is not None else self.bridge.forward_present())
            forward_grace = forward_ok is None and not self.forward_probe_failed
            self.forward_probe_failed = forward_ok is None
            forward_ok = forward_ok or forward_grace
            # Managed model failures and recovery belong to the lane worker.
            server_ok = forward_ok and (forward_grace or runtime is not None or (
                probe[2] if probe is not None else model_server_listening(self.args.server)))
            worker_ok = self._workers_alive()
            if self.online and not (present and forward_ok and server_ok and worker_ok):
                self._stop_worker()
                self._cancel_preflight()
                self.bridge.remove_own_forward()
                self.session_pc = None
                self.online = False
                self.detached_at = self.clock() if not present else None
                if not present:
                    self.status.set(PHONE_PAUSED)
                elif not forward_ok:
                    self.status.set(USB_LINK_LOST)
                elif not server_ok:
                    self.status.set(MODEL_SERVER_UNAVAILABLE)
                else:
                    self.status.set("Answer stopped. Retrying.")
                self.next_try = self.clock() + 2
                self.retry_delay = 3
            if not present:
                # No session listens while the phone is away, so a watchdog that gave up
                # would stay hidden behind "Phone paused" until the next replug.
                self._show_held_runtime_errors(replace_status=False)
            self._finish_preflight(present, probe[1] if probe is not None else None)
            self._retry_app_control()
            if not present:
                self.blocked_until_detach = False
            elif (not self.online and self.preflight_thread is None
                  and self.clock() >= self.next_try and not self.blocked_until_detach):
                if self.worker is not None and (self.worker.is_alive() or any(
                    lane.is_alive() for lane in getattr(self, "lane_workers", []))):
                    self.status.set("Waiting for the previous answer to stop.")
                else:
                    if self.headless:
                        self._connect()
                    else:
                        if self._status_text() == WAITING_FOR_PHONE:
                            self.status.set("Connecting to the phone.")
                        self._start_window_connect(probe[1])
        except GrantDeclined as error:
            self._stop_worker()
            if not connecting:
                self.bridge.remove_own_forward()
            self.status.set(str(error))
            self.blocked_until_detach = True
        except RetryLater as error:
            if probing_presence and self.online and not self.presence_probe_failed:
                self.presence_probe_failed = True
            else:
                self._stop_worker()
                if self.online:
                    self.online = False
                    self.session_pc = None
                    self.presence_probe_failed = False
                if not connecting and self.session_pc is None:
                    self.bridge.remove_own_forward()
                # e.g. the lead server stays down after the watchdog gave up. Its error names the
                # cause of a model-server retry; any other retry (a USB loss) keeps its own step.
                # Each status write is guarded: a broken stdout must not skip the retry.
                try:
                    self._show_held_runtime_errors(replace_status=error.model_server, status=str(error))
                finally:
                    self._schedule_retry()
        except CompanionError as error:
            self._stop_worker()
            self._cancel_preflight()
            if not connecting:
                self.bridge.remove_own_forward()
            self.session_pc = None
            self.status.set(presenter_error(error))
            self.blocked_until_detach = not completed_probe_detached
        except (OSError, ToolError, ValueError, http.client.HTTPException):
            self._stop_worker()
            self._cancel_preflight()
            if not connecting:
                self.bridge.remove_own_forward()
            self.session_pc = None
            self.status.set("Error: Phone service unavailable. Check the phone; retrying.")
            self._schedule_retry()
        if not self.headless and self.running:
            self._refresh_main_window()
        return 100 if not self.headless and self.connect_thread is not None else 1000

    def _refresh_main_window(self) -> None:
        if not hasattr(self, "main_window"):
            refresh = getattr(getattr(self, "args", None), "fleet_refresh", None)
            if callable(refresh):
                refresh()
            return
        link_words, link_ink, status_ink = _main_window_tone(
            self.online, self.status.get())
        self.main_window["link_state"].set(link_words)
        self.main_window["link_label"].configure(fg=link_ink)
        self.main_window["status_label"].configure(fg=status_ink)
        error_line = self._window_error_line()
        error_state, error_label = self.main_window.get("error_state"), self.main_window.get("error_label")
        if error_state is not None and error_label is not None:
            error_state.set(error_line)
            if error_line:
                error_label.grid(row=2, column=0, sticky="nsew", padx=12, pady=(0, 12))
            else:
                error_label.grid_remove()

    def retry(self) -> None:
        """A deliberate retry after the owner clears the phone's lockout."""
        if not self.running:
            return
        self.blocked_until_detach = False
        self.next_try = 0
        self.retry_delay = 3
        self.status.set("Checking the phone again.")

    def remove_model_copies(self) -> None:
        """Remove marked cache downloads after the owner confirms the path."""
        if not self.running:
            return
        from gpu_link_autosetup import model_cache_is_inside_data_dir, remove_model_copies

        models_dir = self.args.models_dir
        if not model_cache_is_inside_data_dir(self.args.data_dir, models_dir):
            message = "Model copies were not removed: the cache is not inside the companion data directory"
            self.status.set(message)
            print("GPU Link: " + message, flush=True)
            return
        if not _confirm_remove_model_copies(self.root, models_dir, self.tk):
            return
        try:
            removed = remove_model_copies(self.args.data_dir, models_dir)
        except (OSError, RuntimeError, ValueError):
            message = "Error: Could not finish removing model copies. Check the model folder before retrying."
            self.status.set(message)
            print("GPU Link: " + message, flush=True)
            return
        if removed == 0:
            message = f"No GPU Link-marked copies found in {models_dir}"
        else:
            file_word = "file" if removed == 1 else "files"
            message = f"Removed model copies from {models_dir} ({removed} {file_word})"
        self.status.set(message)
        print("GPU Link: " + message, flush=True)

    def stop(self) -> None:
        if not self.running:
            return
        self.running = False
        if hasattr(self, "wake"):
            self.wake.set()
        self._cancel_preflight()
        if self.headless:
            self._stop_connections()
            self.status.set("Stopped." if self.cleanup_ok else
                            "Error: Stop was incomplete. Check the USB link and model server.")
            return
        if self.connect_dialog is not None:
            self.connect_dialog.close()
        self.online = False
        self.status.set("Stopping.")
        if hasattr(self, "main_window"):
            for button in self.main_window["action_buttons"]:
                button.configure(state="disabled")
        done = threading.Event()
        self.window_stop_done = done

        def cleanup():
            try:
                self._stop_connections()
            except Exception:
                self.cleanup_ok = False
            finally:
                done.set()

        self.window_stop_thread = threading.Thread(target=cleanup, name="opos-link-stop", daemon=True)
        self.window_stop_thread.start()
        self.root.after(100, self._finish_window_stop)

    def _stop_connections(self) -> None:
        if not self.headless and self.connect_thread is not None:
            self.connect_thread.join(WINDOW_STOP_JOIN_BUDGET)
            if self.connect_thread.is_alive():
                self.cleanup_ok = False
                self._stop_worker()
                return
        link_probe = self.link_probe_thread
        if link_probe is not None:
            link_probe.join(WORKER_STOP_BUDGET)
        if self.preflight_thread is not None:
            self.preflight_thread.join(2)
        self._stop_worker()
        # A window connector removes its own forward as it exits; remove only what it left.
        if (self.headless or self.connect_thread is None or self.bridge.port is not None
                or self.bridge.provisional_port is not None):
            self.bridge.remove_own_forward()
        self.session_pc = None
        self.cleanup_ok = self._cleanup_done()

    def _finish_window_stop(self) -> None:
        if not self.window_stop_done.is_set():
            self.root.after(100, self._finish_window_stop)
            return
        self.window_stop_thread.join(0)
        self.status.set("Stopped." if self.cleanup_ok else
                        "Error: Stop was incomplete. Check the USB link and model server.")
        self.window_stop_rendered = True
        if self.cleanup_ok:
            if self.owns_window:
                self.root.destroy()
        elif self.owns_window:
            self.main_window["action_buttons"][-1].configure(
                text="Close window", command=self.root.destroy, state="normal")
            self.root.protocol("WM_DELETE_WINDOW", self.root.destroy)

    def _cleanup_done(self) -> bool:
        if not self.headless:
            with self.dialog_probes_lock:
                if any(probe.is_alive() for probe in self.dialog_probes):
                    return False
            link_probe = self.link_probe_thread
            if link_probe is not None and link_probe.is_alive():
                return False
        return ((self.worker is None or not self.worker.is_alive())
                and not any(lane.is_alive() for lane in getattr(self, "lane_workers", []))
                and (self.preflight_thread is None or not self.preflight_thread.is_alive())
                and self.bridge.port is None and self.bridge.provisional_port is None)

    def run(self) -> None:
        try:
            if self.headless:
                while self.running:
                    self.tick()
                    self.wake.wait(1)
                    self.wake.clear()
            else:
                self.root.after(0, self.tick)
                self.root.mainloop()
        finally:
            stop_thread = getattr(self, "window_stop_thread", None)
            if stop_thread is not None:
                stop_thread.join(WINDOW_STOP_JOIN_BUDGET)
                if stop_thread.is_alive():
                    # Let the one cleanup owner finish; a second pass would race it.
                    self.window_stop_timed_out = True
                    self.cleanup_ok = False
                if self.connect_thread is not None:
                    self.connect_thread.join(WINDOW_STOP_JOIN_BUDGET)
                    if not self.window_stop_timed_out and not self.connect_thread.is_alive():
                        self.cleanup_ok = self._cleanup_done()
            else:
                self._cancel_preflight()
                was_running = self.running
                self.running = False
                self._stop_connections()
                if self.headless and not was_running:
                    self.status.set("Stopped." if self.cleanup_ok else
                                    "Error: Stop was incomplete. Check the USB link and model server.")


class PhoneStatus:
    def __init__(self, name: str, changed: Callable[[str], None]):
        self.name, self.changed = name, changed
        self.last = WAITING_FOR_PHONE
        self.callbacks = []
        self.lock = threading.RLock()

    def get(self):
        with self.lock:
            return self.last

    def set(self, message: str) -> None:
        with self.lock:
            if message == self.last:
                return
            self.last = message
            callbacks = tuple(self.callbacks)
        self.changed(message)
        for callback in callbacks:
            callback()

    def trace_add(self, _mode, callback):
        self.callbacks.append(callback)


class TerminalPhoneStatus(PhoneStatus):
    def note(self, message: str) -> None:
        print(f"GPU Link: {self.name}: {message}", flush=True)


class MultiCompanion:
    """Run a serial-scoped companion for every selected phone."""

    def __init__(self, args, root=None, tk=None, headless=True):
        self.args, self.root, self.tk, self.headless = args, root, tk, headless
        self.running = True
        self.cleanup_ok = True
        self.wake = threading.Event()
        self.scheduler = ModelTurnQueue()
        self.apps = {}
        self.statuses = {}
        self.threads = []
        for serial in args.serials:
            name = args.phone_names.get(serial, serial)
            status_type = TerminalPhoneStatus if headless else PhoneStatus
            status = status_type(name, lambda message, serial=serial: self._changed(serial, message))
            child_args = copy.copy(args)
            child_args.serial = serial
            child_args.phone_name = name
            child_args.scheduler = self.scheduler
            child_args.fleet_refresh = self._refresh_window
            self.statuses[serial] = status
            self.apps[serial] = Companion(child_args, root, tk, headless=headless,
                                          status=status, window=False)
        if not headless:
            self.status = tk.StringVar(value=self.status_text())
            self.main_window = _build_main_window(
                tk, root, self.status, computer_noun(), _dialog_fonts(root),
                self.retry, self.remove_model_copies, self.stop,
            )
            root.protocol("WM_DELETE_WINDOW", self.stop)
            self._refresh_window()

    def _changed(self, serial, message):
        if self.headless:
            line = (message if message.startswith(("Answer started on ", "Answer resumed on "))
                    else f"{self.statuses[serial].name}: {message}")
            print("GPU Link: " + line, flush=True)
        else:
            self._refresh_window()
        self.wake.set()

    def status_text(self) -> str:
        return "\n".join(f"{status.name}: {status.get()}" for status in self.statuses.values())

    def _refresh_window(self):
        if not hasattr(self, "main_window"):
            return
        self.status.set(self.status_text())
        online = sum(app.online for app in self.apps.values())
        self.main_window["link_state"].set(f"USB-C\n{online} of {len(self.apps)} connected")
        self.main_window["link_label"].configure(
            fg=DIALOG_SUCCESS if online else DIALOG_SECONDARY)
        errors = [f"{self.statuses[serial].name}: {line}"
                  for serial, app in self.apps.items()
                  if (line := app._window_error_line())]
        self.main_window["error_state"].set("\n".join(errors))
        if errors:
            self.main_window["error_label"].grid(row=2, column=0, sticky="nsew",
                                                   padx=12, pady=(0, 12))
        else:
            self.main_window["error_label"].grid_remove()

    def retry(self):
        for app in self.apps.values():
            app.retry()

    def remove_model_copies(self):
        next(iter(self.apps.values())).remove_model_copies()

    def stop(self):
        if not self.running:
            return
        self.running = False
        for app in self.apps.values():
            try:
                app.stop()
            except Exception:
                app.cleanup_ok = False
                app.window_stop_rendered = True
        self.wake.set()
        if not self.headless:
            for button in self.main_window["action_buttons"]:
                button.configure(state="disabled")
            self.root.after(100, self._finish_window_stop)

    def _finish_window_stop(self):
        if any(not app.window_stop_rendered for app in self.apps.values()):
            self.root.after(100, self._finish_window_stop)
            return
        self.cleanup_ok = all(app.cleanup_ok for app in self.apps.values())
        if self.cleanup_ok:
            self.root.destroy()
        else:
            self.main_window["action_buttons"][-1].configure(
                text="Close window", command=self.root.destroy, state="normal")

    def run(self):
        try:
            if self.headless:
                for serial, app in self.apps.items():
                    thread = threading.Thread(target=app.run, name=f"opos-phone-{serial}", daemon=True)
                    self.threads.append(thread)
                    thread.start()
                while self.running and any(thread.is_alive() for thread in self.threads):
                    self.wake.wait(1)
                    self.wake.clear()
            else:
                for app in self.apps.values():
                    self.root.after(0, app.tick)
                self.root.mainloop()
        finally:
            self.stop()
            if self.headless:
                join_within(self.threads, WORKER_STOP_BUDGET)
                self.cleanup_ok = (all(app.cleanup_ok for app in self.apps.values())
                                   and all(not thread.is_alive() for thread in self.threads))
            else:
                cleanup_threads = [app.window_stop_thread for app in self.apps.values()
                                   if app.window_stop_thread is not None]
                join_within(cleanup_threads, WINDOW_STOP_JOIN_BUDGET)
                for app in self.apps.values():
                    cleanup = app.window_stop_thread
                    if cleanup is not None and not cleanup.is_alive():
                        app.cleanup_ok = app.cleanup_ok and app._cleanup_done()
                    else:
                        app.cleanup_ok = False
                self.cleanup_ok = all(app.cleanup_ok for app in self.apps.values())
                try:
                    self.root.destroy()
                except Exception:
                    pass


def arguments(argv=None):
    parser = argparse.ArgumentParser(description=(__doc__ or "").split("\n", 1)[0] or None)
    add_backend_argument(parser)
    parser.add_argument("--serial", action="append",
                        help="authorized USB adb device serial; repeat for more than one phone")
    parser.add_argument("--phone-name", action="append", default=[], metavar="SERIAL=NAME",
                        help="phone name for status text; repeat for more than one phone")
    parser.add_argument("--adb", default="adb", help="adb executable from Android platform tools")
    parser.add_argument("--label", help="pairing label sent to the phone (1 to 24 letters, digits, spaces or hyphens); "
                        "the phone keeps the label it saw at pairing, so a new one takes effect only "
                        "after Forget on the phone and --reset-pairing here")
    routes = parser.add_mutually_exclusive_group()
    routes.add_argument("--server", help="local model server chat URL")
    routes.add_argument("--lm-url", help="local model server address or chat URL")
    parser.add_argument("--discover", action="store_true", help="list local model servers and exit")
    parser.add_argument("--probe-url", action="append", default=[], help="also check this local model server address")
    parser.add_argument("--allow-protected-port", action="store_true",
                        help="permit protected ports only for exact --probe-url entries")
    parser.add_argument("--json", action="store_true", help="emit machine-readable discovery results")
    parser.add_argument("--model", default=os.environ.get("OPOS_GPU_LINK_MODEL"),
                        help="model name at that local server (or OPOS_GPU_LINK_MODEL)")
    parser.add_argument("--rewrite-url", help="local rewrite model chat URL")
    parser.add_argument("--rewrite-model", help="model name at the rewrite URL")
    extra = parser.add_mutually_exclusive_group()
    extra.add_argument("--extra-model", action="append", default=[], metavar="ID:LABEL:MAKER",
                       help="another computer model, repeat up to three times")
    extra.add_argument("--models-file", type=Path, metavar="JSON",
                       help="JSON object with an ordered models array (up to three)")
    parser.add_argument("--model-server", action="append", default=[], metavar="ID=URL",
                        help="local chat URL for an extra model ID")
    parser.add_argument("--key-dir", type=Path, default=None, help="per-user pairing directory")
    parser.add_argument("--headless", action="store_true", help="print status in the terminal without a window")
    parser.add_argument("--always-allow", action="store_true",
                        help="remember this computer's permission for this phone while the companion runs")
    parser.add_argument("--no-launch", action="store_true", help="do not bring the models UI forward")
    parser.add_argument("--reset-pairing", action="store_true",
                        help="while stopped, remove only --serial's saved key; never contacts adb")
    args = parser.parse_args(argv)
    if args.rewrite_url is not None:
        try:
            rewrite_endpoint(args.rewrite_url)
        except ToolError as err:
            parser.error(str(err))
    if args.rewrite_model is not None and not args.rewrite_model.strip():
        parser.error("--rewrite-model needs a model name")
    args.serials = tuple(args.serial or ())
    if len(set(args.serials)) != len(args.serials):
        parser.error("--serial values must be unique")
    if any(not valid_usb_serial(serial) for serial in args.serials):
        parser.error("serial must be a USB adb serial, not a network or emulator transport")
    args.serial = args.serials[0] if len(args.serials) == 1 else None
    args.phone_names = {}
    for value in args.phone_name:
        serial, separator, name = value.partition("=")
        if (not separator or serial not in args.serials or serial in args.phone_names
                or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9 ._-]{0,63}", name)):
            parser.error("--phone-name needs one unique SERIAL=NAME for a selected phone")
        args.phone_names[serial] = name
    args.phone_name = args.phone_names.get(args.serial)
    if args.json and not args.discover:
        parser.error("--json requires --discover")
    if args.discover:
        return args
    if args.label is None:
        args.label = f"OPOS GPU {computer_noun()}"
    if not proto.valid_label(args.label):
        parser.error("label must contain 1 to 24 letters, digits, spaces or hyphens")
    explicit_url = args.lm_url if args.lm_url is not None else args.server
    try:
        if args.lm_url is not None:
            args.server = gpu_link_discover.chat_url(args.lm_url)
        elif args.server is None:
            args.server = DEFAULT_SERVER
        _, port, _ = endpoint(args.server)
    except (ValueError, ToolError):
        parser.error("endpoint must name a loopback host and a valid port")
    if not gpu_link_discover.protected_allowed(
        explicit_url, port, args.probe_url, args.allow_protected_port,
    ):
        parser.error("protected backend port requires the exact URL in --probe-url and --allow-protected-port")
    if args.backend == MLX.name and not args.reset_pairing:
        if explicit_url is None:
            parser.error("--backend mlx needs --server or --lm-url; use gpu_link_autosetup.py to start MLX")
        args.model = args.model or MLX.default_model
    args.auto_discover = explicit_url is None
    if args.reset_pairing and len(args.serials) != 1:
        parser.error("--reset-pairing requires exactly one explicit --serial")
    if not args.reset_pairing and (not args.model or len(args.model) > 128):
        parser.error("set --model or OPOS_GPU_LINK_MODEL (1 to 128 characters)")
    try:
        if args.models_file is not None:
            with args.models_file.open("rb") as handle:
                raw = handle.read(proto.STATUS_BODY_LIMIT + 1)
            config = proto.loads(raw, proto.STATUS_BODY_LIMIT)
            if set(config) != {"models"} or not isinstance(config["models"], list):
                raise ValueError
            models = []
            for row in config["models"]:
                if not isinstance(row, dict) or not {"id", "label", "maker"} <= set(row) <= {"id", "label", "maker", "gpu"}:
                    raise ValueError
                models.append({**row, "gpu": row.get("gpu")})
        else:
            models = []
            for value in args.extra_model:
                fields = value.split(":", 2)
                if len(fields) != 3:
                    raise ValueError
                models.append(dict(zip(("id", "label", "maker"), fields), gpu=None))
        args.extra_models = proto.parse_advertise(proto.dumps({"models": models}))
        if any(model["id"] == args.model for model in args.extra_models):
            raise ValueError("extra model duplicates main")
    except (OSError, ValueError, proto.ProtoError):
        parser.error("extra models need up to 3 unique ID:LABEL:MAKER entries or a bounded models JSON file")
    extra_ids = {model["id"] for model in args.extra_models}
    args.model_servers = {}
    for value in args.model_server:
        ident, sep, url = value.partition("=")
        try:
            if not sep or not proto.valid_model_id(ident):
                raise ValueError
            _, mport, _ = endpoint(url)
            if mport in FORBIDDEN_PC_PORTS and not args.allow_protected_port:
                raise ValueError
        except (ValueError, ToolError):
            parser.error("--model-server needs ID=loopback chat URL on an unprotected port")
        if ident not in extra_ids:
            parser.error("--model-server ID must name an advertised extra model")
        if ident in args.model_servers:
            parser.error("--model-server may only be specified once per extra model")
        args.model_servers[ident] = url
    if args.key_dir is None:
        base = os.environ.get("LOCALAPPDATA") if os.name == "nt" else None
        args.key_dir = Path(base) / "OPOS" / "GPU Link" if base else Path.home() / ".config" / "opos-gpu-link"
    return args


def resolve_launch_adb(adb: str, runner=subprocess.run, system=None) -> str:
    """Use the running adb server's executable when one is already listening.

    Direct entry points (opos_gpu_link.py, run-mac.sh, run-linux.sh,
    run-windows.ps1) used to pass --adb through unchanged, so a PATH or
    Homebrew binary could fail the forward owner check. Detection lives in
    gpu_link_autosetup so the launcher and these entry points share it.
    Without that module, use the selected executable through PATH or its explicit path.
    """
    try:
        import gpu_link_autosetup as setup
    except ModuleNotFoundError as error:
        if error.name != "gpu_link_autosetup":
            raise
        found = shutil.which(adb)
        if not found:
            raise CompanionError(ADB_UNAVAILABLE) from error
        try:
            return str(Path(found).resolve())
        except OSError:
            return str(Path(found).absolute())
    try:
        return str(setup.ensure_adb(Path("."), explicit=adb, allow_download=False,
                                    runner=runner, system=system))
    except RuntimeError as error:
        raise CompanionError(ADB_UNAVAILABLE) from error


def main(argv=None, runtime=None, data_dir=None, models_dir=None) -> int:
    args = arguments(argv)
    args.runtime = runtime
    if args.discover:
        gpu_link_discover.print_discovery(args.probe_url, args.allow_protected_port, args.json)
        return 0
    if args.reset_pairing:
        try:
            guard = InstanceGuard(args.key_dir, args.serial)
        except (OSError, CompanionError) as error:
            print("GPU Link: " + presenter_error(error), file=sys.stderr)
            return 2
        try:
            removed = KeyStore(args.key_dir, args.serial).reset()
            print("GPU Link: " + ("Saved pairing removed for this serial" if removed
                                  else "No saved pairing for this serial"), flush=True)
            return 0
        except CompanionError as error:
            print("GPU Link: " + presenter_error(error), file=sys.stderr)
            return 2
        finally:
            guard.close()
    if data_dir is None:
        try:
            from gpu_link_autosetup import data_dir as default_data_dir
        except ModuleNotFoundError as error:
            if error.name != "gpu_link_autosetup":
                raise
            data_dir = _default_data_dir(Path(__file__).resolve().parent,
                                         frozen=bool(getattr(sys, "frozen", False)))
        else:
            data_dir = default_data_dir()
    args.data_dir = Path(data_dir)
    args.models_dir = Path(models_dir) if models_dir is not None else args.data_dir / "models"
    computer_noun()  # one short local query now, never on the Tk thread or a worker later
    if args.auto_discover:
        backends = gpu_link_discover.discover(args.probe_url, args.allow_protected_port)
        if len(backends) == 1:
            url = backends[0]["url"]
            _, _, port, _ = gpu_link_discover.probe_origin(url)
            if port not in gpu_link_discover.PROTECTED_PORTS:
                args.server = gpu_link_discover.chat_url(url)
                print("GPU Link: Using discovered backend " + args.server, flush=True)
            else:
                print("GPU Link: Skipping automatic selection of protected backend " + url, flush=True)
    try:
        args.adb = resolve_launch_adb(args.adb)
    except CompanionError as error:
        print("GPU Link: " + presenter_error(error), file=sys.stderr)
        return 2
    if not args.serials:
        try:
            args.serial = select_serial(args.adb)
            if args.serial is None:
                print("GPU Link: Waiting for exactly one authorized USB phone", flush=True)
            while args.serial is None:
                time.sleep(2)
                args.serial = select_serial(args.adb)
        except KeyboardInterrupt:
            print("GPU Link: Stopped while waiting for a USB phone", flush=True)
            return 130
        except CompanionError as error:
            print("GPU Link: " + presenter_error(error), file=sys.stderr)
            return 2
    selected_serials = args.serials if args.serials else (args.serial,)
    guards = []
    try:
        for serial in selected_serials:
            guards.append(InstanceGuard(args.key_dir, serial))
    except (OSError, CompanionError) as error:
        for guard in reversed(guards):
            guard.close()
        print("GPU Link: " + presenter_error(error), file=sys.stderr)
        return 2
    try:
        root, tk = None, None
        headless = args.headless
        if not headless:
            try:
                import tkinter as tk
                root = tk.Tk()
                root.title("OPOS GPU Link")
            except Exception:
                if root is not None:
                    try:
                        root.destroy()
                    except Exception:
                        pass
                root, tk = None, None
                headless = True
                print("GPU Link: Window unavailable. Continuing in the terminal.", flush=True)
        if headless:
            app = (MultiCompanion(args, None, None, headless=True) if len(selected_serials) > 1
                   else Companion(args, None, None, headless=True))
        else:
            try:
                app = (MultiCompanion(args, root, tk, headless=False) if len(selected_serials) > 1
                       else Companion(args, root, tk, headless=False))
            except tk.TclError:
                try:
                    root.destroy()
                except Exception:
                    pass
                root, tk = None, None
                headless = True
                print("GPU Link: Window unavailable. Continuing in the terminal.", flush=True)
                app = (MultiCompanion(args, root, tk, headless=True) if len(selected_serials) > 1
                       else Companion(args, root, tk, headless=True))
        old_handlers = {}
        if headless:
            for sig in (signal.SIGINT, signal.SIGTERM):
                old_handlers[sig] = signal.getsignal(sig)
                signal.signal(sig, lambda _signum, _frame: app.stop())
        try:
            app.run()
        finally:
            for sig, previous in old_handlers.items():
                signal.signal(sig, previous)
        return 0 if app.cleanup_ok and getattr(app, "window_stop_timed_out", False) is not True else 3
    finally:
        for guard in reversed(guards):
            guard.close()


if __name__ == "__main__":
    raise SystemExit(main())
