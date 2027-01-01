# #53 pinned Psycopg RawCursor / TLS manual fixture

This is a disposable test-only reproduction of the technical result in [#53 comment 8293159604](https://github.com/netakiryosuke/retail-commerce-platform/issues/53#issuecomment-8293159604). It uses **no real or shared database**, no production connection factory, no container, no daemon registration, and no changes to dependency manifests. Do not use on a machine with shared/demo/production services. No credentials are accepted from the caller. It does not repeat the actual source migration or logical replication contract verified by #428: the synthetic database uses the exact existing heartbeat column contract and a sentinel private table, to isolate RawCursor and transport behavior.

Prerequisites:
- Independently checksum-verified #205 PostgreSQL 17.12 distribution (bin, libpq directory, share). Re-run the approved bootstrap before use. The fixture does not itself prove that distribution's integrity; it checks the version and loaded library inside that verified distribution.
- Linux nonroot dedicated user, private canonical parent directory (mode 0700), trusted Python 3.12 executable and fixed system /usr/bin/openssl.
- PyPI official wheel files already downloaded and independently verified using the hashes in run.py. No pip/network/install operation is performed by this fixture. It rechecks both hashes and extracts them only inside its private temporary directory.

Run from the reviewed exact checkout, using absolute canonical paths (no symlink components); set the variables in the calling shell from the newly verified release, not an application or actual service environment.

```sh
env -i PATH=/usr/bin:/bin LC_ALL=C.UTF-8 \
  /absolute/path/to/python3.12 -I -S \
  services/product-master/src/test/resources/replica-heartbeat-rawcursor/run.py \
  "$RETAIL_PG_BIN" "$RETAIL_PG_LIB" "$RETAIL_PG_SHARE" \
  /private/downloads/psycopg-3.3.11-py3-none-any.whl \
  /private/downloads/typing_extensions-4.15.0-py3-none-any.whl \
  /private/0700-fixture-parent
```

The launch environment must contain exactly the two listed variables. The script re-execs the isolated interpreter with only its fixed libpq directory and pure-Python backend, uses a private temporary HOME/TMPDIR, and refuses unrelated PG/Python/loader/proxy variables. Only a fresh temporary PostgreSQL process, explicit TCP loopback, random nondefault port, empty unix_socket_directories, generated synthetic TLS keys/certificates and secrets are used. The fixture checks the process identity, postmaster pidfile and same authenticated administrator connection before every administrative mutation. No raw errors, connection strings, credentials or fixture file contents are printed.

Expected positive checks: exact wheel/library versions, verify-full / SAN / SCRAM / channel_binding=require and same DB/role/TLS, fixed RawCursor bind to existing #417 transaction adapter, single commit, rollback on missing commit, overflow rejection. Negative checks: wrong CA, SAN, non-TLS, wrong database, wrong password (each followed by positive control), ACL private SELECT/INSERT/DELETE/stream UPDATE denied with insufficient privilege. Verify heartbeat remains unchanged by errors and close the owned server. A cleanup ownership failure retains the private fixture; do not stop unrelated processes or remove other data. This candidate is not a claim of successful execution. Real driver adoption, environment support matrix, operational secret delivery/rotation, deployment identity, supervisor, EC readiness and provisioning/Compose remain separate.
