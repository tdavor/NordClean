#!/usr/bin/env bash
# Run locally, never in CI. The private key remains on your computer.
set -euo pipefail
umask 077
REPO=tdavor/NordClean
DIR="${XDG_DATA_HOME:-$HOME/.local/share}/nordclean/signing"
KEY="$DIR/nordclean-release.p12"
command -v gh >/dev/null
command -v keytool >/dev/null
gh auth status
if gh secret list --repo "$REPO" | grep -q '^NORDCLEAN_KEYSTORE_B64[[:space:]]'; then
  echo "A release key secret already exists. Refusing to replace it."
  exit 1
fi
mkdir -p "$DIR"
chmod 700 "$DIR"
read -r -s -p "Keystore password (at least 12 characters): " PASS
printf '\n'
if (( ${#PASS} < 12 )); then echo "Password too short."; exit 1; fi
if [[ ! -f "$KEY" ]]; then
  read -r -s -p "Repeat password: " CONFIRM
  printf '\n'
  [[ "$PASS" == "$CONFIRM" ]] || { echo "Passwords do not match."; exit 1; }
  unset CONFIRM
  export NORDCLEAN_LOCAL_PASSWORD="$PASS"
  keytool -genkeypair -storetype PKCS12 -keystore "$KEY" -alias nordclean -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=NordClean" -storepass:env NORDCLEAN_LOCAL_PASSWORD -keypass:env NORDCLEAN_LOCAL_PASSWORD
else
  export NORDCLEAN_LOCAL_PASSWORD="$PASS"
  keytool -list -storetype PKCS12 -keystore "$KEY" -alias nordclean -storepass:env NORDCLEAN_LOCAL_PASSWORD >/dev/null
fi
unset NORDCLEAN_LOCAL_PASSWORD
chmod 600 "$KEY"
echo "Uploading encrypted Actions secrets to $REPO."
printf '%s' "$PASS" | gh secret set NORDCLEAN_KEYSTORE_PASSWORD --repo "$REPO"
printf '%s' "$PASS" | gh secret set NORDCLEAN_KEY_PASSWORD --repo "$REPO"
printf '%s' nordclean | gh secret set NORDCLEAN_KEY_ALIAS --repo "$REPO"
base64 -w0 "$KEY" | gh secret set NORDCLEAN_KEYSTORE_B64 --repo "$REPO"
unset PASS
echo "Signing secrets configured. Keep a secure backup of $KEY and its password."
