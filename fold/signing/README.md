# Origami signing keys

Origami (package `dev.dawnofwar911.foldlauncher`) is signed with two keys, using
[APK Signature Scheme v3 key rotation](https://source.android.com/docs/security/features/apksigning/v3#key-rotation),
so the phone keeps updating in place (no uninstall, layout and settings kept) while the key that
matters is a private one.

| File | Alias | Password | Role | Certificate SHA-256 |
|---|---|---|---|---|
| `fold-ci.p12` | `fold` | `foldlauncher` (public) | **Retired.** Original Fold Launcher CI key. Still signs v1/v2 so older installs accept the APK, and is the first entry of the rotation lineage. | `C7:77:03:D6:AC:E6:DE:1F:3A:4D:9F:18:7D:47:64:98:70:20:54:F7:AC:03:49:F4:EB:3D:E2:6B:D9:EA:DB:2E` |
| `origami-release.p12` | `origami` | private, see below | **Current** signing key (v3 signer, Android 9+). | `71:16:A6:5A:30:DD:2C:CF:3C:D3:69:6C:65:73:F3:73:C7:A5:B5:FF:46:4D:81:6F:58:47:68:92:A6:DE:0F:FF` |

## Why

`fold-ci.p12` and its password were committed to this public repo, so anyone could sign an APK
that Android would accept as an Origami update. It cannot simply be replaced: a new key alone
would force an uninstall and lose the home screen layout.

## How CI signs (`.github/workflows/fold.yml`)

1. Gradle signs the release APK with `fold-ci.p12`.
2. The "Rotate signing key" step builds a proof-of-rotation lineage with `apksigner rotate`
   (`fold-ci` → `origami-release`, with **rollback disabled for `fold-ci`**), then re-signs the APK
   with `apksigner sign ... --next-signer ... --lineage ... --rotation-min-sdk-version 28`.
   Result: v1/v2 signed by `fold-ci`, v3 signed by `origami-release` carrying the lineage.
3. `apksigner verify --print-certs` and `apksigner lineage --print-certs` run, and the build fails
   unless v2 and v3 verify and both certificates appear, with the lineage starting at `fold-ci`.

The installed build (signed with `fold-ci` only) accepts the first rotated build because the
lineage proves `fold-ci` handed over to `origami-release`. From then on the phone trusts
`origami-release` as the app's current signer, and since `fold-ci` lost the rollback capability,
**an APK signed only with `fold-ci` can no longer update Origami**, which is what closes the leak.
A device that has never installed a rotated build is still exposed until it installs one.

## Where the secret lives

- The `origami-release.p12` file is committed; it is AES-256 encrypted and useless without its
  password.
- The password is the GitHub Actions secret `ORIGAMI_KEY_PASSWORD`, and is also kept in Alex's
  password vault. Never put it in the repo, a log, or a command line literal (the workflow passes
  it with `--ks-pass env:...`).
- Losing the password means losing the ability to ship updates that install in place. Keep the
  vault copy.

## Builds without the secret

Pull requests from forks don't get repository secrets. Those builds skip rotation and warn: the
APK is signed with `fold-ci` only and will **not** install over a rotated Origami. That is expected.

## Apps that trust Origami's signature

Anything that pins Origami's certificate (for example Enhanced Glance's `set_host_key` trust)
should check with `PackageManager.hasSigningCertificate(packageName, sha256, CERT_INPUT_SHA256)`
or `SigningInfo.getSigningCertificateHistory()` (both honour the lineage) and accept the
`origami-release` digest above, rather than comparing the APK's v1/v2 signature.

## Rotating again

Extract the lineage from a current build (`apksigner lineage --in Origami.apk --out lineage.bin`),
then extend it (`apksigner rotate --in lineage.bin --old-signer origami-release
--new-signer <next key> --out lineage2.bin`), and keep signing with every key in order (`--next-signer` for each).
Never start a fresh lineage from `fold-ci`.
