# One way in to the project's common work: `.\run` lists the commands. Each runs the tool that does the
# job, so nothing here has to be used. ASCII only: Windows PowerShell 5.1 reads a file without a byte
# order mark as ANSI.
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$package = 'se.cuplex.bowerbird'
$site = if ($env:BOWERBIRD_WEBSITE) { $env:BOWERBIRD_WEBSITE } else { "$(Split-Path $root)\Bowerbird-website" }
$address = 'https://bowerbird.cuplex.org'
$apk = "$root\app\build\outputs\apk\release\app-release.apk"

$changelog = "$root\CHANGELOG.md"

$command = if ($args.Count) { "$($args[0])".ToLowerInvariant() } else { 'help' }
$rest = @($args | Select-Object -Skip 1 | ForEach-Object { "$_" })
# An option works with or without dashes: yes, -yes and --yes are the same.
$known = '^-*(yes|r8|release|live|prod|edit)$'
$options = @($rest | Where-Object { $_ -match $known } |
    ForEach-Object { ($_ -replace '^-+', '').ToLowerInvariant() })
# Everything else is text, such as a version number.
$texts = @($rest | Where-Object { $_ -notmatch $known })

function Show-Help {
    $v = Read-Version
    Write-Host ''
    Write-Host "Bowerbird $($v.name) ($($v.code))" -ForegroundColor Yellow -NoNewline
    Write-Host '   .\run <command>'
    $groups = [ordered]@{
        'Start here'        = @(
            @('doctor', 'Check that the tools and keys this needs are there'),
            @('test', 'Run the tests'),
            @('test --live', 'Run those that ask YouTube and Rumble. Not too often: they block busy addresses'))
        'On the phone'      = @(
            @('install', 'Build the test version, and install it beside the real one'),
            @('install --r8', 'The same, shrunk like a release'),
            @('install --release', 'Build and install the real one'),
            @('log', "Follow the app's log on the phone"))
        'A new version'     = @(
            @('version', 'Show the version, and what the website offers'),
            @('version 0.3.0', 'Set the next version. The version code goes up by one'),
            @('notes', 'Review the release note, as the app will show it'),
            @('notes --edit', 'Write it, in CHANGELOG.md'),
            @('build', 'Build the signed release'),
            @('publish', 'Test, build, put it on the website and check the download'))
        'Website'           = @(
            @('site', 'Deploy the website to a preview address, without a download'),
            @('site --prod', 'Publish the website with the app it already has'))
    }
    foreach ($group in $groups.Keys) {
        Write-Host ''
        Write-Host $group -ForegroundColor Cyan
        foreach ($line in $groups[$group]) { Write-Host ('  {0,-24} {1}' -f $line[0], $line[1]) }
    }
    Write-Host ''
    Write-Host 'Commands that publish ask first; --yes answers for you.'
    Write-Host ''
}

# --- Helpers -------------------------------------------------------------------------------------

function Stop-Run([string]$message) {
    Write-Host $message -ForegroundColor Red
    exit 1
}

function Assert-Ok([string]$what) {
    if ($LASTEXITCODE -ne 0) { Stop-Run "$what failed (exit code $LASTEXITCODE)." }
}

function Assert-Arguments([string[]]$known, [int]$texts = 0) {
    foreach ($o in $options) {
        if ($known -notcontains $o) { Stop-Run "Unknown option for ${command}: $o. Type .\run for the commands." }
    }
    if ($script:texts.Count -gt $texts) {
        Stop-Run "Can't use this with ${command}: $($script:texts[$texts]). Text with spaces needs quotes."
    }
}

function Confirm-Run([string]$question) {
    if ($options -contains 'yes') { return }
    if ((Read-Host "$question Type yes to go on") -ne 'yes') { Stop-Run 'Nothing published.' }
}

function Read-Properties([string]$path) {
    $p = @{}
    if (Test-Path $path) {
        foreach ($line in Get-Content $path) {
            if ($line -match '^\s*(\w+)\s*=\s*(.*?)\s*$') { $p[$Matches[1]] = $Matches[2] }
        }
    }
    $p
}

function Read-Version {
    $p = Read-Properties "$root\version.properties"
    @{ name = $p.versionName; code = [int]$p.versionCode }
}

# The lines in CHANGELOG.md between the heading of this version and the next one. Null without a heading.
function Read-Section([string]$name) {
    if (-not (Test-Path $changelog)) { return $null }
    $pattern = '(?ms)^## ' + [regex]::Escape($name) + '[ \t]*$(.*?)(?=^## |\z)'
    $found = [regex]::Match([IO.File]::ReadAllText($changelog).Replace("`r", ''), $pattern)
    if ($found.Success) { $found.Groups[1].Value.Trim() } else { $null }
}

# The app shows plain text, so a list gets real bullets, and lines that were only broken to keep the file
# readable become one again.
function Read-Notes([string]$name) {
    $lines = New-Object Collections.Generic.List[string]
    $joins = $false
    foreach ($line in "$(Read-Section $name)" -split "`n") {
        $text = $line.Trim()
        if ($text -match '^[-*] +(.*)$') {
            $lines.Add([char]0x2022 + ' ' + $Matches[1])
        } elseif ($joins -and $text) {
            $lines[$lines.Count - 1] += " $text"
        } else {
            $lines.Add($text)
        }
        $joins = [bool]$text
    }
    ($lines -join "`n").Trim()
}

function Assert-Notes([string]$name) {
    $notes = Read-Notes $name
    if (-not $notes) { Stop-Run "CHANGELOG.md does not say what is new in $name. Write it with .\run notes --edit" }
    $notes
}

function Show-Notes([string]$name, [string]$notes) {
    Write-Host "What is new in $name" -ForegroundColor Cyan
    # Not every console can show the bullets.
    foreach ($line in $notes -split "`n") { Write-Host "  $($line.Replace([char]0x2022, [char]'-'))" }
    Write-Host ''
}

# Adds an empty section above those of the earlier versions.
function Add-Section([string]$name) {
    if ($null -ne (Read-Section $name)) { return }
    $text = if (Test-Path $changelog) { [IO.File]::ReadAllText($changelog) } else { "# What is new`n" }
    $end = if ($text.Contains("`r`n")) { "`r`n" } else { "`n" }
    $first = [regex]::Match($text, '(?m)^## ')
    $text = if ($first.Success) {
        $text.Insert($first.Index, "## $name$end$end")
    } else {
        $text.TrimEnd() + "$end$end## $name$end"
    }
    [IO.File]::WriteAllText($changelog, $text)
}

function Read-Site {
    # The time keeps an old answer from being used.
    Invoke-RestMethod "$address/release.json?$([DateTimeOffset]::Now.ToUnixTimeSeconds())" -TimeoutSec 20
}

function Get-Hash([string]$path) { (Get-FileHash $path -Algorithm SHA256).Hash.ToLowerInvariant() }

function Find-Jdk {
    $studio = 'C:\Program Files\Android\Android Studio\jbr'
    if (Test-Path "$studio\bin\java.exe") { return $studio }
    if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { return $env:JAVA_HOME }
    $null
}

function Find-Adb {
    $onPath = Get-Command adb.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($onPath) { return $onPath.Source }
    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
    if (Test-Path "$sdk\platform-tools\adb.exe") { return "$sdk\platform-tools\adb.exe" }
    $null
}

function Invoke-Gradle([string[]]$arguments) {
    $jdk = Find-Jdk
    if (-not $jdk) { Stop-Run 'No JDK found: install Android Studio or set JAVA_HOME.' }
    $before = $env:JAVA_HOME
    try {
        $env:JAVA_HOME = $jdk
        & "$root\gradlew.bat" -p $root @arguments
    } finally {
        $env:JAVA_HOME = $before
    }
    Assert-Ok 'The build'
}

function Assert-Keys {
    if (-not (Read-Properties "$root\keystore.properties").storeFile) {
        Stop-Run 'keystore.properties is not filled in, so the release would not be signed.'
    }
    if (-not (Read-Properties "$root\update-key.properties").updateKey) {
        Stop-Run 'update-key.properties is not filled in, so the app could never update itself.'
    }
}

function Build-Release {
    Assert-Keys
    Invoke-Gradle @(':app:assembleRelease')
    if (-not (Test-Path $apk)) { Stop-Run "The build ended without $apk" }
    Write-Host ('{0}  ({1:N1} MB)' -f $apk, ((Get-Item $apk).Length / 1MB)) -ForegroundColor Green
}

# --- Commands ------------------------------------------------------------------------------------

function Invoke-Doctor {
    Assert-Arguments @()
    $script:missing = 0
    function Show-Check([string]$name, $found, [string]$fix) {
        if ($found) { Write-Host ('  {0,-24} ok' -f $name); return }
        $script:missing++
        Write-Host ('  {0,-24} missing: {1}' -f $name, $fix) -ForegroundColor Yellow
    }
    $has = { param($name) [bool](Get-Command $name -ErrorAction SilentlyContinue) }

    Write-Host 'App' -ForegroundColor Cyan
    Show-Check 'JDK' (Find-Jdk) 'install Android Studio'
    Show-Check 'adb' (Find-Adb) 'install the platform tools in Android Studio'
    Show-Check 'Extractor' (Test-Path "$root\third_party\PipePipeExtractor\build.gradle") 'git submodule update --init'
    Show-Check 'Signing key' (Read-Properties "$root\keystore.properties").storeFile 'fill in keystore.properties'
    Show-Check 'Google client' (Read-Properties "$root\google-client.properties").clientId 'fill in google-client.properties'
    Show-Check 'Update key' (Read-Properties "$root\update-key.properties").updateKey 'fill in update-key.properties'

    Write-Host 'Website' -ForegroundColor Cyan
    Show-Check 'Folder' (Test-Path "$site\deploy.mjs") "not at $site; set BOWERBIRD_WEBSITE"
    Show-Check 'Node.js' (& $has 'node') 'install Node.js 24 or later'
    Show-Check 'Vercel CLI' (& $has 'vercel') 'npm install -g vercel, then vercel login'

    Write-Host ''
    if ($script:missing) { Stop-Run "$($script:missing) missing. The rest works without them." }
    Write-Host 'Everything is here.' -ForegroundColor Green
}

function Invoke-Test {
    Assert-Arguments @('live')
    if ($options -contains 'live') {
        Invoke-Gradle @(':source:youtube:testDebugUnitTest', ':source:rumble:testDebugUnitTest', '-Plive', '--rerun')
    } else {
        Invoke-Gradle @(':core:recommend:test', 'testDebugUnitTest')
    }
}

function Invoke-Install {
    Assert-Arguments @('r8', 'release')
    $release = $options -contains 'release'
    if ($release -and $options -contains 'r8') { Stop-Run 'A release is always shrunk, so leave out --r8.' }
    $adb = Find-Adb
    if (-not $adb) { Stop-Run 'adb is missing: install the platform tools in Android Studio.' }
    $phones = @(& $adb devices | Where-Object { $_ -match '\tdevice$' } | ForEach-Object { ($_ -split '\t')[0] })
    if ($phones.Count -ne 1) { Stop-Run "Connect one phone with USB debugging on ($($phones.Count) found)." }
    if ($release) {
        Build-Release
        $file = $apk
        $id = $package
    } else {
        $tasks = @(':app:assembleDebug')
        if ($options -contains 'r8') { $tasks += '-Pr8' }
        Invoke-Gradle $tasks
        $file = "$root\app\build\outputs\apk\debug\app-debug.apk"
        $id = "$package.debug"
    }
    & $adb -s $phones[0] install -r $file
    Assert-Ok 'Installing'
    & $adb -s $phones[0] shell am start -n "$id/$package.MainActivity" | Out-Null
    Assert-Ok 'Starting the app'
    Write-Host "Running on the phone as $id." -ForegroundColor Green
}

function Invoke-Log {
    Assert-Arguments @()
    $adb = Find-Adb
    if (-not $adb) { Stop-Run 'adb is missing: install the platform tools in Android Studio.' }
    & $adb logcat -s Bowerbird BowerbirdPlayer BowerbirdUpdates AndroidRuntime:E
}

function Invoke-Version {
    Assert-Arguments @() 1
    $v = Read-Version
    if ($texts.Count) {
        $name = $texts[0]
        if ($name -notmatch '^\d+\.\d+\.\d+$') { Stop-Run "A version looks like 0.3.0, not like $name." }
        if ([version]$name -le [version]$v.name) { Stop-Run "$name does not come after $($v.name)." }
        $path = "$root\version.properties"
        $text = [IO.File]::ReadAllText($path)
        $text = $text -replace '(?m)^versionCode=.*?(\r?)$', "versionCode=$($v.code + 1)`$1"
        $text = $text -replace '(?m)^versionName=.*?(\r?)$', "versionName=$name`$1"
        [IO.File]::WriteAllText($path, $text)
        $v = Read-Version
        Add-Section $v.name
        Write-Host 'Say what is new with .\run notes --edit'
    }
    Write-Host "This folder: $($v.name) ($($v.code))"
    try { $live = Read-Site } catch { Stop-Run "The website does not answer: $($_.Exception.Message)" }
    Write-Host "The website: $($live.versionName) ($($live.versionCode))"
}

function Invoke-Notes {
    Assert-Arguments @('edit') 1
    $name = if ($texts.Count) { $texts[0] } else { (Read-Version).name }
    if ($options -notcontains 'edit') {
        Show-Notes $name (Assert-Notes $name)
        return
    }
    # A mistyped number would add a section that nothing ever uses.
    if ($name -ne (Read-Version).name -and $null -eq (Read-Section $name)) {
        Stop-Run "CHANGELOG.md has no version $name."
    }
    Add-Section $name
    $line = (Select-String -Path $changelog -Pattern "^## $([regex]::Escape($name))\s*$")[0].LineNumber
    if (Get-Command code -ErrorAction SilentlyContinue) {
        code --goto "${changelog}:$($line + 2)"
    } else {
        Start-Process notepad.exe "`"$changelog`""
    }
    Write-Host "Write it under ## $name and save. Then .\run notes shows how it will look."
}

function Invoke-Build {
    Assert-Arguments @()
    Build-Release
}

function Invoke-Publish {
    if ($texts.Count) { Stop-Run 'The release note comes from CHANGELOG.md now. Write it with .\run notes --edit' }
    Assert-Arguments @('yes')
    if (-not (Test-Path "$site\deploy.mjs")) { Stop-Run "The website is not at $site. Set BOWERBIRD_WEBSITE to its folder." }
    Assert-Keys
    $v = Read-Version
    try { $live = Read-Site } catch { Stop-Run "The website does not answer: $($_.Exception.Message)" }
    if ($v.code -le $live.versionCode) {
        Stop-Run "The website already has $($live.versionName) ($($live.versionCode)). Set a new version first, such as .\run version 0.3.0"
    }
    $notes = Assert-Notes $v.name
    # The license asks for the source of exactly this version, so it has to be on GitHub.
    if (git -C $root status --porcelain) { Stop-Run 'There are changes that are not committed. Commit and push them first.' }
    git -C $root fetch --quiet
    Assert-Ok 'Asking GitHub for the latest state'
    if (git -C $root log '@{upstream}..HEAD' --oneline) { Stop-Run 'There are commits that are not pushed. Push them first.' }
    Assert-Ok 'Comparing with GitHub'

    Show-Notes $v.name $notes
    Confirm-Run "This tests, builds and publishes Bowerbird $($v.name) ($($v.code)) at $address. The website has $($live.versionName)."
    Invoke-Gradle @(':core:recommend:test', 'testDebugUnitTest')
    Push-Location $site
    try { node --test } finally { Pop-Location }
    Assert-Ok "The website's test run"
    Build-Release
    & "$site\release.ps1" -App $root -Notes $notes
    node "$site\deploy.mjs" --prod
    Assert-Ok 'The deployment'
    Test-Site
    Write-Host "Bowerbird $($v.name) is published. Commit the changed files in $site too." -ForegroundColor Green
}

# Downloads the app the way an installed copy does.
function Test-Site {
    Write-Host 'Checking the download...'
    $live = Read-Site
    $expected = Get-Hash "$site\private\bowerbird.apk"
    if ($live.sha256 -ne $expected) { Stop-Run "The website still announces another file: $($live.versionName)." }
    $file = [IO.Path]::GetTempFileName()
    $before = $ProgressPreference
    try {
        # Windows PowerShell downloads many times slower while it draws its progress bar.
        $ProgressPreference = 'SilentlyContinue'
        $key = (Read-Properties "$root\update-key.properties").updateKey
        Invoke-WebRequest "$address/download/bowerbird.apk" -Headers @{ Authorization = "Bearer $key" } -OutFile $file -UseBasicParsing -TimeoutSec 600
        if ((Get-Hash $file) -ne $expected) { Stop-Run 'The website hands out another file than the one that was built.' }
    } catch {
        Stop-Run "The download does not work: $($_.Exception.Message)"
    } finally {
        $ProgressPreference = $before
        Remove-Item $file -ErrorAction SilentlyContinue
    }
    Write-Host 'The download works, and is the same file.' -ForegroundColor Green
}

function Invoke-Site {
    Assert-Arguments @('prod', 'yes')
    if (-not (Test-Path "$site\deploy.mjs")) { Stop-Run "The website is not at $site. Set BOWERBIRD_WEBSITE to its folder." }
    if ($options -contains 'prod') {
        $release = Get-Content "$site\public\release.json" -Raw | ConvertFrom-Json
        Confirm-Run "This publishes $address with Bowerbird $($release.versionName)."
        node "$site\deploy.mjs" --prod
        Assert-Ok 'The deployment'
        Test-Site
    } else {
        node "$site\deploy.mjs"
        Assert-Ok 'The deployment'
    }
}

switch ($command) {
    { $_ -in 'help', '-h', '-help', '--help', '/?' } { Show-Help }
    'doctor' { Invoke-Doctor }
    'test' { Invoke-Test }
    'install' { Invoke-Install }
    'log' { Invoke-Log }
    'version' { Invoke-Version }
    'notes' { Invoke-Notes }
    'build' { Invoke-Build }
    'publish' { Invoke-Publish }
    'site' { Invoke-Site }
    default { Stop-Run "Unknown command: $command. Type .\run for the list." }
}
exit 0
