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
import os
import sys
from urllib.parse import urlsplit
from xml.etree.ElementTree import Element, ElementTree, SubElement

proxy = urlsplit(os.environ.get("HTTPS_PROXY") or os.environ["https_proxy"])
if proxy.scheme not in ("http", "https") or not proxy.hostname or not proxy.port:
    raise SystemExit("Unsupported HTTPS proxy; configure Maven explicitly.")
if proxy.username or proxy.password or proxy.query or proxy.fragment:
    raise SystemExit("Credentialed/extended proxy is not copied; configure Maven explicitly.")
settings = Element("settings")
proxies = SubElement(settings, "proxies")
for scheme in ("http", "https"):
    entry = SubElement(proxies, "proxy")
    for key, value in (
        ("id", f"environment-{scheme}"),
        ("active", "true"),
        ("protocol", scheme),
        ("host", proxy.hostname),
        ("port", str(proxy.port)),
        ("nonProxyHosts", "localhost|127.0.0.1"),
    ):
        SubElement(entry, key).text = value
ElementTree(settings).write(sys.argv[1], encoding="utf-8", xml_declaration=True)
PY
    settings_args=(-s "$temporary/settings.xml")
fi
export MAVEN_OPTS="${MAVEN_OPTS:-} -Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts"
"$MAVEN_HOME/bin/mvn" "${settings_args[@]}" "-Dmaven.repo.local=$cache/repository" "$@"
