<#
.SYNOPSIS
    The receipt a whole-app walk leaves, and what makes one good enough to publish a bundle on.

.DESCRIPTION
    Dot-sourced by device-audit.ps1, which writes walk-receipt.json beside summary.txt at the end
    of every run, and by release/release.ps1, whose publish stage refuses a bundle without a
    receipt that backs it. Nothing goes out until an APK patched from the bundle being published
    has been walked end to end on a release phone or an emulator and came back PASS.

    The receipt doesn't name the bundle by a path somebody typed. It carries the patch build
    identity the patched app reported about itself during the walk (BundleIdentity's
    "sha256=...; source=clean:...; tree=...; inputs=..."), and publish works out the same string
    from the bundle it's about to upload. A walk of any other build can't stand in for this one.

    It also carries the power step's readings (New-WalkPower): CPU time, wakeups and janky frames of
    the patched app and of a baseline over the same route, and the share the patched CPU time may
    pass the baseline's by. The release receipt is cut when the bundle is built, before any walk, so
    the power numbers a release went out on are the ones here.

    Publish holds the device half of the register check to the bundle the same way
    (Test-VerifierReceipt): the receipt verify-injected-registers.ps1 -Serial -ReceiptPath leaves
    carries the identity read out of the verified APK's dex.
#>

# The phones release walks run on, by ro.product.model. An emulator passes by its serial.
$WalkReceiptPhones = @('SM-S908U1', 'SM-S938B')
# The power step's full route in seconds (device-audit.ps1's -PowerFeedSeconds, -PowerReelsSeconds
# and -PowerIdleSeconds). A shorter run is a smoke run and never backs a release.
$WalkPowerFullRoute = @{ Feed = 120; Reels = 120; Idle = 300 }

function New-WalkReceipt {
    <#
    .SYNOPSIS
        The receipt for one device-audit run, as an ordered dictionary ready for ConvertTo-Json.
    #>
    param(
        [Parameter(Mandatory = $true)][ValidateSet('PASS', 'PARTIAL', 'FAIL')][string]$Result,
        [Parameter(Mandatory = $true)][bool]$Full,
        [Parameter(Mandatory = $true)][string]$Serial,
        [Parameter(Mandatory = $true)][string]$Device,
        [AllowEmptyString()][string]$Facebook,
        [AllowEmptyString()][string]$PatchBuild,
        [AllowEmptyString()][string]$InstalledApkSha256,
        [Parameter(Mandatory = $true)][DateTimeOffset]$Started,
        [Parameter(Mandatory = $true)][DateTimeOffset]$Finished,
        [int]$FamiliesRan,
        [int]$Families,
        [int]$Crashes,
        [string[]]$Problems = @(),
        # The power step's block (New-WalkPower), or nothing when it didn't run.
        [Collections.IDictionary]$Power
    )
    return [ordered]@{
        schema = 1; result = $Result; full = $Full
        serial = $Serial; device = $Device; emulator = $Serial.StartsWith('emulator-', [StringComparison]::Ordinal)
        facebook = $Facebook; patchBuild = $PatchBuild; installedApkSha256 = $InstalledApkSha256
        started = $Started.UtcDateTime.ToString('yyyy-MM-ddTHH:mm:ssZ'); finished = $Finished.UtcDateTime.ToString('yyyy-MM-ddTHH:mm:ssZ')
        familiesRan = $FamiliesRan; families = $Families; crashes = $Crashes; problems = @($Problems)
        power = $Power
    }
}

function New-WalkPower {
    <#
    .SYNOPSIS
        The power step's block for the walk receipt: both runs' readings, the share patched CPU time
        passed the baseline's by, and the verdict. PASS, FAIL, or SHORT for a route shorter than
        $WalkPowerFullRoute, which is never held to the threshold.
    #>
    param(
        [Parameter(Mandatory = $true)][ValidateSet('stock', 'paused')][string]$Baseline,
        [Parameter(Mandatory = $true)][string]$BaselineReason,
        [Parameter(Mandatory = $true)][int]$FeedSeconds,
        [Parameter(Mandatory = $true)][int]$ReelsSeconds,
        [Parameter(Mandatory = $true)][int]$IdleSeconds,
        [Parameter(Mandatory = $true)][bool]$FullRoute,
        [Parameter(Mandatory = $true)][double]$CpuShareAllowed,
        [Parameter(Mandatory = $true)][Collections.IDictionary]$BaselineRun,
        [Parameter(Mandatory = $true)][Collections.IDictionary]$PatchedRun
    )
    $share = Get-WalkPowerShare $BaselineRun.cpuMs $PatchedRun.cpuMs
    $verdict = if ($null -eq $share) { "the $Baseline baseline recorded no CPU time, so there's nothing to compare" }
        else { Get-WalkPowerVerdict $share $Baseline $CpuShareAllowed }
    $result = if ($null -eq $share) { 'FAIL' } elseif (-not $FullRoute) { 'SHORT' } elseif ($share -gt $CpuShareAllowed) { 'FAIL' } else { 'PASS' }
    return [ordered]@{
        schema = 1; result = $result; baseline = $Baseline; baselineReason = $BaselineReason; profile = 'defaults'
        feedSeconds = $FeedSeconds; reelsSeconds = $ReelsSeconds; idleSeconds = $IdleSeconds; fullRoute = $FullRoute
        cpuShareAllowed = $CpuShareAllowed; cpuShare = $share
        method = 'cpu: /proc/<pid>/stat utime+stime of every Facebook process; wakeups and alarms: dumpsys alarm; frames: dumpsys gfxinfo'
        verdict = $verdict; baselineRun = $BaselineRun; patchedRun = $PatchedRun
    }
}

# The share patched CPU time passed the baseline's by, to four places, or $null with no baseline time.
function Get-WalkPowerShare($BaselineMs, $PatchedMs) {
    if (($BaselineMs -isnot [int] -and $BaselineMs -isnot [long]) -or $BaselineMs -le 0) { return $null }
    return [Math]::Round([double]$PatchedMs / $BaselineMs - 1, 4)
}

function Get-WalkPowerVerdict([double]$Share, [string]$Baseline, [double]$Allowed) {
    $culture = [Globalization.CultureInfo]::InvariantCulture
    $amount = [string]::Format($culture, '{0:0.0}% {1}', [Math]::Abs($Share) * 100, $(if ($Share -lt 0) { 'less' } else { 'more' }))
    $limit = [string]::Format($culture, '{0:0.##}%', $Allowed * 100)
    if ($Share -gt $Allowed) { return "patched Facebook used $amount CPU time than the $Baseline baseline, over the $limit allowed" }
    return "patched Facebook used $amount CPU time than the $Baseline baseline ($limit allowed)"
}

function Test-WalkPower($Power) {
    <#
    .SYNOPSIS
        Whether the receipt's power block is a full, passing run of the power step, its share worked
        out again from its own readings. Answers @{ Valid; Reason }.
    #>
    function Fail([string]$Reason) { return [pscustomobject]@{ Valid = $false; Reason = $Reason } }
    function Test-Count($Value) { return ($Value -is [int] -or $Value -is [long]) -and $Value -ge 0 }
    if ($null -eq $Power) { return Fail 'the walk receipt has no power step (a run with -SkipPower, or one from before the step)' }
    if (($Power.schema -isnot [int] -and $Power.schema -isnot [long]) -or $Power.schema -ne 1) { return Fail "the power block isn't schema 1" }
    if ($Power.baseline -isnot [string] -or $Power.baseline -cnotin @('stock', 'paused')) { return Fail "the power block doesn't say which baseline it ran against" }
    if ($Power.fullRoute -isnot [bool] -or -not $Power.fullRoute -or -not (Test-Count $Power.feedSeconds) -or
            -not (Test-Count $Power.reelsSeconds) -or -not (Test-Count $Power.idleSeconds) -or
            $Power.feedSeconds -lt $WalkPowerFullRoute.Feed -or $Power.reelsSeconds -lt $WalkPowerFullRoute.Reels -or
            $Power.idleSeconds -lt $WalkPowerFullRoute.Idle) {
        return Fail ("the power step ran a short route ($($Power.feedSeconds) s feed, $($Power.reelsSeconds) s Reels, " +
            "$($Power.idleSeconds) s idle), not the full $($WalkPowerFullRoute.Feed), $($WalkPowerFullRoute.Reels) and $($WalkPowerFullRoute.Idle)")
    }
    $allowed = $Power.cpuShareAllowed
    if (($allowed -isnot [int] -and $allowed -isnot [long] -and $allowed -isnot [double] -and $allowed -isnot [decimal]) -or $allowed -le 0) {
        return Fail "the power block's allowed CPU share isn't a number above 0"
    }
    foreach ($run in @(@{ Name = 'baseline'; Run = $Power.baselineRun }, @{ Name = 'patched'; Run = $Power.patchedRun })) {
        if ($null -eq $run.Run) { return Fail "the power block has no $($run.Name) run" }
        foreach ($field in @('cpuMs', 'processes', 'wakeups', 'alarms', 'frames', 'jankyFrames')) {
            if (-not (Test-Count $run.Run.$field)) { return Fail "the power block's $($run.Name) run has no $field count" }
        }
    }
    $expectedState = if ($Power.baseline -ceq 'stock') { 'stock' } else { 'paused (marker_file)' }
    if ($Power.baselineRun.hushfacebook -cne $expectedState) {
        return Fail "the power baseline ran $($Power.baselineRun.hushfacebook), not $expectedState"
    }
    if ($Power.patchedRun.hushfacebook -cne 'running') { return Fail "the power step's patched run ran $($Power.patchedRun.hushfacebook), not running" }
    $share = Get-WalkPowerShare $Power.baselineRun.cpuMs $Power.patchedRun.cpuMs
    if ($null -eq $share) { return Fail 'the power baseline recorded no CPU time' }
    if ($share -gt $allowed) { return Fail (Get-WalkPowerVerdict $share $Power.baseline $allowed) }
    if ($Power.result -isnot [string] -or $Power.result -cne 'PASS') {
        return Fail "the power step ended $(if ($Power.result -is [string] -and $Power.result) { $Power.result } else { 'with no result' }), not PASS"
    }
    return [pscustomobject]@{ Valid = $true; Reason = $null }
}

function Get-BundlePatchBuild {
    <#
    .SYNOPSIS
        The patch build identity a patched app reports for this bundle, or $null when the bundle
        carries no identity that checks out against its own contents.
    .DESCRIPTION
        The same string BundleIdentity.fromJar builds, out of Get-BundleIdentityFacts
        (release-receipt.ps1), which recomputes the payload hash rather than reading it.
    #>
    param([Parameter(Mandatory = $true)][string]$BundlePath)
    $facts = Get-BundleIdentityFacts -BundlePath $BundlePath
    if (-not $facts.Valid) { return $null }
    $source = if ($facts.SourceState -ceq 'unknown') { 'unknown' } else { "$($facts.SourceState):$($facts.SourceCommit); tree=$($facts.SourceTree)" }
    return "sha256=$($facts.PayloadSha256); source=$source; inputs=$($facts.InputSha256)"
}

function Test-WalkReceipt {
    <#
    .SYNOPSIS
        Whether the receipt at -Path is a full, passing walk of the build -PatchBuild names, on a
        release phone or an emulator, with a full, passing power step (Test-WalkPower). Answers
        @{ Valid; Reason; Receipt }.
    #>
    param([Parameter(Mandatory = $true)][string]$Path, [AllowEmptyString()][string]$PatchBuild)
    function Fail([string]$Reason) { return [pscustomobject]@{ Valid = $false; Reason = $Reason; Receipt = $null } }
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return Fail "there's no walk receipt at $Path" }
    try { $receipt = Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json }
    catch { return Fail "the walk receipt doesn't read as JSON: $($_.Exception.Message)" }
    if ($null -eq $receipt -or ($receipt.schema -isnot [int] -and $receipt.schema -isnot [long]) -or $receipt.schema -ne 1) {
        return Fail "the walk receipt isn't schema 1"
    }
    if ($receipt.result -isnot [string] -or $receipt.result -cne 'PASS') {
        return Fail "the walk ended $(if ($receipt.result -is [string] -and $receipt.result) { $receipt.result } else { 'with no result' }), not PASS"
    }
    if ($receipt.full -isnot [bool] -or -not $receipt.full) {
        return Fail 'the walk skipped part of the audit (-SkipWalk, -SkipPages or -KeepSettings), so it was not the whole app'
    }
    if (($receipt.crashes -isnot [int] -and $receipt.crashes -isnot [long]) -or $receipt.crashes -ne 0) {
        return Fail 'the walk recorded a Facebook crash'
    }
    if ($receipt.device -isnot [string] -or $receipt.serial -isnot [string] -or $receipt.emulator -isnot [bool]) {
        return Fail "the walk receipt doesn't say which device walked it"
    }
    $isEmulator = $receipt.serial.StartsWith('emulator-', [StringComparison]::Ordinal)
    if ($receipt.emulator -ne $isEmulator -or (-not $isEmulator -and $WalkReceiptPhones -cnotcontains $receipt.device)) {
        return Fail "$($receipt.device) isn't one of the release walk phones ($($WalkReceiptPhones -join ', ')) or an emulator"
    }
    if ([string]::IsNullOrEmpty($PatchBuild)) { return Fail 'the bundle carries no patch build identity to hold the walk to' }
    if ($receipt.patchBuild -isnot [string] -or $receipt.patchBuild -cne $PatchBuild) {
        return Fail "the walked app reported patch build '$($receipt.patchBuild)', and this bundle is '$PatchBuild'"
    }
    $power = Test-WalkPower $receipt.power
    if (-not $power.Valid) { return Fail $power.Reason }
    return [pscustomobject]@{ Valid = $true; Reason = $null; Receipt = $receipt }
}

function Test-VerifierReceipt {
    <#
    .SYNOPSIS
        Whether the receipt at -Path is a device verifier run of an APK the bundle -PatchBuild names
        patched, on a release phone or an emulator, in which the patched build's verifier said
        exactly what Meta's build says. Answers @{ Valid; Reason; Receipt }.
    .DESCRIPTION
        verify-injected-registers.ps1 -Serial -ReceiptPath writes it (New-VerifierReceipt in
        injected-register-device.ps1), with the identity read out of the verified APK's own dex.
        0.16.0 shipped a comment crash only this half of the check saw, because a release ran the
        static half alone. A refusal names the verifier's messages, and each names its method.
    #>
    param([Parameter(Mandatory = $true)][string]$Path, [AllowEmptyString()][string]$PatchBuild)
    function Fail([string]$Reason) { return [pscustomobject]@{ Valid = $false; Reason = $Reason; Receipt = $null } }
    function Test-Count($Value) { return ($Value -is [int] -or $Value -is [long]) -and $Value -ge 0 }
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return Fail "there's no verifier receipt at $Path" }
    try { $receipt = Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json }
    catch { return Fail "the verifier receipt doesn't read as JSON: $($_.Exception.Message)" }
    if ($null -eq $receipt -or ($receipt.schema -isnot [int] -and $receipt.schema -isnot [long]) -or $receipt.schema -ne 1) {
        return Fail "the verifier receipt isn't schema 1"
    }
    if ([string]::IsNullOrEmpty($PatchBuild)) { return Fail 'the bundle carries no patch build identity to hold the verifier run to' }
    if ($receipt.patchBuild -isnot [string] -or $receipt.patchBuild -cne $PatchBuild) {
        return Fail "the verified APK carries patch build '$($receipt.patchBuild)', and this bundle is '$PatchBuild'"
    }
    if ($receipt.device -isnot [string] -or $receipt.serial -isnot [string] -or $receipt.emulator -isnot [bool]) {
        return Fail "the verifier receipt doesn't say which device verified it"
    }
    $isEmulator = $receipt.serial.StartsWith('emulator-', [StringComparison]::Ordinal)
    if ($receipt.emulator -ne $isEmulator -or (-not $isEmulator -and $WalkReceiptPhones -cnotcontains $receipt.device)) {
        return Fail "$($receipt.device) isn't one of the release phones ($($WalkReceiptPhones -join ', ')) or an emulator"
    }
    # An empty list reads back as an empty array, and a missing one as nothing at all.
    if ($null -eq $receipt.deltas -or $receipt.deltas -isnot [array]) { return Fail "the verifier receipt doesn't list the verifier's differences" }
    $deltas = @($receipt.deltas)
    if ($deltas.Count -gt 0) {
        # Raised messages first: those name the method the patched build broke.
        $raisedFirst = @($deltas | Where-Object { $_.kind -cne 'missing' }) + @($deltas | Where-Object { $_.kind -ceq 'missing' })
        $named = @($raisedFirst | Select-Object -First 3 | ForEach-Object {
            "$(if ($_.kind -ceq 'missing') { 'lost' } else { 'raised' }) $($_.message) (clean $($_.clean), patched $($_.patched))" })
        $more = if ($deltas.Count -gt 3) { ", and $($deltas.Count - 3) more" } else { '' }
        return Fail "the device verifier's messages for the patched build differ from Meta's: $($named -join '; ')$more"
    }
    if ($receipt.static -isnot [string] -or $receipt.static -cne 'PASS') { return Fail 'the static half of the register check failed in that run' }
    if ($receipt.result -isnot [string] -or $receipt.result -cne 'PASS') {
        return Fail "the verifier run ended $(if ($receipt.result -is [string] -and $receipt.result) { $receipt.result } else { 'with no result' }), not PASS"
    }
    if (-not (Test-Count $receipt.cleanMessages) -or -not (Test-Count $receipt.patchedMessages) -or
            $receipt.cleanMessages -ne $receipt.patchedMessages) {
        return Fail "the verifier tallies don't match: clean $($receipt.cleanMessages), patched $($receipt.patchedMessages)"
    }
    return [pscustomobject]@{ Valid = $true; Reason = $null; Receipt = $receipt }
}
