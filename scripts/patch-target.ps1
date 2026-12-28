<#
.SYNOPSIS
    Read the app target and the exact versions shared by every patch in a generated catalog, with
    the version codes the catalog pins them to.

.DESCRIPTION
    Device patching, fixture verification, heap measurements and release validation all need
    the package and version that the bundle supports. Keeping that fact in patches-list.json,
    which is generated from AppCompatibilities.kt, prevents those callers from drifting apart.
#>

function Get-PatchTarget {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory = $true)][object]$PatchList,
        # The app to read. Left out, a catalog naming one app is read as that app, and one naming
        # Facebook beside other apps (Lite's patches share it since #92) is read as Facebook, which
        # every caller patches, verifies and releases unless it names another.
        [string]$PackageName = '',
        # Facebook Lite, the way the shared Hush release driver asks for a repo's side app.
        [switch]$Lite
    )

    if ($Lite) {
        if ($PackageName -and $PackageName -cne 'com.facebook.lite') { throw "-Lite reads com.facebook.lite, not $PackageName." }
        $PackageName = 'com.facebook.lite'
    }
    $patches = @($PatchList.patches)
    if ($patches.Count -eq 0) { throw 'patches-list.json contains no patches.' }

    $targets = @{}
    # The version codes the first patch to name each package pins its builds to, by version name.
    $targetCodes = @{}
    # The first patch to name each package, and the builds it declared. Every other patch has to
    # declare the same ones: a build only some patches support is one the bundle can't fully patch,
    # and a union of them would hand the release scripts that build as a declared target.
    $declaredBy = @{}
    # How many patches name each package. Facebook Lite's share the catalog (#92), so a count for
    # one app is never the catalog's length.
    $patchCounts = @{}
    foreach ($patch in $patches) {
        if ($null -eq $patch) { throw 'patches-list.json contains a null patch.' }
        $nameProperty = $patch.PSObject.Properties['name']
        $patchName = if ($null -ne $nameProperty -and -not [string]::IsNullOrWhiteSpace([string]$nameProperty.Value)) {
            [string]$nameProperty.Value
        } else {
            '<unnamed patch>'
        }
        $compatible = $patch.PSObject.Properties['compatiblePackages']
        if ($null -eq $compatible -or $null -eq $compatible.Value) {
            throw "$patchName has no compatible package in patches-list.json."
        }
        $packages = @($compatible.Value.PSObject.Properties)
        if ($packages.Count -eq 0) {
            throw "$patchName has no compatible package in patches-list.json."
        }
        foreach ($property in $packages) {
            $patchCounts[$property.Name] = 1 + [int]$patchCounts[$property.Name]
            $versions = @($property.Value | ForEach-Object { [string]$_ } |
                Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
            if ($versions.Count -eq 0) {
                throw "$patchName has no exact compatible version for $($property.Name)."
            }
            # The version codes its compatibility block pins each of those builds to. APKMirror
            # lists several arm64 builds of one Facebook version, each with its own dex, so the name
            # alone doesn't say which of them the patches were proved on. A patch that pins none is
            # read by the name, as before.
            $codes = @{}
            $compatibility = $patch.PSObject.Properties['compatibility']
            foreach ($entry in @(if ($null -ne $compatibility) { $compatibility.Value })) {
                if ($null -eq $entry -or [string]$entry.packageName -ne $property.Name) { continue }
                foreach ($appTarget in @($entry.targets)) {
                    if ($null -eq $appTarget -or $null -eq $appTarget.versionCodes) { continue }
                    $version = [string]$appTarget.version
                    $pinned = @($appTarget.versionCodes.PSObject.Properties | ForEach-Object { [string]$_.Value })
                    $codes[$version] = @(@($codes[$version]) + $pinned | Where-Object { $_ } | Sort-Object -Unique)
                }
            }
            $declared = @(foreach ($version in @($versions | Sort-Object -Unique)) {
                if ($codes.ContainsKey($version)) { "$version ($($codes[$version] -join ', '))" } else { $version }
            }) -join ', '
            if (-not $targets.ContainsKey($property.Name)) {
                $targets[$property.Name] = $versions
                $targetCodes[$property.Name] = $codes
                $declaredBy[$property.Name] = @($patchName, $declared)
            } elseif ($declaredBy[$property.Name][1] -ne $declared) {
                throw ("Every patch has to declare the same $($property.Name) builds: " +
                    "$($declaredBy[$property.Name][0]) declares $($declaredBy[$property.Name][1]), " +
                    "but $patchName declares $declared.")
            }
        }
    }

    $apps = @($targets.Keys | Sort-Object)
    if ($PackageName) {
        if (-not $targets.ContainsKey($PackageName)) {
            throw "No patch in patches-list.json is compatible with $PackageName, only $($apps -join ', ')."
        }
    } elseif ($apps.Count -eq 1) {
        $PackageName = $apps[0]
    } elseif ($apps -ccontains 'com.facebook.katana') {
        $PackageName = 'com.facebook.katana'
    } else {
        throw "Expected one compatible package, found $($apps -join ', ')."
    }
    # Every version the catalog declares, newest first. Facebook moves a release a week, so the
    # bundle declares the build it was last proved on and keeps the one before it; the newest is
    # the one a device build and the README name. Compared part by part as numbers, every part:
    # Facebook's versions have five (580.0.0.51.74) and [version] takes four, so the fifth was
    # dropped, and two builds apart only there sorted as equals in whatever order the shell left
    # them, the older one first in both.
    $declared = @($targets[$PackageName] | Sort-Object -Unique)
    if ($declared.Count -eq 0) {
        throw "No compatible version for $PackageName."
    }
    foreach ($version in $declared) {
        if ($version -notmatch '^\d+(?:\.\d+)*$') {
            throw "$PackageName is declared at $version, which isn't a version of dotted numbers."
        }
    }
    $width = ($declared | ForEach-Object { @($_ -split '\.').Count } | Measure-Object -Maximum).Maximum
    # One sort key per part, a missing part below any number, so 580.0.0.51 comes after 580.0.0.51.0.
    $keys = @(0..($width - 1) | ForEach-Object {
        $part = $_
        { $parts = @($_ -split '\.'); if ($part -lt $parts.Count) { [decimal]$parts[$part] } else { [decimal]-1 } }.GetNewClosure()
    })
    $versions = @($declared | Sort-Object -Descending -Property $keys)
    # Every declared version has an entry, empty when the catalog pins it to no code.
    $versionCodes = @{}
    foreach ($version in $versions) {
        $versionCodes[$version] = [string[]]@($targetCodes[$PackageName][$version] | Where-Object { $_ })
    }
    return [pscustomobject]@{
        PackageName = $PackageName
        PackageVersion = $versions[0]
        PackageVersions = [string[]]$versions
        PackageVersionCodes = $versionCodes
        PatchCount = [int]$patchCounts[$PackageName]
    }
}

function Get-AppPatchNames {
    # The names of the catalog's patches for one app, in catalog order. Facebook Lite's patches share
    # the catalog (#92), so a run against one app asks for that app's patches only: a patch for the
    # other app would be asked for, never applied, and fail the run.
    param(
        [Parameter(Mandatory = $true)][object]$PatchList,
        [Parameter(Mandatory = $true)][string]$PackageName
    )

    return @(@($PatchList.patches) | Where-Object {
        $null -ne $_ -and $null -ne $_.compatiblePackages -and
            @($_.compatiblePackages.PSObject.Properties.Name) -ccontains $PackageName
    } | ForEach-Object { [string]$_.name })
}

function Get-DeclaredPatchTargets {
    <#
    .SYNOPSIS
        Facebook's declared builds with the patches that declare it, the shape the shared Hush
        release driver (~/.claude/scripts/hush/release.ps1) reads.
    .DESCRIPTION
        One answer, for Facebook: Get-PatchTarget's target with PatchNames added. Facebook Lite is
        the side app the driver asks Get-PatchTarget -Lite for on its own.
    #>
    param([Parameter(Mandatory = $true)][object]$PatchList)

    $target = Get-PatchTarget -PatchList $PatchList
    return [pscustomobject]@{
        PackageName = $target.PackageName
        PackageVersion = $target.PackageVersion
        PackageVersions = [string[]]@($target.PackageVersions)
        PackageVersionCodes = $target.PackageVersionCodes
        PatchCount = $target.PatchCount
        PatchNames = [string[]]@(Get-AppPatchNames -PatchList $PatchList -PackageName $target.PackageName)
    }
}

function Test-DeclaredBuild {
    <#
    .SYNOPSIS
        Whether an APK is one of the builds a catalog declares.
    .DESCRIPTION
        Its version name has to be declared, and so does its version code wherever the catalog pins
        codes to that name. Another arm64 build of Facebook 580 shares the declared name and was
        never proved, so only a declared build is patched without -f, and only a run of one proves
        a release. Takes Get-PatchTarget's answer, or anything carrying its PackageVersions and
        PackageVersionCodes.
    #>
    param(
        [Parameter(Mandatory = $true)]$Target,
        [string]$VersionName,
        [string]$VersionCode
    )

    if (@($Target.PackageVersions) -cnotcontains $VersionName) { return $false }
    $pinned = @($Target.PackageVersionCodes[$VersionName] | Where-Object { $_ })
    return ($pinned.Count -eq 0 -or $pinned -ccontains $VersionCode)
}

function Format-DeclaredBuilds {
    # The declared builds the way a refusal names them: 589.0.0.103.55 (707827137).
    param([Parameter(Mandatory = $true)]$Target)

    $named = foreach ($version in @($Target.PackageVersions)) {
        $pinned = @($Target.PackageVersionCodes[$version] | Where-Object { $_ })
        if ($pinned.Count -gt 0) { "$version ($($pinned -join ' or '))" } else { $version }
    }
    return (@($named) -join ', ')
}
