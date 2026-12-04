param([string]$Serial = 'emulator-5554')

$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
if (!$env:JAVA_HOME -or !$env:ANDROID_HOME) { throw 'Configure JAVA_HOME e ANDROID_HOME.' }
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
$evidence = Join-Path $projectRoot 'build/evidence'
New-Item -ItemType Directory -Path $evidence -Force | Out-Null
$artifactReport = Join-Path $evidence 'verify-artifact.json'
[ordered]@{serial=$Serial; checkedAt=[DateTime]::UtcNow.ToString('o'); result='RUNNING_NOT_VERIFIED'} |
    ConvertTo-Json | Set-Content -LiteralPath $artifactReport
$report = $null
$fixture = $null
$reverseAdded = $false
$fixtureId = [guid]::NewGuid().ToString('N')
$metadata = Join-Path $evidence ('verify-fixture-' + $fixtureId + '.json')
Push-Location $projectRoot
try {
    if ($Serial -notmatch '^emulator-\d+$') { throw 'Escolha um emulador conectado. Este comando não instala em aparelhos físicos.' }
    $devices = & $adb devices
    if ($LASTEXITCODE -ne 0 -or
        -not ($devices -match ('^' + [regex]::Escape($Serial) + '\s+device\s*$'))) {
        throw 'Escolha um emulador conectado. Este comando não instala em aparelhos físicos.'
    }
    $speechAsset = 'app/build/generated/speech-fixture/oculos.pcm'
    if (!(Test-Path -LiteralPath $speechAsset)) {
        try { & ./scripts/New-SpeechFixture.ps1 }
        catch { Write-Warning 'Amostra de fala indisponível. A suíte prosseguirá com essa limitação.' }
    }
    $speechAvailable = Test-Path -LiteralPath $speechAsset -PathType Leaf
    & ./gradlew.bat test lint assembleDebug :app:assembleDebugAndroidTest --console=plain *> "$evidence/verify-gradle.log"
    if ($LASTEXITCODE -ne 0) { throw 'Gate Gradle falhou. Consulte build/evidence/verify-gradle.log.' }
    & node --test broker/broker.test.mjs *> "$evidence/verify-broker.log"
    if ($LASTEXITCODE -ne 0) { throw 'Gate do broker falhou.' }
    $verifiedApk = Get-Item app/build/outputs/apk/debug/app-debug.apk
    $installedHash = (Get-FileHash $verifiedApk.FullName -Algorithm SHA256).Hash
    $installedBytes = $verifiedApk.Length
    $testApkPath = Join-Path $projectRoot 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
    $installedTestHash = (Get-FileHash $testApkPath -Algorithm SHA256).Hash
    & $adb -s $Serial install -r app/build/outputs/apk/debug/app-debug.apk
    if ($LASTEXITCODE -ne 0) { throw 'Falha ao instalar APK no emulador.' }
    & $adb -s $Serial install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    if ($LASTEXITCODE -ne 0) { throw 'Falha ao instalar suíte no emulador.' }
    $fixture = Start-Process -FilePath node -ArgumentList @('broker/fixture-server.mjs', ('"' + $metadata + '"'), $Serial, $fixtureId) -WorkingDirectory $projectRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput "$evidence/verify-fixture.log" -RedirectStandardError "$evidence/verify-fixture-error.log"
    $deadline = [DateTime]::UtcNow.AddSeconds(30)
    while (-not (Test-Path -LiteralPath $metadata)) {
        if ($fixture.HasExited -or [DateTime]::UtcNow -ge $deadline) { throw 'Fixture local do broker não iniciou.' }
        Start-Sleep -Milliseconds 100
    }
    $fixtureInfo = Get-Content -LiteralPath $metadata -Raw | ConvertFrom-Json
    if ($fixtureInfo.pid -ne $fixture.Id -or $fixtureInfo.port -lt 1 -or $fixtureInfo.port -gt 65535) { throw 'Fixture inválida.' }
    $existingReverse = & $adb -s $Serial reverse --list
    if ($LASTEXITCODE -ne 0) { throw 'Não foi possível conferir os encaminhamentos existentes.' }
    if ($existingReverse -match 'tcp:18787\s') { throw 'Porta de teste 18787 já encaminhada; preserve o processo existente e encerre-o antes deste gate.' }
    & $adb -s $Serial reverse tcp:18787 ('tcp:' + $fixtureInfo.port)
    if ($LASTEXITCODE -ne 0) { throw 'Falha no canal local de teste.' }
    $reverseAdded = $true
    $apiValue = & $adb -s $Serial shell getprop ro.build.version.sdk
    if ($LASTEXITCODE -ne 0 -or "$apiValue" -notmatch '^\d+$') { throw 'Não foi possível conferir a API do emulador.' }
    $apiLevel = [int]$apiValue
    if ($apiLevel -ge 30) {
        & $adb -s $Serial shell cmd connectivity airplane-mode enable
        if ($LASTEXITCODE -ne 0) { throw 'Falha ao configurar modo avião.' }
        $airplane = (& $adb -s $Serial shell settings get global airplane_mode_on).Trim()
        if ($LASTEXITCODE -ne 0 -or $airplane -ne '1') { throw 'O Android não confirmou o modo avião.' }
        $networkMode = 'AIRPLANE_MODE'
    } else {
        $airplane = (& $adb -s $Serial shell settings get global airplane_mode_on).Trim()
        if ($LASTEXITCODE -ne 0 -or $airplane -ne '1') { throw 'Ative modo avião nas configurações do emulador legado antes de executar o gate.' }
        $networkMode = 'AIRPLANE_MODE_PRECONFIGURED_SYSTEM_SETTINGS'
    }
    if ($apiLevel -ge 30) {
        $wifiStatus = (& $adb -s $Serial shell cmd wifi status) -join ' '
        if ($LASTEXITCODE -ne 0 -or $wifiStatus -notmatch 'Wi-?Fi is disabled') { throw 'Desative o Wi-Fi do emulador para verificar o funcionamento offline.' }
    }
    & $adb -s $Serial shell am instrument -w -e brokerFixtureId $fixtureId -e notClass br.com.lembrei.ReminderLifecycleFixtureTest,br.com.lembrei.InternalInstallSmokeTest br.com.lembrei.familia.test/androidx.test.runner.AndroidJUnitRunner *> "$evidence/verify-instrumented.log"
    $instrumentExit = $LASTEXITCODE
    $result = Get-Content "$evidence/verify-instrumented.log" -Raw
    if (!$speechAvailable) { Write-Warning 'Verificação de voz incompleta. Consulte OfflineSpeechTest no log instrumentado.' }
    if ($instrumentExit -ne 0 -or $result -notmatch 'OK \([1-9]\d* tests?\)' -or $result -match 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed|AssumptionViolated|INSTRUMENTATION_STATUS_CODE: -4') {
        throw 'Gate instrumentado falhou. Consulte build/evidence/verify-instrumented.log.'
    }
    if (!$speechAvailable) { throw 'Suíte executada sem a amostra de fala sintética. Não há aprovação completa.' }
    $apk = Get-Item app/build/outputs/apk/debug/app-debug.apk
    if ((Get-FileHash $apk.FullName -Algorithm SHA256).Hash -ne $installedHash -or
        (Get-FileHash $testApkPath -Algorithm SHA256).Hash -ne $installedTestHash) {
        throw 'Artefatos mudaram durante a suíte. Repita o gate sem executar outro build em paralelo.'
    }
    $report = [ordered]@{ apk=$apk.FullName; bytes=$installedBytes; sha256=$installedHash; testSha256=$installedTestHash; serial=$Serial; apiLevel=$apiLevel; networkMode=$networkMode; checkedAt=[DateTime]::UtcNow.ToString('o'); result='V1_DEBUG_OFFLINE_PASSED' }
} catch {
    [ordered]@{serial=$Serial; checkedAt=[DateTime]::UtcNow.ToString('o'); result='FAILED_NOT_VERIFIED'} |
        ConvertTo-Json | Set-Content -LiteralPath $artifactReport
    throw
} finally {
    try {
        $cleanupErrors = @()
        if ($reverseAdded) {
            try {
                & $adb -s $Serial reverse --remove tcp:18787
                if ($LASTEXITCODE -ne 0) { throw 'Falha ao remover o encaminhamento de teste.' }
            } catch { $cleanupErrors += $_ }
        }
        try { if ($null -ne $fixture -and -not $fixture.HasExited) { Stop-Process -Id $fixture.Id } } catch { $cleanupErrors += $_ }
        if ($null -ne $fixture) {
            try {
                & $adb -s $Serial shell run-as br.com.lembrei.familia rm -f "cache/broker-$fixtureId.json"
                if ($LASTEXITCODE -ne 0) { throw 'Falha ao remover as identidades de ensaio do emulador.' }
            } catch { $cleanupErrors += $_ }
        }
        try { if (Test-Path -LiteralPath ($metadata + '.tmp')) { Remove-Item -LiteralPath ($metadata + '.tmp') } } catch { $cleanupErrors += $_ }
        try { if (Test-Path -LiteralPath $metadata) { Remove-Item -LiteralPath $metadata } } catch { $cleanupErrors += $_ }
        if ($cleanupErrors.Count) { throw 'Falha na limpeza do gate; confira fixture e encaminhamento locais.' }
    } catch {
        [ordered]@{serial=$Serial; checkedAt=[DateTime]::UtcNow.ToString('o'); result='FAILED_CLEANUP_NOT_VERIFIED'} |
            ConvertTo-Json | Set-Content -LiteralPath $artifactReport
        throw
    } finally { Pop-Location }
}
$report | ConvertTo-Json | Set-Content -LiteralPath $artifactReport
Write-Output 'Suíte offline da V1 aprovada. Reboot e APK interno possuem verificações separadas.'
