#!/usr/bin/env bash
# Candidate preparation step for #470; does not start PostgreSQL or run application code.
# The trusted caller MUST clear the environment before starting Bash:
# /usr/bin/env -i PATH=/usr/bin:/bin /bin/bash --noprofile --norc prepare-bff-postgres-toolchain.sh
# Bash may process BASH_ENV/imported functions before the script can check them;
# these checks are a fail-closed preflight, not a substitute for the clean invocation.
set -euo pipefail
umask 077
die() { printf 'BFF toolchain preparation: %s\n' "$1" >&2; exit 1; }

[[ "${PATH:-}" == /usr/bin:/bin && "$(builtin declare -F)" == 'declare -f die' ]] \
    || die 'clean caller environment required'
while IFS= read -r variable; do
    case "$variable" in
        PATH|PWD|SHLVL|_) ;;
        *) die 'clean caller environment required' ;;
    esac
done < <(builtin compgen -e)
export PATH=/usr/bin:/bin

[[ $# == 0 ]] || die 'no arguments or external cache are accepted'
[[ "$(id -u)" != 0 ]] || die 'non-root runner required'
[[ "$(uname -m)" == x86_64 ]] || die 'x86_64 required'
. /etc/os-release
[[ "${ID:-}" == debian && "${VERSION_ID:-}" == 13 ]] || die 'Debian 13 required'
for cmd in curl sha256sum tar dpkg-deb stat mktemp timeout; do
    command -v "$cmd" >/dev/null || die 'required system tool missing'
done
[[ -d /tmp && ! -L /tmp && "$(stat -c '%u:%a' /tmp)" == 0:1777 ]] || die 'private staging requires root-owned sticky /tmp'
root=$(mktemp -d /tmp/retail-bff-toolchain-XXXXXXXX)
identity=$(stat -c '%d:%i:%u:%a' -- "$root")
[[ "$identity" == *":$(id -u):700" ]] || die 'unexpected staging owner or mode'
complete=false
cleanup() {
    if [[ "$complete" == false && -d "$root" && ! -L "$root" &&
          "$(stat -c '%d:%i:%u:%a' -- "$root")" == "$identity" ]]; then
        rm -rf -- "$root"
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
mkdir -- "$root/archives" "$root/tools" "$root/home"
cd -- "$root/home"
clean=(/usr/bin/env -i PATH=/usr/bin:/bin HOME="$root/home" TMPDIR="$root/home" LANG=C LC_ALL=C TZ=UTC)

# Exact subset of infra/local/validation/bootstrap.sh (#205).
# No inherited curl config/proxy/CA overrides, no cache, no floating release.
while IFS=$'\t' read -r digest filename url; do
    target="$root/archives/$filename"
    "${clean[@]}" curl --disable --fail --location --silent --show-error --proto '=https' --proto-redir '=https' \
        --tlsv1.2 --retry 2 --connect-timeout 20 --max-time 300 --output "$target" "$url" \
        > /dev/null 2>&1 || die 'pinned HTTPS download failed'
    [[ -f "$target" && ! -L "$target" && "$(stat -c '%u:%a:%h' -- "$target")" == "$(id -u):600:1" ]] \
        || die 'unexpected archive identity'
    actual=$(sha256sum < "$target")
    [[ "${actual%% *}" == "$digest" ]] || die 'pinned archive digest mismatch'
done <<'SOURCES'
382e7f8a496c242fcfa2063d23d7904cb5b0629a6cb059e26548f047511e41ae	node-v26.15.1-linux-x64.tar.xz	https://nodejs.org/dist/v26.15.1/node-v26.15.1-linux-x64.tar.xz
72443dcedfa0bdfa79dafdf414c18498b89929eeee1555e987c87154f3082fea	postgresql-17_17.12-0+deb13u1_amd64.deb	https://deb.debian.org/debian/pool/main/p/postgresql-17/postgresql-17_17.12-0+deb13u1_amd64.deb
53466b127f3f6e95c7a30352db7fcdd7b83d2143a03efbdcd005032b5047aa83	postgresql-client-17_17.12-0+deb13u1_amd64.deb	https://deb.debian.org/debian/pool/main/p/postgresql-17/postgresql-client-17_17.12-0+deb13u1_amd64.deb
b93ae6e06672919c28eb018e7e13af34f1a94fc357f21e28488d339faf53ec98	libpq5_17.12-0+deb13u1_amd64.deb	https://deb.debian.org/debian/pool/main/p/postgresql-17/libpq5_17.12-0+deb13u1_amd64.deb
SOURCES
# Fresh extraction only; never execute or reuse an existing caller-provided installation.
payload="$root/tools"
mkdir -- "$payload/postgresql-17.12"
"${clean[@]}" tar -xJf "$root/archives/node-v26.15.1-linux-x64.tar.xz" -C "$payload" >/dev/null 2>&1 \
    || die 'Node archive extraction failed'
for archive in postgresql-17_17.12-0+deb13u1_amd64.deb postgresql-client-17_17.12-0+deb13u1_amd64.deb libpq5_17.12-0+deb13u1_amd64.deb; do
    "${clean[@]}" dpkg-deb --extract "$root/archives/$archive" "$payload/postgresql-17.12" >/dev/null 2>&1 \
        || die 'PostgreSQL archive extraction failed'
done
pg_bin="$payload/postgresql-17.12/usr/lib/postgresql/17/bin"
pg_lib="$payload/postgresql-17.12/usr/lib/x86_64-linux-gnu"
node="$payload/node-v26.15.1-linux-x64/bin/node"
output=$("${clean[@]}" timeout 10 "$node" --version 2>/dev/null) || die 'Node compatibility check failed'
[[ "$output" == v26.15.1 ]] || die 'unexpected Node version'
for executable in postgres initdb pg_ctl pg_controldata psql; do
    output=$("${clean[@]}" LD_LIBRARY_PATH="$pg_lib" timeout 10 "$pg_bin/$executable" --version 2>/dev/null) \
        || die 'PostgreSQL library or executable compatibility check failed'
    [[ "$output" =~ (^|[[:space:]])17\.12($|[[:space:]]) ]] || die 'unexpected PostgreSQL version'
done
# The caller must keep this fresh directory private, mount the tools read-only into
# the separately approved offline runner, and discard it after use. No env file.
complete=true
printf '%s\n' "$root"
