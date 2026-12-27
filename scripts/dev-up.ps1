$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Set-Location $repoRoot

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw "Docker is not installed or is not available in PATH."
}
docker compose version | Out-Null
if ($LASTEXITCODE -ne 0) {
    throw "Docker Compose v2 is required."
}

$envPath = Join-Path $repoRoot ".env"
if (-not (Test-Path $envPath)) {
    $examplePath = Join-Path $repoRoot ".env.example"
    if (-not (Test-Path $examplePath)) {
        throw ".env.example was not found."
    }

    $envText = [System.IO.File]::ReadAllText($examplePath)
    function New-Secret {
        $bytes = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        return [Convert]::ToBase64String($bytes).TrimEnd("=").Replace("+", "-").Replace("/", "_")
    }

    $dbSecret = New-Secret
    $storageSecret = New-Secret
    $internalSecret = New-Secret
    $envText = [regex]::Replace($envText, "(?m)^POSTGRES_PASSWORD=.*$", "POSTGRES_PASSWORD=$dbSecret")
    $envText = [regex]::Replace($envText, "(?m)^DB_PASSWORD=.*$", "DB_PASSWORD=$dbSecret")
    $envText = [regex]::Replace($envText, "(?m)^S3_SECRET_KEY=.*$", "S3_SECRET_KEY=$storageSecret")
    $envText = [regex]::Replace($envText, "(?m)^INTERNAL_API_TOKEN=.*$", "INTERNAL_API_TOKEN=$internalSecret")
    [System.IO.File]::WriteAllText($envPath, $envText, [System.Text.UTF8Encoding]::new($false))
    Write-Host "Created .env with fresh local secrets. It is excluded from Git."
}

docker compose up --build -d
if ($LASTEXITCODE -ne 0) {
    throw "Docker Compose failed to start the NEXORA services."
}

$ready = $false
for ($attempt = 0; $attempt -lt 60; $attempt++) {
    try {
        $health = Invoke-RestMethod -Uri "http://localhost:8080/health" -TimeoutSec 3
        if ($health.status -eq "ok") { $ready = $true; break }
    } catch { }
    Start-Sleep -Seconds 2
}
if (-not $ready) {
    docker compose logs --tail=80 api postgres redis workers
    throw "The API did not become ready. See the service logs above."
}

Write-Host ""
Write-Host "NEXORA local backend is ready:"
Write-Host "  API:           http://localhost:8080/health"
Write-Host "  Android emu:   http://10.0.2.2:8080"
Write-Host "  Worker:        http://localhost:8090/health"
Write-Host "  S3 storage:    http://localhost:9000" 
Write-Host "  Storage UI:    http://localhost:9333"
Write-Host ""
Write-Host "AI generation stays disabled until a server-side provider is configured."
