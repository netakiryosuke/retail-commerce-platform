#!/usr/bin/env bash
set -euo pipefail
umask 077

[[ $# -ge 1 ]] || { printf 'usage: maven-local.sh <writable-maven-cache> [maven arguments...]\n' >&2; exit 2; }
[[ "$(id -u)" != 0 ]] || { printf 'run as an unprivileged user\n' >&2; exit 2; }
: "${RETAIL_VALIDATION_HOME:?source the verified validation tools env.sh first}"
export JAVA_HOME="$RETAIL_VALIDATION_HOME/jdk25"
export MAVEN_HOME="$RETAIL_VALIDATION_HOME/apache-maven-3.10.3"
export PATH="$JAVA_HOME/bin:$MAVEN_HOME/bin:$RETAIL_VALIDATION_HOME/node-v26.15.1-linux-x64/bin:/usr/bin:/bin"
requested_cache=$1
shift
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

safe_ancestry(cache)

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
safe_ancestry(cache)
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
# Restrict this verification helper to the repository's known checks. Never inherit arbitrary JVM
# agent/transport/cache settings, and do not accept other Maven configuration files or property overrides.
python3 - "$cache/repository" "$@" <<'PY'
import os
import pathlib
import re
import stat
import sys

repository = pathlib.Path(sys.argv[1])
owner = os.getuid()
flags = {
    "-B", "--batch-mode", "-ntp", "--no-transfer-progress", "-U", "--update-snapshots",
    "-o", "--offline", "-q", "--quiet", "-e", "--errors", "-v", "--version", "-C", "--strict-checksums",
    "--ignore-transitive-repositories",
}
goals = {"clean", "test", "verify", "package"}
harness = "io.github.netakiryosuke:spring-api-harness-maven-plugin:0.6.0:"
goals.update(harness + name for name in (
    "catalog", "check", "check-build", "check-java-sql", "check-resources@migrations", "check-diff",
))
properties = {"test", "harness.repository", "harness.base", "harness.head"}

for argument in sys.argv[2:]:
    if argument in flags or argument in goals:
        continue
    if not argument.startswith("-D") or "=" not in argument:
        raise SystemExit("Unsupported Maven argument for the local verification helper")
    key, value = argument[2:].split("=", 1)
    if key in properties and value and not any(ord(character) < 32 or ord(character) == 127 for character in value):
        continue
    if key != "argLine" or not value.startswith("-javaagent:"):
        raise SystemExit("Unsupported Maven property for the local verification helper")

    agent = pathlib.Path(value[len("-javaagent:"):])
    if not agent.is_absolute() or ".." in agent.parts or any(character.isspace() for character in str(agent)):
        raise SystemExit("Mockito agent must be an exact private repository artifact")
    try:
        relative = agent.relative_to(repository)
    except ValueError:
        raise SystemExit("Mockito agent must be inside the private Maven repository") from None
    parts = relative.parts
    if (len(parts) != 5 or parts[:3] != ("org", "mockito", "mockito-core")
            or not re.fullmatch(r"[0-9]+(?:\.[0-9]+)+", parts[3])
            or parts[4] != f"mockito-core-{parts[3]}.jar"):
        raise SystemExit("Only the declared Mockito core jar may be used as the local startup agent")
    entry = agent.lstat()
    if not stat.S_ISREG(entry.st_mode) or entry.st_uid != owner or entry.st_nlink != 1:
        raise SystemExit("Mockito agent must be a private regular single-link artifact")

# Existing services use only --ignore-transitive-repositories in .mvn/maven.config.
# Do not run source-provided JVM/extension overrides through this helper.
current = pathlib.Path.cwd()
for ancestor in (current, *current.parents):
    dot_mvn = ancestor / ".mvn"
    if dot_mvn.is_symlink():
        raise SystemExit("Maven configuration directory must not be a symlink")
    if dot_mvn.is_dir():
        if (dot_mvn / "jvm.config").exists() or (dot_mvn / "jvm.config").is_symlink():
            raise SystemExit("Project JVM configuration is not supported by the local verification helper")
        if (dot_mvn / "extensions.xml").exists() or (dot_mvn / "extensions.xml").is_symlink():
            raise SystemExit("Project Maven extensions are not supported by the local verification helper")
        config = dot_mvn / "maven.config"
        if config.is_symlink() or (config.exists() and not config.is_file()):
            raise SystemExit("Maven configuration must be a regular file")
        if config.is_file():
            if any(line.strip() not in ("", "--ignore-transitive-repositories")
                   for line in config.read_text(encoding="utf-8").splitlines()):
                raise SystemExit("Unsupported project Maven configuration")
        break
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
    if proxy.scheme != "http" or not host or not port:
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
env -u MAVEN_ARGS -u MAVEN_OPTS -u JAVA_TOOL_OPTIONS -u JDK_JAVA_OPTIONS -u _JAVA_OPTIONS \
    -u MAVEN_PROJECTBASEDIR -u MAVEN_CONFIG -u MAVEN_USER_HOME -u MAVEN_EXT_CLASS_PATH \
    -u MAVEN_DEBUG_OPTS -u MAVEN_CMD_LINE_ARGS -u NODE_OPTIONS -u NODE_PATH -u CLASSPATH -u JDK_JAVAC_OPTIONS \
    MAVEN_SKIP_RC=true MAVEN_OPTS="-Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts" \
    "$MAVEN_HOME/bin/mvn" "${settings_args[@]}" "$@" "-Dmaven.repo.local=$cache/repository"
