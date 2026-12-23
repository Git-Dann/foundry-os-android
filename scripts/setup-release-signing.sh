#!/usr/bin/env bash
# One-off: make the Foundry OS release signing key and give it to GitHub Actions.
#
#   bash scripts/setup-release-signing.sh
#
# Run on your Mac, once. It:
#   1. makes ~/foundry-release.jks (asks for a password, never prints it),
#   2. sets the four repository secrets the Release workflow needs, using the GitHub CLI (`gh`),
#   3. prints the certificate fingerprint, so you can check a release was signed with this key.
#
# The key never enters the repo. Back up ~/foundry-release.jks and the password in two places:
# lose them and installed phones cannot take updates (docs/guides/release-signing.md).
set -euo pipefail

REPO="Git-Dann/foundry-os-android"
KEYSTORE="${FOUNDRY_KEYSTORE:-$HOME/foundry-release.jks}"
ALIAS="foundry"

say() { printf '\n\033[1m%s\033[0m\n' "$*"; }
die() { printf '\n\033[31m%s\033[0m\n' "$*" >&2; exit 1; }

# keytool: on PATH, else the JDK bundled with Android Studio.
KEYTOOL="$(command -v keytool || true)"
if [ -z "$KEYTOOL" ]; then
  for jbr in "/Applications/Android Studio.app/Contents/jbr/Contents/Home" "/Applications/Android Studio.app/Contents/jre/Contents/Home"; do
    [ -x "$jbr/bin/keytool" ] && KEYTOOL="$jbr/bin/keytool" && break
  done
fi
[ -n "$KEYTOOL" ] || die "keytool not found. Install a JDK (brew install --cask temurin) or Android Studio, then run this again."

command -v gh >/dev/null || die "GitHub CLI not found. Install it (brew install gh), run 'gh auth login', then run this again."
gh auth status >/dev/null 2>&1 || die "GitHub CLI is not signed in. Run 'gh auth login', then run this again."
gh api "repos/$REPO" --jq .full_name >/dev/null 2>&1 || die "This GitHub account cannot see $REPO."

if [ -e "$KEYSTORE" ]; then
  say "Using the existing key at $KEYSTORE (not replacing it)."
  read -r -s -p "Its password: " PASS; echo
  FOUNDRY_PASS="$PASS" "$KEYTOOL" -list -keystore "$KEYSTORE" -storepass:env FOUNDRY_PASS -alias "$ALIAS" >/dev/null 2>&1 \
    || die "That password does not open $KEYSTORE (or it has no '$ALIAS' key)."
else
  say "Making the release key at $KEYSTORE"
  echo "Use a long password from your password manager (at least 12 characters)."
  read -r -s -p "Password: " PASS; echo
  read -r -s -p "Again: " PASS2; echo
  [ "$PASS" = "$PASS2" ] || die "The two passwords differ. Nothing was made."
  [ "${#PASS}" -ge 12 ] || die "Use at least 12 characters. Nothing was made."
  FOUNDRY_PASS="$PASS" "$KEYTOOL" -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 -alias "$ALIAS" \
    -keyalg EC -groupname secp256r1 -validity 10000 -dname "CN=Foundry OS, O=Gitwork, C=GB" \
    -storepass:env FOUNDRY_PASS -keypass:env FOUNDRY_PASS >/dev/null
  chmod 600 "$KEYSTORE"
fi

say "Setting the four GitHub secrets on $REPO"
base64 < "$KEYSTORE" | tr -d '\n' | gh secret set FOUNDRY_KEYSTORE_B64 --repo "$REPO"
printf '%s' "$PASS" | gh secret set FOUNDRY_KEYSTORE_PASSWORD --repo "$REPO"
printf '%s' "$PASS" | gh secret set FOUNDRY_KEY_PASSWORD --repo "$REPO"
printf '%s' "$ALIAS" | gh secret set FOUNDRY_KEY_ALIAS --repo "$REPO"

say "Done. Certificate fingerprint (each release's signature.txt should match):"
FOUNDRY_PASS="$PASS" "$KEYTOOL" -list -v -keystore "$KEYSTORE" -alias "$ALIAS" -storepass:env FOUNDRY_PASS | grep -E "SHA256:" || true
unset PASS PASS2

cat <<EOF

Now back up $KEYSTORE and its password in two places (password manager + encrypted USB).
The next merge to main publishes a signed release for Obtainium to install.
EOF
