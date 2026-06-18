@echo off
gradlew.bat build --info 2>&1 > build-output.txt
echo Exit code: %ERRORLEVEL% >> build-output.txt
echo Done. Check build-output.txt
