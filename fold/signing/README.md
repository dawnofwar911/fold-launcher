# Fold Launcher CI signing key

`fold-ci.p12` is a PKCS12 keystore (alias `fold`, store and key password `foldlauncher`) used to sign every CI build,
so each new APK installs over the previous one on the phone.

It is committed on purpose: this launcher is sideloaded for personal use and this key only protects "updates come from
the same build pipeline". If you'd rather keep the key private, add repository secrets `KEYSTORE` (base64 keystore),
`KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`; the workflow uses them instead when present. Switching keys means
uninstalling the old build once.
