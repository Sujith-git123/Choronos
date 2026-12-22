param(
    [string]$BaseUrl = "http://localhost:8080/api/v1",
    [int]$Count = 1000,
    [string]$JobType = "DATA_PROCESSING",
    [string]$Priority = "MEDIUM"
)

Write-Host "Submitting $Count jobs to $BaseUrl/jobs (type=$JobType, priority=$Priority)..."
$sw = [System.Diagnostics.Stopwatch]::StartNew()
$ok = 0
$failed = 0

1..$Count | ForEach-Object {
    $body = @{
        jobType = $JobType
        payload = @{ records = 5000; _loadTest = $true; index = $_ }
        priority = $Priority
        maxRetries = 2
        executionTimeoutMs = 15000
    } | ConvertTo-Json -Compress

    try {
        Invoke-RestMethod -Method Post -Uri "$BaseUrl/jobs" -ContentType "application/json" -Body $body | Out-Null
        $ok++
    } catch {
        $failed++
    }
}

$sw.Stop()
$rate = [math]::Round($ok / [math]::Max(0.001, $sw.Elapsed.TotalSeconds), 2)
Write-Host "Done in $($sw.Elapsed.TotalSeconds.ToString('F2'))s | accepted=$ok failed=$failed | submitRate=$rate req/s"
