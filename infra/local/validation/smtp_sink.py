#!/usr/bin/env python3
"""Disposable SMTP sink for synthetic mail; never forwards messages or binds non-loopback."""
import argparse
import os
import pathlib
import stat
import socketserver
import tempfile

MAX_MESSAGE_BYTES = 256 * 1024


class SmtpSink(socketserver.StreamRequestHandler):
    def handle(self):
        self.connection.settimeout(30)
        self.wfile.write(b"220 localhost synthetic SMTP sink\r\n")
        sender_seen = False
        recipient_seen = False
        while True:
            line = self.rfile.readline(4096)
            if not line:
                return
            if len(line) >= 4096 or not line.endswith(b"\n"):
                self.wfile.write(b"500 line too long\r\n")
                return
            command = line.strip().upper()
            if command.startswith((b"EHLO ", b"HELO ")):
                self.wfile.write(b"250-localhost\r\n250 SIZE 262144\r\n")
            elif command.startswith(b"MAIL FROM:"):
                sender_seen = True
                recipient_seen = False
                self.wfile.write(b"250 OK\r\n")
            elif command.startswith(b"RCPT TO:") and sender_seen:
                recipient_seen = True
                self.wfile.write(b"250 OK\r\n")
            elif command == b"DATA" and sender_seen and recipient_seen:
                self.wfile.write(b"354 end with dot on a line\r\n")
                message = bytearray()
                while True:
                    data = self.rfile.readline(MAX_MESSAGE_BYTES + 1)
                    if not data:
                        return
                    if data in (b".\r\n", b".\n"):
                        break
                    if len(message) + len(data) > MAX_MESSAGE_BYTES:
                        self.wfile.write(b"552 message too large\r\n")
                        return
                    message.extend(data[1:] if data.startswith(b"..") else data)
                with tempfile.NamedTemporaryFile(
                    dir=self.server.capture_directory, prefix="synthetic-", suffix=".eml", delete=False
                ) as capture:
                    capture.write(message)
                sender_seen = False
                recipient_seen = False
                self.wfile.write(b"250 stored locally\r\n")
            elif command == b"RSET":
                sender_seen = False
                recipient_seen = False
                self.wfile.write(b"250 OK\r\n")
            elif command == b"NOOP":
                self.wfile.write(b"250 OK\r\n")
            elif command == b"QUIT":
                self.wfile.write(b"221 bye\r\n")
                return
            else:
                self.wfile.write(b"503 command not supported or out of sequence\r\n")


def safe_ancestry(path):
    owner = os.getuid()
    for parent in reversed(path.parents):
        entry = parent.lstat()
        if not stat.S_ISDIR(entry.st_mode) or entry.st_uid not in (0, owner):
            raise SystemExit("cache ancestry must be real directories owned by root or the current user")
        mode = stat.S_IMODE(entry.st_mode)
        if mode & 0o022:
            if parent != pathlib.Path("/tmp") or entry.st_uid != 0 or not mode & stat.S_ISVTX:
                raise SystemExit("cache ancestry must not be group/other writable")
            child = parent / path.relative_to(parent).parts[0]
            if child != path:
                child_entry = child.lstat()
                if (not stat.S_ISDIR(child_entry.st_mode) or child_entry.st_uid != owner
                        or stat.S_IMODE(child_entry.st_mode) != 0o700):
                    raise SystemExit("a sticky tmp ancestor needs an owned private immediate child")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("capture_directory", type=pathlib.Path)
    args = parser.parse_args()
    if os.getuid() == 0:
        parser.error("run as an unprivileged user")
    if ".." in args.capture_directory.parts:
        parser.error("capture directory must not contain parent traversal components")
    capture_directory = pathlib.Path(os.path.abspath(args.capture_directory))
    if any(ord(character) < 32 or ord(character) == 127 for character in str(args.capture_directory)):
        parser.error("capture path must not contain control characters")
    safe_ancestry(capture_directory)
    try:
        capture_directory.mkdir(mode=0o700)
    except FileExistsError:
        pass
    entry = capture_directory.lstat()
    if not stat.S_ISDIR(entry.st_mode) or stat.S_IMODE(entry.st_mode) != 0o700 or entry.st_uid != os.getuid():
        parser.error("capture directory must be an owned private 0700 directory")
    safe_ancestry(capture_directory)
    if any(capture_directory.iterdir()):
        parser.error("capture directory must be empty and disposable")
    with socketserver.TCPServer(("127.0.0.1", 0), SmtpSink) as server:
        server.capture_directory = capture_directory
        print(server.server_address[1], flush=True)
        server.serve_forever()


if __name__ == "__main__":
    main()
