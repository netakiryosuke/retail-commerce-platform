# #37 real Keycloak probe (local only)

Requires the checksum-verified clean tools release created/reverified by [#205 bootstrap](https://github.com/netakiryosuke/retail-commerce-platform/commit/d8c012d03a832838d48aea7ac6b7a92a9d9a8e60): Keycloak 26.8.4, Temurin 25.0.5.1+2 and Node 26.15.1. Run that reviewed bootstrap immediately before this probe in the approved validation checkout; its independent extraction and pinned hashes, not the presence of a local receipt, establish distribution integrity. The probe accepts only the resulting private `release/tools` directory and refuses a nonempty Keycloak source data directory. Also requires system Python 3, OpenSSL and `ss`. Port 3444 must be free.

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

All TCP and UDP listeners reported for the owned Keycloak process group are checked for loopback binding at startup and through the test; the callback listener is explicitly loopback. The dedicated process group is stopped and checked even if the group leader exits; temporary data is discarded only after cleanup. The probe provisions only the local synthetic fixture users with independent ephemeral passwords, enrolls real OTP through actual Keycloak login forms and starts new cookie sessions. It uses actual authorization-code + PKCE/state/nonce exchange and verifies signed tokens against the exact #210 StaffKeycloakTokens implementation. It also checks actual refresh, role isolation, bad password/OTP, minimum ACR, direct grant, no-role and real wrong-client signed-token rejection. No raw tokens, credentials, QR seeds, form URLs, or Keycloak logs appear in output.

This is an HTTP-form integration probe against a real Keycloak instance, not a browser/BFF/session-store/Back-channel logout acceptance test. It does not activate any application auth route. Any stage failure stops the probe; it is not an instruction to weaken token validation or TLS. Actual execution is required before treating the fixture or MFA/claims as verified.
