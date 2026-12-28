<#
.SYNOPSIS
    Patch the vendor APK with every Hushfacebook patch, sign it, and optionally install it.

.DESCRIPTION
    verify-all-patches.ps1 answers whether the patches apply and throws its APK away. This
    keeps one, signed with the sideload keystore so it installs on a phone, and installs it
    over adb when a serial is given. The stock Facebook on the phone has a different signer, so
    it has to be uninstalled first; that is what -Replace does, and it wipes Facebook's data on
    that phone.

    The signing password comes from HUSHFACEBOOK_SIDELOAD_KEYSTORE_PASSWORD. When it is unset, the
    local test keystore's documented password, sideload, is used. -KeystorePassword and
    -KeyPassword give a key whose store and entry passwords differ, such as a phone's Morphe key
    the release walk installs over. The Morphe arguments travel
    through a temporary Java argument file so the password value is not in the child process
    command line. The file is deleted when patching exits.

    The vendor APK defaults to the newest declared build in the folder HUSHFACEBOOK_FIXTURE_DIR
    names. -Apk takes any build the catalog declares, and the result is held to that APK's own
    version, read with aapt2. A build the catalog doesn't declare is refused before anything is
    patched. The desktop CLI is found through -DesktopJar, HUSHFACEBOOK_DESKTOP_JAR or
    HUSHFACEBOOK_WORKDIR, Java through -Java, HUSHFACEBOOK_JAVA or JAVA_HOME, and aapt2 through
    -Aapt2, HUSHFACEBOOK_AAPT2 or the SDK. None of them has a machine-specific default.

.EXAMPLE
    scripts/patch-for-device.ps1 -Serial $env:HUSHFACEBOOK_DEVICE_SERIAL -Replace
#>
[CmdletBinding()]
param(
    [string]$Serial,
    [switch]$Replace,
    # Print every line the desktop CLI writes, not only errors.
    [switch]$ShowPatchLog,
    # Patch names to leave out of this build. The catalog applies everything, the patches that
    # are off by default included (AMOLED black theme, Download any video), so a check of what
    # Facebook does without one of them needs a build that leaves it out.
    [string[]]$Exclude = @(),
    # Patch with the release bundle even when it was built from other sources than the checkout
    # holds, for replaying an earlier build on purpose. Without it a stale bundle stops the run.
    [switch]$AllowStaleBundle,
    # Option values for a patch, keyed by patch name, each a list of key=value strings, for
    # example @{ 'Hushfacebook settings' = @('appName=HushBook') }. They go after that patch's
    # -e: the desktop CLI gives an -O to the -e before it. The CLI reads 2026, true or 1.5 as a
    # number or a yes/no, so quote a text value that looks like one: 'appName="2026"'.
    [hashtable]$PatchOptions = @{},
    [string]$Apk,
    # The app to patch when no -Apk is given: Facebook unless this names Facebook Lite
    # (com.facebook.lite), whose Hush Unpacker copy (-storeless.apk) sits in the fixture folder's lite
    # subfolder. A given -Apk is patched as the app it is.
    [string]$TargetApp = '',
    [string]$DesktopJar,
    [string]$Java,
    [string]$Aapt2,
    [string]$Keystore = "$HOME\.android\sideload-release.jks",
    [string]$KeyAlias = 'sideload',
    # The keystore's and the key's own passwords, for a key whose two differ: the phones' Morphe
    # keys are BKS stores with an empty store password. Either one left out falls back to
    # HUSHFACEBOOK_SIDELOAD_KEYSTORE_PASSWORD as before. An empty -KeystorePassword is a password.
    [AllowEmptyString()][string]$KeystorePassword,
    [AllowEmptyString()][string]$KeyPassword,
    [string]$OutDir = (Join-Path $env:TEMP 'hushfacebook-device'),
    # The checkout whose catalog and release bundle are used, the one holding this script unless
    # given. The contract tests point it at a fixture.
    [string]$Root
)

$ErrorActionPreference = 'Stop'
# Not a parameter default: Windows PowerShell leaves $PSScriptRoot empty while it evaluates the
# defaults of an advanced script started with -File. $root below is this same variable.
if (-not $Root) { $Root = Split-Path -Parent $PSScriptRoot }
# The argument file is written with [IO.File], which reads a relative path against the process
# directory, while java is handed the same path from PowerShell's location. Absolute, they agree.
$OutDir = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutDir)
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
try {
    $outputLock = [IO.File]::Open((Join-Path $OutDir '.patch-for-device.lock'),
        [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
} catch [IO.IOException] {
    throw "Another build is already using the output directory $OutDir, or its lock cannot be opened: $($_.Exception.Message)"
}
# Hold the directory from APK extraction through validation/install. A queued run
# must not replace another run's argument file, result or temporary files.
try {
. (Join-Path $PSScriptRoot 'patch-target.ps1')
. (Join-Path $PSScriptRoot 'patch-report.ps1')
. (Join-Path $PSScriptRoot 'common.ps1')
. (Join-Path $PSScriptRoot 'Resolve-Java.ps1')
. (Join-Path $PSScriptRoot 'release-receipt.ps1')
$Java = Resolve-Java -Explicit $Java
$DesktopJar = Resolve-DesktopCli -Explicit $DesktopJar -Root $root -Required
$catalogPath = Join-Path $root 'patches-list.json'
if (-not (Test-Path -LiteralPath $catalogPath -PathType Leaf)) { throw "No patch list found: $catalogPath" }
try { $catalog = Get-Content -LiteralPath $catalogPath -Raw | ConvertFrom-Json }
catch { throw "Could not read patch list ${catalogPath}: $($_.Exception.Message)" }
$target = Get-PatchTarget -PatchList $catalog -PackageName $TargetApp
$fixtureFolder = if ($env:HUSHFACEBOOK_FIXTURE_DIR -and $target.PackageName -eq 'com.facebook.lite') {
    Join-Path $env:HUSHFACEBOOK_FIXTURE_DIR 'lite' } else { $env:HUSHFACEBOOK_FIXTURE_DIR }
if (-not $Apk -and $fixtureFolder -and (Test-Path -LiteralPath $fixtureFolder -PathType Container)) {
    $Apk = (Get-ChildItem -LiteralPath $fixtureFolder `
        -File | Where-Object { $_.Name -like "*$($target.PackageVersion)*" -and $_.Extension -in '.apk', '.apkm' -and
            ($target.PackageName -ne 'com.facebook.lite' -or $_.Name -like '*storeless*') } |
        Select-Object -First 1).FullName
}
if (-not $Apk -or -not (Test-Path -LiteralPath $Apk -PathType Leaf)) {
    throw ("No vendor APK. Pass -Apk with the $($target.PackageVersion) build, or set " +
        'HUSHFACEBOOK_FIXTURE_DIR to the folder that holds it.')
}
# The version the result is held to: the vendor APK's own, read the way verify-all-patches.ps1
# and the receipt read it. The catalog declares more than one build and the CLI reports the
# version of the APK it was given, so holding every run to the newest build failed a 577 build
# after it had been patched. A build the catalog doesn't declare is refused here: without -f the
# CLI refuses it too, but only after unpacking it, and this is the APK that goes on a phone.
$Aapt2 = Resolve-Aapt2 -Explicit $Aapt2 -Root $root
$stockBase = Join-Path $OutDir 'stock-base.apk'
try {
    $stock = Get-ApkManifestFacts -Apk (Get-BaseApk -Apk $Apk -Destination $stockBase) -Aapt2 $Aapt2
} finally {
    # Only the copy taken out of a bundle. A plain APK is read where it is and stays there.
    Remove-Item -LiteralPath $stockBase -Force -ErrorAction SilentlyContinue
}
if ($TargetApp -and $stock.package -ne $target.PackageName) {
    throw "$(Split-Path -Leaf $Apk) is $($stock.package), not $($target.PackageName) as -TargetApp says."
}
# An -Apk given is patched as the app it is, with only that app's patches: Facebook Lite's share the
# catalog (#92), and one for the other app would be asked for, never applied, and fail the run.
$target = Get-PatchTarget -PatchList $catalog -PackageName ([string]$stock.package)
# Its version code as well: another arm64 build of a declared version has its own dex, and nothing
# proved the patches on it.
if (-not (Test-DeclaredBuild -Target $target -VersionName ([string]$stock.versionName) -VersionCode ([string]$stock.versionCode))) {
    throw ("$(Split-Path -Leaf $Apk) is $($stock.package) $($stock.versionName), which the bundle does not " +
        "declare, at version code $($stock.versionCode). It declares $(Format-DeclaredBuilds -Target $target). " +
        'Build for a phone from a declared build; scripts/verify-all-patches.ps1 -Force shows what still applies on another one.')
}
$passwordVariable = 'HUSHFACEBOOK_SIDELOAD_KEYSTORE_PASSWORD'
$sharedPassword = [Environment]::GetEnvironmentVariable(
    $passwordVariable, [EnvironmentVariableTarget]::Process)
$givenBoth = $PSBoundParameters.ContainsKey('KeystorePassword') -and $PSBoundParameters.ContainsKey('KeyPassword')
if ([string]::IsNullOrEmpty($sharedPassword) -and -not $givenBoth) {
    $sharedPassword = 'sideload'
    Write-Host "[device] $passwordVariable is unset; using the documented local test-key fallback"
}
$storePassword = if ($PSBoundParameters.ContainsKey('KeystorePassword')) { $KeystorePassword } else { $sharedPassword }
$entryPassword = if ($PSBoundParameters.ContainsKey('KeyPassword')) { $KeyPassword } else { $sharedPassword }
$version = Get-BundleVersion -Root $root
$bundle = Get-ReleaseBundlePath -Root $root -Version $version
if (-not (Test-Path $bundle)) { throw "No bundle at $bundle. Build it first: :patches:generatePatchesList then :patches:buildAndroid, through the governor." }
# Only buildAndroid writes this bundle; a test run after a patch change leaves it behind, and the
# phone would get the previous hooks while the result reads as a verdict on the new ones. Held to
# the input digest it carries, not file times, so a deleted, renamed or backdated source counts too.
$staleBundle = Get-BundleInputMismatch -Root $root -BundlePath $bundle
if ($staleBundle -and -not $AllowStaleBundle) {
    throw ("The bundle at $bundle doesn't match this checkout: $staleBundle. Rebuild it first: " +
        ':patches:buildAndroid through the governor (or pass -AllowStaleBundle to patch with it as it is).')
}
if ($staleBundle) { Write-Warning "[device] -AllowStaleBundle: patching with $bundle although $staleBundle." }
$names = @(Get-AppPatchNames -PatchList $catalog -PackageName $target.PackageName | Where-Object { $_ -notin $Exclude })
foreach ($excluded in $Exclude) {
    if ($excluded -notin ($catalog.patches | ForEach-Object { $_.name })) { throw "No patch named '$excluded' to exclude." }
}
if ($Exclude.Count -gt 0) { Write-Host "[device] leaving out: $($Exclude -join ', ')" }
$dependencyNames = @(Get-PatchDependencyNames -PatchList $catalog -RequestedNames $names)

New-Item -ItemType Directory -Force $OutDir | Out-Null
$out = Join-Path $OutDir "hushfacebook-$version-signed.apk"
$temp = Join-Path $OutDir 'tmp'
$result = Join-Path $OutDir 'result.json'

Write-Host "[device] $($names.Count) patches from $(Split-Path -Leaf $bundle) onto $(Split-Path -Leaf $Apk)"
foreach ($optioned in $PatchOptions.Keys) {
    if ($optioned -notin $names) { throw "No patch named '$optioned' in this build to give options to." }
}
$enable = @()
foreach ($name in $names) {
    $enable += '-e'; $enable += $name
    # Matched by -eq, not an index, so a case-sensitive hashtable still finds its patch.
    $given = @($PatchOptions.GetEnumerator() | Where-Object { $_.Key -eq $name } | ForEach-Object { $_.Value })
    foreach ($option in @($given | Where-Object { $_ })) {
        if ([string]$option -notmatch '^[A-Za-z][A-Za-z0-9_]*=') { throw "The option '$option' for '$name' isn't key=value." }
        $enable += '-O'; $enable += [string]$option
    }
}
$arguments = @('patch', '--exclusive', '-p', $bundle, '-o', $out, '-t', $temp, '-r', $result,
    '--keystore', $Keystore, '--keystore-password', $storePassword,
    '--keystore-entry-alias', $KeyAlias, '--keystore-entry-password', $entryPassword) + $enable + @($Apk)
$argumentFile = Join-Path $OutDir 'morphe-patch.args'
$argumentFileLines = @($arguments | ForEach-Object {
    $value = [string]$_
    if ($value.IndexOfAny([char[]]"`r`n") -ge 0) {
        throw 'A Morphe command argument contains a newline and cannot be written safely.'
    }
    '"' + $value.Replace('\', '\\').Replace('"', '\"') + '"'
})
[System.IO.File]::WriteAllLines(
    $argumentFile,
    $argumentFileLines,
    (New-Object System.Text.UTF8Encoding($false)))
try {
    # Invalid options and argument files leave the previous signed build intact.
    if (Test-Path -LiteralPath $out) { Remove-Item -LiteralPath $out -Force }
    # In a slot of the machine's build queue when there is one (Invoke-HeavyJob), which hands back
    # the CLI's exit code and nothing else.
    Invoke-HeavyJob -Label "device $(Split-Path -Leaf $Apk)" -ScriptBlock {
        # Continue for the call alone: the CLI logs WARNING and SEVERE on stderr, which Windows
        # PowerShell 5.1 turns into a terminating error under Stop. The exit code decides.
        $preference = $ErrorActionPreference
        try {
            $ErrorActionPreference = 'Continue'
            $global:LASTEXITCODE = -1
            & $Java -jar $DesktopJar "@$argumentFile" 2>&1 | ForEach-Object {
                $line = [string]$_
                if ($ShowPatchLog -or $line -match 'SEVERE|ERROR|WARNING|Exception|Saved to') { Write-Host "[device] $line" }
            }
        } finally {
            $ErrorActionPreference = $preference
        }
    }
    $cliExitCode = $LASTEXITCODE
    if ($cliExitCode -ne 0) { throw "The desktop CLI exited with $cliExitCode" }
} finally {
    Remove-Item -LiteralPath $argumentFile -Force -ErrorAction SilentlyContinue
    # The CLI unpacks the whole APK here and a run against Facebook leaves gigabytes behind.
    if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp -Recurse -Force -ErrorAction SilentlyContinue }
}
# The same report check the throwaway verification applies: every requested patch, every
# step, the target, and a real APK. The build that goes onto a phone deserves no less.
$report = $null
if (Test-Path -LiteralPath $result -PathType Leaf) { $report = Get-Content -LiteralPath $result -Raw | ConvertFrom-Json }
$validation = Test-PatchingReport -Report $report -ExpectedNames $names `
    -AllowedDependencyNames $dependencyNames -OutputPath $out `
    -ExpectedPackageName $target.PackageName -ExpectedPackageVersion $stock.versionName
if (-not $validation.Valid) { throw "Patching did not produce a complete APK: $($validation.Reason)" }
Write-Host "[device] applied $(@($report.appliedPatches).Count), failed $(@($report.failedPatches).Count), target $($report.packageName) $($report.packageVersion)"
Write-Host "[device] $out"
if ($staleBundle) { Write-Warning "[device] built with -AllowStaleBundle from a bundle that doesn't match this checkout." }

if (-not $Serial) { return }
$adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
if (-not $adb) { $adb = Get-ChildItem "$env:LOCALAPPDATA\Microsoft\WinGet\Packages" -Recurse -Filter adb.exe -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName }
if (-not $adb) { throw 'No adb found. Put it on the PATH or install the platform tools.' }
if ($Replace) {
    . (Join-Path $PSScriptRoot 'device-install.ps1')
    [void](Remove-AndroidPackageIfInstalled -Adb $adb -Serial $Serial -PackageName $target.PackageName)
}
Write-Host "[device] installing on $Serial"
# adb prints Failure [...] and exits non-zero on a refused install; without this the script
# went on to print the version of whatever was already on the phone, as if it were this build.
$installOutput = & $adb -s $Serial install -r -g $out 2>&1 | ForEach-Object { [string]$_ }
$installOutput | Out-Host
if ($LASTEXITCODE -ne 0) {
    # A signed-in device whose Facebook another key signed (Morphe Manager's, a release key) refuses
    # this one. Re-sign with that key instead of uninstalling: an uninstall drops the sign-in and data.
    if (($installOutput -join "`n") -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') {
        throw "adb install failed on $Serial`: the installed Facebook was signed with another key. Pass -Keystore and -KeyAlias for that key (apksigner verify --print-certs on its base.apk names it) rather than uninstalling it."
    }
    throw "adb install failed on $Serial. The output above says why."
}
& $adb -s $Serial shell dumpsys package $target.PackageName | Select-String 'versionName' | Out-Host
} finally {
    $outputLock.Dispose()
}
