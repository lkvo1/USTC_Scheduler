Unicode true
RequestExecutionLevel user
!include "MUI2.nsh"
!include "LogicLib.nsh"
Name "蜗壳日程"
OutFile "${INSTALLER}"
InstallDir "$LOCALAPPDATA\Programs\WokeScheduler"
Icon "${ICON}"
ShowInstDetails show
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "SimpChinese"

Section "安装"
  SetShellVarContext current
  IfFileExists "$INSTDIR\蜗壳日程.exe" 0 +2
    ExecWait '"$INSTDIR\蜗壳日程.exe" web stop'
  IfFileExists "$INSTDIR\WokeScheduler.exe" 0 +2
    ExecWait '"$INSTDIR\WokeScheduler.exe" web stop'
  SetOutPath "$INSTDIR"
  File /r "${APPIMAGE}\*"
  Delete "$INSTDIR\蜗壳日程.exe"
  Delete "$INSTDIR\app\蜗壳日程.cfg"
  WriteUninstaller "$INSTDIR\卸载.exe"
  CreateShortcut "$SMPROGRAMS\蜗壳日程.lnk" "$INSTDIR\WokeScheduler.exe"
  CreateShortcut "$DESKTOP\蜗壳日程.lnk" "$INSTDIR\WokeScheduler.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\WokeScheduler" "DisplayName" "蜗壳日程"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\WokeScheduler" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\WokeScheduler" "UninstallString" '"$INSTDIR\卸载.exe"'
SectionEnd

Section "Uninstall"
  SetShellVarContext current
  ExecWait '"$INSTDIR\WokeScheduler.exe" web stop'
  IfSilent +2
    ExecWait '"$INSTDIR\WokeScheduler.exe" uninstall-data'
  Delete "$SMPROGRAMS\蜗壳日程.lnk"
  Delete "$DESKTOP\蜗壳日程.lnk"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\WokeScheduler"
  RMDir /r "$INSTDIR"
SectionEnd
