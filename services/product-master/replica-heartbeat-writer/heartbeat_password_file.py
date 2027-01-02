import os
import stat
import unicodedata
from contextlib import contextmanager
from pathlib import Path
from typing import Iterator


class HeartbeatPasswordFileError(RuntimeError):
    pass


def _private_file(metadata: os.stat_result, owner_uid: int) -> bool:
    return (
        stat.S_ISREG(metadata.st_mode)
        and stat.S_IMODE(metadata.st_mode) == 0o400
        and metadata.st_uid == owner_uid
        and metadata.st_nlink == 1
        and metadata.st_size > 0
    )


def _identity(metadata: os.stat_result) -> tuple[int, ...]:
    return (
        metadata.st_dev, metadata.st_ino, metadata.st_mode, metadata.st_uid,
        metadata.st_gid, metadata.st_nlink, metadata.st_size,
        metadata.st_mtime_ns, metadata.st_ctime_ns,
    )


@contextmanager
def _open_parent(path: Path) -> Iterator[int]:
    flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW | os.O_CLOEXEC
    directory = os.open("/", flags)
    try:
        for component in path.parts[1:-1]:
            child = os.open(component, flags, dir_fd=directory)
            os.close(directory)
            directory = child
        yield directory
    finally:
        os.close(directory)


def _read_password_file(path: Path, owner_uid: int) -> str:
    if owner_uid == 0 or not path.is_absolute() or path.anchor != "/" or ".." in path.parts or not path.name:
        raise HeartbeatPasswordFileError("Heartbeat password file rejected")

    with _open_parent(path) as directory:
        before = os.stat(path.name, dir_fd=directory, follow_symlinks=False)
        if not _private_file(before, owner_uid):
            raise HeartbeatPasswordFileError("Heartbeat password file rejected")
        descriptor = os.open(
            path.name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC,
            dir_fd=directory,
        )
        try:
            opened = os.fstat(descriptor)
            if _identity(before) != _identity(opened):
                raise HeartbeatPasswordFileError("Heartbeat password file rejected")
            with os.fdopen(descriptor, "rb", closefd=False) as password_file:
                raw = password_file.read(opened.st_size + 1)
            if len(raw) != opened.st_size or _identity(opened) != _identity(os.fstat(descriptor)):
                raise HeartbeatPasswordFileError("Heartbeat password file rejected")
            with _open_parent(path) as current_directory:
                current = os.stat(path.name, dir_fd=current_directory, follow_symlinks=False)
            if _identity(opened) != _identity(current):
                raise HeartbeatPasswordFileError("Heartbeat password file rejected")
        finally:
            os.close(descriptor)

    password = raw.decode("utf-8", errors="strict")
    if any(unicodedata.category(character) in {"Cc", "Zl", "Zp"} for character in password):
        raise HeartbeatPasswordFileError("Heartbeat password file rejected")
    return password


def read_password_file(path: Path) -> str:
    try:
        return _read_password_file(path, os.geteuid())
    except (OSError, ValueError, OverflowError, HeartbeatPasswordFileError):
        pass
    raise HeartbeatPasswordFileError("Heartbeat password file rejected")
