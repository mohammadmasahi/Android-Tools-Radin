@rem Preview the package list before applying changes to user 0.
@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0"
set "ADB=adb"
if exist "%~dp0adb.exe" set "ADB=%~dp0adb.exe"
set "OUT=%TEMP%\POCO_Debloat_%RANDOM%_%RANDOM%"
mkdir "%OUT%" || goto :fail
"%ADB%" get-state 2>nul | findstr /x /l "device" >nul || goto :fail
"%ADB%" shell getprop ro.product.device | findstr /x /l "surya" >nul || goto :mismatch
"%ADB%" shell getprop ro.build.version.incremental | findstr /x /l "V14.0.2.0.SJGIDXM" >nul || goto :mismatch
"%ADB%" shell am get-current-user | findstr /x /l "0" >nul || goto :fail
"%ADB%" shell settings get global device_provisioned | findstr /x /l "1" >nul || goto :fail
"%ADB%" shell settings --user 0 get secure user_setup_complete | findstr /x /l "1" >nul || goto :fail
"%ADB%" shell pm list packages -s --user 0 > "%OUT%\system_before.txt" || goto :fail
"%ADB%" shell pm list packages --user 0 > "%OUT%\installed_before.txt" || goto :fail
"%ADB%" shell pm list packages -d --user 0 > "%OUT%\disabled_before.txt" || goto :fail
"%ADB%" shell dumpsys package com.xiaomi.mipicks > "%OUT%\getapps_before.txt" || goto :fail
echo Target: surya / V14.0.2.0.SJGIDXM / User 0
echo The following installed system packages would be removed for User 0:
call :preview com.android.chrome
call :preview com.android.vending
call :preview com.facebook.services
call :preview com.google.android.apps.googleassistant
call :preview com.google.android.apps.maps
call :preview com.google.android.apps.restore
call :preview com.google.android.apps.subscriptions.red
call :preview com.google.android.apps.turbo
call :preview com.google.android.apps.wellbeing
call :preview com.google.android.feedback
call :preview com.google.android.gm
call :preview com.google.android.gms.location.history
call :preview com.google.android.googlequicksearchbox
call :preview com.google.android.marvin.talkback
call :preview com.google.android.nearby.halfsheet
call :preview com.google.android.onetimeinitializer
call :preview com.google.android.partnersetup
call :preview com.google.android.printservice.recommendation
call :preview com.google.android.projection.gearhead
call :preview com.google.android.setupwizard
call :preview com.google.android.syncadapters.calendar
call :preview com.google.android.syncadapters.contacts
call :preview com.google.android.tts
call :preview com.google.android.youtube
call :preview com.google.mainline.telemetry
call :preview com.mi.globalbrowser
call :preview com.miui.analytics
call :preview com.miui.bugreport
call :preview com.miui.cloudbackup
call :preview com.miui.cloudservice
call :preview com.miui.daemon
call :preview com.miui.hybrid
call :preview com.miui.hybrid.accessory
call :preview com.miui.micloudsync
call :preview com.miui.miservice
call :preview com.miui.msa.global
call :preview com.miui.player
call :preview com.miui.videoplayer
call :preview com.miui.yellowpage
echo GetApps: disable and attempt suspend, if installed as a system package.
echo No component changes. No other user changes. No root.
echo Back up important data first. Play Store and sync apps may stop working.
echo Reports: "%OUT%"
set "CONFIRM="
set /p "CONFIRM=Type APPLY to proceed; anything else cancels: "
if /i not "%CONFIRM%"=="APPLY" goto :cancel
"%ADB%" shell getprop ro.product.device | findstr /x /l "surya" >nul || goto :mismatch
"%ADB%" shell getprop ro.build.version.incremental | findstr /x /l "V14.0.2.0.SJGIDXM" >nul || goto :mismatch
call :remove com.android.chrome
call :remove com.android.vending
call :remove com.facebook.services
call :remove com.google.android.apps.googleassistant
call :remove com.google.android.apps.maps
call :remove com.google.android.apps.restore
call :remove com.google.android.apps.subscriptions.red
call :remove com.google.android.apps.turbo
call :remove com.google.android.apps.wellbeing
call :remove com.google.android.feedback
call :remove com.google.android.gm
call :remove com.google.android.gms.location.history
call :remove com.google.android.googlequicksearchbox
call :remove com.google.android.marvin.talkback
call :remove com.google.android.nearby.halfsheet
call :remove com.google.android.onetimeinitializer
call :remove com.google.android.partnersetup
call :remove com.google.android.printservice.recommendation
call :remove com.google.android.projection.gearhead
call :remove com.google.android.setupwizard
call :remove com.google.android.syncadapters.calendar
call :remove com.google.android.syncadapters.contacts
call :remove com.google.android.tts
call :remove com.google.android.youtube
call :remove com.google.mainline.telemetry
call :remove com.mi.globalbrowser
call :remove com.miui.analytics
call :remove com.miui.bugreport
call :remove com.miui.cloudbackup
call :remove com.miui.cloudservice
call :remove com.miui.daemon
call :remove com.miui.hybrid
call :remove com.miui.hybrid.accessory
call :remove com.miui.micloudsync
call :remove com.miui.miservice
call :remove com.miui.msa.global
call :remove com.miui.player
call :remove com.miui.videoplayer
call :remove com.miui.yellowpage
findstr /x /l /c:"package:com.xiaomi.mipicks" "%OUT%\system_before.txt" >nul || goto :verify
"%ADB%" shell pm disable --user 0 com.xiaomi.mipicks >> "%OUT%\actions.txt" 2>&1
"%ADB%" shell pm list packages -d --user 0 | findstr /x /l /c:"package:com.xiaomi.mipicks" >nul
if errorlevel 1 "%ADB%" shell pm disable-user --user 0 com.xiaomi.mipicks >> "%OUT%\actions.txt" 2>&1
"%ADB%" shell pm suspend --user 0 com.xiaomi.mipicks >> "%OUT%\actions.txt" 2>&1
:verify
"%ADB%" shell pm list packages --user 0 > "%OUT%\installed_after.txt" || goto :fail
"%ADB%" shell pm list packages -d --user 0 > "%OUT%\disabled_after.txt" || goto :fail
"%ADB%" shell dumpsys package com.xiaomi.mipicks > "%OUT%\getapps_after.txt"
echo Packages still installed from the removal list: > "%OUT%\verification.txt"
findstr /x /l /c:"package:com.android.chrome" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.android.vending" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.facebook.services" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.apps.googleassistant" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.apps.maps" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.apps.restore" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.apps.subscriptions.red" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.apps.turbo" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.apps.wellbeing" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.feedback" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.gm" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.gms.location.history" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.googlequicksearchbox" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.marvin.talkback" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.nearby.halfsheet" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.onetimeinitializer" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.partnersetup" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.printservice.recommendation" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.projection.gearhead" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.setupwizard" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.syncadapters.calendar" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.syncadapters.contacts" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.tts" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.android.youtube" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.google.mainline.telemetry" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.mi.globalbrowser" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.analytics" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.bugreport" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.cloudbackup" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.cloudservice" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.daemon" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.hybrid" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.hybrid.accessory" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.micloudsync" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.miservice" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.msa.global" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.player" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.videoplayer" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
findstr /x /l /c:"package:com.miui.yellowpage" "%OUT%\installed_after.txt" >> "%OUT%\verification.txt"
echo Check actions.txt and verification.txt for failures or remaining packages.
echo Check getapps_after.txt for enabled and suspended state.
echo Reports: "%OUT%"
start "" explorer "%OUT%"
pause
exit /b 0
:preview
findstr /x /l /c:"package:%~1" "%OUT%\system_before.txt" >nul && echo   %~1
exit /b 0
:remove
findstr /x /l /c:"package:%~1" "%OUT%\system_before.txt" >nul || exit /b 0
echo Removing %~1
>> "%OUT%\actions.txt" echo ==== %~1 ====
"%ADB%" shell pm uninstall -k --user 0 %~1 >> "%OUT%\actions.txt" 2>&1
exit /b 0
:mismatch
echo STOP: Device or ROM differs from the original profile. No changes applied if before confirmation.
pause
exit /b 1
:fail
echo STOP: ADB, User 0, setup status, or report check failed. Check logs if changes had started.
echo Reports: "%OUT%"
pause
exit /b 1
:cancel
echo Cancelled. No phone changes made.
pause
exit /b 0
