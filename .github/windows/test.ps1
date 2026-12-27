# Installs the app, starts it with a software graphics driver and takes pictures. Fails if it does not stay open.
param($Setup, $Shots)
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force $Shots | Out-Null
$dir = Join-Path $env:RUNNER_TEMP 'installed app'
Start-Process -Wait $Setup -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES', "/DIR=`"$dir`"", '/LOG=setup.log'
if (!(Test-Path "$dir\Forge.exe")) { Get-Content setup.log -Tail 40; throw 'not installed' }

# this computer has no graphics card
$release = Invoke-RestMethod -Headers @{Authorization = "Bearer $env:GH_TOKEN"} https://api.github.com/repos/pal1000/mesa-dist-win/releases/latest
$url = ($release.assets | Where-Object name -like 'mesa3d-*-release-msvc.7z').browser_download_url
Invoke-WebRequest $url -OutFile mesa.7z
7z x -y -omesa mesa.7z | Out-Null
Copy-Item mesa\x64\*.dll $dir
$env:GALLIUM_DRIVER = 'llvmpipe'

New-Item -ItemType Directory -Force "$env:APPDATA\Forge\preferences" | Out-Null
"UI_SELECTOR_MODE=Classic`nUI_LANGUAGE=en-US" | Set-Content "$env:APPDATA\Forge\preferences\forge.preferences"
$app = Start-Process -PassThru "$dir\Forge.exe" -WorkingDirectory $dir
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
foreach ($i in 1..8) {
    Start-Sleep 15
    $screen = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
    $picture = New-Object System.Drawing.Bitmap $screen.Width, $screen.Height
    [System.Drawing.Graphics]::FromImage($picture).CopyFromScreen(0, 0, 0, 0, $picture.Size)
    $small = New-Object System.Drawing.Bitmap $picture, 800, ([int](800 * $screen.Height / $screen.Width))
    $small.Save("$Shots\$i.jpg", [System.Drawing.Imaging.ImageFormat]::Jpeg)
    $running = Get-Process Forge -ErrorAction SilentlyContinue
    Write-Host "TEST after $($i * 15) s: $(if ($running) { "$([int](($running | Measure-Object WorkingSet64 -Sum).Sum / 1MB)) MB, window '$(($running | Where-Object MainWindowTitle).MainWindowTitle)'" } else { 'not running' })"
}
Get-ChildItem "$env:APPDATA\Forge" | Format-Table Name, Length
foreach ($i in 1, 2, 8) { # short lines, the log leaves out long ones
    $data = [Convert]::ToBase64String([IO.File]::ReadAllBytes("$Shots\$i.jpg"))
    for ($at = 0; $at -lt $data.Length; $at += 4000) { Write-Host "PICTURE windows/$i.jpg $($data.Substring($at, [Math]::Min(4000, $data.Length - $at)))" }
}
$running = Get-Process Forge -ErrorAction SilentlyContinue
if (!$running) { throw 'The app closed by itself' }
if (!($running | Where-Object MainWindowTitle -like 'Forge*')) { throw 'No window' }
$running | Stop-Process -Force
Start-Sleep 3
Get-ChildItem "$env:APPDATA\Forge\*.log" | ForEach-Object { Write-Host "== $_"; Get-Content $_ -Tail 60 -ErrorAction SilentlyContinue }
