<#
  Builds the Burgeria Hytale mod jar (with embedded WinForms GUI, Admin auto-elevation, and hidden consoles).

    .\build.ps1                  open the GUI (elevates to Administrator with hidden console)
    .\build.ps1 -NoGui           run headless build in current/elevated console
    .\build.ps1 -NoGui -Install  build and install into modsDir from build.properties

  Needs: JDK 25+ (javac/jar on PATH), Python 3 with Pillow (pip install pillow).
#>
param(
    [switch]$Install,
    [switch]$Force,
    [switch]$NoGui
)

$ErrorActionPreference = 'Stop'

function Get-ProjectRoot {
    if ($PSScriptRoot -and (Test-Path -LiteralPath (Join-Path $PSScriptRoot 'build.properties'))) {
        return $PSScriptRoot
    }
    try {
        $exePath = [System.Diagnostics.Process]::GetCurrentProcess().MainModule.FileName
        if ($exePath -and (Test-Path -LiteralPath $exePath)) {
            $dir = Split-Path -Parent $exePath
            if ($dir -and (Test-Path -LiteralPath (Join-Path $dir 'build.properties'))) {
                return $dir
            }
        }
    } catch {}
    try {
        $pwdPath = (Get-Location).Path
        if ($pwdPath) { return $pwdPath }
    } catch {}
    return 'I:\Projects\Hytale\Burgeria-Mod-Hytale'
}

$projectRoot = Get-ProjectRoot

# --- 0. auto-elevate to Windows Administrator (hidden console for .ps1 only) ------------
$scriptPath = if ($PSCommandPath) { $PSCommandPath } else { [Environment]::GetCommandLineArgs()[0] }
$principal  = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator) -and ($scriptPath -match '\.ps1$')) {
    $argList = @(
        '-NoProfile'
        '-ExecutionPolicy', 'Bypass'
        '-WindowStyle', 'Hidden'
        '-File', "`"$scriptPath`""
    )
    if ($Install) { $argList += '-Install' }
    if ($Force)   { $argList += '-Force' }
    if ($NoGui)   { $argList += '-NoGui' }

    Start-Process -FilePath 'powershell.exe' -Verb RunAs -WindowStyle Hidden -WorkingDirectory $projectRoot -ArgumentList $argList
    exit
}

Set-Location -LiteralPath $projectRoot

# --- shared helpers ---------------------------------------------------------------------
function Read-BuildProperties([string]$Root) {
    $props = @{}
    $propsPath = Join-Path $Root 'build.properties'
    if (-not (Test-Path -LiteralPath $propsPath)) { throw "build.properties not found at '$propsPath'" }
    Get-Content -LiteralPath $propsPath | Where-Object { $_ -match '^\s*[^#].*=' } | ForEach-Object {
        $k, $v = $_ -split '=', 2
        $props[$k.Trim()] = $v.Trim()
    }
    return $props
}

function Invoke-HiddenProcess(
    [string]$FileName,
    [string[]]$Arguments,
    [string]$WorkingDirectory,
    [scriptblock]$Log
) {
    $quotedArgs = ($Arguments | ForEach-Object {
        if ($_ -match '[\s"]') { '"' + ($_ -replace '"', '\"') + '"' } else { $_ }
    }) -join ' '

    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $FileName
    $psi.Arguments = $quotedArgs
    $psi.WorkingDirectory = $WorkingDirectory
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError  = $true
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.WindowStyle = [System.Diagnostics.ProcessWindowStyle]::Hidden

    $proc = New-Object System.Diagnostics.Process
    $proc.StartInfo = $psi
    [void]$proc.Start()

    while (-not $proc.StandardOutput.EndOfStream) {
        $line = $proc.StandardOutput.ReadLine()
        if ($null -ne $line) { & $Log $line }
    }
    $errText = $proc.StandardError.ReadToEnd()
    $proc.WaitForExit()

    if (-not [string]::IsNullOrWhiteSpace($errText)) {
        foreach ($errLine in ($errText -split "`r?`n")) {
            if ($errLine.Length -gt 0) { & $Log $errLine }
        }
    }

    $global:LASTEXITCODE = $proc.ExitCode
}

function Move-GeneratedAssets([string]$Root, [scriptblock]$Log = { param($m) Write-Host $m -ForegroundColor Cyan }) {
    $genRoot = Join-Path $Root 'build\generated'
    $resRoot = Join-Path $Root 'src\main\resources'
    $movedCount = 0

    if (-not (Test-Path -LiteralPath $genRoot)) {
        & $Log 'No build\generated folder found; nothing to move.'
        return 0
    }

    $genFiles = Get-ChildItem -LiteralPath $genRoot -Recurse -File -ErrorAction SilentlyContinue
    if ($genFiles) {
        & $Log '> moving generated assets to src/main/resources'
        $moves = @(
            @{ From = (Join-Path $genRoot 'Common');   To = (Join-Path $resRoot 'Common') }
            @{ From = (Join-Path $genRoot 'Server');   To = (Join-Path $resRoot 'Server') }
            @{ From = (Join-Path $genRoot 'burgeria'); To = (Join-Path $resRoot 'burgeria') }
        )
        foreach ($m in $moves) {
            if (-not (Test-Path -LiteralPath $m.From)) { continue }
            $srcBase = (Resolve-Path -LiteralPath $m.From).Path
            Get-ChildItem -LiteralPath $srcBase -Recurse -File | ForEach-Object {
                $rel = $_.FullName.Substring($srcBase.Length).TrimStart('\', '/')
                $dst = Join-Path $m.To $rel
                $dstDir = Split-Path -Path $dst -Parent
                if (-not (Test-Path -LiteralPath $dstDir)) {
                    New-Item -ItemType Directory -Path $dstDir -Force | Out-Null
                }
                Move-Item -LiteralPath $_.FullName -Destination $dst -Force
                $movedCount++
            }
        }
    }

    Remove-Item -LiteralPath $genRoot -Recurse -Force -ErrorAction SilentlyContinue
    & $Log "> cleaned build/generated ($movedCount files moved)"
    return $movedCount
}

function Invoke-ModBuild(
    [string]$Root,
    [bool]$DoInstall = $false,
    [bool]$DoForce = $false,
    [bool]$HideConsoles = $true,
    [scriptblock]$Log = { param($m) Write-Host $m }
) {
    Push-Location -LiteralPath $Root
    try {
        $props = Read-BuildProperties $Root
        $serverJar = $props['hytaleServerJar']
        if (-not $serverJar -or -not (Test-Path -LiteralPath $serverJar)) {
            throw "HytaleServer.jar not found at '$serverJar' - fix hytaleServerJar in build.properties"
        }
        $manifestPath = Join-Path $Root 'src\main\resources\manifest.json'
        $manifest = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json
        $gameVersion = $props['gameVersion']
        $jarName = "$($manifest.Name.ToLower())-$($manifest.Version)-$gameVersion.jar"

        # 1. assets
        & $Log '> generating assets from content/'
        if ($HideConsoles) {
            Invoke-HiddenProcess -FileName 'python' -Arguments @('tools/generate_assets.py') -WorkingDirectory $Root -Log $Log
        } else {
            & python tools/generate_assets.py 2>&1 | ForEach-Object { & $Log "$_" }
        }
        if ($LASTEXITCODE -ne 0) { throw 'asset generation failed' }

        [void](Move-GeneratedAssets -Root $Root -Log $Log)

        # 2. compile
        & $Log '> compiling'
        foreach ($d in @('build\classes', 'build\staging', 'build\libs')) {
            if (Test-Path -LiteralPath $d) { Remove-Item -LiteralPath $d -Recurse -Force -ErrorAction SilentlyContinue }
        }
        New-Item -ItemType Directory -Path (Join-Path $Root 'build') -Force | Out-Null

        # javac argfiles split on spaces, so quote each path (forward slashes avoid escape handling)
        $sources = Get-ChildItem -Path (Join-Path $Root 'src\main\java') -Recurse -Filter *.java | ForEach-Object {
            '"' + ($_.FullName -replace '\\', '/') + '"'
        }
        $sources | Set-Content -LiteralPath (Join-Path $Root 'build\sources.txt') -Encoding ascii

        $orbitechJar = $props['orbitechJar']
        if (-not $orbitechJar -or -not (Test-Path -LiteralPath $orbitechJar)) {
            throw "Orbitech jar not found at '$orbitechJar' - fix orbitechJar in build.properties"
        }

        $javacArgs = @('--release', '25', '-encoding', 'UTF-8', '-nowarn', '-cp', "$serverJar;$orbitechJar", '-d', 'build/classes', '@build/sources.txt')
        if ($HideConsoles) {
            Invoke-HiddenProcess -FileName 'javac' -Arguments $javacArgs -WorkingDirectory $Root -Log $Log
        } else {
            & javac @javacArgs 2>&1 | ForEach-Object { & $Log "$_" }
        }
        if ($LASTEXITCODE -ne 0) { throw 'compilation failed' }

        # 3. package
        & $Log '> packaging'
        New-Item -ItemType Directory -Path (Join-Path $Root 'build\staging'), (Join-Path $Root 'build\libs') -Force | Out-Null
        Copy-Item -Path (Join-Path $Root 'build\classes\*') -Destination (Join-Path $Root 'build\staging') -Recurse
        Copy-Item -Path (Join-Path $Root 'src\main\resources\*') -Destination (Join-Path $Root 'build\staging') -Recurse -Force

        $jarOut = Join-Path $Root "build\libs\$jarName"
        if (Test-Path -LiteralPath $jarOut) { Remove-Item -LiteralPath $jarOut -Force -ErrorAction SilentlyContinue }
        $jarArgs = @('--create', '--file', $jarOut, '-C', 'build/staging', '.')
        if ($HideConsoles) {
            Invoke-HiddenProcess -FileName 'jar' -Arguments $jarArgs -WorkingDirectory $Root -Log $Log
        } else {
            & jar @jarArgs 2>&1 | ForEach-Object { & $Log "$_" }
        }
        if ($LASTEXITCODE -ne 0) { throw 'jar failed' }
        & $Log "built build/libs/$jarName"

        if ($DoInstall) {
            $mods = $props['modsDir']
            # Never swap the jar under a running game: the server loads classes from it lazily, so a jar replaced mid-session
            # crashes the world with NoClassDefFoundError the next time it needs a class (happened 2026-12-17).
            $server = Get-CimInstance Win32_Process -Filter "Name = 'java.exe' OR Name = 'javaw.exe'" -ErrorAction SilentlyContinue |
                Where-Object { $_.CommandLine -match 'HytaleServer' }
            # The server's command line is often unreadable (empty CommandLine), so also look for an open world: a
            # running world keeps its newest Saves/<world>/logs/*.log.lck locked (missed this way on 2026-12-23).
            if (-not $server -and $mods) {
                $saves = Join-Path (Split-Path -Parent $mods) 'Saves'
                foreach ($lck in (Get-ChildItem -Path (Join-Path $saves '*\logs\*.lck') -ErrorAction SilentlyContinue)) {
                    try { $fs = [IO.File]::Open($lck.FullName, 'Open', 'ReadWrite', 'None'); $fs.Close() }
                    catch { $server = $lck; break }
                }
            }
            if ($server -and -not $DoForce) {
                & $Log "NOT installed: a Hytale world/server is running. Leave the world (back to the main menu) and run again."
                return 2
            }
            if ($mods -and (Test-Path -LiteralPath $mods)) {
                Get-ChildItem -LiteralPath $mods -Filter "$($manifest.Name)-*.jar" -ErrorAction SilentlyContinue |
                    Where-Object Name -ne $jarName | Remove-Item -Force
                Copy-Item -LiteralPath $jarOut -Destination $mods -Force
                & $Log "installed into $mods"
            }
        }

        return 0
    }
    finally {
        Pop-Location
    }
}

# --- CLI / headless mode ----------------------------------------------------------------
if ($NoGui) {
    $code = Invoke-ModBuild -Root $projectRoot -DoInstall ([bool]$Install) -DoForce ([bool]$Force) -HideConsoles $false
    exit $code
}

# --- WinForms GUI mode ------------------------------------------------------------------
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing

$form = New-Object System.Windows.Forms.Form
$form.Text = 'Burgeria Mod Builder (Admin)'
$form.Size = New-Object System.Drawing.Size(780, 540)
$form.StartPosition = 'CenterScreen'
$form.BackColor = [System.Drawing.Color]::FromArgb(30, 30, 34)
$form.ForeColor = [System.Drawing.Color]::White
$form.Font = New-Object System.Drawing.Font('Segoe UI', 9.5)

$title = New-Object System.Windows.Forms.Label
$title.Text = 'Burgeria Hytale Mod Builder'
$title.Font = New-Object System.Drawing.Font('Segoe UI', 14, [System.Drawing.FontStyle]::Bold)
$title.Location = New-Object System.Drawing.Point(16, 12)
$title.AutoSize = $true
$form.Controls.Add($title)

$pathLabel = New-Object System.Windows.Forms.Label
$pathLabel.Text = "Project: $projectRoot  |  Elevated: Administrator"
$pathLabel.ForeColor = [System.Drawing.Color]::FromArgb(140, 210, 160)
$pathLabel.Location = New-Object System.Drawing.Point(18, 42)
$pathLabel.AutoSize = $true
$form.Controls.Add($pathLabel)

$chkInstall = New-Object System.Windows.Forms.CheckBox
$chkInstall.Text = 'Install to modsDir (-Install)'
$chkInstall.Location = New-Object System.Drawing.Point(18, 72)
$chkInstall.AutoSize = $true
$chkInstall.Checked = $true
$form.Controls.Add($chkInstall)

$chkForce = New-Object System.Windows.Forms.CheckBox
$chkForce.Text = 'Force even if HytaleServer is running (-Force)'
$chkForce.Location = New-Object System.Drawing.Point(240, 72)
$chkForce.AutoSize = $true
$chkForce.Checked = $true
$form.Controls.Add($chkForce)

function New-UiButton([string]$text, [int]$x, [int]$y, [int]$w, [System.Drawing.Color]$color) {
    $b = New-Object System.Windows.Forms.Button
    $b.Text = $text
    $b.Location = New-Object System.Drawing.Point($x, $y)
    $b.Size = New-Object System.Drawing.Size($w, 34)
    $b.FlatStyle = 'Flat'
    $b.BackColor = $color
    $b.ForeColor = [System.Drawing.Color]::White
    $b.FlatAppearance.BorderSize = 0
    return $b
}

$btnBuild   = New-UiButton 'Build Mod'       18  106 140 ([System.Drawing.Color]::FromArgb(46, 134, 86))
$btnMove    = New-UiButton 'Move Generated'  168 106 140 ([System.Drawing.Color]::FromArgb(52, 108, 176))
$btnOpenRes = New-UiButton 'Open resources'  318 106 140 ([System.Drawing.Color]::FromArgb(75, 75, 85))
$btnOpenLib = New-UiButton 'Open build/libs' 468 106 140 ([System.Drawing.Color]::FromArgb(75, 75, 85))
$btnClear   = New-UiButton 'Clear Log'       618 106 126 ([System.Drawing.Color]::FromArgb(95, 65, 65))

$form.Controls.AddRange(@($btnBuild, $btnMove, $btnOpenRes, $btnOpenLib, $btnClear))

$statusLabel = New-Object System.Windows.Forms.Label
$statusLabel.Text = 'Status: Ready'
$statusLabel.Location = New-Object System.Drawing.Point(18, 150)
$statusLabel.AutoSize = $true
$statusLabel.ForeColor = [System.Drawing.Color]::FromArgb(140, 210, 160)
$form.Controls.Add($statusLabel)

$logBox = New-Object System.Windows.Forms.TextBox
$logBox.Multiline = $true
$logBox.ReadOnly = $true
$logBox.ScrollBars = 'Both'
$logBox.WordWrap = $false
$logBox.Location = New-Object System.Drawing.Point(18, 176)
$logBox.Size = New-Object System.Drawing.Size(726, 306)
$logBox.Anchor = 'Top, Bottom, Left, Right'
$logBox.BackColor = [System.Drawing.Color]::FromArgb(18, 18, 22)
$logBox.ForeColor = [System.Drawing.Color]::FromArgb(220, 225, 230)
$logBox.Font = New-Object System.Drawing.Font('Consolas', 9)
$form.Controls.Add($logBox)

$logWriter = {
    param([string]$text)
    if ($logBox.IsDisposed) { return }
    $logBox.AppendText("$text`r`n")
    $logBox.SelectionStart = $logBox.Text.Length
    $logBox.ScrollToCaret()
    [System.Windows.Forms.Application]::DoEvents()
}

$setBusy = {
    param([bool]$busy)
    $btnBuild.Enabled = -not $busy
    $btnMove.Enabled  = -not $busy
}

function Open-ProjectFolder([string]$RelativePath) {
    try {
        $root = Get-ProjectRoot
        if ([string]::IsNullOrWhiteSpace($root)) {
            [System.Windows.Forms.MessageBox]::Show('Could not determine project root.', 'Error') | Out-Null
            return
        }
        $target = [System.IO.Path]::GetFullPath((Join-Path $root $RelativePath))
        if (-not (Test-Path -LiteralPath $target)) {
            New-Item -ItemType Directory -Path $target -Force | Out-Null
        }
        Start-Process -FilePath 'explorer.exe' -ArgumentList "`"$target`""
    } catch {
        & $logWriter "ERROR opening folder '$RelativePath': $($_.Exception.Message)"
        [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, 'Open Folder Error') | Out-Null
    }
}

$btnBuild.Add_Click({
    & $setBusy $true
    $statusLabel.Text = 'Status: Building...'
    $statusLabel.ForeColor = [System.Drawing.Color]::FromArgb(245, 200, 90)
    & $logWriter '=== Starting build ==='

    try {
        $root = Get-ProjectRoot
        $code = Invoke-ModBuild -Root $root -DoInstall $chkInstall.Checked -DoForce $chkForce.Checked -HideConsoles $true -Log $logWriter
        if ($code -eq 0) {
            $statusLabel.Text = 'Status: Build finished successfully'
            $statusLabel.ForeColor = [System.Drawing.Color]::FromArgb(140, 210, 160)
        } elseif ($code -eq 2) {
            $statusLabel.Text = 'Status: Built, NOT installed (server running)'
            $statusLabel.ForeColor = [System.Drawing.Color]::FromArgb(245, 200, 90)
        } else {
            $statusLabel.Text = "Status: Exited with code $code"
            $statusLabel.ForeColor = [System.Drawing.Color]::FromArgb(240, 110, 110)
        }
        & $logWriter "=== Exit code: $code ==="
    }
    catch {
        & $logWriter "ERROR: $($_.Exception.Message)"
        $statusLabel.Text = 'Status: Error'
        $statusLabel.ForeColor = [System.Drawing.Color]::FromArgb(240, 110, 110)
    }
    finally {
        & $setBusy $false
    }
})

$btnMove.Add_Click({
    & $setBusy $true
    try {
        $root = Get-ProjectRoot
        $count = Move-GeneratedAssets -Root $root -Log $logWriter
        $statusLabel.Text = "Status: Moved $count files & cleaned build/generated"
        $statusLabel.ForeColor = [System.Drawing.Color]::FromArgb(140, 210, 160)
    }
    catch {
        & $logWriter "ERROR: $($_.Exception.Message)"
        $statusLabel.Text = 'Status: Move failed'
        $statusLabel.ForeColor = [System.Drawing.Color]::FromArgb(240, 110, 110)
    }
    finally {
        & $setBusy $false
    }
})

$btnOpenRes.Add_Click({ Open-ProjectFolder 'src\main\resources' })
$btnOpenLib.Add_Click({ Open-ProjectFolder 'build\libs' })
$btnClear.Add_Click({ $logBox.Clear() })

[void]$form.ShowDialog()