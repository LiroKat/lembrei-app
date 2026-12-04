param([string]$Destino=(Join-Path $PSScriptRoot 'build/entregas'))
$ErrorActionPreference='Stop'
$evidence=Join-Path $PSScriptRoot 'build/evidence'
$debug=Get-Content (Join-Path $evidence 'verify-artifact.json') -Raw | ConvertFrom-Json
$internal=Get-Content (Join-Path $evidence 'internal-verified-artifact.json') -Raw | ConvertFrom-Json
$packaged=Get-Content (Join-Path $PSScriptRoot 'app/build/outputs/internal-signed/package-evidence.json') -Raw | ConvertFrom-Json
if($debug.result -ne 'V1_DEBUG_OFFLINE_PASSED' -or
    $internal.result -ne 'INTERNAL_SIGNED_OFFLINE_AND_LIFECYCLE_PASSED_NOT_PHYSICAL_ACCEPTANCE' -or
    $internal.cleanup -ne 'PASSED') {throw 'A entrega exige aprovação da suíte debug e dos ensaios do APK interno.'}
if((Get-FileHash (Join-Path $PSScriptRoot 'app/build/outputs/apk/debug/app-debug.apk')).Hash -ne $debug.sha256 -or
    (Get-FileHash (Join-Path $PSScriptRoot 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk')).Hash -ne $debug.testSha256) {
    throw 'Os artefatos debug atuais diferem dos aprovados pela suíte.'
}
$apps=@($packaged.artifacts | Where-Object package -eq 'br.com.lembrei.familia.internal')
if($apps.Count -ne 1) {throw 'APK interno ausente ou ambíguo.'}
$app=$apps[0]
$tests=@($packaged.artifacts | Where-Object package -eq 'br.com.lembrei.familia.internal.test')
if($tests.Count -ne 1 -or $tests[0].sha256 -ne $internal.testSha256) {throw 'A suíte assinada difere da suíte validada.'}
if($packaged.result -ne 'SIGNED_PACKAGED_NOT_DEVICE_VERIFIED' -or $app.sha256 -notmatch '^[A-F0-9]{64}$' -or
    $app.sha256 -ne $internal.apkSha256 -or $app.certificate -ne $internal.certificate -or
    (Get-FileHash -LiteralPath $app.path -Algorithm SHA256).Hash -ne $app.sha256) {throw 'O APK atual difere do APK validado no emulador.'}
$run=[guid]::Parse($internal.lifecycleRunId).ToString()
$lifecycle=Get-Item -LiteralPath (Join-Path $evidence "reminder-lifecycle-$run/result.json")
$r=Get-Content -LiteralPath $lifecycle.FullName -Raw | ConvertFrom-Json
if($r.runId -ne $run -or $r.result -ne 'EMULATOR_ALARM_REBOOT_AND_SEPARATE_RESTORE_PASSED' -or
    $r.apkSha256 -ne $app.sha256 -or $r.testApkSha256 -ne $internal.testSha256 -or
    $r.packageName -ne $app.package -or $r.cleanup -ne 'PASSED') {throw 'O relatório de reinicialização e restauração diverge da aprovação.'}
$suite=Get-Content -LiteralPath (Join-Path $evidence 'internal-instrumented.log') -Raw
if($suite -notmatch '(?m)^OK \(([1-9]\d*) tests?\)\s*$') {throw 'Falta o total de testes da suíte interna.'}
$total=$Matches[1]
$folder=Join-Path $Destino ('Lembrei-V1-'+$app.sha256.Substring(0,12))
New-Item -ItemType Directory -Path $folder -Force | Out-Null
$output=Join-Path $folder 'Lembrei-interno.apk'
Copy-Item -LiteralPath $app.path -Destination $output
if((Get-FileHash -LiteralPath $output -Algorithm SHA256).Hash -ne $app.sha256) {throw 'Falha de integridade na cópia de entrega.'}
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'docs/MANUAL_BUILD_INSTALACAO.md') -Destination $folder
"$($app.sha256)  Lembrei-interno.apk" | Set-Content (Join-Path $folder 'SHA256.txt')
@(
    '# Lembrei! — versão interna para instalação manual'
    ''
    "Arquivo: **Lembrei-interno.apk**. Versão $($app.versionName). Pacote $($app.package)."
    'As instruções de instalação e o roteiro de uso estão em MANUAL_BUILD_INSTALACAO.md.'
    ''
    "SHA-256 do APK: $($app.sha256)"
    "SHA-256 do certificado de atualização: $($app.certificate)"
    ''
    "Validação no emulador Android API $($r.apiLevel): $total testes na suíte do APK interno. O relatório separado comprova o aviso com o processo encerrado e após reinicialização, antes de reabrir o aplicativo. A restauração usou bancos isolados e dados fictícios."
    ''
    'Os avisos restaurados ficam suspensos até a revisão da agenda. A cópia de backup admite até 48 MiB de conteúdo antes da compactação e até 1.000 arquivos.'
    ''
    'Protótipo interno. Os ensaios de emulador cobrem somente o ambiente registrado. O uso em aparelho físico exige validação própria.'
) | Set-Content -LiteralPath (Join-Path $folder 'LEIA-ME.md') -Encoding utf8
Write-Output $output
