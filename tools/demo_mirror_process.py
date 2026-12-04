# SPDX-License-Identifier: Apache-2.0
import os
import select
import signal
import socket
import socketserver
import stat
import subprocess
import sys
import threading
import time
from contextlib import contextmanager
from pathlib import Path

ADB_ADDRESS = ("127.0.0.1", 5037)


def receive(sock, count):
    data = bytearray()
    while len(data) < count:
        chunk = sock.recv(count - len(data))
        if not chunk:
            raise EOFError
        data.extend(chunk)
    return bytes(data)


def adb_version(sock):
    sock.sendall(b"000chost:version")
    if receive(sock, 4) != b"OKAY" or receive(sock, 4) != b"0004":
        raise ValueError
    return int(receive(sock, 4), 16)


class AdbConnection(socketserver.BaseRequestHandler):
    def handle(self):
        client = self.request
        client.settimeout(2)
        try:
            size = receive(client, 4)
            service = receive(client, int(size, 16))
            if not service or service == b"host:kill":
                return
            with socket.create_connection(ADB_ADDRESS, timeout=2) as server:
                if service == b"host:version":
                    version = adb_version(server)
                    if version == self.server.protocol:
                        client.sendall(f"OKAY0004{version:04x}".encode("ascii"))
                    return
                server.sendall(size + service)
                readers = [client, server]
                while readers:
                    readable, _, _ = select.select(readers, [], [])
                    for source in readable:
                        data = source.recv(65536)
                        destination = server if source is client else client
                        if data:
                            destination.sendall(data)
                        else:
                            readers.remove(source)
                            destination.shutdown(socket.SHUT_WR)
        except (OSError, EOFError, ValueError):
            return


@contextmanager
def adb_proxy(protocol):
    with socketserver.ThreadingTCPServer(("127.0.0.1", 0), AdbConnection) as proxy:
        proxy.protocol = protocol
        proxy.daemon_threads = True
        thread = threading.Thread(target=lambda: proxy.serve_forever(poll_interval=0.05), daemon=True)
        thread.start()
        try:
            # adb treats numeric 127.0.0.1 as a remote server and cannot spawn it.
            yield {**os.environ, "ADB_SERVER_SOCKET": f"tcp:127.0.0.1:{proxy.server_address[1]}"}
        finally:
            proxy.shutdown()
            thread.join()


def private_directory(path):
    info = os.stat(path, follow_symlinks=False)
    if not stat.S_ISDIR(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077:
        return False
    for parent in Path(path).resolve().parents:
        info = parent.stat()
        if info.st_uid not in (0, os.getuid()):
            return False
        if info.st_mode & 0o022 and not info.st_mode & stat.S_ISVTX:
            return False
    return True


def serve(listener, endpoint, protocol, command, log):
    signal.signal(signal.SIGHUP, signal.SIG_IGN)
    signal.signal(signal.SIGINT, signal.SIG_IGN)
    with listener, adb_proxy(protocol) as env, open(os.devnull, "rb") as null, open(log, "w") as output:
        mirror = subprocess.Popen(command, stdin=null, stdout=subprocess.PIPE,
                                  stderr=subprocess.STDOUT, start_new_session=True, env=env)
        try:
            with mirror.stdout:
                filter_process = subprocess.Popen(
                    ["awk", r'/^INFO: [0-9]+ fps( \(\+[0-9]+ frames skipped\))?$/ {print; fflush()}'],
                    stdin=mirror.stdout, stdout=output, stderr=subprocess.DEVNULL,
                )
            listener.settimeout(0.1)
            while mirror.poll() is None:
                try:
                    connection, _ = listener.accept()
                except socket.timeout:  # noqa: UP041 (Python 3.9)
                    continue
                with connection:
                    connection.settimeout(2)
                    try:
                        operation = connection.recv(1)
                        reply = b"running"
                        if operation in (b"s", b"f"):
                            mirror.terminate()
                            try:
                                mirror.wait(timeout=1)
                            except subprocess.TimeoutExpired:
                                if operation == b"f":
                                    mirror.kill()
                                    mirror.wait()
                            if mirror.returncode is not None:
                                reply = b"stopped"
                        connection.sendall(reply)
                    except OSError:
                        continue
            filter_process.wait(timeout=1)
        finally:
            if mirror.poll() is None:
                mirror.kill()
                mirror.wait()


def start(endpoint, protocol, command):
    with socket.socket(socket.AF_UNIX) as listener:
        listener.bind(str(endpoint))
        listener.listen()
        marker = endpoint.with_suffix(".active")
        try:
            marker.touch(exist_ok=False)
            pid = os.fork()
        except OSError:
            endpoint.unlink(missing_ok=True)
            raise
        if pid == 0:
            try:
                os.setsid()
                with open(os.devnull, "r+b") as null:
                    for fd in (0, 1, 2):
                        os.dup2(null.fileno(), fd)
                serve(listener, endpoint, protocol, command, endpoint.with_suffix(".log"))
            finally:
                endpoint.unlink(missing_ok=True)
                marker.unlink(missing_ok=True)
                os._exit(0)


def request(endpoint, operation):
    marker = endpoint.with_suffix(".active")

    def absent():
        return not (endpoint.exists() or endpoint.is_symlink())

    def wait_for_exit():
        deadline = time.monotonic() + 1.25
        while not absent() or marker.exists():
            if time.monotonic() >= deadline:
                return False
            time.sleep(0.05)
        return True

    if absent():
        return 2 if marker.exists() else 1
    with socket.socket(socket.AF_UNIX) as client:
        client.settimeout(3)
        try:
            client.connect(str(endpoint))
            client.sendall(operation)
            answer = client.recv(16)
        except OSError:
            answer = b""
    if answer == b"stopped":
        return 0 if wait_for_exit() else 2
    if not answer:
        return 1 if wait_for_exit() else 2
    if answer == b"running":
        return 0 if operation == b"?" else 2
    return 2


def main():
    operation, directory, *args = sys.argv[1:]
    try:
        if operation == "record":
            print(Path(directory).resolve())
            return 0
        if operation == "protocol":
            with socket.create_connection(ADB_ADDRESS, timeout=2) as server:
                print(f"1.0.{adb_version(server)}")
            return 0
        if operation == "inspect":
            return subprocess.run(args, timeout=3).returncode
        if operation == "inventory":
            protocol, adb = args
            with adb_proxy(int(protocol)) as env:
                return subprocess.run([adb, "devices", "-l"], env=env, timeout=5).returncode
        if not private_directory(directory):
            return 2
        if operation == "private":
            return 0
        os.chdir(directory)
        slot, *command = args
        endpoint = Path(f"phone-{slot}.sock")
        if operation == "start":
            protocol, *command = command
            start(endpoint, int(protocol), command)
            return 0
        return request(endpoint, operation.encode())
    except FileNotFoundError:
        return 1
    except (OSError, EOFError, ValueError, RuntimeError, subprocess.TimeoutExpired):
        return 2


if __name__ == "__main__":
    sys.exit(main())
