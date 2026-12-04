param(
    [string]$SigningDirectory=$env:LEMBREI_INTERNAL_SIGNING_DIR,
    [string]$JavaHome=$env:JAVA_HOME
)
$ErrorActionPreference='Stop'
Import-Module (Join-Path $PSScriptRoot 'scripts/InternalPackaging.psm1') -Force
if([Environment]::OSVersion.Platform -ne [PlatformID]::Win32NT) {throw 'Windows DPAPI is required'}
$state=Get-InternalSigningState $SigningDirectory
if ([string]::IsNullOrWhiteSpace($env:LEMBREI_INTERNAL_KEY_ALIAS)) {throw 'Set a local LEMBREI_INTERNAL_KEY_ALIAS.'}
$project=[IO.Path]::GetFullPath($PSScriptRoot)+[IO.Path]::DirectorySeparatorChar
if(($state.directory.TrimEnd('\','/') + [IO.Path]::DirectorySeparatorChar).StartsWith($project,[StringComparison]::OrdinalIgnoreCase)) {throw 'Keep the persistent signing identity outside the repository'}
if($state.state -eq 'EXISTING') {
    Write-Output "Preserved internal update identity: $($state.certificate)"
    return
}
if ((Test-Path -LiteralPath $state.directory) -and @(Get-ChildItem -Force -LiteralPath $state.directory).Count) {throw 'Choose an empty directory for a new signing identity.'}
$keytool=Join-Path $JavaHome 'bin/keytool.exe'
if(!(Test-Path -LiteralPath $keytool)) {throw 'Local keytool is unavailable'}
if(!(Test-Path -LiteralPath $state.directory)) {New-Item -ItemType Directory -Path $state.directory | Out-Null}
if((Get-Item -LiteralPath $state.directory).Attributes -band [IO.FileAttributes]::ReparsePoint) {throw 'Refusing a redirected signing directory'}
$acl=New-Object Security.AccessControl.DirectorySecurity
$acl.SetAccessRuleProtection($true,$false)
$inherit=[Security.AccessControl.InheritanceFlags]'ContainerInherit,ObjectInherit'
foreach($sid in @([Security.Principal.WindowsIdentity]::GetCurrent().User,[Security.Principal.SecurityIdentifier]::new('S-1-5-18'))) {
    $rule=[Security.AccessControl.FileSystemAccessRule]::new($sid,[Security.AccessControl.FileSystemRights]::FullControl,$inherit,[Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
    $acl.AddAccessRule($rule)
}
Set-Acl -LiteralPath $state.directory -AclObject $acl
$lock=[IO.File]::Open((Join-Path $state.directory 'initialization.lock'),[IO.FileMode]::OpenOrCreate,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None)
$envName='LEMBREI_INTERNAL_'+[guid]::NewGuid().ToString('N')
try {
    $state=Get-InternalSigningState $state.directory
    if($state.state -ne 'ABSENT') {throw 'Signing identity appeared concurrently; preserve it and rerun preflight'}
    $bytes=New-Object byte[] 32
    $random=[Security.Cryptography.RandomNumberGenerator]::Create()
    try {$random.GetBytes($bytes)} finally {$random.Dispose()}
    $password=[Convert]::ToBase64String($bytes);[Array]::Clear($bytes,0,$bytes.Length)
    $secure=ConvertTo-SecureString $password -AsPlainText -Force
    try {ConvertFrom-SecureString $secure | Set-Content -LiteralPath $state.secret -Encoding UTF8} finally {$secure.Dispose()}
    [Environment]::SetEnvironmentVariable($envName,$password,'Process');$password=$null
    Invoke-InternalTool $keytool @('-genkeypair','-storetype','PKCS12','-keystore',$state.key,'-alias',$env:LEMBREI_INTERNAL_KEY_ALIAS,'-storepass:env',$envName,'-keypass:env',$envName,
        '-keyalg','RSA','-keysize','3072','-sigalg','SHA256withRSA','-validity','9125','-dname','CN=Local Test Signing') | Out-Null
    $pem=Invoke-InternalTool $keytool @('-exportcert','-rfc','-keystore',$state.key,'-alias',$env:LEMBREI_INTERNAL_KEY_ALIAS,'-storepass:env',$envName)
    $base64=$pem -replace '-----BEGIN CERTIFICATE-----|-----END CERTIFICATE-----|\s',''
    $certificate=[Security.Cryptography.X509Certificates.X509Certificate2]::new([Convert]::FromBase64String($base64))
    $hash=[Security.Cryptography.SHA256]::Create()
    try {$fingerprint=[BitConverter]::ToString($hash.ComputeHash($certificate.RawData)).Replace('-','')} finally {$hash.Dispose();$certificate.Dispose()}
    [ordered]@{alias=$env:LEMBREI_INTERNAL_KEY_ALIAS;sha256=$fingerprint;purpose='INTERNAL_ENGINEERING_NOT_OWNER_RELEASE';createdAt=[DateTime]::UtcNow.ToString('o')} |
        ConvertTo-Json | Set-Content -LiteralPath $state.identity -Encoding UTF8
    Write-Output "Created persistent INTERNAL update identity (not production): $fingerprint"
    Write-Output 'Preserve the PKCS12, DPAPI file and Windows profile. Never regenerate to update an installed internal APK.'
} finally {
    [Environment]::SetEnvironmentVariable($envName,$null,'Process')
    $lock.Dispose()
}
