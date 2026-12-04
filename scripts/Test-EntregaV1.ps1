$ErrorActionPreference='Stop'
$project=Split-Path $PSScriptRoot -Parent
$scratch=Join-Path $project 'build'
$root=Join-Path $scratch ('teste-entrega-'+[guid]::NewGuid().ToString('N'))
$evidence=Join-Path $root 'build/evidence'
$package=Join-Path $root 'app/build/outputs/internal-signed'
$debug=Join-Path $root 'app/build/outputs/apk/debug'
$instrumented=Join-Path $root 'app/build/outputs/apk/androidTest/debug'
$run=[guid]::NewGuid().ToString()
$child=Join-Path $evidence ('reminder-lifecycle-'+$run)
try {
    New-Item -ItemType Directory -Force -Path $package,$debug,$instrumented,$child | Out-Null
    $script=Join-Path $root 'Preparar-EntregaV1.ps1'
    Copy-Item -LiteralPath (Join-Path $project 'Preparar-EntregaV1.ps1') -Destination $script
    $apk=Join-Path $package 'fixture.bin'
    $dbg=Join-Path $debug 'app-debug.apk'
    $test=Join-Path $instrumented 'app-debug-androidTest.apk'
    foreach($f in @($apk,$dbg,$test)) {Set-Content -LiteralPath $f -Value $f}
    $hash=(Get-FileHash $apk).Hash
    $th=(Get-FileHash $test).Hash
    $id='br.com.lembrei.familia.internal'
    $cert='A'*64
    @{result='V1_DEBUG_OFFLINE_PASSED';sha256=(Get-FileHash $dbg).Hash;testSha256=$th}|ConvertTo-Json|Set-Content (Join-Path $evidence 'verify-artifact.json')
    @{result='INTERNAL_SIGNED_OFFLINE_AND_LIFECYCLE_PASSED_NOT_PHYSICAL_ACCEPTANCE';cleanup='PASSED';apkSha256=$hash;testSha256=$th;certificate=$cert;lifecycleRunId=$run}|ConvertTo-Json|Set-Content (Join-Path $evidence 'internal-verified-artifact.json')
    @{result='SIGNED_PACKAGED_NOT_DEVICE_VERIFIED';artifacts=@(@{path=$apk;package=$id;sha256=$hash;certificate=$cert;versionName='teste'},@{package="$id.test";sha256=$th})}|ConvertTo-Json -Depth 4|Set-Content (Join-Path $package 'package-evidence.json')
    @{result='EMULATOR_ALARM_REBOOT_AND_SEPARATE_RESTORE_PASSED';runId=$run;packageName=$id;apkSha256=$hash;testApkSha256=$th;cleanup='PASSED';apiLevel=36}|ConvertTo-Json|Set-Content (Join-Path $child 'result.json')
    Set-Content (Join-Path $evidence 'internal-instrumented.log') 'OK (2 tests)'
    New-Item -ItemType Directory -Path (Join-Path $root 'docs') | Out-Null
    Set-Content (Join-Path $root 'docs/MANUAL_BUILD_INSTALACAO.md') 'Roteiro sintético'
    $output=& $script -Destino (Join-Path $root 'saida')
    if((Get-FileHash $output).Hash -ne $hash -or !(Test-Path (Join-Path (Split-Path $output -Parent) 'LEIA-ME.md'))) {throw 'Entrega incompleta.'}
    Add-Content $apk 'Mudança posterior à aprovação'
    $rejected=$false
    try {& $script -Destino (Join-Path $root 'reprovado') | Out-Null} catch {$rejected=$_.Exception.Message -match 'difere do APK validado'}
    if(!$rejected -or (Test-Path (Join-Path $root 'reprovado'))) {throw 'APK alterado chegou à pasta de entrega.'}
    'PASS: cópia idêntica com instruções e recusa da versão alterada, usando arquivos sintéticos.'
} finally {
    $path=[IO.Path]::GetFullPath($root)
    $parent=[IO.Path]::GetFullPath($scratch)+[IO.Path]::DirectorySeparatorChar
    if(!$path.StartsWith($parent,[StringComparison]::OrdinalIgnoreCase) -or [IO.Path]::GetFileName($path) -notlike 'teste-entrega-*') {throw 'Pasta de teste inválida'}
    if(Test-Path -LiteralPath $path){Remove-Item -LiteralPath $path -Recurse -Force}
}
