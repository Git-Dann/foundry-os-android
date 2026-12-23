# Automatic updates

Every merge to `main` builds a signed release and publishes it as a GitHub release (`v0.1.<n>`). **Obtainium** on the phone watches the repo and installs each one in the background. Nothing to plug in, no Google.

## One-off setup

### 1. Signing key and secrets (Mac, 5 minutes)
Needs the GitHub CLI signed in (`brew install gh`, `gh auth login`) and a JDK (`brew install --cask temurin`, or Android Studio's). From a checkout of this repo:

```sh
bash scripts/setup-release-signing.sh
```

It makes `~/foundry-release.jks`, asks for a password (never shown), sets the four repository secrets and prints the certificate fingerprint. Run it again any time: it reuses the key, never replaces it. Back up the key file and password in two places (`release-signing.md`).

Do this **before** the merge that adds the Release workflow: that merge then publishes the first release, `v0.1.<n>`. Until the secrets exist, the workflow skips quietly.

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

### 4. Sign in
Open Foundry OS and sign in. The Foundry business must have **MCP switched on** (Settings → MCP, a Super Admin): the phone connects the same way MCP clients do, and sign-in is refused without it.

### 5. Swap from the dev build
The release app is `uk.co.gitwork.foundry.os`; the cable-installed one is `uk.co.gitwork.foundry.os.dev`. They are separate apps. Once the release app is in and signed in, sync anything left in the dev app's outbox, then uninstall the dev app.

## After that
Merge to `main` → about 10 minutes later the release exists → Obtainium installs it at its next check. Release notes are on each GitHub release.
