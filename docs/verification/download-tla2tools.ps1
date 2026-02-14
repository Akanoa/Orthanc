# Downloads tla2tools.jar (TLC model checker) from the latest TLA+ release.
#
# Usage:
#   .\docs\verification\download-tla2tools.ps1
#
# The JAR is placed in docs/verification/tlaplus/ (gitignored via *.jar).
# Requires: java 11+

$ErrorActionPreference = "Stop"

$DestDir = Join-Path $PSScriptRoot "tlaplus"
$Jar = Join-Path $DestDir "tla2tools.jar"
$ReleaseUrl = "https://github.com/tlaplus/tlaplus/releases/latest/download/tla2tools.jar"

# Check Java
$JavaCmd = Get-Command java -ErrorAction SilentlyContinue
if (-not $JavaCmd) {
    Write-Error "Java is not installed. TLC requires Java 11+.`nInstall from https://adoptium.net/ or https://www.oracle.com/java/technologies/downloads/"
    exit 1
}

$ErrorActionPreference = "Continue"
$JavaVersionOutput = & java -version 2>&1 | Out-String
$ErrorActionPreference = "Stop"
if ($JavaVersionOutput -match '"(\d+)') {
    $JavaVersion = [int]$Matches[1]
    if ($JavaVersion -lt 11) {
        Write-Error "Java 11+ required, found Java $JavaVersion."
        exit 1
    }
} else {
    Write-Warning "Could not determine Java version. Proceeding anyway."
}

# Ensure destination directory exists
if (-not (Test-Path $DestDir)) {
    New-Item -ItemType Directory -Path $DestDir -Force | Out-Null
}

# Download
if (Test-Path $Jar) {
    Write-Host "tla2tools.jar already exists at $Jar"
    Write-Host "Re-downloading to get the latest version..."
}

Write-Host "Downloading tla2tools.jar from $ReleaseUrl ..."
try {
    Invoke-WebRequest -Uri $ReleaseUrl -OutFile $Jar -UseBasicParsing
} catch {
    Write-Error "Download failed: $_"
    exit 1
}

# Verify (TLC -h exits with code 1, so we relax error handling)
Write-Host "Verifying TLC..."
$ErrorActionPreference = "Continue"
$TlcOutput = & java -cp $Jar tlc2.TLC -h 2>&1 | Out-String
$ErrorActionPreference = "Stop"
if ($TlcOutput -match 'Version\s+(\d+\.\d+)') {
    $Version = $Matches[1]
    Write-Host "OK: TLC Version $Version installed at $Jar"
} else {
    Write-Error "Downloaded file does not appear to be a valid tla2tools.jar"
    exit 1
}
