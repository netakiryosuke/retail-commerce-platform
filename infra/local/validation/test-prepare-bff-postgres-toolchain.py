#!/usr/bin/env python3
"""Run negative preflight checks without downloads, staging or real services."""
from pathlib import Path
import subprocess

SCRIPT = Path(__file__).resolve().with_name("prepare-bff-postgres-toolchain.sh")


def require_failure(extra, expected):
    result = subprocess.run(
        ["/usr/bin/env", "-i", "PATH=/usr/bin:/bin", *extra,
         "/bin/bash", "--noprofile", "--norc", str(SCRIPT), "unexpected"],
        capture_output=True, text=True, timeout=5,
    )
    if result.returncode != 1 or result.stdout or result.stderr != expected + "\n":
        raise AssertionError("preflight did not reject input as expected")


def run():
    # Extra argument is a second independent stop before staging, even if an
    # environment check regresses. These synthetic values never request execution.
    prefix = "BFF toolchain preparation: "
    require_failure([], prefix + "no arguments or external cache are accepted")
    for extra in (
        ["BASH_ENV=/dev/null"],
        ["ENV=/dev/null"],
        ["TAR_OPTIONS=--verbose"],
        ["XZ_OPT=-v"],
        ["XZ_DEFAULTS=-v"],
        ["TMPDIR=/tmp"],
        ["HOME=/tmp"],
        ["PATH=/bin"],
        ["BASH_FUNC_fixture_probe%%=() { :; }"],
    ):
        require_failure(extra, prefix + "clean caller environment required")
    print("BFF toolchain preflight checks passed: 10")


if __name__ == "__main__":
    run()
