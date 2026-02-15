# Downloads Dafny 4.11.0 (verifier + compiler + Z3 solver) for Windows.
#
# Usage:
#   .\docs\verification\download-dafny.ps1
#
# Dafny is extracted to docs/verification/dafny/dafny/ (gitignored).
# Add the extracted directory to your PATH to use `dafny` directly.

$ErrorActionPreference = "Stop"

$DafnyVersion = "4.11.0"
$DestDir = Join-Path $PSScriptRoot "dafny"
$InstallDir = Join-Path $DestDir "dafny"
$Platform = "x64-windows-2022"
$Archive = "dafny-${DafnyVersion}-${Platform}.zip"
$DownloadUrl = "https://github.com/dafny-lang/dafny/releases/download/v${DafnyVersion}/${Archive}"

# Download
if (Test-Path $InstallDir) {
    Write-Host "Dafny already exists at $InstallDir"
    Write-Host "Re-downloading to get a fresh copy..."
    Remove-Item -Recurse -Force $InstallDir
}

# Ensure destination directory exists
if (-not (Test-Path $DestDir)) {
    New-Item -ItemType Directory -Path $DestDir -Force | Out-Null
}

Write-Host "Downloading Dafny ${DafnyVersion} for ${Platform}..."
Write-Host "  URL: $DownloadUrl"

$TmpFile = Join-Path ([System.IO.Path]::GetTempPath()) $Archive
try {
    Invoke-WebRequest -Uri $DownloadUrl -OutFile $TmpFile -UseBasicParsing
} catch {
    Write-Error "Download failed: $_"
    exit 1
}

# Extract
Write-Host "Extracting to $DestDir ..."
try {
    Expand-Archive -Path $TmpFile -DestinationPath $DestDir -Force
} catch {
    Write-Error "Extraction failed: $_"
    exit 1
} finally {
    Remove-Item -Force $TmpFile -ErrorAction SilentlyContinue
}

# Verify
$DafnyExe = Join-Path $InstallDir "Dafny.exe"
if (-not (Test-Path $DafnyExe)) {
    # Try alternative name
    $DafnyExe = Join-Path $InstallDir "dafny.exe"
}
if (-not (Test-Path $DafnyExe)) {
    Write-Error "Extraction failed -- dafny executable not found in $InstallDir"
    exit 1
}

# Test
Write-Host "Verifying Dafny..."
$ErrorActionPreference = "Continue"
$DafnyOutput = & $DafnyExe --version 2>&1 | Out-String
$ErrorActionPreference = "Stop"
if ($DafnyOutput -match $DafnyVersion) {
    Write-Host "OK: Dafny $DafnyVersion installed at $InstallDir"
    Write-Host "    Add to PATH: `$env:PATH = `"$InstallDir;`$env:PATH`""
} else {
    Write-Error "Dafny verification failed. Output: $DafnyOutput"
    exit 1
}
