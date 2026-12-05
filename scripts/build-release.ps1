<#
  OmniChat one-click build orchestration (Windows PowerShell 5.1 compatible).
  Invoked by build-release.bat in the project root - you never need to run it directly.

  Order (nothing Gradle-related runs before step 5):
    1. Resolve the project root, project-local folders and a build lock.
    2. Resolve a compatible JDK (21 preferred) and the Android SDK; write local.properties.
    3. Check the Gradle wrapper and SDK prerequisites.
    4. Scope GRADLE_USER_HOME / ANDROID_USER_HOME / TEMP / TMP / JAVA_HOME to this process.
    5. Signing bootstrap (signing/bootstrap.ps1) + public identity guard in build-config.json.
    6. Gradle: unit tests, lint, signed optimized release (or debug in /dev mode).
    7. Verify the APK with apksigner (expected signer known BEFORE the build) and aapt2.
    8. Publish to dist/ via staged copy + hash check; keep the previous verified APK on failure.

  Modes: -Mode release (default) | dev (debug build + install + launch) | install (release + adb install -r)
#>
[CmdletBinding()]
param(
    [ValidateSet('release', 'dev', 'install')][string]$Mode = 'release',
    [switch]$PreflightOnly
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
$global:LASTEXITCODE = 0

$IsWin = ($env:OS -eq 'Windows_NT')
$ExeSuffix = ''; if ($IsWin) { $ExeSuffix = '.exe' }
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$ProjectRoot = [IO.Path]::GetFullPath([IO.Path]::Combine($PSScriptRoot, '..'))
function J([string]$a, [string]$b) { return [IO.Path]::Combine($a, $b) }

$LocalDir = J $ProjectRoot '.build-local'
$LogDir = J $LocalDir 'logs'
$TmpDir = J $LocalDir 'tmp'
$GradleHome = J $LocalDir 'gradle-user-home'
$AndroidUserHome = J $LocalDir 'android-user-home'
foreach ($d in @($LocalDir, $LogDir, $TmpDir, $GradleHome, $AndroidUserHome)) { if (-not [IO.Directory]::Exists($d)) { $null = [IO.Directory]::CreateDirectory($d) } }

$Stamp = (Get-Date).ToString('yyyyMMdd-HHmmss')
$LogPath = J $LogDir "build-$Stamp-$Mode.log"
$LogWriter = New-Object System.IO.StreamWriter($LogPath, $false, $Utf8)
$LogWriter.AutoFlush = $true

function Log([string]$Message, [string]$Color = '') {
    if ($Color) { Write-Host $Message -ForegroundColor $Color } else { Write-Host $Message }
    $LogWriter.WriteLine($Message)
}
function Step([string]$Message) { Log ''; Log "==> $Message" 'Cyan' }
function Warn([string]$Message) { Log "WARNING: $Message" 'Yellow' }
function Fail([string]$Message) { throw "BUILD: $Message" }

function Get-Prop($Obj, [string]$Name, $Default = $null) {
    if ($null -eq $Obj) { return $Default }
    $p = $Obj.PSObject.Properties[$Name]
    if ($null -eq $p -or $null -eq $p.Value) { return $Default }
    return $p.Value
}

function Write-TextAtomic([string]$Path, [string]$Text, $Encoding) {
    $tmp = "$Path.tmp"
    [IO.File]::WriteAllText($tmp, $Text, $Encoding)
    if ([IO.File]::Exists($Path)) { [IO.File]::Replace($tmp, $Path, [NullString]::Value) } else { [IO.File]::Move($tmp, $Path) }
}

function ConvertTo-ArgString([string[]]$Arguments) {
    $parts = foreach ($a in $Arguments) {
        if ($a.Length -gt 0 -and $a -notmatch '[\s"]') { $a; continue }
        $sb = New-Object System.Text.StringBuilder
        [void]$sb.Append('"'); $bs = 0
        foreach ($ch in $a.ToCharArray()) {
            if ($ch -eq '\') { $bs++ }
            elseif ($ch -eq '"') { [void]$sb.Append('\' * ($bs * 2 + 1)); [void]$sb.Append('"'); $bs = 0 }
            else { if ($bs -gt 0) { [void]$sb.Append('\' * $bs); $bs = 0 }; [void]$sb.Append($ch) }
        }
        [void]$sb.Append('\' * ($bs * 2)); [void]$sb.Append('"')
        $sb.ToString()
    }
    return ($parts -join ' ')
}

<# Runs a tool and captures its output (for short verification commands). #>
function Invoke-Captured([string]$File, [string[]]$Arguments, [string]$WorkingDirectory = '', [hashtable]$EnvOverrides = @{}) {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    if ($WorkingDirectory) { $psi.WorkingDirectory = $WorkingDirectory }
    foreach ($k in $EnvOverrides.Keys) {
        if ($null -eq $EnvOverrides[$k]) { if ($psi.EnvironmentVariables.ContainsKey($k)) { $psi.EnvironmentVariables.Remove($k) } }
        else { $psi.EnvironmentVariables[$k] = [string]$EnvOverrides[$k] }
    }
    if ($IsWin -and ($File.EndsWith('.bat') -or $File.EndsWith('.cmd'))) {
        $psi.FileName = J $env:SystemRoot 'System32\cmd.exe'
        $psi.Arguments = '/d /s /c "' + (ConvertTo-ArgString (@($File) + $Arguments)) + '"'
    } else {
        $psi.FileName = $File
        $psi.Arguments = ConvertTo-ArgString $Arguments
    }
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true
    $proc = [System.Diagnostics.Process]::Start($psi)
    $out = $proc.StandardOutput.ReadToEndAsync()
    $err = $proc.StandardError.ReadToEndAsync()
    $proc.WaitForExit()
    $r = [pscustomobject]@{ Code = $proc.ExitCode; Out = $out.Result; Err = $err.Result }
    $proc.Dispose()
    return $r
}

function Get-FileSha256([string]$Path) {
    $sha = [Security.Cryptography.SHA256]::Create()
    $fs = [IO.File]::OpenRead($Path)
    try { $hash = $sha.ComputeHash($fs) } finally { $fs.Dispose(); $sha.Dispose() }
    return (($hash | ForEach-Object { $_.ToString('x2') }) -join '')
}

function Read-Properties([string]$Path) {
    $h = @{}
    if (-not [IO.File]::Exists($Path)) { return $h }
    foreach ($line in [IO.File]::ReadAllLines($Path)) {
        $l = $line.Trim()
        if ($l.Length -eq 0 -or $l.StartsWith('#') -or $l.StartsWith('!')) { continue }
        $i = $l.IndexOf('='); if ($i -lt 1) { continue }
        $h[$l.Substring(0, $i).Trim()] = $l.Substring($i + 1).Trim()
    }
    return $h
}

function Escape-PropertyValue([string]$Value) {
    $sb = New-Object System.Text.StringBuilder
    foreach ($ch in $Value.ToCharArray()) {
        $code = [int]$ch
        if ($ch -eq '\') { [void]$sb.Append('\\') }
        elseif ($ch -eq ':' -or $ch -eq '=' -or $ch -eq '#' -or $ch -eq '!') { [void]$sb.Append('\').Append($ch) }
        elseif ($code -gt 126 -or $code -lt 32) { [void]$sb.Append('\u').Append($code.ToString('x4')) }
        else { [void]$sb.Append($ch) }
    }
    return $sb.ToString()
}

# ------------------------------------------------------------------------------------------
# Tool resolution
# ------------------------------------------------------------------------------------------

function Get-JdkMajor([string]$JavaHome) {
    $release = J $JavaHome 'release'
    if (-not [IO.File]::Exists($release)) { return 0 }
    $m = [regex]::Match([IO.File]::ReadAllText($release), 'JAVA_VERSION="(\d+)(?:\.(\d+))?')
    if (-not $m.Success) { return 0 }
    $major = [int]$m.Groups[1].Value
    if ($major -eq 1 -and $m.Groups[2].Success) { $major = [int]$m.Groups[2].Value }
    return $major
}

function Test-Jdk([string]$JavaHome) {
    if ([string]::IsNullOrWhiteSpace($JavaHome)) { return $false }
    return [IO.File]::Exists((J (J $JavaHome 'bin') "java$ExeSuffix")) -and [IO.File]::Exists((J (J $JavaHome 'bin') "keytool$ExeSuffix"))
}

function Resolve-Jdk($Toolchain, $Machine) {
    $preferred = [int](Get-Prop $Toolchain 'jdkPreferredMajor' 21)
    $accepted = @(Get-Prop $Toolchain 'jdkAcceptedMajors' @(17, 21))
    $candidates = New-Object 'System.Collections.Generic.List[string]'
    $cached = [string](Get-Prop $Machine 'javaHome' '')
    if ($cached) { $candidates.Add($cached) }
    if ($env:OMNICHAT_JAVA_HOME) { $candidates.Add($env:OMNICHAT_JAVA_HOME) }
    if ($env:JAVA_HOME) { $candidates.Add($env:JAVA_HOME) }
    if ($IsWin) {
        $pf = $env:ProgramFiles; $la = $env:LOCALAPPDATA
        if ($pf) { $candidates.Add((J $pf 'Android\Android Studio\jbr')) }
        if ($la) { $candidates.Add((J $la 'Programs\Android Studio\jbr')) }
        $globs = @()
        if ($pf) { $globs += (J $pf 'Android\Android Studio*\jbr'); $globs += (J $pf 'Eclipse Adoptium\jdk-*'); $globs += (J $pf 'Microsoft\jdk-*'); $globs += (J $pf 'Java\jdk-*'); $globs += (J $pf 'Zulu\zulu-*') }
        if ($la) { $globs += (J $la 'Programs\Android Studio*\jbr'); $globs += (J $la 'JetBrains\Toolbox\apps\AndroidStudio\*\*\jbr') }
        foreach ($g in $globs) {
            Get-Item -Path $g -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | ForEach-Object { $candidates.Add($_.FullName) }
        }
    }
    $best = $null; $bestMajor = 0
    foreach ($c in $candidates) {
        if (-not (Test-Jdk $c)) { continue }
        $major = Get-JdkMajor $c
        if ($accepted -notcontains $major) { Log "  skipping JDK $major at $c (accepted: $($accepted -join ', '))"; continue }
        if ($major -eq $preferred) { return [pscustomobject]@{ Home = [IO.Path]::GetFullPath($c); Major = $major } }
        if ($null -eq $best) { $best = $c; $bestMajor = $major }
    }
    if ($null -ne $best) {
        Warn "JDK $preferred was not found; using JDK $bestMajor at $best."
        return [pscustomobject]@{ Home = [IO.Path]::GetFullPath($best); Major = $bestMajor }
    }
    Fail "No compatible JDK found (need $($accepted -join '/'), preferably $preferred). Install Android Studio (it ships JDK 21 in 'jbr') and run this script again."
}

function Test-Sdk([string]$Sdk) {
    if ([string]::IsNullOrWhiteSpace($Sdk) -or -not [IO.Directory]::Exists($Sdk)) { return $false }
    return [IO.Directory]::Exists((J $Sdk 'platforms')) -or [IO.Directory]::Exists((J $Sdk 'build-tools')) -or [IO.Directory]::Exists((J $Sdk 'platform-tools'))
}

function Resolve-Sdk {
    $candidates = New-Object 'System.Collections.Generic.List[string]'
    $lp = Read-Properties (J $ProjectRoot 'local.properties')
    if ($lp.ContainsKey('sdk.dir')) { $candidates.Add(($lp['sdk.dir'] -replace '\\:', ':' -replace '\\\\', '\')) }
    if ($env:ANDROID_HOME) { $candidates.Add($env:ANDROID_HOME) }
    if ($env:ANDROID_SDK_ROOT) { $candidates.Add($env:ANDROID_SDK_ROOT) }
    if ($IsWin -and $env:LOCALAPPDATA) { $candidates.Add((J $env:LOCALAPPDATA 'Android\Sdk')) }
    if (-not $IsWin -and $env:HOME) { $candidates.Add((J $env:HOME 'Android/Sdk')) }
    foreach ($c in $candidates) { if (Test-Sdk $c) { return [IO.Path]::GetFullPath($c) } }
    Fail 'Android SDK not found. Install Android Studio, open it once so it installs the SDK (default %LOCALAPPDATA%\Android\Sdk), then run this script again.'
}

function Find-BuildTools([string]$Sdk, [int]$MinMajor) {
    $bt = J $Sdk 'build-tools'
    if (-not [IO.Directory]::Exists($bt)) { return $null }
    $best = $null; $bestVer = $null
    foreach ($d in [IO.Directory]::GetDirectories($bt)) {
        $name = [IO.Path]::GetFileName($d)
        $clean = ($name -replace '-.*$', '')
        $ver = $null
        if (-not [version]::TryParse($clean, [ref]$ver)) { continue }
        if ($ver.Major -lt $MinMajor) { continue }
        $apksigner = J $d 'apksigner.bat'; if (-not $IsWin) { $apksigner = J $d 'apksigner' }
        $aapt2 = J $d "aapt2$ExeSuffix"
        if (-not ([IO.File]::Exists($apksigner) -and [IO.File]::Exists($aapt2))) { continue }
        if ($null -eq $bestVer -or $ver -gt $bestVer) { $best = [pscustomobject]@{ Dir = $d; Apksigner = $apksigner; Aapt2 = $aapt2; Version = $name }; $bestVer = $ver }
    }
    return $best
}

# ------------------------------------------------------------------------------------------
# Gradle
# ------------------------------------------------------------------------------------------

function Invoke-Gradle([string[]]$Arguments) {
    $wrapper = J $ProjectRoot 'gradlew.bat'; if (-not $IsWin) { $wrapper = J $ProjectRoot 'gradlew' }
    Log ("  gradlew " + ($Arguments -join ' '))
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & $wrapper @Arguments 2>&1 | ForEach-Object {
            $line = if ($_ -is [System.Management.Automation.ErrorRecord]) { $_.Exception.Message } else { [string]$_ }
            Write-Host $line
            $LogWriter.WriteLine($line)
        }
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
    return $code
}

# ------------------------------------------------------------------------------------------
# Devices (adb keeps using the user's normal adb key so the phone is not asked to re-authorize)
# ------------------------------------------------------------------------------------------

function Get-AdbEnv { return @{ ANDROID_USER_HOME = $savedEnv['ANDROID_USER_HOME'] } }

function Select-Device([string]$Adb) {
    $r = Invoke-Captured $Adb @('devices') '' (Get-AdbEnv)
    $devices = @()
    foreach ($line in ($r.Out -split "`r?`n")) {
        $m = [regex]::Match($line, '^(\S+)\s+device$')
        if ($m.Success) { $devices += $m.Groups[1].Value }
    }
    if ($devices.Count -eq 0) {
        $l = Invoke-Captured $Adb @('devices', '-l') '' (Get-AdbEnv)
        Log $l.Out
        Fail 'No device is connected. Connect the phone with USB debugging enabled (or start an emulator), accept the prompt on the phone, and run again.'
    }
    if ($env:ANDROID_SERIAL) {
        if ($devices -contains $env:ANDROID_SERIAL) { return $env:ANDROID_SERIAL }
        Fail "ANDROID_SERIAL=$($env:ANDROID_SERIAL) is not connected (connected: $($devices -join ', '))."
    }
    if ($devices.Count -gt 1) {
        Fail ('Several devices are connected: ' + ($devices -join ', ') + '. Choose one with  set ANDROID_SERIAL=<serial>  and run again.')
    }
    return $devices[0]
}

# ------------------------------------------------------------------------------------------
# Main
# ------------------------------------------------------------------------------------------

$savedEnv = @{}
foreach ($k in @('JAVA_HOME', 'PATH', 'GRADLE_USER_HOME', 'ANDROID_USER_HOME', 'TEMP', 'TMP', 'GRADLE_OPTS', 'ANDROID_HOME', 'ANDROID_SDK_ROOT')) { $savedEnv[$k] = [Environment]::GetEnvironmentVariable($k, 'Process') }
$exitCode = 1
$buildLock = $null
$summary = [ordered]@{}

function Invoke-Build {
    Log "OmniChat build ($Mode) - $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
    Log "Project: $ProjectRoot"
    Log "Log:     $LogPath"

    try {
        $script:buildLock = New-Object System.IO.FileStream((J $LocalDir 'build.lock'), [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None, 1, [IO.FileOptions]::DeleteOnClose)
    } catch {
        Fail 'Another OmniChat build is already running in this folder.'
    }

    if ($ProjectRoot -match '[^\x20-\x7E]') {
        Warn 'The project path contains non-ASCII characters. Some Android build tools fail on such paths on Windows; if the build fails, move the project to a folder with an ASCII-only path (spaces are fine).'
    }

    # ---- 1. Configuration ----
    $configPath = J $ProjectRoot 'build-config.json'
    if (-not [IO.File]::Exists($configPath)) { Fail 'build-config.json is missing (incomplete project).' }
    $config = [IO.File]::ReadAllText($configPath, $Utf8) | ConvertFrom-Json
    $appId = [string](Get-Prop $config 'applicationId')
    $toolchain = Get-Prop $config 'toolchain'
    $machinePath = J $LocalDir 'machine.json'
    $machine = $null
    if ([IO.File]::Exists($machinePath)) { try { $machine = [IO.File]::ReadAllText($machinePath, $Utf8) | ConvertFrom-Json } catch { $machine = $null } }

    # ---- 2. Tools ----
    Step 'Resolving JDK and Android SDK'
    $jdk = Resolve-Jdk $toolchain $machine
    Log "  JDK $($jdk.Major): $($jdk.Home)"
    $sdk = Resolve-Sdk
    Log "  Android SDK: $sdk"
    $lpPath = J $ProjectRoot 'local.properties'
    $lpText = "# Generated by scripts/build-release.ps1 - machine specific, not committed.`r`nsdk.dir=$(Escape-PropertyValue $sdk)`r`n"
    $currentLp = ''; if ([IO.File]::Exists($lpPath)) { $currentLp = [IO.File]::ReadAllText($lpPath) }
    if ($currentLp -ne $lpText) { Write-TextAtomic $lpPath $lpText ([Text.Encoding]::ASCII); Log '  local.properties updated' }
    $machineObj = [ordered]@{ javaHome = $jdk.Home; javaMajor = $jdk.Major; sdk = $sdk; updated = (Get-Date).ToString('s') }
    Write-TextAtomic $machinePath (($machineObj | ConvertTo-Json) + "`r`n") $Utf8

    # ---- 3. Prerequisites ----
    Step 'Checking prerequisites'
    if (-not [IO.Directory]::Exists((J $ProjectRoot 'signing'))) {
        Fail 'The signing folder is missing. Copy your backed-up signing folder (the whole folder) into the project root and run again. A new release key is never created automatically for an app that may already be installed.'
    }
    foreach ($f in @('gradlew.bat', 'gradle\wrapper\gradle-wrapper.jar', 'gradle\wrapper\gradle-wrapper.properties', 'settings.gradle.kts', 'app\build.gradle.kts', 'app\version.properties', 'signing\bootstrap.ps1')) {
        $p = J $ProjectRoot ($f -replace '\\', [IO.Path]::DirectorySeparatorChar)
        if (-not [IO.File]::Exists($p)) { Fail "Missing project file: $f" }
    }
    $wrapperProps = [IO.File]::ReadAllText((J $ProjectRoot (J 'gradle' (J 'wrapper' 'gradle-wrapper.properties'))))
    $gradleVersion = [string](Get-Prop $toolchain 'gradle' '')
    if ($gradleVersion -and $wrapperProps -notmatch [regex]::Escape("gradle-$gradleVersion-")) { Fail "gradle-wrapper.properties does not pin Gradle $gradleVersion." }
    $compileSdk = [int](Get-Prop $toolchain 'compileSdk' 35)
    $platformJar = J (J (J $sdk 'platforms') "android-$compileSdk") 'android.jar'
    $licenseFile = J (J $sdk 'licenses') 'android-sdk-license'
    if (-not [IO.File]::Exists($platformJar)) {
        if ([IO.File]::Exists($licenseFile)) {
            Warn "Android $compileSdk SDK Platform is not installed; Gradle will download it (your SDK licenses are already accepted)."
        } else {
            Fail "Android SDK Platform $compileSdk is missing and the SDK licenses have not been accepted. Open Android Studio > Settings > Languages & Frameworks > Android SDK, tick 'Android 15.0 (API $compileSdk)', click Apply, then run build-release.bat again."
        }
    }
    $minBt = [int](Get-Prop $toolchain 'minBuildToolsMajor' 34)
    if ($null -eq (Find-BuildTools $sdk $minBt) -and -not [IO.File]::Exists($licenseFile)) {
        Fail "No Android SDK Build-Tools $minBt+ found and SDK licenses are not accepted. Install 'Android SDK Build-Tools' in Android Studio's SDK Manager, then run build-release.bat again."
    }

    # ---- 4. Process-scoped environment (nothing global is changed) ----
    $env:JAVA_HOME = $jdk.Home
    $env:PATH = (J $jdk.Home 'bin') + [IO.Path]::PathSeparator + $savedEnv['PATH']
    $env:GRADLE_USER_HOME = $GradleHome
    $env:ANDROID_USER_HOME = $AndroidUserHome
    $env:TEMP = $TmpDir
    $env:TMP = $TmpDir
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_SDK_ROOT = $null

    # ---- 5. Signing (before any Gradle task) ----
    Step 'Signing bootstrap'
    $guard = Get-Prop $config 'signingGuard'
    $guardSha = [string](Get-Prop $guard 'certSha256' '')
    $distApk = J $ProjectRoot ((Get-Prop (Get-Prop $config 'release') 'dist' 'dist/app-release.apk') -replace '/', [IO.Path]::DirectorySeparatorChar)
    $keytool = J (J $jdk.Home 'bin') "keytool$ExeSuffix"
    $sign = & (J (J $ProjectRoot 'signing') 'bootstrap.ps1') -KeytoolPath $keytool -ApplicationId $appId -ExpectedCertSha256 $guardSha -PriorReleaseEvidence:([IO.File]::Exists($distApk))
    $sign = @($sign) | Where-Object { $_ -is [psobject] -and $_.PSObject.Properties['CertSha256'] } | Select-Object -Last 1
    if ($null -eq $sign) { Fail 'Signing bootstrap returned no identity.' }
    foreach ($w in @($sign.Warnings)) { if ($w) { Warn $w } }
    $expectedSha = $sign.CertSha256
    if ($sign.Created) { Log "  New release signing identity created: $expectedSha" 'Green' } else { Log "  Release signing identity reused: $expectedSha" }
    if (-not $guardSha) {
        $guard.state = 'initialized'
        $guard.certSha256 = $expectedSha
        $guard.alias = $sign.Alias
        $guard.initializedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
        Write-TextAtomic $configPath (($config | ConvertTo-Json -Depth 8) + "`r`n") $Utf8
        Log '  Public identity guard recorded in build-config.json'
    }
    $summary['Signing'] = if ($sign.Created) { 'initialized (new key)' } else { 'reused' }

    if ($PreflightOnly) {
        Log ''; Log 'Preflight finished (no Gradle tasks were run).' 'Green'
        return
    }

    # ---- 6. Gradle ----
    $versionProps = Read-Properties (J (J $ProjectRoot 'app') 'version.properties')
    $versionCode = [string]$versionProps['versionCode']; $versionName = [string]$versionProps['versionName']
    $common = @('--no-configuration-cache', '--console=plain', '--warning-mode=summary')
    if ($Mode -eq 'dev') {
        if (-not $sign.DebugReady) { Fail 'The project-local debug key is not available (see warnings above).' }
        $dbg = Get-Prop $config 'debug'
        Step 'Building debug APK'
        $code = Invoke-Gradle ($common + @(Get-Prop $dbg 'tasks' @(':app:assembleDebug')))
        if ($code -ne 0) { Fail "Gradle failed (exit $code). See $LogPath" }
        $apk = J $ProjectRoot ((Get-Prop $dbg 'apk') -replace '/', [IO.Path]::DirectorySeparatorChar)
        if (-not [IO.File]::Exists($apk)) { Fail "Debug APK not found at $apk" }
        $adb = J (J $sdk 'platform-tools') "adb$ExeSuffix"
        if (-not [IO.File]::Exists($adb)) { Fail 'adb not found. Install "Android SDK Platform-Tools" in Android Studio SDK Manager.' }
        $serial = Select-Device $adb
        Step "Installing on $serial"
        $r = Invoke-Captured $adb @('-s', $serial, 'install', '-r', [IO.Path]::GetFileName($apk)) ([IO.Path]::GetDirectoryName($apk)) (Get-AdbEnv)
        Log ($r.Out + $r.Err).Trim()
        if ($r.Code -ne 0 -or ($r.Out -notmatch 'Success')) { Fail 'adb install failed (see above). The app was NOT uninstalled and no data was cleared.' }
        $launch = "$(Get-Prop $dbg 'applicationId')/$(Get-Prop $dbg 'launchActivity')"
        $r = Invoke-Captured $adb @('-s', $serial, 'shell', 'am', 'start', '-n', $launch) '' (Get-AdbEnv)
        Log ($r.Out + $r.Err).Trim()
        Log ''; Log "Debug build installed and launched on $serial." 'Green'
        return
    }

    $rel = Get-Prop $config 'release'
    $apk = J $ProjectRoot ((Get-Prop $rel 'apk') -replace '/', [IO.Path]::DirectorySeparatorChar)
    if ([IO.File]::Exists($apk)) { [IO.File]::Delete($apk) }  # require a fresh output
    Step 'Running checks and building the signed release APK'
    $code = Invoke-Gradle ($common + @(Get-Prop $rel 'tasks'))
    if ($code -ne 0) { Fail "Gradle failed (exit $code). The previous verified APK in dist\ (if any) is unchanged. Full log: $LogPath" }
    if (-not [IO.File]::Exists($apk)) { Fail "Expected APK not produced: $apk" }

    # ---- 7. Verification ----
    Step 'Verifying the APK'
    $bt = Find-BuildTools $sdk $minBt
    if ($null -eq $bt) { Fail "Build-Tools $minBt+ with apksigner/aapt2 not found in $sdk" }
    Log "  build-tools $($bt.Version)"
    $apkDir = [IO.Path]::GetDirectoryName($apk); $apkName = [IO.Path]::GetFileName($apk)
    $v = Invoke-Captured $bt.Apksigner @('verify', '--verbose', '--print-certs', $apkName) $apkDir
    $LogWriter.WriteLine($v.Out); $LogWriter.WriteLine($v.Err)
    if ($v.Code -ne 0) { Fail "apksigner verification failed: $($v.Err.Trim())" }
    $signers = [regex]::Matches($v.Out, 'Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F]{64})')
    if ($signers.Count -ne 1) { Fail "Expected exactly one signer, found $($signers.Count)." }
    $actualSha = $signers[0].Groups[1].Value.ToLowerInvariant()
    if ($actualSha -ne $expectedSha) { Fail "APK signer $actualSha does not match the project release identity $expectedSha." }
    if ($v.Out -notmatch 'Verified using v2 scheme \(APK Signature Scheme v2\): true') { Fail 'APK is not signed with APK Signature Scheme v2.' }
    Log "  signer OK: $actualSha"

    $b = Invoke-Captured $bt.Aapt2 @('dump', 'badging', $apkName) $apkDir
    if ($b.Code -ne 0) { Fail "aapt2 could not read the APK: $($b.Err.Trim())" }
    $pkg = [regex]::Match($b.Out, "package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'")
    if (-not $pkg.Success) { Fail 'Could not read package information from the APK.' }
    if ($pkg.Groups[1].Value -ne $appId) { Fail "Application ID is $($pkg.Groups[1].Value), expected $appId." }
    if ($pkg.Groups[2].Value -ne $versionCode -or $pkg.Groups[3].Value -ne $versionName) { Fail "APK version $($pkg.Groups[3].Value) ($($pkg.Groups[2].Value)) does not match app/version.properties $versionName ($versionCode)." }
    $minSdk = [regex]::Match($b.Out, "(?m)^(?:minSdkVersion|sdkVersion):'(\d+)'").Groups[1].Value
    $targetSdk = [regex]::Match($b.Out, "(?m)^targetSdkVersion:'(\d+)'").Groups[1].Value
    if ($minSdk -ne [string](Get-Prop $toolchain 'minSdk') -or $targetSdk -ne [string](Get-Prop $toolchain 'targetSdk')) { Fail "minSdk/targetSdk are $minSdk/$targetSdk, expected $(Get-Prop $toolchain 'minSdk')/$(Get-Prop $toolchain 'targetSdk')." }
    # AndroidX graphics-path ships a tiny .so for every ABI, so the APK is ABI-universal.
    $native = [regex]::Match($b.Out, "(?m)^native-code:(.*)$")
    if ($native.Success) {
        $abis = ($native.Groups[1].Value -replace "'", '').Trim()
        Log "  native libraries for: $abis"
        if ($abis -notmatch 'arm64-v8a') { Warn 'The APK has native code but no arm64-v8a build; it may not install on 64-bit-only phones.' }
    }
    Log "  package OK: $appId $versionName ($versionCode), minSdk $minSdk, targetSdk $targetSdk"

    # ---- 8. Publication ----
    Step 'Publishing'
    $distDir = [IO.Path]::GetDirectoryName($distApk)
    if (-not [IO.Directory]::Exists($distDir)) { $null = [IO.Directory]::CreateDirectory($distDir) }
    $srcSha = Get-FileSha256 $apk
    $staged = "$distApk.staged"
    [IO.File]::Copy($apk, $staged, $true)
    if ((Get-FileSha256 $staged) -ne $srcSha) { [IO.File]::Delete($staged); Fail 'Copy verification failed; dist\ left unchanged.' }
    if ([IO.File]::Exists($distApk)) { [IO.File]::Replace($staged, $distApk, [NullString]::Value) } else { [IO.File]::Move($staged, $distApk) }
    $archiveDir = J $distDir 'archive'
    if (-not [IO.Directory]::Exists($archiveDir)) { $null = [IO.Directory]::CreateDirectory($archiveDir) }
    [IO.File]::Copy($distApk, (J $archiveDir "OmniChat-$versionName-$versionCode.apk"), $true)
    $bytes = (New-Object IO.FileInfo($distApk)).Length
    [IO.File]::WriteAllText("$distApk.sha256", "$srcSha  app-release.apk`r`n", [Text.Encoding]::ASCII)
    $meta = [ordered]@{
        applicationId = $appId; versionName = $versionName; versionCode = [int]$versionCode
        minSdk = [int]$minSdk; targetSdk = [int]$targetSdk; bytes = $bytes; sha256 = $srcSha
        signerSha256 = $actualSha; builtUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
        jdk = $jdk.Major; buildTools = $bt.Version; log = [IO.Path]::GetFileName($LogPath)
    }
    Write-TextAtomic (J $distDir 'app-release.json') (($meta | ConvertTo-Json) + "`r`n") $Utf8
    $mapping = J $ProjectRoot (J 'app' (J 'build' (J 'outputs' (J 'mapping' (J 'release' 'mapping.txt')))))
    if ([IO.File]::Exists($mapping)) {
        $mapDir = J (J $LocalDir 'mappings') "$versionName-$versionCode"
        if (-not [IO.Directory]::Exists($mapDir)) { $null = [IO.Directory]::CreateDirectory($mapDir) }
        [IO.File]::Copy($mapping, (J $mapDir 'mapping.txt'), $true)
    }

    Log ''
    Log 'BUILD SUCCESSFUL' 'Green'
    Log "  APK:       $distApk"
    Log ("  Size:      {0:N0} bytes ({1:N2} MiB)" -f $bytes, ($bytes / 1MB))
    Log "  SHA-256:   $srcSha"
    Log "  App:       $appId $versionName ($versionCode)"
    Log "  Signer:    $actualSha"
    Log "  Signing:   $($summary['Signing'])"

    if ($Mode -eq 'install') {
        $adb = J (J $sdk 'platform-tools') "adb$ExeSuffix"
        if (-not [IO.File]::Exists($adb)) { Fail 'adb not found. Install "Android SDK Platform-Tools".' }
        $serial = Select-Device $adb
        Step "Installing on $serial (update keeps app data)"
        $r = Invoke-Captured $adb @('-s', $serial, 'install', '-r', [IO.Path]::GetFileName($distApk)) ([IO.Path]::GetDirectoryName($distApk)) (Get-AdbEnv)
        Log ($r.Out + $r.Err).Trim()
        if ($r.Code -ne 0 -or ($r.Out -notmatch 'Success')) {
            Fail 'Install failed (signature mismatch, downgrade or incompatible device?). Nothing was uninstalled and no data was cleared.'
        }
    }
}

try {
    Invoke-Build
    $exitCode = 0
} catch {
    $msg = $_.Exception.Message
    Log ''
    Log "ERROR: $msg" 'Red'
    if ($_.InvocationInfo -and $_.InvocationInfo.ScriptLineNumber -gt 0 -and $msg -notmatch '^(BUILD|SIGNING):') {
        $LogWriter.WriteLine("at $($_.InvocationInfo.ScriptName):$($_.InvocationInfo.ScriptLineNumber)")
    }
    $exitCode = 1
} finally {
    foreach ($k in $savedEnv.Keys) { [Environment]::SetEnvironmentVariable($k, $savedEnv[$k], 'Process') }
    if ($null -ne $buildLock) { $buildLock.Dispose() }
    $LogWriter.Dispose()
}
exit $exitCode
