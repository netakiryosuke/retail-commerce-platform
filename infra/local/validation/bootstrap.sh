#!/usr/bin/env bash
set -euo pipefail
umask 077

die() { printf 'validation bootstrap: %s\n' "$*" >&2; exit 1; }

[[ "$(id -u)" != 0 ]] || die 'run as an unprivileged user, not root'
[[ $# == 1 ]] || die 'usage: bootstrap.sh <writable-cache-directory>'
[[ "$(uname -m)" == x86_64 ]] || die 'Debian 13 x86_64 is required'
[[ -r /etc/os-release ]] || die 'cannot identify OS'
# The extraction layout and shared libraries below are for Debian 13.
. /etc/os-release
[[ "${ID:-}" == debian && "${VERSION_ID:-}" == 13 ]] || die 'Debian 13 is required'
for cmd in curl sha256sum sha512sum tar unzip dpkg-deb realpath stat python3 cmp mktemp flock timeout; do
    command -v "$cmd" >/dev/null || die "required command not found: $cmd"
done
owner=$(id -u)
private_directory() {
    [[ -d "$1" && ! -L "$1" ]] || die "not a real cache directory: $1"
    [[ "$(stat -c '%u:%a' -- "$1")" == "$owner:700" ]] || die "cache directory must be owned with mode 0700: $1"
}
private_file() {
    [[ -f "$1" && ! -L "$1" ]] || die "not a regular cache file: $1"
    [[ "$(stat -c '%u:%a:%h' -- "$1")" == "$owner:600:1" ]] || die "cache file must be owned with mode 0600 and one link: $1"
}

caller_cache=$(python3 - "$1" <<'PY'
import os
import pathlib
import stat
import sys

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

raw = sys.argv[1]
if any(ord(character) < 32 or ord(character) == 127 for character in raw) or ".." in pathlib.Path(raw).parts:
    raise SystemExit("cache path must not contain control characters or parent traversal")
path = pathlib.Path(os.path.abspath(raw))
safe_ancestry(path)
try:
    path.mkdir(mode=0o700)
except FileExistsError:
    pass
entry = path.lstat()
if not stat.S_ISDIR(entry.st_mode) or entry.st_uid != os.getuid() or stat.S_IMODE(entry.st_mode) != 0o700:
    raise SystemExit("caller cache must be a real owned private 0700 directory")
safe_ancestry(path)
print(path)
PY
)
private_directory "$caller_cache"
cache="$caller_cache/retail-validation-v1"
[[ ! -L "$cache" ]] || die 'cache namespace must not be a symlink'
mkdir -p -- "$cache"
private_directory "$cache"
lock="$cache/.bootstrap.lock"
if [[ -e "$lock" || -L "$lock" ]]; then private_file "$lock"; fi
exec {lock_fd}>>"$lock"
private_file "$lock"
flock -x "$lock_fd"
downloads="$cache/downloads"
release="$cache/release"
[[ ! -L "$downloads" && ! -L "$release" ]] || die 'unexpected symlink in cache'
mkdir -p -- "$downloads"
private_directory "$downloads"
work=$(mktemp -d "$cache/.bootstrap-XXXXXXXX")
private_directory "$work"
cleanup() { rm -rf -- "$work"; }
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# Pinned archives, not a live "latest" selection. Kafka's SHA-512 was checked against
# archive.apache.org/dist/kafka/4.2.2/kafka_2.13-4.2.2.tgz.sha512.
cat > "$work/sources.tsv" <<'SOURCES'
sha256	760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0	OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz	https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz
sha256	2de8fb0ea3128cf57d070602a2aa05821647943e1e09bd36f29eb1f7b2bd935d	apache-maven-3.10.3-bin.zip	https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.10.3/apache-maven-3.10.3-bin.zip
sha256	382e7f8a496c242fcfa2063d23d7904cb5b0629a6cb059e26548f047511e41ae	node-v26.15.1-linux-x64.tar.xz	https://nodejs.org/dist/v26.15.1/node-v26.15.1-linux-x64.tar.xz
sha256	2668ac3b86df262d3ee1356ab90610606d2648ef7f0cce7b718d62be52e9f9cd	keycloak-26.8.4.tar.gz	https://github.com/keycloak/keycloak/releases/download/26.8.4/keycloak-26.8.4.tar.gz
sha512	acb9961f7ec72f5ff1544afdfbcca39030f2c9ca0d80e8466cf961bd83ae2030bafc28d2577f3f1a099b39c06e6252b8886c1eaf6477f2a2aca8be8b68c0b25e	kafka_2.13-4.2.2.tgz	https://archive.apache.org/dist/kafka/4.2.2/kafka_2.13-4.2.2.tgz
sha256	72443dcedfa0bdfa79dafdf414c18498b89929eeee1555e987c87154f3082fea	postgresql-17_17.12-0+deb13u1_amd64.deb	https://deb.debian.org/debian/pool/main/p/postgresql-17/postgresql-17_17.12-0+deb13u1_amd64.deb
sha256	53466b127f3f6e95c7a30352db7fcdd7b83d2143a03efbdcd005032b5047aa83	postgresql-client-17_17.12-0+deb13u1_amd64.deb	https://deb.debian.org/debian/pool/main/p/postgresql-17/postgresql-client-17_17.12-0+deb13u1_amd64.deb
sha256	b93ae6e06672919c28eb018e7e13af34f1a94fc357f21e28488d339faf53ec98	libpq5_17.12-0+deb13u1_amd64.deb	https://deb.debian.org/debian/pool/main/p/postgresql-17/libpq5_17.12-0+deb13u1_amd64.deb
sha256	3effad373d85df1bb998bb88a5768aa3b8cf715a2e0e7a4723d384240169aa80	chromium-headless-shell_156.0.8078.79-1~deb13u1_amd64.deb	https://deb.debian.org/debian/pool/main/c/chromium/chromium-headless-shell_156.0.8078.79-1~deb13u1_amd64.deb
sha256	29d9a33123bcc5aba47746eb89a72d973bf7a737e3820425c7496904f7235fbd	chromium-common_156.0.8078.79-1~deb13u1_amd64.deb	https://deb.debian.org/debian/pool/main/c/chromium/chromium-common_156.0.8078.79-1~deb13u1_amd64.deb
SOURCES

verify_archive() {
    local algorithm=$1 expected=$2 file=$3 actual
    private_file "$file"
    case "$algorithm" in
        sha256) actual=$(sha256sum < "$file") ;;
        sha512) actual=$(sha512sum < "$file") ;;
        *) die "unknown digest algorithm: $algorithm" ;;
    esac
    [[ "${actual%% *}" == "$expected" ]] || die "checksum mismatch: $file (cached archives are never overwritten)"
}

while IFS=$'\t' read -r algorithm expected filename url; do
    [[ "$filename" != */* && "$url" == https://* ]] || die 'invalid pinned archive record'
    target="$downloads/$filename"
    if [[ -e "$target" || -L "$target" ]]; then
        verify_archive "$algorithm" "$expected" "$target"
    else
        printf 'Downloading %s\n' "$filename"
        temporary="$work/$filename"
        curl --disable --fail --location --silent --show-error --proto '=https' --proto-redir '=https' \
            --retry 3 --connect-timeout 20 --max-time 900 --output "$temporary" "$url"
        verify_archive "$algorithm" "$expected" "$temporary"
        mv -T --no-clobber -- "$temporary" "$target"
        [[ ! -e "$temporary" ]] || die "archive publication collision: $target"
        verify_archive "$algorithm" "$expected" "$target"
    fi
done < "$work/sources.tsv"

shopt -s dotglob nullglob
for archive in "$downloads"/*; do
    private_file "$archive"
    known=false
    while IFS=$'\t' read -r _ _ filename _; do
        if [[ "${archive##*/}" == "$filename" ]]; then known=true; break; fi
    done < "$work/sources.tsv"
    [[ "$known" == true ]] || die 'unexpected entry in archive cache'
done
shopt -u dotglob nullglob

# Compute the expected manifest from independently extracted, pinned archives rather than trusting
# a writable receipt alongside the cached executables. File/link identity is checked without following symlinks.
manifest() {
    python3 - "$1" <<'PY'
import hashlib
import json
import os
import pathlib
import stat
import sys

root = pathlib.Path(sys.argv[1])
owner = os.getuid()
entries = []
hardlink_groups = {}


def walk(path, relative):
    entry = path.lstat()
    if entry.st_uid != owner:
        raise SystemExit("installation entry has unexpected owner")
    mode = stat.S_IMODE(entry.st_mode)
    if stat.S_ISDIR(entry.st_mode):
        entries.append([relative, "directory", mode])
        for child in sorted(path.iterdir(), key=lambda item: item.name):
            child_relative = child.name if relative == "." else relative + "/" + child.name
            walk(child, child_relative)
    elif stat.S_ISLNK(entry.st_mode):
        entries.append([relative, "symlink", mode, os.readlink(path)])
    elif stat.S_ISREG(entry.st_mode):
        descriptor = os.open(path, os.O_RDONLY | os.O_NOFOLLOW)
        with os.fdopen(descriptor, "rb") as stream:
            checked = os.fstat(stream.fileno())
            if (entry.st_dev, entry.st_ino, entry.st_mode, entry.st_uid, entry.st_nlink) != (
                checked.st_dev, checked.st_ino, checked.st_mode, checked.st_uid, checked.st_nlink
            ):
                raise SystemExit("installation entry changed during verification")
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        entries.append([relative, "file", mode, digest, entry.st_nlink])
        hardlink_groups.setdefault((entry.st_dev, entry.st_ino), []).append((relative, entry.st_nlink))
    else:
        raise SystemExit("installation contains unexpected special file")


walk(root, ".")
groups = []
for group in hardlink_groups.values():
    if any(count != len(group) for _, count in group):
        raise SystemExit("installation contains a hardlink outside its tree")
    if len(group) > 1:
        groups.append(sorted(relative for relative, _ in group))
json.dump({"entries": entries, "hardlinks": sorted(groups)}, sys.stdout, ensure_ascii=True, sort_keys=True)
sys.stdout.write("\n")
PY
}

write_env() {
    cat > "$1/env.sh" <<'ENV'
# Source with Bash. All tools are extracted into this release; runtime data belongs elsewhere.
export RETAIL_VALIDATION_HOME="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
export JAVA_HOME="$RETAIL_VALIDATION_HOME/jdk25"
export MAVEN_HOME="$RETAIL_VALIDATION_HOME/apache-maven-3.10.3"
export RETAIL_PG_BIN="$RETAIL_VALIDATION_HOME/postgresql-17.12/usr/lib/postgresql/17/bin"
export RETAIL_PG_SHARE="$RETAIL_VALIDATION_HOME/postgresql-17.12/usr/share/postgresql/17"
export RETAIL_PG_LIB="$RETAIL_VALIDATION_HOME/postgresql-17.12/usr/lib/x86_64-linux-gnu"
export RETAIL_KAFKA_HOME="$RETAIL_VALIDATION_HOME/kafka_2.13-4.2.2"
export RETAIL_KEYCLOAK_HOME="$RETAIL_VALIDATION_HOME/keycloak-26.8.4"
export RETAIL_CHROMIUM_HEADLESS_SHELL="$RETAIL_VALIDATION_HOME/chromium-156/usr/lib/chromium/chromium-headless-shell"
export PATH="$JAVA_HOME/bin:$MAVEN_HOME/bin:$RETAIL_VALIDATION_HOME/node-v26.15.1-linux-x64/bin:$PATH"
# Scope LD_LIBRARY_PATH to PostgreSQL commands; do not override JVM/native libraries globally.
ENV
}

check_versions() (
    # Start every version probe from a private empty HOME/cwd with no inherited JVM,
    # Maven, Node, Keycloak or Kafka options and a trusted system/tool PATH.
    export PATH=/usr/bin:/bin
    . "$1/env.sh"
    local output version_home
    version_home=$(mktemp -d "$work/.version-home-XXXXXXXX")
    private_directory "$version_home"
    cd -- "$version_home"
    local -a clean_environment=(env -i "PATH=$PATH" "JAVA_HOME=$JAVA_HOME"
        "HOME=$version_home" "TMPDIR=$version_home" "MAVEN_PROJECTBASEDIR=$version_home"
        "MAVEN_SKIP_RC=true" "LANG=C.UTF-8" "LC_ALL=C.UTF-8")
    output=$("${clean_environment[@]}" "$JAVA_HOME/bin/java" -version 2>&1) || die 'JDK version command failed'
    [[ "$output" == *'Temurin-25.0.5.1+2'* ]] || die 'unexpected JDK version'
    output=$("${clean_environment[@]}" "$MAVEN_HOME/bin/mvn" --version 2>&1) || die 'Maven version command failed'
    [[ "$output" == *'Apache Maven 3.10.3'* ]] || die 'unexpected Maven version'
    [[ "$("${clean_environment[@]}" "$RETAIL_VALIDATION_HOME/node-v26.15.1-linux-x64/bin/node" --version)" == v26.15.1 ]] \
        || die 'unexpected Node version'
    output=$("${clean_environment[@]}" timeout 30 "$RETAIL_KEYCLOAK_HOME/bin/kc.sh" --version 2>&1) || die 'Keycloak version command failed'
    [[ "$output" == *'26.8.4'* ]] || die 'unexpected Keycloak version'
    output=$("${clean_environment[@]}" KAFKA_OPTS=-XX:-UseBASE64Intrinsics timeout 30 "$RETAIL_KAFKA_HOME/bin/kafka-topics.sh" --version 2>&1) || die 'Kafka version command failed'
    [[ "$output" == *'4.2.2'* ]] || die 'unexpected Kafka version'
    for executable in postgres psql initdb; do
        output=$("${clean_environment[@]}" "LD_LIBRARY_PATH=$RETAIL_PG_LIB" "$RETAIL_PG_BIN/$executable" --version 2>&1) || die "PostgreSQL version command failed: $executable"
        [[ "$output" == *'17.12'* ]] || die "unexpected PostgreSQL version: $executable"
    done
    output=$("${clean_environment[@]}" timeout 20 "$RETAIL_CHROMIUM_HEADLESS_SHELL" --version 2>&1) || die 'Chromium headless shell version command failed'
    [[ "$output" == *'156.0.8078.79'* ]] || die 'unexpected Chromium headless shell version'
)

# The existing receipt is metadata only; authenticate it and its payload against a clean extraction.
if [[ -e "$release" ]]; then
    private_directory "$release"
    private_directory "$release/tools"
    private_file "$release/sources.tsv"
    private_file "$release/installed.sha256"
    shopt -s dotglob nullglob
    release_entries=("$release"/*)
    [[ ${#release_entries[@]} == 3 ]] || die 'unexpected cached release metadata'
    shopt -u dotglob nullglob
    cmp -s "$work/sources.tsv" "$release/sources.tsv" || die 'existing release source manifest differs'
fi

stage="$work/release"
payload="$stage/tools"
mkdir -p "$payload/jdk25" "$payload/postgresql-17.12" "$payload/chromium-156"
tar -xzf "$downloads/OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz" --strip-components=1 -C "$payload/jdk25"
unzip -q "$downloads/apache-maven-3.10.3-bin.zip" -d "$payload"
tar -xJf "$downloads/node-v26.15.1-linux-x64.tar.xz" -C "$payload"
tar -xzf "$downloads/keycloak-26.8.4.tar.gz" -C "$payload"
tar -xzf "$downloads/kafka_2.13-4.2.2.tgz" -C "$payload"
for archive in postgresql-17_17.12-0+deb13u1_amd64.deb postgresql-client-17_17.12-0+deb13u1_amd64.deb libpq5_17.12-0+deb13u1_amd64.deb; do
    dpkg-deb --extract "$downloads/$archive" "$payload/postgresql-17.12"
done
for archive in chromium-headless-shell_156.0.8078.79-1~deb13u1_amd64.deb chromium-common_156.0.8078.79-1~deb13u1_amd64.deb; do
    dpkg-deb --extract "$downloads/$archive" "$payload/chromium-156"
done
write_env "$payload"
check_versions "$payload"
cp -- "$work/sources.tsv" "$stage/sources.tsv"
manifest "$payload" > "$stage/installed.sha256"

if [[ -e "$release" ]]; then
    # The fresh extraction was version-checked from verified archives. The old release is still unexecuted.
    cmp -s "$stage/installed.sha256" "$release/installed.sha256" || die 'stored receipt differs from pinned clean extraction'
    manifest "$release/tools" > "$work/current.sha256"
    cmp -s "$stage/installed.sha256" "$work/current.sha256" || die 'cached payload differs from pinned clean extraction'
    check_versions "$release/tools"
    manifest "$release/tools" > "$work/after-version.sha256"
    cmp -s "$stage/installed.sha256" "$work/after-version.sha256" || die 'cached version check changed installed files'
else
    mv -T --no-clobber -- "$stage" "$release"
    [[ ! -e "$stage" ]] || die 'release publication collision'
fi

printf 'Verified local validation tools: %s\n' "$release/tools"
printf 'Source with Bash: source %q\n' "$release/tools/env.sh"
