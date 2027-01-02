# The app that is out gets itself from the release page, installs itself over itself and starts again.
$ErrorActionPreference = 'Stop'
$page = 'https://github.com/twenSG/forge-rival/releases/latest/download'
Invoke-WebRequest "$page/versions.txt" -OutFile versions.txt; Get-Content versions.txt
Invoke-WebRequest "$page/Forge-Rival-Windows-setup.exe" -OutFile setup.exe
Start-Process -Wait .\setup.exe -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES'
$dir = "$env:LOCALAPPDATA\Programs\Forge Rival"
if (!(Test-Path "$dir\Forge.exe")) { throw 'not installed' }

$release = Invoke-RestMethod -Headers @{Authorization = "Bearer $env:GH_TOKEN"} https://api.github.com/repos/pal1000/mesa-dist-win/releases/latest
Invoke-WebRequest ($release.assets | Where-Object name -like 'mesa3d-*-release-msvc.7z').browser_download_url -OutFile mesa.7z
7z x -y -omesa mesa.7z | Out-Null
Copy-Item mesa\x64\*.dll $dir
$env:GALLIUM_DRIVER = 'llvmpipe'

# decks of the player, which must stay
New-Item -ItemType Directory -Force "$env:APPDATA\Forge\preferences", "$env:APPDATA\Forge\decks\constructed" | Out-Null
"UI_SELECTOR_MODE=Classic`nUI_LANGUAGE=en-US" | Set-Content "$env:APPDATA\Forge\preferences\forge.preferences"
"[metadata]`nName=Mine`n[Main]`n60 Island" | Set-Content "$env:APPDATA\Forge\decks\constructed\Mine.dck"
Remove-Item "$dir\res\languages\de-DE.properties" # the installer must bring it back

$env:JAVA_TOOL_OPTIONS = '-Dforge.app.number=1 -Dforge.app.update=true'
$old = Start-Process -PassThru "$dir\Forge.exe" -WorkingDirectory $dir
$env:JAVA_TOOL_OPTIONS = ''
$done = $false
foreach ($i in 1..60) {
    Start-Sleep 10
    $now = @(Get-Process Forge -ErrorAction SilentlyContinue)
    $setup = @(Get-Process 'Forge-Rival-Windows-setup*' -ErrorAction SilentlyContinue)
    Write-Host "TEST $($i * 10) s: Forge $($now.Id -join ',') installer $($setup.Id -join ',') file back $(Test-Path "$dir\res\languages\de-DE.properties")"
    if ((Test-Path "$dir\res\languages\de-DE.properties") -and !$setup -and $now -and !($now.Id -contains $old.Id)) { $done = $true; break }
}
Get-ChildItem "$env:APPDATA\Forge\*.log" | ForEach-Object { Write-Host "== $_"; Get-Content $_ -Tail 40 -ErrorAction SilentlyContinue }
if (!$done) { throw 'The app did not update itself' }
if (!(Test-Path "$env:APPDATA\Forge\decks\constructed\Mine.dck")) { throw 'The deck is lost' }
Start-Sleep 20
if (!(Get-Process Forge -ErrorAction SilentlyContinue)) { throw 'The new app closed' }
Write-Host 'TEST passed'
