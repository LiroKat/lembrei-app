$ErrorActionPreference='Stop'
Import-Module (Join-Path $PSScriptRoot 'InternalPackaging.psm1') -Force
$cert='A1'*32
$certificate="Signer #1 certificate DN: CN=Fixture`nSigner #1 certificate SHA-256 digest: $cert"
$manifest=@'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="br.com.lembrei.familia.internal" android:versionCode="1" android:versionName="0.1.0-internal">
<uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />
<application android:allowBackup="false"><activity android:name="br.com.lembrei.MainActivity" android:exported="true" /><activity android:name="androidx.activity.ComponentActivity" android:exported="false" /></application>
</manifest>
'@
function Rejects([scriptblock]$Action,[string]$Message) {$rejected=$false;try {& $Action | Out-Null} catch {$rejected=$true};if(!$rejected) {throw $Message}}
$valid=Assert-InternalApkMetadata $manifest $certificate 'br.com.lembrei.familia.internal' $cert
if($valid.package -ne 'br.com.lembrei.familia.internal') {throw 'Expected internal package evidence'}
Rejects {Assert-InternalApkMetadata ($manifest.Replace('android:allowBackup="false"','android:allowBackup="false" android:debuggable="true"')) $certificate 'br.com.lembrei.familia.internal' $cert} 'Debuggable delivery accepted'
Rejects {Assert-InternalApkMetadata $manifest $certificate 'br.com.lembrei.familia' $cert} 'An existing applicationId could be overwritten'
Rejects {Assert-InternalApkMetadata $manifest $certificate 'br.com.lembrei.familia.internal' ('B2'*32)} 'Wrong update certificate accepted'
Rejects {Assert-InternalApkMetadata ($manifest.Replace('android:exported="false"','android:exported="true"')) $certificate 'br.com.lembrei.familia.internal' $cert} 'Exported test host accepted'
Rejects {Assert-InternalApkMetadata ($manifest.Replace('<application ','<application android:usesCleartextTraffic="true" ')) $certificate 'br.com.lembrei.familia.internal' $cert} 'Cleartext delivery accepted'
Rejects {Assert-InternalApkMetadata $manifest ($certificate.Replace('CN=Fixture','CN=Android Debug')) 'br.com.lembrei.familia.internal' $cert} 'Debug signing identity accepted'
$root=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot ('../app/build/signing-preflight-'+[guid]::NewGuid().ToString('N'))))
try {
    New-Item -ItemType Directory -Path $root | Out-Null
    if((Get-InternalSigningState $root).state -ne 'ABSENT') {throw 'Empty directory not classified absent'}
    Set-Content -LiteralPath (Join-Path $root 'signing.p12') -Value 'synthetic placeholder, not a key'
    Rejects {Get-InternalSigningState $root} 'Partial identity would allow accidental key replacement'
    if((Get-Content -LiteralPath (Join-Path $root 'signing.p12') -Raw).Trim() -ne 'synthetic placeholder, not a key') {throw 'Preflight mutated existing key'}
} finally {
    $allowed=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../app/build'))+[IO.Path]::DirectorySeparatorChar
    if(!$root.StartsWith($allowed,[StringComparison]::OrdinalIgnoreCase)) {throw 'Unexpected cleanup path'}
    Remove-Item -LiteralPath $root -Recurse -Force
}
Write-Output 'Internal packaging contract: 10 cases passed; no real keys or device access.'
exit 0
