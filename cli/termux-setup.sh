#!/data/data/com.termux/files/usr/bin/sh
# One-time setup of the CLI engines inside Termux (install Termux from GitHub/F-Droid, not the old Play build).
# Every step below was done by hand on the Lenovo TB351FU; this script itself has NOT been run end to end.
set -e
pkg update -y && DEBIAN_FRONTEND=noninteractive apt-get -o Dpkg::Options::=--force-confnew upgrade -y
pkg install -y nodejs proot proot-distro
# Codex: the npm package skips the android binary; fetch the static linux-arm64 build and run it under proot (DNS needs /etc/resolv.conf).
mkdir -p ~/cx && cd ~/cx && npm pack @openai/codex@latest-linux-arm64 >/dev/null 2>&1 || npm pack "@openai/codex@$(npm view @openai/codex version)-linux-arm64"
tar xzf openai-codex-*.tgz
B=$(find ~/cx/package -type f -name codex -path '*musl/bin*' | head -1)
printf '#!/bin/sh\nexec proot -b $PREFIX/etc/resolv.conf:/etc/resolv.conf -b $PREFIX/etc/tls:/etc/ssl -b /dev -b /proc -b /sys %s "$@"\n' "$B" > $PREFIX/bin/codex; chmod +x $PREFIX/bin/codex
# Claude Code has no android build: run it inside an Ubuntu proot.
proot-distro install ubuntu
proot-distro login ubuntu -- sh -c 'apt-get update && apt-get install -y nodejs npm curl ca-certificates && npm i -g @anthropic-ai/claude-code'
# Bridge script + permission for the KODOS app to run it.
mkdir -p ~/.kodos ~/.termux
cp "$(dirname "$0")/termux/run.sh" ~/.kodos/run.sh && chmod 700 ~/.kodos/run.sh
sed -i '/^allow-external-apps/d' ~/.termux/termux.properties 2>/dev/null; echo "allow-external-apps = true" >> ~/.termux/termux.properties
echo "Now: sign in once (official logins): 'codex login --device-auth' and 'proot-distro login ubuntu -- claude auth login'."
echo "Then force-stop Termux, and in the KODOS app tap 'Allow Termux commands' and enable the MCP server."
