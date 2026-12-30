; DirTome Windows 安裝腳本（Inno Setup 6+，UTF-8 with BOM）
; 採單一使用者安裝（%LOCALAPPDATA%\Programs\DirTome），無需系統管理員權限。
; 解除安裝時不刪除 %LOCALAPPDATA%\DirTome，保留使用者個人備註與設定。

#define MyAppName "DirTome"
#define MyAppPublisher "DirTome"
#define MyAppURL "https://github.com/jason87216/dirtome-desktop"
#define MyAppExeName "DirTome.exe"

#ifndef MyAppVersion
  #define MyAppVersion "0.2.6"
#endif
#ifndef SourceDir
  #define SourceDir "..\publish\DirTome-win-x64"
#endif
#ifndef OutputDir
  #define OutputDir "..\publish"
#endif

[Setup]
AppId={{7E8B5F2A-6C4D-4B9E-9A13-2D5F8C71E0B4}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
AppPublisherURL={#MyAppURL}
AppSupportURL={#MyAppURL}/issues
AppUpdatesURL={#MyAppURL}/releases
DefaultDirName={autopf}\{#MyAppName}
DefaultGroupName={#MyAppName}
DisableProgramGroupPage=yes
DisableWelcomePage=no
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#OutputDir}
OutputBaseFilename=DirTome-Setup-win-x64
SetupIconFile=..\src\DirTome.App\Assets\DirTome.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
UninstallDisplayName={#MyAppName}
LicenseFile=..\LICENSE
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ShowLanguageDialog=auto
LanguageDetectionMethod=uilanguage
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "chinesetraditional"; MessagesFile: "ChineseTraditional.isl"
Name: "chinesesimplified"; MessagesFile: "ChineseSimplified.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
chinesetraditional.CreateDesktopIcon=在桌面建立 DirTome 圖示
chinesetraditional.AdditionalIcons=額外捷徑：
chinesetraditional.LaunchApp=安裝完成後立即開啟 DirTome
chinesetraditional.AppComment=DirTome 檔案與資料夾備註工具
chinesesimplified.CreateDesktopIcon=在桌面创建 DirTome 图标
chinesesimplified.AdditionalIcons=额外快捷方式：
chinesesimplified.LaunchApp=安装完成后立即打开 DirTome
chinesesimplified.AppComment=DirTome 文件与文件夹备注工具
english.CreateDesktopIcon=Create a desktop icon for DirTome
english.AdditionalIcons=Additional shortcuts:
english.LaunchApp=Launch DirTome now
english.AppComment=DirTome file and folder notes tool

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; Comment: "{cm:AppComment}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; Comment: "{cm:AppComment}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "{cm:LaunchApp}"; Flags: nowait postinstall skipifsilent