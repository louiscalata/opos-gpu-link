"""Downloaded and copied setup files: checksums, archives and concurrent runs."""
import contextlib
import hashlib
import io
import os
import tempfile
import threading
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import gpu_link_autosetup as a
import gpu_link_phone_setup as ps


class Response(io.BytesIO):
    headers = {}


class SetupFiles(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        quiet = patch("builtins.print")
        quiet.start()
        self.addCleanup(quiet.stop)
        online = patch.object(a, "is_offline", return_value=False)
        online.start()
        self.addCleanup(online.stop)

    def test_no_download_refuses_a_corrupt_copied_archive_without_fetching(self):
        gpu = {"backend": "vulkan", "vendor": "AMD"}
        for name in a.llama_archive_names("Linux", "x86_64", gpu):
            (self.folder / name).write_bytes(b"corrupt")
        with patch.object(a, "find_llama_server", return_value=None), \
                patch.object(a, "ensure_bundled_llama_archives", return_value=None), \
                patch.object(a.urllib.request, "urlopen") as fetch, \
                self.assertRaisesRegex(RuntimeError, "downloads are disabled"):
            a.ensure_llama_server(self.folder, gpu, system="Linux", machine="x86_64", allow_download=False)
        fetch.assert_not_called()

    def test_an_unsafe_zip_entry_stops_extraction_before_anything_is_written(self):
        archive = self.folder / "bad.zip"
        with zipfile.ZipFile(archive, "w") as z:
            z.writestr("good.txt", "ok")
            z.writestr("../../evil.txt", "no")
        with self.assertRaisesRegex(RuntimeError, "unsafe path"):
            a.extract(archive, self.folder / "out")
        self.assertFalse((self.folder / "out" / "good.txt").exists())

    @unittest.skipIf(os.name == "nt", "POSIX directory modes")
    def test_a_read_only_directory_entry_is_applied_after_its_files(self):
        archive = self.folder / "read-only.zip"
        with zipfile.ZipFile(archive, "w") as z:
            entry = zipfile.ZipInfo("sub/")
            entry.external_attr = 0o40555 << 16
            z.writestr(entry, "")
            z.writestr("sub/file.txt", "hi")
        target = self.folder / "out"
        self.addCleanup(lambda: (target / "sub").is_dir() and os.chmod(target / "sub", 0o755))
        a.extract(archive, target)
        self.assertEqual((target / "sub" / "file.txt").read_text(), "hi")

    def test_a_second_download_of_the_same_file_waits_for_the_first(self):
        data = b"model" * 100
        digest = hashlib.sha256(data).hexdigest()
        dest = self.folder / "model.gguf"
        fetching, release, results = threading.Event(), threading.Event(), []

        def fetch(*_args, **_kwargs):
            fetching.set()
            release.wait(10)
            return contextlib.closing(Response(data))

        def download():
            results.append(a.download("https://example.invalid/model", dest, "model", digest))

        with patch.object(a.urllib.request, "urlopen", side_effect=fetch) as urlopen:
            first, second = threading.Thread(target=download), threading.Thread(target=download)
            first.start()
            self.assertTrue(fetching.wait(10))
            second.start()
            second.join(0.5)
            self.assertTrue(second.is_alive())
            release.set()
            first.join(10)
            second.join(10)
        self.assertEqual(urlopen.call_count, 1)
        self.assertEqual(results, [dest, dest])

    def test_a_damaged_verification_sidecar_is_checked_again(self):
        target = self.folder / "model.gguf"
        target.write_bytes(b"hello")
        a._sidecar(target).write_bytes(b"\xff\xfe\x00")
        self.assertTrue(a.verified_file(target, hashlib.sha256(b"hello").hexdigest()))

    def test_a_replaced_file_of_the_same_size_is_copied_again(self):
        source, copy = self.folder / "new.gguf", self.folder / "old.gguf"
        source.write_bytes(b"AAAA")
        copy.write_bytes(b"BBBB")
        self.assertTrue(ps.copy_file(source, copy))
        self.assertEqual(copy.read_bytes(), b"AAAA")
        self.assertFalse(ps.copy_file(source, copy))


if __name__ == "__main__":
    unittest.main()
