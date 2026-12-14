<#
.SYNOPSIS
    Installs the PocketCode bridge for the current user and puts `pocketcode` on the PATH.

.DESCRIPTION
    Copies the self-contained bridge (Java is bundled, no admin rights needed) to
    %LOCALAPPDATA%\Programs\PocketCode and adds that folder to the user PATH, the way the
    Deno, Bun and uv installers do. Builds it with Gradle first if it isn't built yet.
    Run it again to update. Your pairing keys in ~\.pocketcode are never touched.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts\install.ps1

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts\install.ps1 -Uninstall
#>
[CmdletBinding()]
param(
    # Where the bridge goes. The default is the standard per-user programs folder.
    [string]$InstallDir = (Join-Path $env:LOCALAPPDATA 'Programs\PocketCode'),
    # Install only; leave PATH alone.
    [switch]$NoModifyPath,
    # Remove the bridge and its PATH entry.
    [switch]$Uninstall
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$image = Join-Path $repo 'bridge\build\jpackage\PocketCode'

# PATH is read raw (unexpanded) and written back as REG_EXPAND_SZ, so entries like %USERPROFILE%\bin survive.
function Get-UserPath {
    (Get-Item 'HKCU:\Environment').GetValue('Path', '', 'DoNotExpandEnvironmentNames')
}

function Set-UserPath([string]$Value) {
    Set-ItemProperty 'HKCU:\Environment' -Name Path -Value $Value -Type ExpandString
    # Tell Explorer and terminals opened from now on that the environment changed (what setx does).
    if (-not ('PocketCode.Env' -as [type])) {
        Add-Type -Namespace PocketCode -Name Env -MemberDefinition @'
[DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
public static extern IntPtr SendMessageTimeout(IntPtr hWnd, uint msg, UIntPtr wParam, string lParam, uint flags, uint timeout, out UIntPtr result);
'@
    }
    $result = [UIntPtr]::Zero
    [void][PocketCode.Env]::SendMessageTimeout([IntPtr]0xffff, 0x1A, [UIntPtr]::Zero, 'Environment', 2, 5000, [ref]$result)
}

# Start menu and desktop shortcuts to the window, like any installed app.
$shortcuts = @(
    (Join-Path ([Environment]::GetFolderPath('Programs')) 'PocketCode.lnk'),
    (Join-Path ([Environment]::GetFolderPath('Desktop')) 'PocketCode.lnk')
)

function Test-SameDir([string]$A, [string]$B) {
    [Environment]::ExpandEnvironmentVariables($A).TrimEnd('\') -ieq [Environment]::ExpandEnvironmentVariables($B).TrimEnd('\')
}

function Remove-PathEntry([string]$PathValue, [string]$Dir) {
    (($PathValue -split ';') | Where-Object { $_ -and -not (Test-SameDir $_ $Dir) }) -join ';'
}

if ($Uninstall) {
    $path = Get-UserPath
    $cleaned = Remove-PathEntry $path $InstallDir
    if ($cleaned -ne $path) { Set-UserPath $cleaned; Write-Host "  Removed $InstallDir from your PATH" }
    if (Test-Path $InstallDir) { Remove-Item $InstallDir -Recurse -Force; Write-Host "  Deleted $InstallDir" }
    $shortcuts | Where-Object { Test-Path $_ } | ForEach-Object { Remove-Item $_; Write-Host "  Removed $_" }
    Write-Host "  PocketCode is uninstalled. Pairing keys stay in $HOME\.pocketcode; delete that folder to forget all phones."
    return
}

# Always build, so running this again installs the latest code (Gradle skips the work when nothing changed).
Write-Host '  Building the bridge (the first build takes a few minutes)...'
& (Join-Path $repo 'gradlew.bat') -p $repo ':bridge:jpackage' --quiet
if ($LASTEXITCODE -ne 0) { throw 'The build failed. It needs JDK 17 or newer (JAVA_HOME).' }

if (Get-Process pocketcode, pocketcode-cli -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path.StartsWith($InstallDir, 'OrdinalIgnoreCase') }) {
    throw 'PocketCode is running from the install folder. Quit it (tray icon > Quit, or Ctrl+C) and run this again.'
}
if (Test-Path $InstallDir) { Remove-Item $InstallDir -Recurse -Force }
New-Item -ItemType Directory -Force $InstallDir | Out-Null
Copy-Item (Join-Path $image '*') $InstallDir -Recurse
Write-Host "  Installed to $InstallDir"
$shell = New-Object -ComObject WScript.Shell
foreach ($lnk in $shortcuts) {
    $s = $shell.CreateShortcut($lnk)
    $s.TargetPath = Join-Path $InstallDir 'PocketCode.exe'
    $s.WorkingDirectory = $HOME
    $s.IconLocation = Join-Path $InstallDir 'PocketCode.ico'
    $s.Description = 'PocketCode: drive your coding agents from your phone'
    $s.Save()
}
Write-Host '  Added PocketCode to the Start menu and the desktop'

if ($NoModifyPath) {
    Write-Host "  PATH left alone. Run it with: $InstallDir\PocketCode.exe"
    return
}
$path = Get-UserPath
if (($path -split ';') | Where-Object { $_ -and (Test-SameDir $_ $InstallDir) }) {
    Write-Host '  Already on your PATH'
} else {
    Set-UserPath ((@($path.TrimEnd(';'), $InstallDir) | Where-Object { $_ }) -join ';')
    Write-Host '  Added to your PATH'
}
$env:Path = "$env:Path;$InstallDir" # for this window, in case the script was dot-sourced
Write-Host ''
Write-Host '  Open a new terminal and run:  pocketcode   (opens the window; pocketcode-cli stays in the terminal)'
