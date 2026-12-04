$ErrorActionPreference='Stop'
$project=Split-Path $PSScriptRoot -Parent
$scratch=Join-Path $project 'build'
$fixture=Join-Path $scratch ('lembrei-reminder-report-test-'+[guid]::NewGuid())
New-Item -ItemType Directory -Path $fixture -Force | Out-Null
Copy-Item -LiteralPath (Join-Path $project 'Verify-ReminderReboot.ps1') -Destination $fixture
$run='a1111111-1111-4111-8111-111111111111'
$folder=Join-Path $fixture ('build/evidence/reminder-lifecycle-'+$run)
New-Item -ItemType Directory -Path $folder -Force | Out-Null
$report=Join-Path $folder 'result.json'
Set-Content -LiteralPath $report '{"result":"FAILED_REBOOT_DO_NOT_OVERWRITE"}'
$before=(Get-FileHash -LiteralPath $report).Hash
$priorSdk=$env:ANDROID_HOME
try {
    # An unavailable executable makes the real script fail preflight without touching any emulator.
    $env:ANDROID_HOME=Join-Path $fixture 'sdk-not-present'
    $failed=$false
    try {& (Join-Path $fixture 'Verify-ReminderReboot.ps1') -Serial emulator-5556 -RunId $run -CleanupOnly} catch {$failed=$true}
    if(!$failed -or (Get-FileHash -LiteralPath $report).Hash -ne $before) {throw 'CleanupOnly overwrote the original failed verdict'}
    $cleanupReports=@(Get-ChildItem -LiteralPath $folder -Filter 'cleanup-result-*.json')
    if($cleanupReports.Count -ne 1 -or (Get-Content -LiteralPath $cleanupReports[0].FullName -Raw | ConvertFrom-Json).result -ne 'FAILED_NOT_VERIFIED') {
        throw 'Cleanup failure needs its own explicit report'
    }
    Write-Output 'PASS: CleanupOnly preserves the original report; no adb or emulator executed.'
} finally {
    $env:ANDROID_HOME=$priorSdk
    $resolved=[IO.Path]::GetFullPath($fixture)
    $temporary=[IO.Path]::GetFullPath($scratch).TrimEnd('\','/')+[IO.Path]::DirectorySeparatorChar
    if(!$resolved.StartsWith($temporary,[StringComparison]::OrdinalIgnoreCase) -or [IO.Path]::GetFileName($resolved) -notlike 'lembrei-reminder-report-test-*') {
        throw 'Refusing cleanup outside the exact temporary fixture'
    }
    Remove-Item -LiteralPath $resolved -Recurse -Force
}
