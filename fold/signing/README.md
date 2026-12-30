# Origami signing

Origami (package `dev.dawnofwar911.foldlauncher`) is signed with
[APK Signature Scheme v3 key rotation](https://source.android.com/docs/security/features/apksigning/v3#key-rotation),
so the phone keeps updating in place (no uninstall, layout and settings kept) while every key that
was ever public is retired.

**No key file is in this repo.** The signing key, its password and the rotation lineage are
GitHub Actions secrets.

| Key | Role | Certificate SHA-256 |
|---|---|---|
| `fold-ci` | **Retired**, rollback disabled. Original Fold Launcher CI key (its keystore and password were public). First entry of the lineage. | `C7:77:03:D6:AC:E6:DE:1F:3A:4D:9F:18:7D:47:64:98:70:20:54:F7:AC:03:49:F4:EB:3D:E2:6B:D9:EA:DB:2E` |
| `origami-release` | **Retired**, rollback disabled. Its encrypted keystore was committed here. | `71:16:A6:5A:30:DD:2C:CF:3C:D3:69:6C:65:73:F3:73:C7:A5:B5:FF:46:4D:81:6F:58:47:68:92:A6:DE:0F:FF` |
| `origami-release-2` | **Current** v3 signer (RSA 4096, alias `origami2`). Never committed. | `56:D4:D1:B3:33:6F:2C:F5:DB:43:7A:ED:DD:35:6D:E0:35:F0:2C:1C:1C:27:84:A7:4E:EF:6F:37:85:0E:B4:97` |

## Secrets

| Secret | What it holds |
|---|---|
| `ORIGAMI_SIGNING_KEYSTORE_B64` | `origami-release-2` PKCS12 keystore, base64 |
| `ORIGAMI_SIGNING_KEY_PASSWORD` | Its store and key password (also kept in Alex's password vault) |
| `ORIGAMI_SIGNING_LINEAGE_B64` | Proof-of-rotation lineage `fold-ci` → `origami-release` → `origami-release-2`, base64 (public data, kept as a secret for convenience) |

Never put a key or password in the repo, a log or a command-line literal: the workflow passes the
password with `--ks-pass env:...`. Losing the keystore or its password means losing the ability to
ship updates that install in place, so keep the vault copy.

## How CI signs (`.github/workflows/fold.yml`)

1. Gradle builds the release APK signed with the debug key (no `keystore.properties` in CI).
2. "Sign APK" decodes the keystore and lineage into `RUNNER_TEMP` and re-signs the APK with
   `apksigner sign --lineage ... --min-sdk-version 28 --rotation-min-sdk-version 28`, **v3 only**
   (v1/v2 would be signed with the oldest key in the lineage, the public `fold-ci`). Android 9+ is
   required.
3. `apksigner verify --print-certs` and `apksigner lineage --print-certs` run; the build fails
   unless there is exactly one v3 signer, `origami-release-2`, and the lineage is exactly
   `fold-ci` → `origami-release` → `origami-release-2` with rollback disabled on both retired keys.
4. The signing material is deleted when the job ends.

A phone with any earlier Origami build accepts the new one because the lineage proves each key handed
over to the next. Since both retired keys lost rollback, **an APK signed with `fold-ci` or
`origami-release` can no longer update Origami** once a build signed by `origami-release-2` is installed.

## Builds without the secrets

Pull requests from forks get no repository secrets. Those builds warn and stay debug-signed; the APK
will **not** install over Origami. A local Gradle build is the same.

## Apps that trust Origami's signature

Pin with `PackageManager.hasSigningCertificate(packageName, sha256, CERT_INPUT_SHA256)` or
`SigningInfo.getSigningCertificateHistory()` (both honour the lineage) and accept the
`origami-release-2` digest above.

## Rotating again

Extend the current lineage, never start a fresh one:
`apksigner rotate --in lineage.bin --out lineage-next.bin --old-signer --ks origami-release-2.p12 ... --set-rollback false --new-signer --ks <next key> ...`,
store the new keystore, password and lineage in the secrets above, update `KEY_ALIAS` and the digests
in the workflow, and update the pins in apps that trust Origami.
