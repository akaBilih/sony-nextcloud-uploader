# Requirements added during the project

Additions and changes to the brief in [CLAUDE.md](../CLAUDE.md), in the order they were agreed.
Until CLAUDE.md is updated, this file wins where the two disagree.

## 2026-12-04: TLS approach (after stage 0)

- **Main path:** the bundled, relocated BouncyCastle client, TLS 1.3/1.2: about 1-2.7 s per handshake on the camera
  (0.0.8, monotonic clock). See `SecureConnections` and `BcTlsConnection`.
- **Fallback:** the platform TLS stack (`SSLSocket`) with TLS 1.2 forced on and our own TrustManager (same roots,
  `CertificateValidator`, camera clock, hostname): 3-7 s. Used only when BouncyCastle cannot negotiate.
  A rejected certificate never falls back.
- An earlier version of this section had it the other way round, based on wall-clock timings that were wrong.
- **Roots:** Mozilla's root store (curl's `cacert.pem`, 113 TLS server roots, since 0.0.6), loaded lazily: only the
  root a chain needs is read. Refresh with `tools/update-roots.ps1`.
  Never the camera's own system store (from 2012, out of date).
- **Later, from config.json:** extra roots or a pinned server key per server (design only for now).

Measurements and the reasons are in [stage0.md](stage0.md).

## 2026-12-04: several servers and accounts (for stage 3, config)

- The config can hold **several Nextcloud servers** (usually one) and **several users per server**.
- An **account** is a server plus a user, with that user's app password.
- Each **rule** points to one account and a target folder on it:
  `{id, account, start_date, end_date (nullable), remote_folder, include: [jpg, arw, video]}`.
- Proposal, to confirm: the ledger records which account (and rule) each file was uploaded to, so the same
  photo can go to two accounts when two rules match it.
- Not implemented yet. More points may be added before stage 3.
