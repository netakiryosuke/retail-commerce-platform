# #37 real Keycloak probe (local only)

Requires the checksum-verified clean tools release created/reverified by [#205 bootstrap](https://github.com/netakiryosuke/retail-commerce-platform/commit/d8c012d03a832838d48aea7ac6b7a92a9d9a8e60): Keycloak 26.8.4, Temurin 25.0.5.1+2 and Node 26.15.1. Run that reviewed bootstrap immediately before this probe in the approved validation checkout; its independent extraction and pinned hashes, not the presence of a local receipt, establish distribution integrity. The probe accepts only the resulting private `release/tools` directory and refuses a nonempty Keycloak source data directory. Also requires system Python 3, OpenSSL and readable process/network procfs. Procfs proof is mandatory; `ss` is supplemental if netlink is available. Port 3444 must be free.

```sh
# From an exact-checkout of this candidate; first install locked member-admin dependencies
# using the verified Node distribution and the usual approved npm verification process.
cd apps/member-admin
npm ci
# Set TOOLS to the exact bootstrap-verified .../release/tools absolute path.
# A new mode-0700 directory owned by this user is required.
probe_parent="$(mktemp -d -p /path/to/private/writable/workspace staff-probe.XXXXXXXX)"
/usr/bin/env -i PATH=/usr/bin:/bin LC_ALL=C.UTF-8 \
  RETAIL_VALIDATION_HOME="$TOOLS" TMPDIR="$probe_parent" \
  /usr/bin/python3 -I auth/local/test-keycloak-staff.py
rmdir "$probe_parent"
```

The probe copies the verified Keycloak distribution to its own temporary area, imports the staff fixture and generates a local HTTPS callback certificate trusted only by the test HTTP client with hostname verification. It starts every subprocess with an explicit environment allowlist, an absolute verified Java/Node path or fixed system executable path, an isolated working directory and private HOME/TMPDIR. Keycloak receives only its disposable bootstrap credential and local dev-file DB settings as additional variables; inherited JVM/Node/Quarkus options, proxy variables and application/project environment files are not used. Node verification resolves dependencies from the exact checked-out script, not from its working directory.

All TCP and UDP listeners of the owned Keycloak process group are checked for loopback binding before any readiness request and through the test; the callback socket is explicitly bound and listening on loopback. The mandatory procfs proof enumerates only the owned group's socket fd inodes, checks that its network namespace equals the probe's, correlates these with IPv4/IPv6 TCP LISTEN and bound UDP tables, and requires stable repeated ownership/listener snapshots. A target-port foreign listener or a wrongly bound owned listener fails even before readiness; only a proven absence of the owned HTTP listener is retried. `ss` is supplemental when available; missing `ss` or explicit netlink permission denial (including exit zero) never substitutes for procfs proof. Unreadable, unstable, malformed, or unowned HTTP evidence is a failure. No public bind is accepted. The server's original PID/start-time/session identity is captured and its leader is kept unreaped while checking or signaling the owned group; an exited leader cannot lead to signaling a reused group ID. Only after all other group members are gone and the original leader has exited is it reaped. A private temporary fixture is retained if identity or cleanup cannot be proven; inspect it without publishing any contents. Otherwise temporary data is discarded after cleanup. The probe provisions only the local synthetic fixture users with independent ephemeral passwords, enrolls real OTP through actual Keycloak login forms and starts new cookie sessions. It uses actual authorization-code + PKCE/state/nonce exchange and verifies signed tokens against the exact #210 StaffKeycloakTokens implementation. It also checks actual refresh, role isolation, bad password/OTP, minimum ACR, direct grant, no-role and real wrong-client signed-token rejection. No raw tokens, credentials, QR seeds, form URLs, or Keycloak logs appear in output.

This is an HTTP-form integration probe against a real Keycloak instance, not a browser/BFF/session-store/Back-channel logout acceptance test. It does not activate any application auth route. Any stage failure stops the probe; it is not an instruction to weaken token validation or TLS. Actual execution is required before treating the fixture or MFA/claims as verified.

## Synthetic listener proof tests (no service)

```sh
/usr/bin/python3 -I auth/local/test-staff-listener-proof.py
```

These use private synthetic procfs tables and mocked process/ss operations to test IPv4/IPv6, socket ownership, netlink denial, permission/race failure and cleanup without starting Keycloak. The real probe reports separate fixed stage names for import and listener proof, and reports which listener proof method succeeded.
