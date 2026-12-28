$ErrorActionPreference = 'Stop'

$RootDir = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$CppDir = Join-Path $RootDir "app\src\main\cpp"
$AssetsDir = Join-Path $RootDir "app\src\main\assets\flowseal"

$ByeDpiCommit = "306b65d4acb3d9b1bb253974867287fb677b13be"
$HevCommit = "7e0a318bb157b25f660fdf5477b8e89a13097065"

if (-not (Test-Path "$CppDir\byedpi\main.c")) {
    Write-Host ">>> Fetching hufrea/byedpi ($ByeDpiCommit)..."
    if (Test-Path "$CppDir\byedpi") { Remove-Item -Recurse -Force "$CppDir\byedpi" }
    git clone https://github.com/hufrea/byedpi.git "$CppDir\byedpi"
    git -C "$CppDir\byedpi" checkout $ByeDpiCommit
    Write-Host ">>> Applying Android JNI patch to byedpi..."
    git -C "$CppDir\byedpi" apply "$CppDir\patches\byedpi-android-jni.patch"
} else {
    Write-Host ">>> byedpi already present, skipping."
}

if (-not (Test-Path "$CppDir\hev-socks5-tunnel\src\hev-jni.c")) {
    Write-Host ">>> Fetching heiher/hev-socks5-tunnel ($HevCommit) with submodules..."
    if (Test-Path "$CppDir\hev-socks5-tunnel") { Remove-Item -Recurse -Force "$CppDir\hev-socks5-tunnel" }
    git clone --recursive https://github.com/heiher/hev-socks5-tunnel.git "$CppDir\hev-socks5-tunnel"
    git -C "$CppDir\hev-socks5-tunnel" checkout $HevCommit
    git -C "$CppDir\hev-socks5-tunnel" submodule update --init --recursive
} else {
    Write-Host ">>> hev-socks5-tunnel already present, skipping."
}

if (-not (Test-Path "$AssetsDir\ipset-all.txt") -or (Get-Item "$AssetsDir\ipset-all.txt").Length -lt 100) {
    Write-Host ">>> Fetching bundled Flowseal ipset-all.txt..."
    New-Item -ItemType Directory -Force -Path $AssetsDir | Out-Null
    & curl.exe -fsSL --retry 3 `
        -o "$AssetsDir\ipset-all.txt" `
        "https://raw.githubusercontent.com/Flowseal/zapret-discord-youtube/main/.service/ipset-service.txt"
}

Write-Host ">>> All native dependencies and Flowseal assets are ready."
