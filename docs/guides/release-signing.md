# Release signing

The release APK is signed with **your own key**, not Google's, so it installs and updates on GrapheneOS with no Google services. The key never goes in the repo.

Lose the key and installed phones can't take updates: you'd have to uninstall and reinstall (recordings on the phone go with it). Keep two backups.

## 1. Make the key (once, on your Mac)
```sh
keytool -genkeypair -v -keystore ~/foundry-release.jks -alias foundry \
  -keyalg EC -groupname secp256r1 -validity 10000 \
  -dname "CN=Foundry OS, O=Gitwork, C=GB"
```
Use a long password from your password manager. Then back up `~/foundry-release.jks` and the password in two places (password manager attachment and an encrypted USB stick).

## 2a. Build a release locally
```sh
export FOUNDRY_KEYSTORE=~/foundry-release.jks FOUNDRY_KEYSTORE_PASSWORD='…' FOUNDRY_KEY_ALIAS=foundry
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

## 2b. Or let GitHub build it
Add four repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `FOUNDRY_KEYSTORE_B64` | output of `base64 -i ~/foundry-release.jks` |
| `FOUNDRY_KEYSTORE_PASSWORD` | the password |
| `FOUNDRY_KEY_ALIAS` | `foundry` |
| `FOUNDRY_KEY_PASSWORD` | the password (same unless you set a separate key password) |

Then run **Actions → Release → Run workflow**, or push a tag (`git tag v0.1.0 && git push origin v0.1.0`). The APK and `signature.txt` (certificate fingerprint and SHA-256) are attached to the run, and to a GitHub release for tags.

Trade-off: 2b puts the key in GitHub's secret store. 2a keeps it only on your Mac. Pick one; both produce the same signature.

## Debug and release side by side
Debug builds are `uk.co.gitwork.foundry.os.dev`; release is `uk.co.gitwork.foundry.os`. They install side by side with separate data and separate Foundry sign-ins.
