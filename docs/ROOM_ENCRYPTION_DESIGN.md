# Room Database Encryption — Technical Design (FIX 5, Round 2)

Status: **design only — not implemented in this round.** No dependency, schema,
or migration changes are made by this document. Implementation requires a
separate reviewed change.

## 1. Current state

- Room `2.6.1` (`app/build.gradle.kts`), database `jarvis_ai_db`, version 2,
  explicit `MIGRATION_1_2`, no destructive fallback (`JarvisDatabase.kt`).
- Tables: `chat_messages` (full JARVIS + MAYA history), `memory_facts`
  (JARVIS / MAYA / COMMON scopes), `app_usage`, `research_reports` — all
  stored as plaintext SQLite in app-private storage.
- `android:allowBackup="false"` (`AndroidManifest.xml`) already prevents
  backup extraction; residual exposure is an unlocked/rooted device,
  forensic extraction, or device sharing.
- The Gemini API key is already Keystore-encrypted via
  `EncryptedSharedPreferences` (`SecureConfigStore`) — the passphrase design
  below reuses that trust anchor.

## 2. Option A (recommended): SQLCipher file-level encryption

Library: `net.sqlcipher:sqlcipher-android` (native, LGPLv3/commercial dual
license — license review required before adoption), integrated with Room via
`SupportOpenHelperFactory` (`SQLCipherSupportOpenHelper` /
`androidx.sqlite.db.SupportSQLiteOpenHelper` supplied by
`net.sqlcipher:database-sqlcipher` + `room-runtime`).

### 2.1 Passphrase management (Keystore-wrapped)

1. On first launch after enabling, generate a random 32-byte passphrase
   (`SecureRandom`).
2. Wrap it with an Android Keystore AES-GCM key
   (`KeyGenParameterSpec`, `PURPOSE_ENCRYPT|DECRYPT`, no user-presence
   requirement so background services work): store `IV || ciphertext` as
   Base64 in a dedicated SharedPreferences file (`jarvis_db_key_prefs`).
   Only ciphertext is ever on disk; the plaintext passphrase exists only in
   memory.
3. On each launch: unwrap in memory, pass `char[]` to SQLCipher factory,
   zero the array afterwards. Never derive the DB key directly from a device
   user secret (no lock-screen binding — the app must work after reboot
   before first unlock is acceptable for this threat model; note DE→CE
   storage nuance: keep prefs/DB in credential-encrypted storage as today).
4. Keystore key invalidation (lock-screen reset, key purge): the wrapped
   passphrase becomes undecryptable → treated as crypto-shredding. Recovery
   path (§3.4) must be designed before enabling.

### 2.2 Compatibility

- Room 2.6.1 works with SQLCipher via `Room.databaseBuilder(...).openHelperFactory(...)`;
  DAOs, entities, schema export, and `MIGRATION_1_2` are unchanged.
- SQLCipher database user-version handling: SQLCipher stores its own header;
  Room schema validation (identity hash) still applies.
- APK size: native libs per ABI (~+2–4 MB total with ABI splits). Confirm
  the Sherpa AAR + SQLCipher `.so` packaging coexist (no duplicate `libsqlcipher`
  symbols expected).
- Instrumented `MigrationTest` and JDBC `MigrationJdbcTest` need an
  encrypted-DB variant (plaintext JDBC test can no longer open the file —
  keep a pre-encryption fixture DB for the v1→v2 leg, §3).

## 3. Existing v2 database migration (copy → verify → swap, rollback-safe)

Run once, gated by a `db_encryption_state` marker (in SecureConfigStore):

1. **Prepare:** if plaintext `jarvis_ai_db` exists and marker ∉ {`done`},
   generate/unwrap passphrase; build encrypted DB at `jarvis_ai_db.enc`
   (temp name) with the same Room schema version (2).
2. **Copy:** stream-copy every table (`chat_messages`, `memory_facts`,
   `app_usage`, `research_reports` + indexes) inside a single transaction
   per table; preserve all columns verbatim — persona `JARVIS`/`MAYA`
   histories and memory scopes (`JARVIS`/`MAYA`/`COMMON`) are ordinary
   columns, so file-level encryption preserves namespaces transparently.
3. **Verify:** row counts per table + spot checksums (e.g. `COUNT(*)`,
   `SUM(LENGTH(...))`), reopen temp DB with passphrase, run Room identity
   validation by opening via the real `JarvisDatabase` factory pointed at
   the temp file.
4. **Swap:** atomically rename `jarvis_ai_db` → `jarvis_ai_db.plain.bak`,
   temp → `jarvis_ai_db`; fsync directory; set marker `done`.
5. **Rollback:** any failure before swap completes → delete temp, keep
   plaintext DB untouched, marker unset (retry next launch). Failure after
   rename but before marker: on next launch, if `jarvis_ai_db.plain.bak`
   exists and marker ≠ `done`, attempt open of current DB; if it fails,
   restore backup. Keep `.plain.bak` until the user completes one successful
   launch + confirms history visible, then delete it (explicit user-visible
   step — silently deleting the only backup is not acceptable).
6. **Downgrade warning:** older app versions cannot open the encrypted DB.
   Rollback to a pre-encryption build requires the kept `.plain.bak`
   (document this in release notes; the current "fails loudly, never
   destructive" posture must be preserved — no `fallbackToDestructiveMigration`).

### 3.1 Recovery cases

| Case | Behaviour |
|---|---|
| Crash during copy | Temp deleted next launch; plaintext DB intact |
| Crash during swap window | Backup-restore path above |
| Keystore key invalidated | Wrapped passphrase lost → DB unrecoverable by design (crypto-shred). Mitigation option: escrow a second wrapped copy under a Keystore key with `setInvalidatedByBiometricEnrollment(false)`; document the tradeoff explicitly before enabling |
| Corrupt encrypted file | Room/SQLCipher throws → surface error, offer restore from `.plain.bak` if present; never auto-wipe |

## 4. Option B (rejected for now): column-level AES-GCM

Encrypt sensitive columns (`content`, `fact`, `summary`, `sourcesJson`)
via TypeConverters with a Keystore AES key. No new dependency, but:
`searchMemoriesForScope` (LIKE queries), persona/timestamp indexes, and
ordering semantics break or leak metadata on encrypted columns; partial.
File-level (Option A) is the cleaner fit for this schema. Revisit only if
the SQLCipher license/native size is unacceptable.

## 5. Performance & dependency implications

- SQLCipher: per-page AES-256 + HMAC; typical overhead 5–15% on small OLTP
  workloads — negligible for chat-history sizes here (thousands of rows).
  WAL mode is supported by SQLCipher; keep Room defaults.
- Dependencies to add (implementation round only): `net.sqlcipher:sqlcipher-android`
  (+ transitive `database-sqlcipher`). Pin versions; verify against Room 2.6.1
  (sqlcipher-android 4.5.x/4.6.x line) and Android API levels in use.
- License: LGPLv3 obligations (dynamic linking of the `.so` is satisfied by
  normal Android packaging; obtain legal review).
- No paid service or API key is involved.

## 6. Implementation checklist (future round)

1. License + version review; add dependency behind the same PR discipline.
2. `DbKeyManager` (generate/wrap/unwrap/zero passphrase) + unit tests with a
   fake Keystore cipher abstraction.
3. Builder wiring: `openHelperFactory(SQLCipherSupportOpenHelperFactory(passphrase))`
   when marker = `done`; plaintext otherwise.
4. Migration worker (§3) + instrumented tests: v1 plaintext → v2 plaintext →
   v2 encrypted, namespace isolation re-verified on the encrypted DB,
   crash-at-each-step fault injection, downgrade/restore path.
5. Device verification: upgrade from current production build with real
   JARVIS+MAYA data; reboot-before-unlock behaviour; Keystore invalidation
   drill.
