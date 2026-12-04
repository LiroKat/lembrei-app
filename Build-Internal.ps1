param(
    [string]$SigningDirectory=$env:LEMBREI_INTERNAL_SIGNING_DIR,
    [switch]$SkipBuild,
    [string]$OutputDirectory
)
$ErrorActionPreference='Stop'
$out=if($OutputDirectory) {$OutputDirectory} else {Join-Path $PSScriptRoot 'app/build/outputs/internal-signed'}
New-Item -ItemType Directory -Path $out -Force | Out-Null
$report=Join-Path $out 'package-evidence.json'
[ordered]@{result='PACKAGING_NOT_VERIFIED';checkedAt=[DateTime]::UtcNow.ToString('o')} | ConvertTo-Json | Set-Content -LiteralPath $report
Import-Module (Join-Path $PSScriptRoot 'scripts/InternalPackaging.psm1') -Force
$state=Get-InternalSigningState $SigningDirectory
if($state.state -ne 'EXISTING') {throw 'Initialize the separate local internal signing identity first; this script never generates a key'}
if (!$env:ANDROID_HOME -or !$env:JAVA_HOME) {throw 'Set ANDROID_HOME and JAVA_HOME.'}
$sdk=$env:ANDROID_HOME
$tools=Join-Path $sdk 'build-tools/35.0.0'
$analyzer=Join-Path $sdk 'cmdline-tools/latest/bin/apkanalyzer.bat'
$envName='LEMBREI_INTERNAL_'+[guid]::NewGuid().ToString('N')
try {
    if(!$SkipBuild) {
        if (!(Test-Path -LiteralPath (Join-Path $PSScriptRoot 'app/build/generated/speech-fixture/oculos.pcm'))) {
            try { & (Join-Path $PSScriptRoot 'scripts/New-SpeechFixture.ps1') }
            catch { Write-Warning 'Speech fixture unavailable. Instrumentation can run, but speech verification will be incomplete.' }
        }
        Push-Location $PSScriptRoot
        try {Invoke-InternalTool './gradlew.bat' @(':app:testInternalUnitTest',':app:lintInternal',':app:assembleInternal',':app:assembleInternalAndroidTest','-PlembreiTestBuildType=internal','--console=plain') |
            Set-Content -LiteralPath (Join-Path $out 'internal-build.log')}
        catch {$_ | Out-String | Set-Content -LiteralPath (Join-Path $out 'internal-build.log');throw}
        finally {Pop-Location}
    }
    [Environment]::SetEnvironmentVariable($envName,(Get-InternalPassword $state.secret),'Process')
    $entries=@(
        @{source=Join-Path $PSScriptRoot 'app/build/outputs/apk/internal/app-internal-unsigned.apk';name='app-internal.apk';package='br.com.lembrei.familia.internal';test=$false},
        @{source=Join-Path $PSScriptRoot 'app/build/outputs/apk/androidTest/internal/app-internal-androidTest.apk';name='app-internal-test.apk';package='br.com.lembrei.familia.internal.test';test=$true}
    )
    $evidence=@()
    foreach($entry in $entries) {
        if(!(Test-Path -LiteralPath $entry.source)) {throw "Expected unsigned candidate is missing: $($entry.source)"}
        $aligned=Join-Path $out ($entry.name+'.aligned')
        $signed=Join-Path $out $entry.name
        Invoke-InternalTool (Join-Path $tools 'zipalign.exe') @('-p','-f','4',$entry.source,$aligned) | Out-Null
        Invoke-InternalTool (Join-Path $tools 'apksigner.bat') @('sign','--ks',$state.key,'--ks-key-alias',$env:LEMBREI_INTERNAL_KEY_ALIAS,'--ks-pass',"env:$envName",'--key-pass',"env:$envName",
            '--v1-signing-enabled','false','--v2-signing-enabled','true','--v3-signing-enabled','true','--out',$signed,$aligned) | Out-Null
        $cert=Invoke-InternalTool (Join-Path $tools 'apksigner.bat') @('verify','--verbose','--print-certs',$signed)
        Invoke-InternalTool (Join-Path $tools 'zipalign.exe') @('-c','-p','4',$signed) | Out-Null
        $manifest=Invoke-InternalTool $analyzer @('manifest','print',$signed)
        $metadata=Assert-InternalApkMetadata $manifest $cert $entry.package $state.certificate -TestApk:$entry.test
        $manifest | Set-Content -LiteralPath (Join-Path $out ($entry.name+'.manifest.xml'))
        $cert | Set-Content -LiteralPath (Join-Path $out ($entry.name+'.cert.txt'))
        $evidence+=[ordered]@{path=$signed;package=$metadata.package;certificate=$metadata.certificate;versionCode=$metadata.versionCode;versionName=$metadata.versionName;sha256=(Get-FileHash -LiteralPath $signed -Algorithm SHA256).Hash}
    }
    [ordered]@{result='SIGNED_PACKAGED_NOT_DEVICE_VERIFIED';checkedAt=[DateTime]::UtcNow.ToString('o');identity=$state.certificate;artifacts=$evidence} |
        ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $report
    Write-Output "Internal APKs packaged under update certificate $($state.certificate). Device gate still required."
} finally {
    [Environment]::SetEnvironmentVariable($envName,$null,'Process')

}
