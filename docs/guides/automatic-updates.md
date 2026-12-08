# Automatic updates

Every merge to `main` builds a signed release and publishes it as a GitHub release (`v0.1.<n>`). **Obtainium** on the phone watches the repo and installs each one in the background. Nothing to plug in, no Google.

## One-off setup

### 1. Signing key and secrets (Mac, 10 minutes)
Follow `release-signing.md` steps 1 and 2b: make the key, back it up, add the four repository secrets. Until those exist, the Release workflow skips quietly.

Then publish the first release: GitHub → Actions → **Release** → Run workflow is a test build only; the next merge to `main` publishes `v0.1.<n>`. (Or push a tag: `git tag v0.1.0 && git push origin v0.1.0`.)

### 2. A read-only GitHub token (the repo is private)
GitHub → Settings → Developer settings → **Fine-grained tokens** → Generate:
- Repository access: **only** `Git-Dann/foundry-os-android`
- Permissions: **Contents: Read-only** (nothing else)
- Expiry: a year

It can only read this one repo. Revoke it on GitHub if the phone is lost.

### 3. Obtainium (phone)
1. Install Obtainium from its GitHub releases or F-Droid.
2. Obtainium → Settings → Source-specific → GitHub → paste the token.
3. **Add app**: `https://github.com/Git-Dann/foundry-os-android`. Install.
4. Settings: turn on **background update checking** (e.g. every 6 hours) and allow it to install without asking. Android lets an installer update its own apps silently, so after the first install Obtainium updates Foundry without a prompt.

### 4. Swap from the dev build
The release app is `uk.co.gitwork.foundry.os`; the cable-installed one is `uk.co.gitwork.foundry.os.dev`. They are separate apps. Once the release app is in and signed in, sync anything left in the dev app's outbox, then uninstall the dev app.

## After that
Merge to `main` → about 10 minutes later the release exists → Obtainium installs it at its next check. Release notes are on each GitHub release.
