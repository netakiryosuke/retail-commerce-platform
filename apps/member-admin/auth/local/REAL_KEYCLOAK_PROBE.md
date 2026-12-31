# #37 real Keycloak probe (local only)

Requires an already verified clean Keycloak 26.8.4 distribution, its supported Java runtime, Node 26.15.1, installed member-admin dependencies, Python 3, OpenSSL and `ss`. Select a new writable private test directory via `TMPDIR` and set `KEYCLOAK_HOME` to the verified **distribution**, not a running installation. The script refuses any nonempty source data directory. Port 3444 must be free.

```sh
# From an exact-checkout of this candidate. No existing Keycloak instance is used.
cd apps/member-admin
npm ci
KEYCLOAK_HOME=/path/to/verified/keycloak-26.8.4 python3 auth/local/test-keycloak-staff.py
```

The probe copies the verified distribution to its own temporary area, imports the staff fixture, generates a local HTTPS callback certificate and trusts it only in the test HTTP client, verifies hostname/issuer/listener and process ownership, provisions only the local synthetic fixture users with independent ephemeral passwords, enrolls real OTP through actual Keycloak login forms and starts new cookie sessions. It uses actual authorization-code + PKCE/state/nonce exchange and verifies signed tokens against the exact #210 StaffKeycloakTokens implementation. It also checks actual refresh, role isolation, bad password/OTP, minimum ACR, direct grant, no-role and real wrong-client signed-token rejection. The process is exclusively owned and terminated before its temporary area is discarded. No raw tokens, credentials, QR seeds, form URLs, or Keycloak logs appear in output.

This is an HTTP-form integration probe against a real Keycloak instance, not a browser/BFF/session-store/Back-channel logout acceptance test. It does not activate any application auth route. Any stage failure stops the probe; it is not an instruction to weaken token validation or TLS. Actual execution is required before treating the fixture or MFA/claims as verified.
