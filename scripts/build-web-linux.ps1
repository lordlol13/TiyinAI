<#
.SYNOPSIS
Reproducibly builds the TiyinAI Web SPA using Linux Node.js 22 inside Docker
(matching GitHub Actions ubuntu-latest) and syncs ui/dist and
android/app/src/main/assets/web byte-for-byte.
#>
param(
    [string]$Image = "node:22-slim"
)

$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$OutDir = Join-Path ([System.IO.Path]::GetTempPath()) ("tiyin-web-linux-" + [guid]::NewGuid().ToString("N"))
$ScriptFile = Join-Path ([System.IO.Path]::GetTempPath()) ("tiyin-web-inner-" + [guid]::NewGuid().ToString("N") + ".sh")

try {
    New-Item -ItemType Directory -Path $OutDir | Out-Null

    $InnerScript = @'
set -euo pipefail
mkdir -p /work/ui/web /work/ui/dist
tar -C /src/ui/web --exclude='./node_modules' --exclude='./.git' -cf - . | tar -C /work/ui/web -xf -
cd /work/ui/web
echo "[docker] node $(node --version), npm $(npm --version), arch $(uname -sm)"
npm ci
npm run lint
npm test
npm run test:ui
npm run build
cp -R /work/ui/dist/. /out/
'@

    $UnixBytes = [System.Text.Encoding]::UTF8.GetBytes(($InnerScript -replace "`r`n", "`n") + "`n")
    [System.IO.File]::WriteAllBytes($ScriptFile, $UnixBytes)

    Write-Host "[build-web-linux] Running clean Linux Node 22 build in $Image..."
    docker run --rm --platform linux/amd64 `
        --cap-drop=ALL --security-opt=no-new-privileges `
        -v "${RepoRoot}:/src:ro" `
        -v "${OutDir}:/out" `
        -v "${ScriptFile}:/run.sh:ro" `
        $Image `
        bash /run.sh
    if ($LASTEXITCODE -ne 0) {
        throw "Docker web build failed with exit code $LASTEXITCODE"
    }

    if (-not (Test-Path -LiteralPath (Join-Path $OutDir "index.html"))) {
        throw "Docker build completed without producing index.html"
    }

    $Targets = @(
        (Join-Path $RepoRoot "ui\dist"),
        (Join-Path $RepoRoot "android\app\src\main\assets\web")
    )
    foreach ($Target in $Targets) {
        if (Test-Path -LiteralPath $Target) {
            Remove-Item -LiteralPath $Target -Recurse -Force
        }
        New-Item -ItemType Directory -Path $Target | Out-Null
        Copy-Item -Recurse -Force (Join-Path $OutDir "*") $Target
    }

    Write-Host "[build-web-linux] Synced ui/dist and android/app/src/main/assets/web from clean Linux Node 22 build."
    Get-ChildItem -LiteralPath (Join-Path $RepoRoot "ui\dist\assets") | Sort-Object Name | Format-Table Name, Length -AutoSize
} finally {
    if (Test-Path -LiteralPath $ScriptFile) {
        Remove-Item -LiteralPath $ScriptFile -Force -ErrorAction SilentlyContinue
    }
    if (Test-Path -LiteralPath $OutDir) {
        Remove-Item -LiteralPath $OutDir -Recurse -Force -ErrorAction SilentlyContinue
    }
}
