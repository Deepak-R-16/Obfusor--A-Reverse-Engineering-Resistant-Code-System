@echo off
echo ========================================
echo   OBFUSOR HTTP SERVER - Starting
echo ========================================
echo.

REM Check if Java is available
java -version >nul 2>&1
if errorlevel 1 (
    echo ERROR: Java is not installed or not in PATH
    echo Please install Java JDK 8 or higher
    pause
    exit /b 1
)

REM Compile if needed
if not exist "Obfusor.class" (
    echo Compiling Java files...
    javac Obfusor.java ObfusorHttpServer.java
    if errorlevel 1 (
        echo ERROR: Compilation failed
        pause
        exit /b 1
    )
    echo Compilation successful!
    echo.
)

REM Start server
echo Starting HTTP server on port 8080...
echo Press CTRL+C to stop the server
echo.
java ObfusorHttpServer 8080

pause

