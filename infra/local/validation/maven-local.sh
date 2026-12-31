#!/usr/bin/env bash
set -euo pipefail
umask 077

[[ $# -ge 1 ]] || { printf 'usage: maven-local.sh <writable-maven-cache> [maven arguments...]\n' >&2; exit 2; }
[[ "$(id -u)" != 0 ]] || { printf 'run as an unprivileged user\n' >&2; exit 2; }
: "${RETAIL_VALIDATION_HOME:?source the verified validation tools env.sh first}"
cache=$1
shift
mkdir -p -- "$cache"
cache=$(realpath -- "$cache")
[[ -w "$cache" ]] || { printf 'Maven cache is not writable\n' >&2; exit 2; }
[[ -x "$MAVEN_HOME/bin/mvn" && -x "$JAVA_HOME/bin/java" ]] || { printf 'verified Maven/JDK not found\n' >&2; exit 2; }
[[ -r /etc/ssl/certs/java/cacerts ]] || { printf 'system Java truststore unavailable\n' >&2; exit 2; }

# Dot's configured HTTPS proxy can be invocation-scoped. Generate settings in this invocation
# from the already-authorized credential-free proxy instead of persisting a port in the toolchain.
temporary=$(mktemp -d "$cache/.maven-proxy-XXXXXXXX")
trap 'rm -rf -- "$temporary"' EXIT
settings_args=()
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
    settings_args=(-s "$temporary/settings.xml")
fi
export MAVEN_OPTS="${MAVEN_OPTS:-} -Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts"
"$MAVEN_HOME/bin/mvn" "${settings_args[@]}" "-Dmaven.repo.local=$cache/repository" "$@"
