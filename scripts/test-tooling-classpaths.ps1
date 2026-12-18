<# Check the test platform graphs carry no transport, and exercise lint's HttpClient and Jetifier's JDOM API without a device. #>
[CmdletBinding()]
param([string]$Root, [string]$Report, [string]$Java)
$ErrorActionPreference = 'Stop'
if (-not $Root) { $Root = Split-Path -Parent $PSScriptRoot }
. (Join-Path $PSScriptRoot 'common.ps1')
. (Join-Path $PSScriptRoot 'release-receipt.ps1')
. (Join-Path $PSScriptRoot 'Resolve-Java.ps1')
if (-not $Report) { $Report = [IO.Path]::ChangeExtension((Get-ReleaseBundlePath -Root $Root), '.tooling.json') }
$tooling = Read-ReleaseTooling $Report
$Java = Resolve-Java -Explicit $Java
$javac = Join-Path (Split-Path -Parent $Java) $(if ($Java.EndsWith('.exe')) { 'javac.exe' } else { 'javac' })
if (-not (Test-Path -LiteralPath $javac -PathType Leaf)) { throw 'Tooling compatibility checks need a JDK with javac.' }
$cacheRoot = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $HOME '.gradle' }
$cacheRoot = [IO.Path]::GetFullPath((Join-Path $cacheRoot 'caches/modules-2/files-2.1'))
$separator = [IO.Path]::PathSeparator

function Get-ToolingClasspath([string]$Scope, [string[]]$Groups) {
    $jars = New-Object System.Collections.Generic.List[string]
    foreach ($component in @($tooling.Components | Where-Object { $_.scopes -ccontains $Scope -and (-not $Groups -or $Groups -ccontains $_.group) })) {
        $folder = [IO.Path]::GetFullPath((Join-Path $cacheRoot "$($component.group)/$($component.name)/$($component.version)"))
        if (-not $folder.StartsWith($cacheRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
            throw 'A tooling coordinate escapes the Gradle artifact cache.'
        }
        foreach ($artifact in @($component.artifacts | Where-Object { $_.name -like '*.jar' })) {
            $found = @(Get-ChildItem -LiteralPath $folder -Recurse -File | Where-Object {
                $_.Name -ceq $artifact.name -and (Get-Sha256Hex $_.FullName) -ieq $artifact.sha256
            })
            if ($found.Count -eq 0) { throw "No cached artifact matches $($component.coordinate) / $($artifact.name) and its report hash." }
            $jars.Add($found[0].FullName)
        }
    }
    if ($jars.Count -eq 0) { throw "No verified JAR artifact in $Scope." }
    return (@($jars | Sort-Object -Unique) -join $separator)
}

function Invoke-ToolingJava([string]$Executable, [string[]]$Arguments) {
    $info = New-Object Diagnostics.ProcessStartInfo
    $info.FileName = $Executable
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    if ($info.PSObject.Properties['ArgumentList']) {
        foreach ($argument in $Arguments) { $info.ArgumentList.Add($argument) }
    } else {
        $info.Arguments = (@($Arguments | ForEach-Object {
            '"' + ($_ -replace '(\\*)"', '$1$1\"' -replace '(\\+)$', '$1$1') + '"'
        }) -join ' ')
    }
    $process = New-Object Diagnostics.Process
    $process.StartInfo = $info
    try {
        if (-not $process.Start()) { throw 'Could not start the tooling compatibility process.' }
        $stdout = $process.StandardOutput.ReadToEndAsync()
        $stderr = $process.StandardError.ReadToEndAsync()
        if (-not $process.WaitForExit(30000)) {
            if ($process.GetType().GetMethod('Kill', [type[]]@([bool]))) { $process.Kill($true) }
            else { & (Join-Path $env:WINDIR 'System32/taskkill.exe') /PID $process.Id /T /F | Out-Null }
            [void]$process.WaitForExit(5000)
            throw 'Tooling compatibility exceeded its 30-second deadline.'
        }
        $out = $stdout.GetAwaiter().GetResult()
        $err = $stderr.GetAwaiter().GetResult()
        if ($process.ExitCode -ne 0) { throw "Tooling compatibility exited $($process.ExitCode): $out $err" }
        Write-Host $out.Trim()
    } finally { $process.Dispose() }
}

# The Android modules are the projects the report has a debug compile classpath for: the Facebook
# and Facebook Lite extensions, the shared library and its parent, and Hush Unpacker. Counted from
# the report, so a module added or dropped doesn't stop this check until someone edits a number.
function Get-ToolingProject([string]$Id) { ($Id -split '/configuration/', 2)[0] }
$androidProjects = @($tooling.Scopes | Where-Object { $_.id.EndsWith('/configuration/debugCompileClasspath') } |
    ForEach-Object { Get-ToolingProject $_.id } | Sort-Object -Unique)
if (-not $androidProjects.Count) { throw 'The tooling report names no Android module.' }
function Assert-OnePerAndroidModule([object[]]$Scopes, [string]$What) {
    $projects = @($Scopes | ForEach-Object { Get-ToolingProject $_.id } | Sort-Object)
    if (($projects -join ',') -cne ($androidProjects -join ',') -or @($Scopes | Where-Object { $_.status -cne 'resolved' }).Count) {
        throw "The compatibility check requires one resolved $What for each Android module ($($androidProjects -join ', ')); the report has $(if ($projects.Count) { $projects -join ', ' } else { 'none' })."
    }
}

# AGP 9.5's test platform resolves one work-action graph per Android module. It carries no network
# transport; one that comes back (gRPC, Netty, HttpClient) needs its own compatibility check first.
$utp = @($tooling.Scopes | Where-Object { $_.id.EndsWith('/configuration/unified-test-platform-gradle-work-action') })
Assert-OnePerAndroidModule $utp 'unified test platform work-action graph'
foreach ($scope in $utp) {
    $transport = @($tooling.Components | Where-Object {
        $_.group -cin @('io.grpc', 'io.netty', 'org.apache.httpcomponents') -and $_.scopes -ccontains $scope.id
    })
    if ($transport.Count) {
        throw "$($scope.id) carries $(@($transport | ForEach-Object { $_.coordinate }) -join ', '), which needs a fresh compatibility review."
    }
}
Write-Host "[tooling] $($utp.Count) unified test platform work-action graphs carry no network transport"
$tempRoot = [IO.Path]::GetTempPath()
$work = Join-Path $tempRoot ('hushfacebook-tooling-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work -Force | Out-Null
try {
    $jdom = @($tooling.Components | Where-Object { $_.group -ceq 'org.jdom' -and $_.name -ceq 'jdom2' })
    if ($jdom.Count -ne 1 -or ($jdom[0].scopes -join ',') -cne 'settings/buildscript/classpath') {
        throw 'JDOM has an unexpected version pairing or carrier.'
    }
    Write-Host "[tooling] JDOM $($jdom[0].version) in settings/buildscript/classpath"
    Invoke-ToolingJava $javac @('--release', '8', '-d', $work, (Join-Path $PSScriptRoot 'ToolingClasspathSmoke.java'))
    Invoke-ToolingJava $Java @('-cp', ($work + $separator + (Get-ToolingClasspath 'settings/buildscript/classpath')), 'ToolingClasspathSmoke')
    # Lint's tool graph asks for HttpClient 4.5.6; the root build rewrites it and HttpMime to the fixed release.
    $lint = @($tooling.Scopes | Where-Object { $_.id.EndsWith('/configuration/androidLintTool') })
    Assert-OnePerAndroidModule $lint 'lint tool graph'
    $httpGroups = @('org.apache.httpcomponents', 'commons-logging', 'commons-codec')
    $httpClasspath = $null
    foreach ($scope in $lint) {
        $client = @($tooling.Components | Where-Object { $_.group -ceq 'org.apache.httpcomponents' -and $_.name -ceq 'httpclient' -and $_.scopes -ccontains $scope.id })
        $mime = @($tooling.Components | Where-Object { $_.group -ceq 'org.apache.httpcomponents' -and $_.name -ceq 'httpmime' -and $_.scopes -ccontains $scope.id })
        if ($client.Count -ne 1 -or $mime.Count -ne 1 -or $client[0].version -cne $mime[0].version -or
            [version]$client[0].version -lt [version]'4.5.13' -or [version]$client[0].version -ge [version]'5.0.0') {
            throw 'Lint tooling needs aligned, fixed HttpClient/HttpMime 4.x modules.'
        }
        $classpath = Get-ToolingClasspath $scope.id $httpGroups
        if ($httpClasspath -and $httpClasspath -cne $classpath) { throw 'Lint tool graphs have different verified HTTP artifacts.' }
        $httpClasspath = $classpath
    }
    Write-Host "[tooling] HttpClient/HttpMime $($client[0].version) in lint tooling"
    Invoke-ToolingJava $javac @('--release', '8', '-cp', $httpClasspath, '-d', $work, (Join-Path $PSScriptRoot 'ToolingHttpSmoke.java'))
    Invoke-ToolingJava $Java @('-cp', ($work + $separator + $httpClasspath), 'ToolingHttpSmoke')
} finally { Remove-GeneratedPath -Path $work -Root $tempRoot }
