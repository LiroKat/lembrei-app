param(
    [string]$Serial='emulator-5556',
    [string]$SigningDirectory=$env:LEMBREI_INTERNAL_SIGNING_DIR,
    [switch]$SkipBuild,
    [string]$EvidenceDirectory,
    [ValidateSet('Cold','Adb')][string]$RebootMode='Cold',
    [string]$AvdName
)
$ErrorActionPreference='Stop'
$evidence=if($EvidenceDirectory) {$EvidenceDirectory} else {Join-Path $PSScriptRoot 'build/evidence'}
New-Item -ItemType Directory -Path $evidence -Force | Out-Null
$report=Join-Path $evidence 'internal-verified-artifact.json'
$result=[ordered]@{result='FAILED_NOT_VERIFIED';serial=$Serial;package='br.com.lembrei.familia.internal';rebootMode=$RebootMode;avdName=$AvdName;startedAt=[DateTime]::UtcNow.ToString('o');core='NOT_RUN';reminderLifecycle='NOT_RUN';cleanup='NOT_RUN'}
$result | ConvertTo-Json | Set-Content -LiteralPath $report
Import-Module (Join-Path $PSScriptRoot 'scripts/InternalPackaging.psm1') -Force
if($Serial -notmatch '^emulator-\d+$') {throw 'This engineering gate never installs on a physical device'}
$package='br.com.lembrei.familia.internal'
$runner="$package.test/androidx.test.runner.AndroidJUnitRunner"
$state=Get-InternalSigningState $SigningDirectory
if($state.state -ne 'EXISTING') {throw 'Persistent internal signing identity is absent'}
$result.certificate=$state.certificate
if (!$env:ANDROID_HOME -or !$env:JAVA_HOME) {throw 'Set ANDROID_HOME and JAVA_HOME.'}
if ($RebootMode -eq 'Cold' -and $AvdName -notmatch '^[a-zA-Z0-9_.-]+$') {throw 'Supply the test AVD name for a cold reboot.'}
$adb=Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
$signer=Join-Path $env:ANDROID_HOME 'build-tools/35.0.0/apksigner.bat'
$out=Join-Path $PSScriptRoot 'app/build/outputs/internal-signed'
$networkTouched=$false
function Adb([string[]]$Arguments) {Invoke-InternalTool $adb (@('-s',$Serial)+$Arguments)}
function Installed-Base([string]$Name) {
    $path=Invoke-InternalProcess $adb @('-s',$Serial,'shell','pm','path',$Name)
    $presence=[pscustomobject]@{exitCode=-1;output=''};$device=''
    if([string]::IsNullOrWhiteSpace($path.output)) {
        $device=Adb @('get-state')
        $presence=Invoke-InternalProcess $adb @('-s',$Serial,'shell','pm','list','packages','--user','0',$Name)
    }
    Resolve-InternalInstalledBase $path.exitCode $path.output $presence.exitCode $presence.output $device $Name
}
function Installed-Hash([string]$Name) {
    $path=Installed-Base $Name
    if(!$path) {throw 'Installed package is absent'}
    $raw=Adb @('shell','sha256sum',$path)
    if($raw -notmatch '^([a-fA-F0-9]{64})\s') {throw 'Installed APK digest not confirmed'}
    $Matches[1].ToUpperInvariant()
}
try {
    $devices=Invoke-InternalTool $adb @('devices')
    if($devices -notmatch ('(?m)^'+[regex]::Escape($Serial)+'\s+device\s*$')) {throw 'Selected emulator is not connected'}
    $api=[int](Adb @('shell','getprop','ro.build.version.sdk'))
    if($api -lt 30) {throw 'This offline orchestration requires API30+; API26 compatibility needs its separately recorded gate'}
    $dedicated=Join-Path $PSScriptRoot 'Verify-ReminderReboot.ps1'
    $dedicatedParameters=(Get-Command $dedicated).Parameters
    if(!$dedicatedParameters.ContainsKey('PackageName') -or !$dedicatedParameters.ContainsKey('RebootMode') -or !$dedicatedParameters.ContainsKey('AvdName')) {throw 'The reminder/reboot gate must support the internal applicationId and the selected verified reboot mode'}
    & (Join-Path $PSScriptRoot 'Build-Internal.ps1') -SigningDirectory $SigningDirectory -SkipBuild:$SkipBuild
    $candidate=Get-Content -LiteralPath (Join-Path $out 'package-evidence.json') -Raw | ConvertFrom-Json
    if($candidate.result -ne 'SIGNED_PACKAGED_NOT_DEVICE_VERIFIED' -or $candidate.identity -ine $state.certificate) {throw 'Packaged candidate not confirmed'}
    $app=@($candidate.artifacts | Where-Object {$_.package -eq $package})
    $test=@($candidate.artifacts | Where-Object {$_.package -eq "$package.test"})
    if($app.Count -ne 1 -or $test.Count -ne 1) {throw 'Unexpected artifact set'}
    $app=$app[0];$test=$test[0]
    foreach($artifact in @($app,$test)) {
        if((Get-FileHash -LiteralPath $artifact.path -Algorithm SHA256).Hash -ne $artifact.sha256) {throw 'Packaged artifact changed before installation'}
        $prior=Installed-Base $artifact.package
        if($prior) {
            $pulled=Join-Path $out ($artifact.package+'.previous.apk')
            Adb @('pull',$prior,$pulled) | Out-Null
            $cert=Invoke-InternalTool $signer @('verify','--print-certs',$pulled)
            if($cert -notmatch ('(?im)^Signer #1 certificate SHA-256 digest:\s*'+$state.certificate+'\s*$')) {throw 'Installed internal package has a different update identity; preserve its data and do not uninstall'}
        }
    }
    # Separate package IDs preserve every byte of the existing debug app and its tests.
    Adb @('install','-r',$app.path) | Out-Null
    Adb @('install','-r','-t',$test.path) | Out-Null
    $installed=Installed-Base $package
    $pulled=Join-Path $out 'installed-base.apk'
    Adb @('pull',$installed,$pulled) | Out-Null
    if((Get-FileHash -LiteralPath $pulled -Algorithm SHA256).Hash -ne $app.sha256) {throw 'Installed app differs from the signed candidate'}
    $installedCert=Invoke-InternalTool $signer @('verify','--verbose','--print-certs',$pulled)
    if($installedCert -notmatch ('(?im)^Signer #1 certificate SHA-256 digest:\s*'+$state.certificate+'\s*$')) {throw 'Installed certificate differs from the persistent identity'}
    $installedCert | Set-Content -LiteralPath (Join-Path $evidence 'internal-installed-certificate.txt')
    $permissions=Adb @('shell','dumpsys','package',$package)
    $notificationReady=$api -lt 33 -or $permissions -match 'android\.permission\.POST_NOTIFICATIONS:\s*granted=true'
    $exactReady=$api -lt 31
    if($api -ge 31) {$exactReady=(Adb @('shell','cmd','appops','get',$package,'SCHEDULE_EXACT_ALARM')) -match 'SCHEDULE_EXACT_ALARM:\s*allow'}
    $result.permissions=[ordered]@{notifications=[bool]$notificationReady;exactAlarms=[bool]$exactReady}
    if(!$notificationReady -or !$exactReady) {
        Adb @('shell','am','start','-n',"$package/br.com.lembrei.MainActivity") | Out-Null
        throw 'PREPARATION_REQUIRED: authorize notifications and exact alarms through the normal internal app/Android UI, select USER, then rerun with -SkipBuild. Installation/data were preserved; no grant/appops bypass is performed.'
    }
    $airplane=(Adb @('shell','settings','get','global','airplane_mode_on')).Trim()
    if($airplane -notin @('0','1')) {throw 'Initial airplane mode is unknown'}
    $wifi=Adb @('shell','cmd','wifi','status')
    if($wifi -notmatch '(?im)^Wifi is (enabled|disabled)\s*$') {throw 'Initial Wi-Fi status is unknown'}
    $wifiEnabled=$Matches[1] -eq 'enabled'
    $networkTouched=$true
    Adb @('shell','cmd','connectivity','airplane-mode','enable') | Out-Null
    Adb @('shell','svc','wifi','disable') | Out-Null
    if((Adb @('shell','settings','get','global','airplane_mode_on')).Trim() -ne '1' -or (Adb @('shell','cmd','wifi','status')) -notmatch '(?im)^Wifi is disabled\s*$') {throw 'Offline mode not confirmed'}
    $exclusions=[ordered]@{
        'br.com.lembrei.RemoteBrokerTest'='Seven tests use the debug-only HTTP127 Node broker; production-like internal refuses that scheme. They run in the separate complete debug gate.'
        'br.com.lembrei.ReminderLifecycleFixtureTest'='Executed separately below by the actual process-closure/reboot/isolated-restore host gate; not skipped as approved.'
    }
    $exclusions | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $evidence 'internal-test-exclusions.json')
    $log=Join-Path $evidence 'internal-instrumented.log'
    & $adb -s $Serial shell am instrument -w -e notClass (($exclusions.Keys) -join ',') -e expectedCertificateSha256 $state.certificate $runner *> $log
    $instrumentExit=$LASTEXITCODE
    $output=Get-Content -LiteralPath $log -Raw
    if($instrumentExit -ne 0 -or $output -notmatch 'OK \([1-9]\d* tests?\)' -or $output -match 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed|AssumptionViolated|INSTRUMENTATION_STATUS_CODE: -4') {throw 'Internal offline suite did not pass; no packaging approval'}
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $testArchive=[IO.Compression.ZipFile]::OpenRead($test.path)
    try {
        if (!$testArchive.GetEntry('assets/oculos.pcm')) {throw 'Offline speech was not verified: the installed test APK lacks the synthetic fixture.'}
    } finally { $testArchive.Dispose() }
    $result.core='SIGNED_INTERNAL_OFFLINE_SUITE_PASSED'
    # This gate fails if permissions/profile have not been authorized through the normal app/Android UI.
    $lifecycleRun=[guid]::NewGuid().ToString()
    & $dedicated -Serial $Serial -PackageName $package -RunId $lifecycleRun -RebootMode $RebootMode -AvdName $AvdName
    $childSucceeded=$?;$childExit=$LASTEXITCODE
    if(!$childSucceeded -or $childExit -ne 0) {throw 'Dedicated lifecycle process failed'}
    $childReport=Get-Content -LiteralPath (Join-Path $PSScriptRoot "build/evidence/reminder-lifecycle-$lifecycleRun/result.json") -Raw | ConvertFrom-Json
    Assert-InternalLifecycleReport $childReport $package $app.sha256 $test.sha256 $lifecycleRun $Serial
    if($childReport.rebootMode -ne $RebootMode -or ($RebootMode -eq 'Cold' -and $childReport.avdName -ne $AvdName)) {throw 'Child reboot mode or AVD identity did not match the requested gate'}
    $result.lifecycleRunId=$lifecycleRun
    $result.reminderLifecycle='SIGNED_INTERNAL_REAL_REBOOT_AND_ISOLATED_RESTORE_PASSED'
    foreach($artifact in @($app,$test)) {
        if((Get-FileHash -LiteralPath $artifact.path -Algorithm SHA256).Hash -ne $artifact.sha256 -or (Installed-Hash $artifact.package) -ne $artifact.sha256) {throw 'Signed or installed artifact changed during validation'}
    }
    $result.apkSha256=$app.sha256;$result.testSha256=$test.sha256;$result.versionCode=$app.versionCode;$result.versionName=$app.versionName
    $result.result='INTERNAL_SIGNED_OFFLINE_AND_LIFECYCLE_PASSED_NOT_PHYSICAL_ACCEPTANCE'
} finally {
    try {
        if($networkTouched) {
            $mode=if($airplane -eq '1') {'enable'} else {'disable'}
            Adb @('shell','cmd','connectivity','airplane-mode',$mode) | Out-Null
            $wifiMode=if($wifiEnabled) {'enable'} else {'disable'}
            Adb @('shell','svc','wifi',$wifiMode) | Out-Null
            $expectedWifi=if($wifiEnabled) {'enabled'} else {'disabled'}
            $deadline=[DateTime]::UtcNow.AddSeconds(15)
            while((Adb @('shell','cmd','wifi','status')) -notmatch ('(?im)^Wifi is '+$expectedWifi+'\s*$')) {
                if([DateTime]::UtcNow -ge $deadline) {throw 'Wi-Fi state not restored'}
                Start-Sleep -Milliseconds 200
            }
            if((Adb @('shell','settings','get','global','airplane_mode_on')).Trim() -ne $airplane) {throw 'Airplane mode not restored'}
        }
        $result.cleanup='PASSED'
    } catch {$result.result='FAILED_CLEANUP_NOT_VERIFIED';$result.cleanup='FAILED';throw}
    finally {
        $result.checkedAt=[DateTime]::UtcNow.ToString('o')
        $result | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $report
    }
}
Write-Output 'Signed internal APK, installed hash/certificate, offline suite and real lifecycle gate passed. This is not physical acceptance or publication approval.'
