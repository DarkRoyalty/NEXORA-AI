$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

$python = Get-Command py -ErrorAction SilentlyContinue
if ($python) {
    & py -3 nexora_desktop.py
    exit $LASTEXITCODE
}

$python = Get-Command python -ErrorAction SilentlyContinue
if ($python) {
    & python nexora_desktop.py
    exit $LASTEXITCODE
}

Write-Error "Python 3.11+ was not found. Install 64-bit Python and enable the Python launcher."
