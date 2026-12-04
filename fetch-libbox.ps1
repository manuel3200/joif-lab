param(
    [switch]$Force
)

$ErrorActionPreference = "Stop"

$ExpectedTag = "1.14.7"
$ExpectedUrl = "https://github.com/singbox-android/libbox/releases/download/1.14.7/libbox.aar"
$ExpectedSha256 = "5876e77032dfecbe0f4d5f8ac2781a63dabcbdb9c0c121e0ed01213d55921157"

$LibsDir = Join-Path $PSScriptRoot "app\libs"
$TargetAar = Join-Path $LibsDir "libbox.aar"

New-Item -ItemType Directory -Force -Path $LibsDir | Out-Null

function Get-FileSha256([string]$Path) {
    return (Get-FileHash -Path $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

if ((Test-Path $TargetAar) -and (-not $Force)) {
    $currentHash = Get-FileSha256 $TargetAar
    if ($currentHash -eq $ExpectedSha256) {
        Write-Host "libbox.aar ($ExpectedTag) already present and SHA-256 verified: $currentHash"
        exit 0
    }
    Write-Warning "Existing libbox.aar SHA-256 mismatch ($currentHash != $ExpectedSha256). Re-downloading..."
}

$TempFile = "$TargetAar.tmp"
if (Test-Path $TempFile) { Remove-Item $TempFile -Force }

Write-Host "Downloading sing-box v$ExpectedTag libbox.aar from $ExpectedUrl ..."
Invoke-WebRequest -Uri $ExpectedUrl -OutFile $TempFile -UseBasicParsing

$actualHash = Get-FileSha256 $TempFile
if ($actualHash -ne $ExpectedSha256) {
    Remove-Item $TempFile -Force
    throw "SHA-256 verification FAILED! Expected $ExpectedSha256, got $actualHash"
}

Move-Item -Path $TempFile -Destination $TargetAar -Force
$sizeMb = [math]::Round((Get-Item $TargetAar).Length / 1MB, 2)
Write-Host "Verified libbox.aar ($sizeMb MiB) SHA-256: $actualHash"
