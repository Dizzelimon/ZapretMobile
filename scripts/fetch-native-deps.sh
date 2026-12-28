#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CPP_DIR="$ROOT_DIR/app/src/main/cpp"
ASSETS_DIR="$ROOT_DIR/app/src/main/assets/flowseal"

BYEDPI_COMMIT="306b65d4acb3d9b1bb253974867287fb677b13be"
HEV_COMMIT="7e0a318bb157b25f660fdf5477b8e89a13097065"

if [ ! -f "$CPP_DIR/byedpi/main.c" ]; then
    echo ">>> Fetching hufrea/byedpi ($BYEDPI_COMMIT)..."
    rm -rf "$CPP_DIR/byedpi"
    git clone https://github.com/hufrea/byedpi.git "$CPP_DIR/byedpi"
    git -C "$CPP_DIR/byedpi" checkout "$BYEDPI_COMMIT"
    echo ">>> Applying Android JNI patch to byedpi..."
    git -C "$CPP_DIR/byedpi" apply "$CPP_DIR/patches/byedpi-android-jni.patch"
else
    echo ">>> byedpi already present, skipping."
fi

if [ ! -f "$CPP_DIR/hev-socks5-tunnel/src/hev-jni.c" ]; then
    echo ">>> Fetching heiher/hev-socks5-tunnel ($HEV_COMMIT) with submodules..."
    rm -rf "$CPP_DIR/hev-socks5-tunnel"
    git clone --recursive https://github.com/heiher/hev-socks5-tunnel.git "$CPP_DIR/hev-socks5-tunnel"
    git -C "$CPP_DIR/hev-socks5-tunnel" checkout "$HEV_COMMIT"
    git -C "$CPP_DIR/hev-socks5-tunnel" submodule update --init --recursive
else
    echo ">>> hev-socks5-tunnel already present, skipping."
fi

if [ ! -s "$ASSETS_DIR/ipset-all.txt" ]; then
    echo ">>> Fetching bundled Flowseal ipset-all.txt..."
    mkdir -p "$ASSETS_DIR"
    curl -fsSL --retry 3 \
        -o "$ASSETS_DIR/ipset-all.txt" \
        "https://raw.githubusercontent.com/Flowseal/zapret-discord-youtube/main/.service/ipset-service.txt"
fi

echo ">>> All native dependencies and Flowseal assets are ready."
