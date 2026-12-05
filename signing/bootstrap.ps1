<#
  OmniChat signing bootstrap (Windows PowerShell 5.1 compatible).

  Called automatically by scripts/build-release.ps1 BEFORE any Gradle task.
  Never run Gradle without it. You do not need to run this file yourself.

  Responsibilities (all inside this signing/ folder):
    * Validate signing-state.json and that it belongs to this application.
    * New app ("new-app-authorized" + state "unused"): create exactly one release key
      (PKCS12, RSA 3072, SHA256withRSA, ~33 years) with a random 256-bit password,
      staged in .pending/ and published only after validation.
    * Existing identity ("ready"): verify the key entry and that its certificate matches the
      recorded SHA-256 fingerprint. Never regenerate, never overwrite.
    * Interrupted initialization ("pending"): finish only from verified staged/published
      material whose fingerprint equals the recorded candidate. Otherwise stop.
    * Project-local debug key (debug.p12) so the global ~/.android keystore is never used.
    * Best-effort owner-only file permissions on private files (Windows ACL).

  Output: one PSCustomObject (ReleaseState, CertSha256, Alias, Created, DebugReady, ...).
  Secrets are never printed and never passed on a command line (keytool reads :env).
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$KeytoolPath,
    [Parameter(Mandatory = $true)][string]$ApplicationId,
    [string]$ExpectedCertSha256 = '',
    [switch]$PriorReleaseEvidence,
    [switch]$SkipAcl
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'

$SigningDir = $PSScriptRoot
$StatePath = [IO.Path]::Combine($SigningDir, 'signing-state.json')
$PendingDir = [IO.Path]::Combine($SigningDir, '.pending')
$LockPath = [IO.Path]::Combine($SigningDir, '.lock')
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$Warnings = New-Object 'System.Collections.Generic.List[string]'
$PassVar = 'OMNICHAT_SIGN_PASS'

$ReleaseStore = 'release.p12'
$ReleaseProps = 'release.properties'
$ReleaseAlias = 'release'
$DebugStore = 'debug.p12'
$DebugProps = 'debug.properties'
$DebugAlias = 'androiddebugkey'

function Fail([string]$Message) { throw "SIGNING: $Message" }

function P([string]$Name) { return [IO.Path]::Combine($SigningDir, $Name) }

function Get-Prop($Obj, [string]$Name, $Default = $null) {
    if ($null -eq $Obj) { return $Default }
    $p = $Obj.PSObject.Properties[$Name]
    if ($null -eq $p -or $null -eq $p.Value) { return $Default }
    return $p.Value
}

function Read-Json([string]$Path) {
    $text = [IO.File]::ReadAllText($Path, $Utf8)
    try { return ($text | ConvertFrom-Json) } catch { Fail "$([IO.Path]::GetFileName($Path)) is not valid JSON." }
}

function Write-JsonAtomic([string]$Path, $Obj) {
    $json = ($Obj | ConvertTo-Json -Depth 8)
    $tmp = "$Path.tmp"
    [IO.File]::WriteAllText($tmp, $json + "`r`n", $Utf8)
    if ([IO.File]::Exists($Path)) { [IO.File]::Replace($tmp, $Path, [NullString]::Value) } else { [IO.File]::Move($tmp, $Path) }
}

function Read-Properties([string]$Path) {
    $h = @{}
    foreach ($line in [IO.File]::ReadAllLines($Path, $Utf8)) {
        $l = $line.Trim()
        if ($l.Length -eq 0 -or $l.StartsWith('#') -or $l.StartsWith('!')) { continue }
        $i = $l.IndexOf('=')
        if ($i -lt 1) { continue }
        $h[$l.Substring(0, $i).Trim()] = $l.Substring($i + 1).Trim()
    }
    return $h
}

function Write-Properties([string]$Path, [string[]]$Lines) {
    # ASCII only (hex passwords, plain names): valid Java properties without escaping.
    [IO.File]::WriteAllText($Path, (($Lines -join "`r`n") + "`r`n"), [Text.Encoding]::ASCII)
}

function Test-SafeName([string]$Name) {
    return ($Name -match '^[A-Za-z0-9._-]+$') -and ($Name -notmatch '\.\.')
}

function New-Password {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return (($bytes | ForEach-Object { $_.ToString('x2') }) -join '')
}

function ConvertTo-ArgString([string[]]$Arguments) {
    $parts = foreach ($a in $Arguments) {
        if ($a.Length -gt 0 -and $a -notmatch '[\s"]') { $a; continue }
        $sb = New-Object System.Text.StringBuilder
        [void]$sb.Append('"')
        $bs = 0
        foreach ($ch in $a.ToCharArray()) {
            if ($ch -eq '\') { $bs++ }
            elseif ($ch -eq '"') { [void]$sb.Append('\' * ($bs * 2 + 1)); [void]$sb.Append('"'); $bs = 0 }
            else { if ($bs -gt 0) { [void]$sb.Append('\' * $bs); $bs = 0 }; [void]$sb.Append($ch) }
        }
        [void]$sb.Append('\' * ($bs * 2))
        [void]$sb.Append('"')
        $sb.ToString()
    }
    return ($parts -join ' ')
}

<# Paths inside signing/ are passed relative to it: the Java launcher converts command-line
   arguments through the ANSI code page on Windows, so non-ASCII project paths stay out of argv. #>
function Rel([string]$FullPath) {
    $base = $SigningDir.TrimEnd([IO.Path]::DirectorySeparatorChar, [IO.Path]::AltDirectorySeparatorChar) + [IO.Path]::DirectorySeparatorChar
    if ($FullPath.StartsWith($base, [StringComparison]::OrdinalIgnoreCase)) { return $FullPath.Substring($base.Length) }
    return $FullPath
}

function Invoke-Keytool([string[]]$Arguments, [string]$Password) {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $KeytoolPath
    $psi.WorkingDirectory = $SigningDir
    $psi.Arguments = ConvertTo-ArgString (@('-J-Duser.language=en', '-J-Duser.country=US') + $Arguments)
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true
    # The password only exists in the child's environment; never on a command line.
    $psi.EnvironmentVariables[$PassVar] = $Password
    $proc = [System.Diagnostics.Process]::Start($psi)
    $out = $proc.StandardOutput.ReadToEndAsync()
    $err = $proc.StandardError.ReadToEndAsync()
    $proc.WaitForExit()
    $result = [pscustomobject]@{ Code = $proc.ExitCode; Out = $out.Result; Err = $err.Result }
    $proc.Dispose()
    return $result
}

function Get-Sha256Hex([byte[]]$Bytes) {
    $sha = [Security.Cryptography.SHA256]::Create()
    try { $hash = $sha.ComputeHash($Bytes) } finally { $sha.Dispose() }
    return (($hash | ForEach-Object { $_.ToString('x2') }) -join '')
}

function Ensure-Dir([string]$Path) {
    if (-not [IO.Directory]::Exists($Path)) { $null = [IO.Directory]::CreateDirectory($Path) }
}

<# Verifies the key entry and returns its certificate (DER bytes + SHA-256). #>
function Get-KeyIdentity([string]$StorePath, [string]$StoreType, [string]$Alias, [string]$Password) {
    if (-not [IO.File]::Exists($StorePath)) { Fail "Keystore $([IO.Path]::GetFileName($StorePath)) is missing." }
    $list = Invoke-Keytool @('-list', '-v', '-keystore', (Rel $StorePath), '-storetype', $StoreType, '-storepass:env', $PassVar, '-alias', $Alias) $Password
    if ($list.Code -ne 0) {
        Fail "Keystore $([IO.Path]::GetFileName($StorePath)) cannot be opened with the stored credentials (alias '$Alias'). Restore the complete signing folder from your backup."
    }
    if ($list.Out -notmatch 'PrivateKeyEntry') { Fail "Alias '$Alias' in $([IO.Path]::GetFileName($StorePath)) is not a private key entry." }
    Ensure-Dir $PendingDir
    $der = [IO.Path]::Combine($PendingDir, 'probe-' + [guid]::NewGuid().ToString('N') + '.der')
    try {
        $exp = Invoke-Keytool @('-exportcert', '-keystore', (Rel $StorePath), '-storetype', $StoreType, '-storepass:env', $PassVar, '-alias', $Alias, '-file', (Rel $der)) $Password
        if ($exp.Code -ne 0 -or -not [IO.File]::Exists($der)) { Fail "Could not export the certificate of alias '$Alias'." }
        $bytes = [IO.File]::ReadAllBytes($der)
    } finally {
        if ([IO.File]::Exists($der)) { [IO.File]::Delete($der) }
    }
    $hex = Get-Sha256Hex $bytes
    if ($hex -notmatch '^[0-9a-f]{64}$') { Fail 'Invalid certificate fingerprint.' }
    return [pscustomobject]@{ Sha = $hex; Der = $bytes }
}

function Read-SigningProps([string]$PropsPath, [string]$DefaultAlias) {
    $h = Read-Properties $PropsPath
    foreach ($k in @('storeFile', 'storePassword')) {
        if (-not $h.ContainsKey($k) -or [string]::IsNullOrWhiteSpace($h[$k])) { Fail "$([IO.Path]::GetFileName($PropsPath)) is missing '$k'." }
    }
    if (-not (Test-SafeName $h['storeFile'])) { Fail "$([IO.Path]::GetFileName($PropsPath)): storeFile must be a plain file name inside the signing folder." }
    $alias = $DefaultAlias; if ($h.ContainsKey('keyAlias') -and $h['keyAlias']) { $alias = $h['keyAlias'] }
    $type = 'PKCS12'; if ($h.ContainsKey('storeType') -and $h['storeType']) { $type = $h['storeType'] }
    return [pscustomobject]@{ StoreFile = $h['storeFile']; Password = $h['storePassword']; Alias = $alias; StoreType = $type }
}

function Write-PublicCert([byte[]]$Der, [string]$Sha) {
    [IO.File]::WriteAllBytes((P 'release-cert.der'), $Der)
    [IO.File]::WriteAllText((P 'release-cert.sha256'), "$Sha`r`n", [Text.Encoding]::ASCII)
}

function Protect-PrivateFiles([string[]]$Names) {
    if ($SkipAcl) { return }
    if ($env:OS -ne 'Windows_NT') { return }
    try { $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value } catch { $Warnings.Add('Could not determine the current Windows user to restrict signing file access.'); return }
    foreach ($n in $Names) {
        $f = P $n
        if (-not [IO.File]::Exists($f)) { continue }
        $psi = New-Object System.Diagnostics.ProcessStartInfo
        $psi.FileName = [IO.Path]::Combine($env:SystemRoot, 'System32', 'icacls.exe')
        $psi.Arguments = ConvertTo-ArgString @($f, '/inheritance:r', '/grant:r', "*${sid}:(F)", '*S-1-5-18:(F)', '*S-1-5-32-544:(F)')
        $psi.UseShellExecute = $false; $psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true; $psi.CreateNoWindow = $true
        try {
            $p = [System.Diagnostics.Process]::Start($psi); $null = $p.StandardOutput.ReadToEnd(); $null = $p.StandardError.ReadToEnd(); $p.WaitForExit()
            if ($p.ExitCode -ne 0) { $Warnings.Add("Could not restrict access to signing\$n (icacls exit $($p.ExitCode)). Keep the project folder private.") }
        } catch {
            $Warnings.Add("Could not restrict access to signing\$n. Keep the project folder private.")
        }
    }
}

# ------------------------------------------------------------------------------------------
# Release identity
# ------------------------------------------------------------------------------------------

function Assert-ReleaseReady($State) {
    $rel = Get-Prop $State 'release'
    $recorded = [string](Get-Prop $rel 'certSha256' '')
    if (-not [IO.File]::Exists((P $ReleaseProps))) {
        Fail "signing\$ReleaseProps is missing but this app already has a release identity ($recorded). Copy the COMPLETE signing folder from your backup into the project. A new key would make updates impossible, so none is created."
    }
    $props = Read-SigningProps (P $ReleaseProps) $ReleaseAlias
    $id = Get-KeyIdentity (P $props.StoreFile) $props.StoreType $props.Alias $props.Password
    if ($recorded -and $id.Sha -ne $recorded) {
        Fail "The release keystore does not match the recorded identity (expected $recorded, found $($id.Sha)). Restore the original signing folder."
    }
    $pubPath = P 'release-cert.sha256'
    if ([IO.File]::Exists($pubPath)) {
        $pub = ([IO.File]::ReadAllText($pubPath)).Trim().ToLowerInvariant()
        if ($pub -and $pub -ne $id.Sha) { Fail "release-cert.sha256 ($pub) does not match the keystore ($($id.Sha))." }
    }
    # Public files can always be regenerated from the verified key.
    if (-not [IO.File]::Exists((P 'release-cert.der')) -or -not [IO.File]::Exists($pubPath)) { Write-PublicCert $id.Der $id.Sha }
    if (-not $recorded) {
        $rel | Add-Member -NotePropertyName certSha256 -NotePropertyValue $id.Sha -Force
        Write-JsonAtomic $StatePath $State
    }
    return [pscustomobject]@{ Sha = $id.Sha; Alias = $props.Alias; StoreType = $props.StoreType; Created = $false }
}

function Publish-Pending($State, [string]$Sha, [byte[]]$Der) {
    $pStore = [IO.Path]::Combine($PendingDir, $ReleaseStore)
    $pProps = [IO.Path]::Combine($PendingDir, $ReleaseProps)
    if ([IO.File]::Exists($pStore)) {
        if ([IO.File]::Exists((P $ReleaseStore))) { Fail "Refusing to overwrite signing\$ReleaseStore." }
        [IO.File]::Move($pStore, (P $ReleaseStore))
    }
    if ([IO.File]::Exists($pProps)) {
        if ([IO.File]::Exists((P $ReleaseProps))) { Fail "Refusing to overwrite signing\$ReleaseProps." }
        [IO.File]::Move($pProps, (P $ReleaseProps))
    }
    Write-PublicCert $Der $Sha
    $State.release = [pscustomobject]@{
        state      = 'ready'
        storeFile  = $ReleaseStore
        storeType  = 'PKCS12'
        alias      = $ReleaseAlias
        certSha256 = $Sha
        createdUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
    }
    Write-JsonAtomic $StatePath $State
    if ([IO.Directory]::Exists($PendingDir)) {
        Get-ChildItem -LiteralPath $PendingDir -Filter 'probe-*' -File -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
        if (@(Get-ChildItem -LiteralPath $PendingDir -Force).Count -eq 0) { [IO.Directory]::Delete($PendingDir) }
    }
}

function New-ReleaseIdentity($State) {
    Ensure-Dir $PendingDir
    $pStore = [IO.Path]::Combine($PendingDir, $ReleaseStore)
    $pProps = [IO.Path]::Combine($PendingDir, $ReleaseProps)
    if ([IO.File]::Exists($pProps)) {
        $props = Read-SigningProps $pProps $ReleaseAlias
        $password = $props.Password
    } else {
        if ([IO.File]::Exists($pStore)) {
            Fail "signing\.pending contains a keystore without its credentials (interrupted first run). Nothing was published. If this app has NEVER been distributed, delete signing\.pending and build again."
        }
        $password = New-Password
        Write-Properties $pProps @(
            '# OmniChat release signing credentials - PRIVATE. Never commit or share.',
            '# Back up the ENTIRE signing folder; it is all you need to keep signing updates.',
            "storeFile=$ReleaseStore",
            'storeType=PKCS12',
            "keyAlias=$ReleaseAlias",
            "storePassword=$password",
            "keyPassword=$password"
        )
    }
    if (-not [IO.File]::Exists($pStore)) {
        Write-Host '  Creating the permanent release key (one time only)...'
        $gen = Invoke-Keytool @(
            '-genkeypair', '-keystore', (Rel $pStore), '-storetype', 'PKCS12',
            '-storepass:env', $PassVar, '-keypass:env', $PassVar,
            '-alias', $ReleaseAlias, '-keyalg', 'RSA', '-keysize', '3072', '-sigalg', 'SHA256withRSA',
            '-validity', '12000', '-dname', 'CN=OmniChat, OU=Android, O=VisLupus', '-noprompt'
        ) $password
        if ($gen.Code -ne 0) { Fail ("keytool could not create the release key: " + ($gen.Err.Trim() -replace [regex]::Escape($password), '***')) }
    }
    $id = Get-KeyIdentity $pStore 'PKCS12' $ReleaseAlias $password
    # Consume the one-time authorization before publishing.
    $State.release = [pscustomobject]@{ state = 'pending'; candidateSha256 = $id.Sha; startedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') }
    Write-JsonAtomic $StatePath $State
    Publish-Pending $State $id.Sha $id.Der
    return [pscustomobject]@{ Sha = $id.Sha; Alias = $ReleaseAlias; StoreType = 'PKCS12'; Created = $true }
}

function Resume-Pending($State) {
    $candidate = [string](Get-Prop (Get-Prop $State 'release') 'candidateSha256' '')
    if ($candidate -notmatch '^[0-9a-f]{64}$') { Fail 'signing-state.json says "pending" without a valid candidate fingerprint. Restore the signing folder from backup.' }
    $pProps = [IO.Path]::Combine($PendingDir, $ReleaseProps)
    $pStore = [IO.Path]::Combine($PendingDir, $ReleaseStore)
    $propsPath = $null; $storePath = $null
    if ([IO.File]::Exists((P $ReleaseProps)) -and [IO.File]::Exists((P $ReleaseStore))) { $propsPath = P $ReleaseProps; $storePath = P $ReleaseStore }
    elseif ([IO.File]::Exists($pProps) -and [IO.File]::Exists($pStore)) { $propsPath = $pProps; $storePath = $pStore }
    elseif ([IO.File]::Exists($pProps) -and [IO.File]::Exists((P $ReleaseStore))) { $propsPath = $pProps; $storePath = P $ReleaseStore }
    elseif ([IO.File]::Exists((P $ReleaseProps)) -and [IO.File]::Exists($pStore)) { $propsPath = P $ReleaseProps; $storePath = $pStore }
    else { Fail "An interrupted key initialization left no usable key material (candidate $candidate). Restore the signing folder from backup." }
    $props = Read-SigningProps $propsPath $ReleaseAlias
    $id = Get-KeyIdentity $storePath 'PKCS12' $props.Alias $props.Password
    if ($id.Sha -ne $candidate) { Fail "Staged key fingerprint $($id.Sha) does not match the recorded candidate $candidate." }
    Write-Host '  Completing an interrupted signing initialization...'
    Publish-Pending $State $id.Sha $id.Der
    return [pscustomobject]@{ Sha = $id.Sha; Alias = $props.Alias; StoreType = 'PKCS12'; Created = $true }
}

# ------------------------------------------------------------------------------------------
# Debug identity (project-local, regenerable, never used for releases)
# ------------------------------------------------------------------------------------------

function Ensure-DebugKey($State) {
    $hasStore = [IO.File]::Exists((P $DebugStore))
    $hasProps = [IO.File]::Exists((P $DebugProps))
    if ($hasStore -and $hasProps) {
        try {
            $props = Read-SigningProps (P $DebugProps) $DebugAlias
            $null = Get-KeyIdentity (P $props.StoreFile) $props.StoreType $props.Alias $props.Password
            return [pscustomobject]@{ Ready = $true; Created = $false }
        } catch {
            $Warnings.Add("The project-local debug key could not be verified ($($_.Exception.Message)). Debug builds will fail; release builds are not affected.")
            return [pscustomobject]@{ Ready = $false; Created = $false }
        }
    }
    if ($hasStore -or $hasProps) {
        $Warnings.Add('The project-local debug key is incomplete (debug.p12 / debug.properties). Debug builds will fail; release builds are not affected.')
        return [pscustomobject]@{ Ready = $false; Created = $false }
    }
    $password = New-Password
    $gen = Invoke-Keytool @(
        '-genkeypair', '-keystore', $DebugStore, '-storetype', 'PKCS12',
        '-storepass:env', $PassVar, '-keypass:env', $PassVar,
        '-alias', $DebugAlias, '-keyalg', 'RSA', '-keysize', '2048', '-sigalg', 'SHA256withRSA',
        '-validity', '10950', '-dname', 'CN=Android Debug, O=Android, C=US', '-noprompt'
    ) $password
    if ($gen.Code -ne 0) {
        if ([IO.File]::Exists((P $DebugStore))) { [IO.File]::Delete((P $DebugStore)) }
        $Warnings.Add('Could not create the project-local debug key; debug builds will fail.')
        return [pscustomobject]@{ Ready = $false; Created = $false }
    }
    Write-Properties (P $DebugProps) @(
        '# OmniChat project-local DEBUG signing (development only, not for distribution).',
        "storeFile=$DebugStore",
        'storeType=PKCS12',
        "keyAlias=$DebugAlias",
        "storePassword=$password",
        "keyPassword=$password"
    )
    $State.debug = [pscustomobject]@{ state = 'ready'; createdUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') }
    Write-JsonAtomic $StatePath $State
    return [pscustomobject]@{ Ready = $true; Created = $true }
}

# ------------------------------------------------------------------------------------------
# Main
# ------------------------------------------------------------------------------------------

if (-not [IO.File]::Exists($KeytoolPath)) { Fail "keytool not found at $KeytoolPath" }
if ($ExpectedCertSha256) { $ExpectedCertSha256 = $ExpectedCertSha256.Trim().ToLowerInvariant() }

$lock = $null
try {
    try {
        $lock = New-Object System.IO.FileStream($LockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None, 1, [IO.FileOptions]::DeleteOnClose)
    } catch {
        Fail 'Another build is currently using the signing folder. Wait for it to finish and try again.'
    }

    if (-not [IO.File]::Exists($StatePath)) {
        Fail 'signing\signing-state.json is missing. Copy the COMPLETE signing folder from your backup into the project root.'
    }
    $state = Read-Json $StatePath
    if ([int](Get-Prop $state 'schemaVersion' 0) -ne 1) { Fail 'Unsupported signing-state.json schemaVersion.' }
    $stateApp = [string](Get-Prop $state 'applicationId' '')
    if ($stateApp -ne $ApplicationId) {
        Fail "This signing folder belongs to '$stateApp', not '$ApplicationId'. Use the signing folder of this app."
    }
    if ($null -eq (Get-Prop $state 'release')) { $state | Add-Member -NotePropertyName release -NotePropertyValue ([pscustomobject]@{ state = 'unused' }) }
    if ($null -eq (Get-Prop $state 'debug')) { $state | Add-Member -NotePropertyName debug -NotePropertyValue ([pscustomobject]@{ state = 'absent' }) }
    $relState = [string](Get-Prop (Get-Prop $state 'release') 'state' 'unused')
    $policy = [string](Get-Prop $state 'policy' '')

    switch ($relState) {
        'ready' { $info = Assert-ReleaseReady $state }
        'pending' { $info = Resume-Pending $state }
        'unused' {
            if ($policy -ne 'new-app-authorized') {
                Fail "No release identity and key creation is not authorized (policy '$policy'). Restore the original signing folder of this app."
            }
            if ($ExpectedCertSha256) {
                Fail "build-config.json records an existing release identity ($ExpectedCertSha256) but this signing folder is uninitialized. Restore the ORIGINAL signing folder; a new key would break updates."
            }
            if ($PriorReleaseEvidence) {
                Fail 'A previously built release (dist\app-release.apk) exists but the signing folder is uninitialized. Restore the original signing folder instead of creating a new key.'
            }
            if ([IO.File]::Exists((P $ReleaseStore)) -or [IO.File]::Exists((P $ReleaseProps))) {
                Fail 'Release key files exist although signing-state.json says "unused". The folder is inconsistent; restore it from backup.'
            }
            $info = New-ReleaseIdentity $state
        }
        default { Fail "Unknown release signing state '$relState'." }
    }

    if ($ExpectedCertSha256 -and $info.Sha -ne $ExpectedCertSha256) {
        Fail "Release key fingerprint $($info.Sha) differs from the identity recorded in build-config.json ($ExpectedCertSha256). This is not this app's signing folder."
    }

    $debug = Ensure-DebugKey $state
    Protect-PrivateFiles @($ReleaseStore, $ReleaseProps, $DebugStore, $DebugProps)

    [pscustomobject]@{
        ReleaseState = 'ready'
        CertSha256   = $info.Sha
        Alias        = $info.Alias
        StoreType    = $info.StoreType
        Created      = [bool]$info.Created
        DebugReady   = [bool]$debug.Ready
        DebugCreated = [bool]$debug.Created
        Warnings     = $Warnings.ToArray()
    }
} finally {
    if ($null -ne $lock) { $lock.Dispose() }
}
