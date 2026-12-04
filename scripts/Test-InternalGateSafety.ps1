$ErrorActionPreference='Stop'
Import-Module (Join-Path $PSScriptRoot 'InternalPackaging.psm1') -Force
$failures=@()
try {
    $absent=Resolve-InternalInstalledBase -PathExitCode 1 -PathOutput '' -PresenceExitCode 0 -PresenceOutput '' -DeviceState 'device' -PackageName 'br.com.lembrei.familia.internal'
    if($null -ne $absent) {throw 'An absent package was classified installed'}
} catch {$failures+="First install rejected: $_"}
function Rejects([scriptblock]$Action,[string]$Message) {$rejected=$false;try {& $Action | Out-Null} catch {$rejected=$true};if(!$rejected) {throw $Message}}
try {
    $present=Resolve-InternalInstalledBase 0 'package:/data/app/fixture/base.apk' -1 '' '' 'br.com.lembrei.familia.internal'
    if($present -ne '/data/app/fixture/base.apk') {throw 'Installed path was not preserved'}
    Rejects {Resolve-InternalInstalledBase 1 '' 1 '' 'device' 'br.com.lembrei.familia.internal'} 'ADB listing failure treated as absence'
    Rejects {Resolve-InternalInstalledBase 1 '' 0 '' 'offline' 'br.com.lembrei.familia.internal'} 'Offline device treated as absent package'
    Rejects {Resolve-InternalInstalledBase 1 '' 0 'package:br.com.lembrei.familia.internal' 'device' 'br.com.lembrei.familia.internal'} 'Inconsistent installed package accepted as absent'
} catch {$failures+="Absence error policy: $_"}
$root=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot ('../app/build/internal-gate-safety-'+[guid]::NewGuid().ToString('N'))))
try {
    $key=Join-Path $root 'partial-key';$build=Join-Path $root 'build';$verify=Join-Path $root 'verify'
    New-Item -ItemType Directory -Path $key,$build,$verify | Out-Null
    Set-Content -LiteralPath (Join-Path $key 'signing.p12') -Value 'placeholder, not a real key'
    $shell=(Get-Process -Id $PID).Path
    $project=Split-Path $PSScriptRoot -Parent
    foreach($entry in @(
        @{script='Build-Internal.ps1';arg='-OutputDirectory';output=$build;report='package-evidence.json'},
        @{script='Verify-Internal.ps1';arg='-EvidenceDirectory';output=$verify;report='internal-verified-artifact.json'}
    )) {
        $report=Join-Path $entry.output $entry.report
        [ordered]@{result='STALE_TEST_PASSED';checkedAt='2000-01-01'} | ConvertTo-Json | Set-Content -LiteralPath $report
        $previousPreference=$ErrorActionPreference
        try {
            $ErrorActionPreference='Continue'
            & $shell -NoProfile -NonInteractive -File (Join-Path $project $entry.script) -SigningDirectory $key -SkipBuild $entry.arg $entry.output *> (Join-Path $entry.output 'rejected-preflight.log')
            $exit=$LASTEXITCODE
        } finally { $ErrorActionPreference=$previousPreference }
        $result=Get-Content -LiteralPath $report -Raw | ConvertFrom-Json
        if($exit -eq 0 -or $result.result -match 'PASSED') {$failures+="$($entry.script) preserved an old PASS after invalid identity preflight"}
    }
} finally {
    $allowed=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../app/build'))+[IO.Path]::DirectorySeparatorChar
    if(!$root.StartsWith($allowed,[StringComparison]::OrdinalIgnoreCase)) {throw 'Unexpected cleanup path'}
    Remove-Item -LiteralPath $root -Recurse -Force
}
if($failures.Count) {throw ($failures -join "`n")}
Write-Output 'Internal gate safety: first-install absence, transport errors and stale-PASS invalidation passed without real keys or device access.'
exit 0
