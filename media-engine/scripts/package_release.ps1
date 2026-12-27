<#
.SYNOPSIS
    VELOX Media Engine — Production Release Packager (Portable ZIP + SHA256 + Inno Setup + Optional Signing)
.EXAMPLE
    .\scripts\package_release.ps1 -Version "1.0.0"
    .\scripts\package_release.ps1 -Version "1.0.0" -SignCertThumbprint "<SHA1_THUMBPRINT>"
#>
param(
    [string]$Version = "1.0.0",
    [string]$SignCertThumbprint = "",
    [string]$PfxPath = "",
    [string]$PfxPassword = "",
    [string]$TimestampServer = "http://timestamp.digicert.com"
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$RepoRoot = Split-Path -Parent $Root
$BuildDir = Join-Path $Root "build"
$DistDir = Join-Path $Root "dist"
$StageDir = Join-Path $DistDir "VELOX-v$Version-win64"

if (-not (Test-Path (Join-Path $BuildDir "velox.exe")) -or -not (Test-Path (Join-Path $BuildDir "velox_gui.exe"))) {
    throw "Build artifacts missing in $BuildDir. Run CMake Release build first."
}

New-Item -ItemType Directory -Force -Path $DistDir | Out-Null
Remove-Item -Recurse -Force $StageDir -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $StageDir | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $StageDir "assets") | Out-Null

# Copy executables, FFmpeg LGPL DLLs, icon, README, and licenses
Copy-Item (Join-Path $BuildDir "velox.exe") $StageDir
Copy-Item (Join-Path $BuildDir "velox_gui.exe") $StageDir
Get-ChildItem (Join-Path $BuildDir "*.dll") -ErrorAction SilentlyContinue | Copy-Item -Destination $StageDir
# Bundle libwinpthread-1.dll (MIT) if MinGW toolchain dynamically referenced it, so clean Windows PCs work out-of-the-box
if (-not (Test-Path (Join-Path $StageDir "libwinpthread-1.dll"))) {
    foreach ($candidate in @(
        "C:\msys64\ucrt64\bin\libwinpthread-1.dll",
        "C:\msys64\mingw64\bin\libwinpthread-1.dll"
    )) {
        if (Test-Path $candidate) {
            Copy-Item $candidate $StageDir
            break
        }
    }
    if (-not (Test-Path (Join-Path $StageDir "libwinpthread-1.dll"))) {
        $gxx = Get-Command g++.exe -ErrorAction SilentlyContinue
        if ($gxx -and $gxx.Source) {
            $p = Join-Path (Split-Path -Parent $gxx.Source) "libwinpthread-1.dll"
            if (Test-Path $p) { Copy-Item $p $StageDir }
        }
    }
}
Copy-Item (Join-Path $Root "assets\velox.ico") (Join-Path $StageDir "assets")
foreach ($doc in @(
    (Join-Path $RepoRoot "README.md"),
    (Join-Path $RepoRoot "LICENSE"),
    (Join-Path $RepoRoot "THIRD_PARTY_LICENSES.md")
)) {
    if (Test-Path $doc) { Copy-Item $doc $StageDir }
}

function Invoke-VeloxSign([string]$TargetFile) {
    if ($SignCertThumbprint -eq "" -and $PfxPath -eq "") { return }
    $signtool = Get-Command signtool.exe -ErrorAction SilentlyContinue
    if (-not $signtool) { throw "signtool.exe not found in PATH." }
    Write-Host "[SIGN] Signing $(Split-Path -Leaf $TargetFile)..." -ForegroundColor Cyan
    if ($PfxPath -ne "") {
        & $signtool.Source sign /f $PfxPath /p $PfxPassword /fd SHA256 /tr $TimestampServer /td SHA256 $TargetFile
    } else {
        & $signtool.Source sign /sha1 $SignCertThumbprint /fd SHA256 /tr $TimestampServer /td SHA256 $TargetFile
    }
}

# Optional Authenticode Code Signing
foreach ($exe in @("velox.exe", "velox_gui.exe")) {
    Invoke-VeloxSign (Join-Path $StageDir $exe)
}

# Create Portable ZIP
$ZipPath = Join-Path $DistDir "VELOX-v$Version-win64-portable.zip"
Remove-Item -Force $ZipPath -ErrorAction SilentlyContinue
Compress-Archive -Path "$StageDir\*" -DestinationPath $ZipPath -CompressionLevel Optimal
Write-Host "[OK] Portable archive created: $ZipPath" -ForegroundColor Green

# Build Inno Setup Installer if ISCC.exe is installed
$isccPath = ""
$isccCmd = Get-Command iscc.exe -ErrorAction SilentlyContinue
if ($isccCmd -and $isccCmd.Source) {
    $isccPath = $isccCmd.Source
}
if ([string]::IsNullOrWhiteSpace($isccPath)) {
    foreach ($candidate in @(
        "C:\Program Files (x86)\Inno Setup 6\ISCC.exe",
        "C:\Program Files\Inno Setup 6\ISCC.exe",
        "$env:LOCALAPPDATA\Programs\Inno Setup 6\ISCC.exe"
    )) {
        if (Test-Path $candidate) { $isccPath = $candidate; break }
    }
}
if (-not [string]::IsNullOrWhiteSpace($isccPath)) {
    Write-Host "[INNO] Compiling Windows Setup installer ($isccPath)..." -ForegroundColor Cyan
    & $isccPath "/DMyAppVersion=$Version" (Join-Path $Root "installer\velox.iss")
    if ($LASTEXITCODE -ne 0) {
        throw "Inno Setup compiler failed with exit code $LASTEXITCODE"
    }
    $SetupExe = Join-Path $DistDir "VELOX-Setup-v$Version-win64.exe"
    if (Test-Path $SetupExe) {
        Invoke-VeloxSign $SetupExe
    }
} else {
    Write-Host "[INFO] Inno Setup 6 (ISCC.exe) not found; skipped .exe installer build (installer\velox.iss is ready)." -ForegroundColor Yellow
}

# Generate SHA-256 Checksums
$ChecksumsPath = Join-Path $DistDir "SHA256SUMS.txt"
$Hashes = Get-ChildItem $DistDir -File | Where-Object { $_.Extension -in @(".zip", ".exe") } | ForEach-Object {
    $h = (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower()
    "$h  $($_.Name)"
}
$Hashes | Set-Content -Path $ChecksumsPath -Encoding UTF8
Write-Host "[OK] Checksums written to: $ChecksumsPath" -ForegroundColor Green
Get-Content $ChecksumsPath
