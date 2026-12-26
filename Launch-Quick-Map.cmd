@echo off
setlocal
cd /d "%~dp0" || exit /b 1
if exist "%JAVA_HOME%\bin\javac.exe" goto java_ready
for %%V in (17 21) do (
  for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-%%V*") do (
    if exist "%%~fD\bin\javac.exe" (
      set "JAVA_HOME=%%~fD"
      goto java_ready
    )
  )
)
set "JAVA_HOME="
where javac.exe >nul 2>nul
if errorlevel 1 (
  echo Install Temurin JDK 17 for Windows x64, then open this file again.
  echo https://adoptium.net/temurin/releases/?version=17
  pause
  exit /b 1
)
:java_ready
echo Quick Map 1.0.1 - development client
echo Set Map hotkey, or left-click the globe beside the minimap, to open the map.
echo It opens above the chat and beside the minimap and inventory.
echo Click the bottom-right corner icon for fullscreen. Press Esc or X to close.
echo Right-click a dungeon map to go up one level.
echo With Shortest Path enabled, Shift-click to set or clear a route.
echo Point at an icon to see what is there. Click a boat or cart to go to where it leads.
echo Run Test-Quick-Map.cmd to check the plugin without logging in.
echo A JDK 17 or 21 is required. The first run downloads Gradle and RuneLite.
call "%~dp0gradlew.bat" --no-daemon --console=plain -PruneLiteVersion=1.13.10 run
if errorlevel 1 (
  echo.
  echo Launch failed. See README.md under Development.
  pause
  exit /b 1
)
