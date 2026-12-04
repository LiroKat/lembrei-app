param(
    [Parameter(Mandatory=$true)][string]$Serial,
    [ValidateSet('br.com.lembrei.familia','br.com.lembrei.familia.internal')][string]$PackageName='br.com.lembrei.familia',
    [ValidateSet('Adb','Cold')][string]$RebootMode='Adb',
    [string]$AvdName,
    [int]$ClosedDelaySeconds=45,
    [int]$RebootDelaySeconds=240,
    [string]$RunId=[guid]::NewGuid().ToString(),
    [switch]$CleanupOnly
)
$ErrorActionPreference='Stop'
if ($Serial -notmatch '^emulator-\d+$') {throw 'Este gate opera somente em emulador autorizado, nunca em aparelho físico.'}
if ($ClosedDelaySeconds -lt 30 -or $ClosedDelaySeconds -gt 900 -or $RebootDelaySeconds -lt 180 -or $RebootDelaySeconds -gt 900) {throw 'Prazos: fechado30..900s; reboot180..900s.'}
if ([guid]::Parse($RunId).ToString() -cne $RunId) {throw 'RunId deve ser UUID canônico.'}
if ($RebootMode -eq 'Cold' -and $AvdName -notmatch '^[a-zA-Z0-9_.-]+$') {throw 'Reboot frio exige o nome explícito do mesmo AVD.'}
if (!$env:ANDROID_HOME) {throw 'Configure ANDROID_HOME.'}
$sdk=$env:ANDROID_HOME
$adb=Join-Path $sdk 'platform-tools/adb.exe'
$evidence=Join-Path $PSScriptRoot ('build/evidence/reminder-lifecycle-'+$RunId)
New-Item -ItemType Directory -Path $evidence -Force | Out-Null
$report=Join-Path $evidence $(if($CleanupOnly) {'cleanup-result-'+[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssfff')+'.json'} else {'result.json'})
$package=$PackageName
$class='br.com.lembrei.ReminderLifecycleFixtureTest'
$runner=$package+'.test/androidx.test.runner.AndroidJUnitRunner'
$prepared=$false
$result=[ordered]@{runId=$RunId;serial=$Serial;packageName=$package;rebootMode=$RebootMode;avdName=$AvdName;result='RUNNING_NOT_VERIFIED';closed='NOT_RUN';reboot='NOT_RUN';isolatedRestore='NOT_RUN';cleanup='NOT_RUN';startedAt=[DateTime]::UtcNow.ToString('o')}
function Save-Result {$result | ConvertTo-Json | Set-Content -LiteralPath $report}
function Adb([string[]]$Arguments) {
    $output=& $adb -s $Serial @Arguments
    if ($LASTEXITCODE -ne 0) {throw 'Comando adb não concluído; este gate não interpreta silêncio como aprovação.'}
    return $output
}
function Phase([string]$Name,[int]$DelaySeconds=0,[long]$BeforeAssertAt=0) {
    $arguments=@('shell','am','instrument','-w','-e','class',$class,'-e','engineeringRun',$RunId,'-e','fixturePhase',$Name)
    if ($DelaySeconds) {$arguments+=@('-e','delaySeconds',"$DelaySeconds")}
    if ($BeforeAssertAt) {$arguments+=@('-e','beforeAssertAt',"$BeforeAssertAt")}
    $arguments+=$runner
    $log=Join-Path $evidence ($Name+'.log')
    & $adb -s $Serial @arguments *> $log
    $exit=$LASTEXITCODE
    $output=Get-Content -LiteralPath $log -Raw
    if ($exit -ne 0 -or $output -notmatch 'OK \(1 test\)' -or $output -match 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed|AssumptionViolated|INSTRUMENTATION_STATUS_CODE: -4') {throw "Fase $Name falhou/não executou; consulte $log"}
    return $output
}
function Device-Millis {
    $raw=(Adb @('shell','date','+%s')) -join ''
    if ($raw -notmatch '^\d+$') {throw 'Relógio do emulador não confirmado.'}
    return [long]$raw*1000
}
function Installed-Hash([string]$Name) {
    $paths=@(Adb @('shell','pm','path',$Name))
    if ($paths.Count -ne 1 -or $paths[0] -notmatch '^package:(/data/app/[a-zA-Z0-9_~+=./-]+\.apk)$') {throw 'Este roteiro exige um APK único instalado; não confirmou o artefato alvo.'}
    $path=$Matches[1]
    $hash=(Adb @('shell','sha256sum',$path)) -join ''
    if ($hash -notmatch '^([a-fA-F0-9]{64})\s') {throw 'SHA256 do APK instalado não confirmado.'}
    return $Matches[1].ToUpperInvariant()
}
function Close-App {
    Adb @('shell','input','keyevent','KEYCODE_HOME') | Out-Null
    $until=[DateTime]::UtcNow.AddSeconds(15)
    do {
        # HOME transitions asynchronously; am kill may correctly ignore a process that is not cached yet.
        Adb @('shell','am','kill',$package) | Out-Null
        $pidResult=& $adb -s $Serial shell pidof $package
        $pidExit=$LASTEXITCODE
        if ($pidExit -eq 1 -and [string]::IsNullOrWhiteSpace(($pidResult -join ''))) {
            Add-Content -LiteralPath (Join-Path $evidence 'process-absent-before-wait.txt') -Value ('pidof returned1 with no PID; deviceTimeMillis='+(Device-Millis))
            return
        }
        if ($pidExit -ne 0 -and $pidExit -ne 1) {throw 'Não foi possível verificar o processo do app.'}
        if ([DateTime]::UtcNow -ge $until) {throw 'App permaneceu ativo. Encerre serviços de teste pela UI; não usar force-stop para aprovar este cenário.'}
        Start-Sleep -Milliseconds 250
    } while ($true)
}
function Wait-AfterDue([long]$Due) {
    $until=[DateTime]::UtcNow.AddSeconds(1000)
    while ((Device-Millis) -lt $Due+20000) {
        if ([DateTime]::UtcNow -ge $until) {throw 'Prazo de espera do alarme excedido.'}
        Start-Sleep -Seconds 2
    }
}
function Capture-FixtureNotification([string]$Id,[string]$Label) {
    if ($Id -notmatch '^[a-f0-9-]{36}$') {throw 'Identificador da notificação sintética inválido.'}
    $notifications=Adb @('shell','dumpsys','notification')
    $matches=@($notifications | Where-Object {$_ -match 'NotificationRecord\(' -and
        $_ -match ('pkg='+[regex]::Escape($package)+'(?:\s|,)') -and
        $_ -match ('tag='+[regex]::Escape($Id)+'(?:\s|,)') -and $_ -match '(?:\s|,)id=1(?:\s|,)'})
    if ($matches.Count -ne 1) {throw 'O sistema não confirmou a notificação sintética ativa antes do assert. Nenhuma notificação alheia é gravada.'}
    $matches | Set-Content -LiteralPath (Join-Path $evidence ($Label+'-notification-before-instrumentation.txt'))
}
function Cold-Reboot {
    $port=[int]$Serial.Substring('emulator-'.Length)
    if ($port -lt 5554 -or $port -gt 5682 -or $port%2 -ne 0) {throw 'Porta de console do emulador fora do intervalo esperado.'}
    $namePattern='(?:^|\s)-avd\s+'+[regex]::Escape($AvdName)+'(?:\s|$)'
    $portPattern='(?:^|\s)-port\s+'+$port+'(?:\s|$)'
    $owned=@(Get-CimInstance Win32_Process | Where-Object {$_.Name -match '^(emulator|qemu-system-x86_64(?:-headless)?)\.exe$' -and
        $_.CommandLine -match $namePattern -and $_.CommandLine -match $portPattern})
    if (@($owned | Where-Object {$_.Name -match '^qemu-'}).Count -ne 1) {throw 'Não confirmou um único VM do AVD/serial selecionados; não encerrar outros processos.'}
    $owned | Select-Object Name,ProcessId | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $evidence 'cold-reboot-owned-processes.json')
    # The emulator console cuts virtual power. Flush guest writes as an orderly Android restart would.
    Adb @('shell','sync') | Out-Null
    $console=Start-Process -FilePath $adb -ArgumentList @('-s',$Serial,'emu','kill') -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput (Join-Path $evidence 'cold-reboot-stop.log') -RedirectStandardError (Join-Path $evidence 'cold-reboot-stop-error.log')
    if (!$console.WaitForExit(15000)) {Stop-Process -Id $console.Id -ErrorAction SilentlyContinue}
    $shutdownDeadline=[DateTime]::UtcNow.AddSeconds(15)
    while(@($owned | Where-Object {Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue}).Count -gt 0 -and [DateTime]::UtcNow -lt $shutdownDeadline) {
        Start-Sleep -Milliseconds 250
    }
    foreach($process in $owned) {
        $current=Get-CimInstance Win32_Process -Filter ('ProcessId='+$process.ProcessId)
        if ($null -ne $current -and $current.CreationDate -eq $process.CreationDate -and $current.CommandLine -eq $process.CommandLine) {
            Stop-Process -Id $process.ProcessId
        }
    }
    $emulator=Join-Path $sdk 'emulator/emulator.exe'
    $launched=Start-Process -FilePath $emulator -ArgumentList @('-avd',$AvdName,'-port',"$port",'-no-window','-no-audio','-no-snapshot','-gpu','swiftshader_indirect') `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $evidence 'cold-reboot-start.log') -RedirectStandardError (Join-Path $evidence 'cold-reboot-start-error.log')
    $result.emulatorLaunchPid=$launched.Id
    Save-Result
}
Save-Result
try {
    $devices=& $adb devices
    if ($LASTEXITCODE -ne 0 -or !($devices -match ('^'+[regex]::Escape($Serial)+'\s+device\s*$'))) {throw 'Emulador não está conectado.'}
    Adb @('shell','pm','path',$package) | Out-Null
    Adb @('shell','pm','path',($package+'.test')) | Out-Null
    if ($CleanupOnly) {Phase 'cleanup' | Out-Null;$result.cleanup='PASSED';$result.result='CLEANUP_ONLY';Save-Result;return}
    $result.apkSha256=Installed-Hash $package
    $result.testApkSha256=Installed-Hash ($package+'.test')
    $result.apiLevel=((Adb @('shell','getprop','ro.build.version.sdk')) -join '').Trim()
    $version=Adb @('shell','dumpsys','package',$package)
    $version | Select-String 'versionCode=|versionName=' | ForEach-Object {$_.Line} | Set-Content (Join-Path $evidence 'installed-version.txt')
    $beforeBoot=((Adb @('shell','cat','/proc/sys/kernel/random/boot_id')) -join '').Trim()
    if ($beforeBoot -notmatch '^[a-f0-9-]{36}$') {throw 'Identificador do boot não confirmado.'}
    $result.bootIdBefore=$beforeBoot
    $prepared=$true
    $seed=Phase 'prepareClosed' $ClosedDelaySeconds
    if ($seed -notmatch 'LEMBREI_DUE_AT_MILLIS=(\d+)') {throw 'A fixture não confirmou horário agendado.'}
    $coldDue=[long]$Matches[1]
    $result.closedDueAt=$coldDue
    if ($seed -notmatch 'LEMBREI_FIXTURE_ID=([a-f0-9-]{36})') {throw 'A fixture não confirmou ID agendado.'}
    $coldId=$Matches[1]
    # Launch once normally, then HOME + am kill. Force-stop changes Android's stopped-package policy and is a different scenario.
    $opened=Adb @('shell','am','start','-n',($package+'/br.com.lembrei.MainActivity'))
    if (($opened -join ' ') -match 'Error:|Error type') {throw 'A Activity principal não foi aberta normalmente; não prosseguir com um bootstrap inválido.'}
    Close-App
    Wait-AfterDue $coldDue
    Capture-FixtureNotification $coldId 'closed'
    Phase 'assertClosed' 0 (Device-Millis) | Out-Null
    $result.closed='PASSED_NOTIFICATION_BEFORE_ASSERTION_PROCESS';Save-Result
    $seed=Phase 'prepareReboot' $RebootDelaySeconds
    if ($seed -notmatch 'LEMBREI_DUE_AT_MILLIS=(\d+)') {throw 'A fixture não confirmou horário pós-boot.'}
    $rebootDue=[long]$Matches[1]
    $result.rebootDueAt=$rebootDue
    if ($seed -notmatch 'LEMBREI_FIXTURE_ID=([a-f0-9-]{36})') {throw 'A fixture não confirmou ID pós-boot.'}
    $rebootId=$Matches[1]
    Close-App
    if ($RebootMode -eq 'Cold') {Cold-Reboot} else {Adb @('reboot') | Out-Null}
    $bootDeadline=[DateTime]::UtcNow.AddMinutes(5)
    do {
        $devices=& $adb devices
        if ($LASTEXITCODE -eq 0 -and ($devices -match ('^'+[regex]::Escape($Serial)+'\s+device\s*$'))) {
            $completed=& $adb -s $Serial shell getprop sys.boot_completed
            if ($LASTEXITCODE -eq 0 -and ($completed -join '').Trim() -eq '1') {break}
        }
        if ([DateTime]::UtcNow -ge $bootDeadline) {throw 'Reboot não concluiu no prazo; resultado não verificado.'}
        Start-Sleep -Seconds 2
    } while ($true)
    Adb @('shell','input','keyevent','KEYCODE_WAKEUP') | Out-Null
    Adb @('shell','input','keyevent','KEYCODE_MENU') | Out-Null
    $afterBoot=((Adb @('shell','cat','/proc/sys/kernel/random/boot_id')) -join '').Trim()
    if ($afterBoot -notmatch '^[a-f0-9-]{36}$' -or $afterBoot -eq $beforeBoot) {throw 'Não houve mudança real comprovada de boot.'}
    $result.bootIdAfter=$afterBoot
    Save-Result
    if ((Device-Millis) -ge $rebootDue-15000) {throw 'O boot terminou perto/depois do alvo. Repita com RebootDelaySeconds maior; não aceitar alarme atrasado como prova de reagendamento futuro.'}
    # Do not open MainActivity or manually reconcile after boot: only the real system broadcast may rebuild these alarms.
    Wait-AfterDue $rebootDue
    Capture-FixtureNotification $rebootId 'reboot'
    Phase 'assertReboot' 0 (Device-Millis) | Out-Null
    $result.reboot='PASSED_REAL_REBOOT_NOTIFICATION_BEFORE_ASSERTION_PROCESS';Save-Result
    Phase 'restoreIsolated' | Out-Null
    $result.isolatedRestore='PASSED_ISOLATED_NOT_COMBINED_WITH_REBOOT'
    $result.result='CHECKS_PASSED_CLEANUP_PENDING'
} catch {
    $result.result='FAILED_NOT_VERIFIED';Save-Result
    throw
} finally {
    if ($prepared) {
        try {Phase 'cleanup' | Out-Null;$result.cleanup='PASSED'}
        catch {$result.cleanup='FAILED';$result.result='FAILED_CLEANUP_NOT_VERIFIED';Save-Result;throw}
    }
    Save-Result
}
if ($result.result -eq 'CHECKS_PASSED_CLEANUP_PENDING') {
    $result.result='EMULATOR_ALARM_REBOOT_AND_SEPARATE_RESTORE_PASSED';Save-Result
    Write-Output "Ensaio emulador aprovado; restore foi isolado e separado do reboot. Evidências: $evidence"
}
