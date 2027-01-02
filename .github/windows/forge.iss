; Installer for the phone app of this fork on Windows. For one user, so it needs no administrator.
; The decks and results are in %APPDATA%\Forge and stay when a new version is installed on top.
[Setup]
AppId={{6B0B3B52-6B7C-4B0C-9C4E-7E1C5F0A2D11}
AppName=Forge Rival
AppVersion={#Version}
AppPublisher={#Repo}
AppSupportURL=https://github.com/{#Repo}
DefaultDirName={localappdata}\Programs\Forge Rival
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#Out}
OutputBaseFilename=forge-windows-setup
SetupIconFile={#Icon}
UninstallDisplayIcon={app}\Forge.exe
Compression=lzma2/fast
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes

[InstallDelete]
; the cards and program files of the version before
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"
Type: filesandordirs; Name: "{app}\res"

[Files]
Source: "{#App}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion

[Tasks]
Name: desktopicon; Description: "Icon on the desktop"

[Icons]
Name: "{userprograms}\Forge Rival"; Filename: "{app}\Forge.exe"; WorkingDir: "{app}"
Name: "{userdesktop}\Forge Rival"; Filename: "{app}\Forge.exe"; WorkingDir: "{app}"; Tasks: desktopicon

[Run]
Filename: "{app}\Forge.exe"; WorkingDir: "{app}"; Description: "Start Forge"; Flags: nowait postinstall skipifsilent
; an update from inside the app: start it again
Filename: "{app}\Forge.exe"; WorkingDir: "{app}"; Flags: nowait; Check: FromTheApp

[Code]
function FromTheApp: Boolean;
begin
  Result := ExpandConstant('{param:fromtheapp|0}') = '1';
end;
