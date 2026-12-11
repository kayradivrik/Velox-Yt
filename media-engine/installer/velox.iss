; =============================================================================
; VELOX Media Engine — Windows Production Installer (Inno Setup 6)
; Installs velox_gui.exe, velox.exe CLI, FFmpeg LGPL runtime DLLs, PATH entry
; =============================================================================

#define MyAppName      "VELOX Media Engine"
#ifndef MyAppVersion
#define MyAppVersion   "1.0.0"
#endif
#define MyAppPublisher "VELOX Media Labs"
#define MyAppURL       "https://github.com/kayradivrik/Velox-Yt"
#define MyAppExeName   "velox_gui.exe"

[Setup]
AppId={{8E24B891-4B3B-4E91-9A7C-2A1E9F4D8C10}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
AppPublisherURL={#MyAppURL}
AppSupportURL={#MyAppURL}
AppUpdatesURL={#MyAppURL}/releases
DefaultDirName={autopf}\VELOX
DefaultGroupName={#MyAppName}
AllowNoIcons=yes
OutputDir=..\dist
OutputBaseFilename=VELOX-Setup-v{#MyAppVersion}-win64
SetupIconFile=..\assets\velox.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
Compression=lzma2/ultra64
SolidCompression=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
WizardStyle=modern
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
ChangesEnvironment=yes

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"
Name: "turkish"; MessagesFile: "compiler:Languages\Turkish.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"
Name: "addtopath";   Description: "Add VELOX CLI (velox.exe) to User PATH"; GroupDescription: "System Integration:"
Name: "autostart";   Description: "Start VELOX automatically with Windows"; GroupDescription: "System Integration:"; Flags: unchecked

[Files]
Source: "..\build\velox_gui.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\build\velox.exe";     DestDir: "{app}"; Flags: ignoreversion
Source: "..\build\*.dll";         DestDir: "{app}"; Flags: ignoreversion
Source: "..\assets\velox.ico";    DestDir: "{app}\assets"; Flags: ignoreversion

[Icons]
Name: "{group}\{#MyAppName}";             Filename: "{app}\{#MyAppExeName}"; IconFilename: "{app}\assets\velox.ico"
Name: "{group}\Uninstall {#MyAppName}";   Filename: "{uninstallexe}"
Name: "{autodesktop}\{#MyAppName}";       Filename: "{app}\{#MyAppExeName}"; IconFilename: "{app}\assets\velox.ico"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "VELOXMediaEngine"; ValueData: """{app}\{#MyAppExeName}"""; Flags: uninsdeletevalue; Tasks: autostart

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "{cm:LaunchProgram,{#StringChange(MyAppName, '&', '&&')}}"; Flags: nowait postinstall skipifsilent

[Code]
const
  EnvKey = 'Environment';

procedure AddToUserPath(Dir: string);
var
  Paths: string;
begin
  if not RegQueryStringValue(HKEY_CURRENT_USER, EnvKey, 'Path', Paths) then
    Paths := '';
  if Pos(';' + Uppercase(Dir) + ';', ';' + Uppercase(Paths) + ';') = 0 then
  begin
    if (Length(Paths) > 0) and (Paths[Length(Paths)] <> ';') then
      Paths := Paths + ';';
    Paths := Paths + Dir;
    RegWriteExpandStringValue(HKEY_CURRENT_USER, EnvKey, 'Path', Paths);
  end;
end;

procedure RemoveFromUserPath(Dir: string);
var
  Paths, UpperPaths, UpperDir: string;
  P: Integer;
begin
  if not RegQueryStringValue(HKEY_CURRENT_USER, EnvKey, 'Path', Paths) then
    Exit;
  UpperPaths := ';' + Uppercase(Paths) + ';';
  UpperDir := ';' + Uppercase(Dir) + ';';
  P := Pos(UpperDir, UpperPaths);
  if P > 0 then
  begin
    Delete(Paths, P, Length(Dir));
    StringChangeEx(Paths, ';;', ';', True);
    if (Length(Paths) > 0) and (Paths[1] = ';') then Delete(Paths, 1, 1);
    if (Length(Paths) > 0) and (Paths[Length(Paths)] = ';') then Delete(Paths, Length(Paths), 1);
    RegWriteExpandStringValue(HKEY_CURRENT_USER, EnvKey, 'Path', Paths);
  end;
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if (CurStep = ssPostInstall) and WizardIsTaskSelected('addtopath') then
    AddToUserPath(ExpandConstant('{app}'));
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usPostUninstall then
    RemoveFromUserPath(ExpandConstant('{app}'));
end;
