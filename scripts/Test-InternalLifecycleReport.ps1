$ErrorActionPreference='Stop'
Import-Module (Join-Path $PSScriptRoot 'InternalPackaging.psm1') -Force
$run=[guid]::NewGuid().ToString()
$app='A1'*32;$test='B2'*32
$report=[pscustomobject]@{runId=$run;serial='emulator-5556';packageName='br.com.lembrei.familia.internal';apkSha256=$app;testApkSha256=$test;
    result='EMULATOR_ALARM_REBOOT_AND_SEPARATE_RESTORE_PASSED';cleanup='PASSED';closed='PASSED_NOTIFICATION_BEFORE_ASSERTION_PROCESS';
    reboot='PASSED_REAL_REBOOT_NOTIFICATION_BEFORE_ASSERTION_PROCESS';isolatedRestore='PASSED_ISOLATED_NOT_COMBINED_WITH_REBOOT'}
Assert-InternalLifecycleReport $report 'br.com.lembrei.familia.internal' $app $test $run 'emulator-5556'
function Rejects([scriptblock]$Action,[string]$Message) {$rejected=$false;try {& $Action | Out-Null} catch {$rejected=$true};if(!$rejected) {throw $Message}}
foreach($mutation in @(
    @{key='result';value='CHECKS_PASSED_CLEANUP_PENDING'},@{key='cleanup';value='FAILED'},
    @{key='packageName';value='br.com.lembrei.familia'},@{key='apkSha256';value=('C3'*32)},
    @{key='runId';value=[guid]::NewGuid().ToString()},@{key='reboot';value='NOT_RUN'}
)) {
    $changed=$report | ConvertTo-Json | ConvertFrom-Json
    $changed.($mutation.key)=$mutation.value
    Rejects {Assert-InternalLifecycleReport $changed 'br.com.lembrei.familia.internal' $app $test $run 'emulator-5556'} "Unverified lifecycle report accepted: $($mutation.key)"
}
Write-Output 'Internal child lifecycle report: valid result accepted; pending cleanup, wrong artifact/package/run and missing reboot rejected.'
exit 0
