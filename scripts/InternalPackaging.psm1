Set-StrictMode -Version Latest
function Get-InternalSigningState {
    param([string]$Directory)
    if ([string]::IsNullOrWhiteSpace($Directory)) {throw 'Set LEMBREI_INTERNAL_SIGNING_DIR or pass -SigningDirectory.'}
    $root=[IO.Path]::GetFullPath($Directory)
    $key=Join-Path $root 'signing.p12'
    $secret=Join-Path $root 'password.dpapi'
    $identity=Join-Path $root 'identity.json'
    $existing=@(@($key,$secret,$identity) | Where-Object {Test-Path -LiteralPath $_})
    if($existing.Count -gt 0 -and $existing.Count -ne 3) {throw 'Signing identity is incomplete. Preserve existing files; never regenerate or overwrite automatically.'}
    $result=[ordered]@{state='ABSENT';directory=$root;key=$key;secret=$secret;identity=$identity}
    if($existing.Count -eq 3) {
        $value=Get-Content -LiteralPath $identity -Raw | ConvertFrom-Json
        if([string]::IsNullOrWhiteSpace($env:LEMBREI_INTERNAL_KEY_ALIAS) -or $value.alias -cne $env:LEMBREI_INTERNAL_KEY_ALIAS -or $value.sha256 -notmatch '^[A-Fa-f0-9]{64}$') {throw 'Invalid persisted signing identity'}
        $result.state='EXISTING';$result.certificate=$value.sha256.ToUpperInvariant()
    }
    [pscustomobject]$result
}
function Assert-InternalApkMetadata {
    param([string]$ManifestXml,[string]$CertificateOutput,[string]$ExpectedPackage,[string]$ExpectedCertificate,[switch]$TestApk)
    if($ExpectedCertificate -notmatch '^[A-Fa-f0-9]{64}$') {throw 'Expected certificate fingerprint is required'}
    if($CertificateOutput -match 'CN=Android Debug') {throw 'Android debug signing certificate is forbidden'}
    $matchesCert=[regex]::Matches($CertificateOutput,'(?im)^Signer #\d+ certificate SHA-256 digest:\s*([a-f0-9]{64})\s*$')
    if($matchesCert.Count -ne 1 -or $matchesCert[0].Groups[1].Value -ine $ExpectedCertificate) {throw 'APK certificate does not match the persistent update identity'}
    [xml]$xml=$ManifestXml
    $ns='http://schemas.android.com/apk/res/android'
    $manifest=$xml.DocumentElement
    if($manifest.Name -ne 'manifest' -or $manifest.GetAttribute('package') -ne $ExpectedPackage) {throw 'Unexpected applicationId'}
    $application=$manifest.SelectSingleNode('application')
    if($null -eq $application) {throw 'Application manifest is missing'}
    if($TestApk) {
        if($ExpectedPackage -ne 'br.com.lembrei.familia.internal.test') {throw 'Unexpected instrumentation package'}
        $instrumentation=$manifest.SelectSingleNode('instrumentation')
        if($null -eq $instrumentation -or $instrumentation.GetAttribute('targetPackage',$ns) -ne 'br.com.lembrei.familia.internal') {throw 'Instrumentation targets another application'}
    } else {
        if($ExpectedPackage -ne 'br.com.lembrei.familia.internal') {throw 'Manual delivery must preserve the separate internal applicationId'}
        if($application.GetAttribute('debuggable',$ns) -notin @('','false')) {throw 'Debuggable manual APK is forbidden'}
        if($application.GetAttribute('allowBackup',$ns) -ne 'false') {throw 'Uncontrolled application backup is forbidden'}
        if($application.GetAttribute('usesCleartextTraffic',$ns) -notin @('','false') -or $application.GetAttribute('networkSecurityConfig',$ns)) {throw 'Internal APK must not contain the debug cleartext configuration'}
        $hosts=@($application.SelectNodes('activity') | Where-Object {$_.GetAttribute('name',$ns) -eq 'androidx.activity.ComponentActivity'})
        if($hosts.Count -ne 1 -or $hosts[0].GetAttribute('exported',$ns) -ne 'false') {throw 'Compose test host must be present and non-exported'}
        $sdk=$manifest.SelectSingleNode('uses-sdk')
        if($null -eq $sdk -or [int]$sdk.GetAttribute('minSdkVersion',$ns) -lt 26 -or [int]$sdk.GetAttribute('targetSdkVersion',$ns) -lt 35) {throw 'Unexpected SDK compatibility contract'}
    }
    [pscustomobject]@{package=$ExpectedPackage;certificate=$ExpectedCertificate.ToUpperInvariant();versionCode=$manifest.GetAttribute('versionCode',$ns);versionName=$manifest.GetAttribute('versionName',$ns);testApk=[bool]$TestApk}
}
function Invoke-InternalTool {
    param([string]$Executable,[string[]]$Arguments)
    $result=Invoke-InternalProcess $Executable $Arguments
    if($result.exitCode -ne 0) {throw "Tool failed ($([IO.Path]::GetFileName($Executable)), exit $($result.exitCode)): $($result.output)"}
    $result.output
}
function Invoke-InternalProcess {
    param([string]$Executable,[string[]]$Arguments)
    Get-Command $Executable -ErrorAction Stop | Out-Null
    $previous=$ErrorActionPreference
    try {
        $ErrorActionPreference='Continue'
        $output=@(& $Executable @Arguments 2>&1)
        $code=$LASTEXITCODE
    } finally {$ErrorActionPreference=$previous}
    $text=($output | ForEach-Object {"$_"}) -join "`n"
    [pscustomobject]@{exitCode=$code;output=$text}
}
function Get-InternalPassword {
    param([string]$Path)
    if([Environment]::OSVersion.Platform -ne [PlatformID]::Win32NT) {throw 'The persistent signing secret requires Windows user DPAPI'}
    $secure=ConvertTo-SecureString (Get-Content -LiteralPath $Path -Raw).Trim()
    $pointer=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {[Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)}
    finally {[Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer);$secure.Dispose()}
}
function Resolve-InternalInstalledBase {
    param([int]$PathExitCode,[string]$PathOutput,[int]$PresenceExitCode,[string]$PresenceOutput,[string]$DeviceState,[string]$PackageName)
    if($PackageName -notin @('br.com.lembrei.familia.internal','br.com.lembrei.familia.internal.test')) {throw 'Unexpected installation target'}
    $path=$PathOutput.Trim()
    if($PathExitCode -eq 0 -and $path -match '^package:(/data/app/[a-zA-Z0-9_~+=./-]+\.apk)$') {return $Matches[1]}
    if($PathExitCode -notin @(0,1) -or $path) {throw 'pm path returned an error or unsupported APK set'}
    if($DeviceState.Trim() -ne 'device' -or $PresenceExitCode -ne 0) {throw 'Package absence is not confirmed on a connected device'}
    $packages=@($PresenceOutput -split '\r?\n' | Where-Object {$_})
    if(@($packages | Where-Object {$_ -notmatch '^package:[a-zA-Z0-9_.]+$'}).Count -or $packages -contains "package:$PackageName") {throw 'Package presence is inconsistent; preserve the installation and investigate'}
    $null
}
function Assert-InternalLifecycleReport {
    param($Report,[string]$PackageName,[string]$ApkHash,[string]$TestHash,[string]$RunId,[string]$Serial)
    if($ApkHash -notmatch '^[A-Fa-f0-9]{64}$' -or $TestHash -notmatch '^[A-Fa-f0-9]{64}$') {throw 'Artifact hashes are required'}
    $expected=[ordered]@{
        result='EMULATOR_ALARM_REBOOT_AND_SEPARATE_RESTORE_PASSED';cleanup='PASSED';packageName=$PackageName;
        apkSha256=$ApkHash;testApkSha256=$TestHash;runId=$RunId;serial=$Serial;
        closed='PASSED_NOTIFICATION_BEFORE_ASSERTION_PROCESS';reboot='PASSED_REAL_REBOOT_NOTIFICATION_BEFORE_ASSERTION_PROCESS';
        isolatedRestore='PASSED_ISOLATED_NOT_COMBINED_WITH_REBOOT'
    }
    foreach($name in $expected.Keys) {if($Report.$name -ine $expected[$name]) {throw "Child lifecycle gate did not verify the same candidate: $name"}}
}
Export-ModuleMember -Function Get-InternalSigningState,Assert-InternalApkMetadata,Invoke-InternalTool,Invoke-InternalProcess,Get-InternalPassword,Resolve-InternalInstalledBase,Assert-InternalLifecycleReport
