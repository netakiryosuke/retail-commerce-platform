#!/usr/bin/env bash
set -euo pipefail
umask 077

[[ $# -ge 1 ]] || { printf 'usage: maven-local.sh <writable-maven-cache> [maven arguments...]\n' >&2; exit 2; }
[[ "$(id -u)" != 0 ]] || { printf 'run as an unprivileged user\n' >&2; exit 2; }
: "${RETAIL_VALIDATION_HOME:?source the verified validation tools env.sh first}"
requested_cache=$1
shift
for argument in "$@"; do
    case "$argument" in
        -Dmaven.repo.local*|-s*|--settings*|-gs*|--global-settings*)
            printf 'Maven cache/settings overrides are not allowed in this helper\n' >&2
            exit 2 ;;
    esac
done
python3 - <<'PY'
import os
import shlex
try:
    arguments = shlex.split(os.environ.get("MAVEN_ARGS", ""))
except ValueError:
    raise SystemExit("Invalid Maven environment arguments") from None
if any(argument.startswith(("-Dmaven.repo.local", "-s", "-gs", "--settings", "--global-settings"))
       for argument in arguments) or "-Dmaven.repo.local" in os.environ.get("MAVEN_OPTS", ""):
    raise SystemExit("Maven environment cache/settings overrides are not allowed")
PY
cache=$(python3 - "$requested_cache" <<'PY'
import os
import pathlib
import stat
import sys

if any(ord(character) < 32 or ord(character) == 127 for character in sys.argv[1]):
    raise SystemExit("Maven cache path contains control characters")
requested = pathlib.Path(sys.argv[1])
if ".." in requested.parts:
    raise SystemExit("Maven cache must not contain parent traversal")
cache = pathlib.Path(os.path.abspath(requested))
for parent in reversed(cache.parents):
    if parent.is_symlink() or not parent.is_dir():
        raise SystemExit("Maven cache ancestors must be existing non-symlink directories")

def private_directory(path):
    try:
        path.mkdir(mode=0o700)
    except FileExistsError:
        pass
    entry = path.lstat()
    if (not stat.S_ISDIR(entry.st_mode) or entry.st_uid != os.getuid()
            or stat.S_IMODE(entry.st_mode) != 0o700):
        raise SystemExit("Maven cache/repository must be owned private 0700 directories")

private_directory(cache)
private_directory(cache / "repository")
print(cache)
PY
)
owner=$(id -u)
lock="$cache/.maven-local.lock"
if [[ -e "$lock" || -L "$lock" ]]; then
    [[ -f "$lock" && ! -L "$lock" && "$(stat -c '%u:%a:%h' -- "$lock")" == "$owner:600:1" ]] \
        || { printf 'invalid Maven cache lock\n' >&2; exit 2; }
fi
exec {lock_fd}>>"$lock"
[[ -f "$lock" && ! -L "$lock" && "$(stat -c '%u:%a:%h' -- "$lock")" == "$owner:600:1" ]] \
    || { printf 'invalid Maven cache lock\n' >&2; exit 2; }
flock -x "$lock_fd"
python3 - "$cache/repository" <<'PY'
import os
import pathlib
import stat
import sys

def verify(path):
    entry = path.lstat()
    mode = stat.S_IMODE(entry.st_mode)
    if entry.st_uid != os.getuid() or mode & 0o022:
        raise SystemExit("Maven repository entry is not privately owned")
    if stat.S_ISDIR(entry.st_mode):
        for child in path.iterdir():
            verify(child)
    elif not stat.S_ISREG(entry.st_mode) or entry.st_nlink != 1:
        raise SystemExit("Maven repository contains a symlink, hardlink or special file")

repository = pathlib.Path(sys.argv[1])
if stat.S_IMODE(repository.lstat().st_mode) != 0o700:
    raise SystemExit("Maven repository must have mode 0700")
verify(repository)
PY
[[ -x "$MAVEN_HOME/bin/mvn" && -x "$JAVA_HOME/bin/java" ]] || { printf 'verified Maven/JDK not found\n' >&2; exit 2; }
[[ -r /etc/ssl/certs/java/cacerts ]] || { printf 'system Java truststore unavailable\n' >&2; exit 2; }

# Dot's configured HTTPS proxy can be invocation-scoped. Generate settings in this invocation
# from the already-authorized credential-free proxy instead of persisting a port in the toolchain.
temporary=$(mktemp -d "$cache/.maven-proxy-XXXXXXXX")
trap 'rm -rf -- "$temporary"' EXIT
settings_args=(-s "$temporary/settings.xml")
printf '<settings/>\n' > "$temporary/settings.xml"
if [[ -n "${HTTPS_PROXY:-${https_proxy:-}}" ]]; then
    python3 - "$temporary/settings.xml" <<'PY'
import ipaddress
import os
import re
import sys
from urllib.parse import urlsplit
from xml.etree.ElementTree import Element, ElementTree, SubElement

raw_proxy = os.environ.get("HTTPS_PROXY") or os.environ["https_proxy"]
try:
    if any(character.isspace() or ord(character) < 32 or ord(character) == 127 for character in raw_proxy):
        raise ValueError()
    proxy = urlsplit(raw_proxy)
    host, port = proxy.hostname, proxy.port
    if proxy.scheme not in ("http", "https") or not host or not port:
        raise ValueError()
    if proxy.username is not None or proxy.password is not None or proxy.path or "?" in raw_proxy or "#" in raw_proxy:
        raise ValueError()
    try:
        ipaddress.ip_address(host)
    except ValueError:
        if not re.fullmatch(r"[A-Za-z0-9.-]+", host):
            raise ValueError()
except ValueError:
    raise SystemExit("Unsupported/credentialed HTTPS proxy; configure Maven explicitly.") from None
settings = Element("settings")
proxies = SubElement(settings, "proxies")
for scheme in ("http", "https"):
    entry = SubElement(proxies, "proxy")
    for key, value in (
        ("id", f"environment-{scheme}"),
        ("active", "true"),
        ("protocol", scheme),
        ("host", host),
        ("port", str(port)),
        ("nonProxyHosts", "localhost|127.0.0.1"),
    ):
        SubElement(entry, key).text = value
ElementTree(settings).write(sys.argv[1], encoding="utf-8", xml_declaration=True)
PY
fi
export MAVEN_OPTS="${MAVEN_OPTS:-} -Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts"
"$MAVEN_HOME/bin/mvn" "${settings_args[@]}" "$@" "-Dmaven.repo.local=$cache/repository"
