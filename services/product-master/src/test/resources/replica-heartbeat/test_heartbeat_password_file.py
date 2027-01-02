import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

WRITER = Path(__file__).resolve().parents[4] / "replica-heartbeat-writer"

sys.path.insert(0, str(WRITER))

from heartbeat_password_file import HeartbeatPasswordFileError, read_password_file


@unittest.skipIf(os.geteuid() == 0, "専用非root UIDで実施する")
class HeartbeatPasswordFileTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.directory = Path(self.temporary.name)
        self.path = self.directory / "password"

    def write_password(self, value=b"synthetic-fixture", mode=0o400, path=None):
        target = self.path if path is None else path
        if target.exists():
            target.chmod(0o600)
        target.write_bytes(value)
        target.chmod(mode)

    def assert_rejected(self, path=None):
        with self.assertRaisesRegex(HeartbeatPasswordFileError, "^Heartbeat password file rejected$") as result:
            read_password_file(self.path if path is None else path)
        self.assertIsNone(result.exception.__context__)

    def test_preserves_raw_utf8_and_spaces(self):
        """空白、引用符、バックスラッシュ、非ASCII文字を改変しない。"""
        value = "  合成 ' \\ 🔑  "
        self.write_password(value.encode("utf-8"))
        self.assertEqual(read_password_file(self.path), value)

    def test_rejects_empty_malformed_or_control_content(self):
        """空、不正UTF-8、制御文字と行区切りを拒否する。"""
        for value in (b"", b"\xff", b"\xed\xa0\x80", b"a\x00", b"a\n", b"a\r", b"a\t", b"a\x7f",
                      "a\u0085".encode(), "a\u2028".encode(), "a\u2029".encode()):
            with self.subTest():
                self.write_password(value)
                self.assert_rejected()

    def test_rejects_wrong_permissions(self):
        """専用UIDの読み取り専用0400以外を拒否する。"""
        for mode in (0o600, 0o440, 0o404, 0o444, 0o000, 0o500, 0o4400):
            with self.subTest(mode=mode):
                self.write_password(mode=mode)
                self.assert_rejected()

    def test_rejects_wrong_owner_and_root(self):
        """実ファイルのownerと実効UIDの不一致、およびrootを拒否する。"""
        self.write_password()
        for uid in (os.geteuid() + 1, 0):
            with self.subTest(uid=uid), patch("heartbeat_password_file.os.geteuid", return_value=uid):
                self.assert_rejected()

    def test_rejects_missing_nonregular_and_relative_paths(self):
        """欠損、directory、FIFO、曖昧なパスを開かない。"""
        self.assert_rejected()
        self.path.mkdir()
        self.assert_rejected()
        self.path.rmdir()
        os.mkfifo(self.path, 0o400)
        self.assert_rejected()
        self.assert_rejected(Path("password"))
        self.assert_rejected(self.directory / ".." / self.directory.name / "password")

    def test_rejects_leaf_and_parent_symlinks(self):
        """ファイルと親ディレクトリのsymlinkを拒否する。"""
        self.write_password()
        alias = self.directory / "alias"
        alias.symlink_to(self.path)
        self.assert_rejected(alias)
        nested = self.directory / "nested"
        nested.mkdir()
        parent_alias = nested / "parent-alias"
        parent_alias.symlink_to(self.directory, target_is_directory=True)
        self.assert_rejected(parent_alias / "password")

    def test_rejects_hardlinks(self):
        """同一inodeに別経路のあるファイルを拒否する。"""
        self.write_password()
        os.link(self.path, self.directory / "alias")
        self.assert_rejected()

    def test_rejects_replacement_between_stat_and_open(self):
        """検査とopenの間の通常ファイル置換でも値を返さない。"""
        self.write_password()
        replacement = self.directory / "replacement"
        self.write_password(b"synthetic-other", path=replacement)
        original_open = os.open

        def replace_before_open(path, flags, *args, **kwargs):
            if path == self.path.name:
                os.replace(replacement, self.path)
            return original_open(path, flags, *args, **kwargs)

        with patch("heartbeat_password_file.os.open", side_effect=replace_before_open):
            self.assert_rejected()

    def test_rejects_replacement_after_open(self):
        """読み取り完了時に名前の向き先が変わった場合は拒否する。"""
        self.write_password()
        replacement = self.directory / "replacement"
        self.write_password(b"synthetic-other", path=replacement)
        original_fstat = os.fstat
        checks = 0

        def replace_after_fstat(descriptor):
            nonlocal checks
            metadata = original_fstat(descriptor)
            checks += 1
            if checks == 2:
                os.replace(replacement, self.path)
            return metadata

        with patch("heartbeat_password_file.os.fstat", side_effect=replace_after_fstat):
            self.assert_rejected()

    def test_rejects_parent_directory_replacement_after_open(self):
        """親directoryの置換時に旧descriptorを成功扱いしない。"""
        self.write_password()
        original_directory = self.directory / "active"
        original_directory.mkdir()
        original_path = original_directory / "password"
        self.path.rename(original_path)
        replacement_directory = self.directory / "replacement"
        replacement_directory.mkdir()
        self.write_password(b"synthetic-other", path=replacement_directory / "password")
        original_fstat = os.fstat
        checks = 0

        def replace_parent_after_fstat(descriptor):
            nonlocal checks
            metadata = original_fstat(descriptor)
            checks += 1
            if checks == 2:
                original_directory.rename(self.directory / "old")
                replacement_directory.rename(original_directory)
            return metadata

        with patch("heartbeat_password_file.os.fstat", side_effect=replace_parent_after_fstat):
            self.assert_rejected(original_path)

    def test_rejects_in_place_mutation_after_open(self):
        """同じinodeの権限変更と内容更新も拒否する。"""
        self.write_password()
        original_fstat = os.fstat
        checks = 0

        def mutate_after_fstat(descriptor):
            nonlocal checks
            metadata = original_fstat(descriptor)
            checks += 1
            if checks == 1:
                self.write_password(b"synthetic-change")
            return metadata

        with patch("heartbeat_password_file.os.fstat", side_effect=mutate_after_fstat):
            self.assert_rejected()


if __name__ == "__main__":
    unittest.main()
