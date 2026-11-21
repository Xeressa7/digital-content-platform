@echo off
setlocal

set "PROJE_DIZIN=%~dp0"
set "BACKEND_DIZIN=%PROJE_DIZIN%sochen-backend"
set "FRONTEND_DIZIN=%PROJE_DIZIN%sochen_frontend"

echo ========================================
echo        SOCHEN - Proje Baslatiliyor
echo ========================================

REM -- 1. VERITABANI -------------------------------------------------
echo.
echo [1/3] Veritabani kontrol ediliyor...
pg_isready -h localhost -p 5432 -q >nul 2>&1
if %errorlevel%==0 (
    echo   [OK] PostgreSQL calisiyor ^(port 5432^)
) else (
    echo   [HATA] PostgreSQL bulunamadi veya pg_isready yok!
    echo   Docker ile baslatmak icin:
    echo     docker compose -f sochen-backend\docker-compose.yml up -d
    echo.
    choice /m "Yine de devam edilsin mi"
    if errorlevel 2 exit /b 1
)

REM -- 2. BACKEND ----------------------------------------------------
echo.
echo [2/3] Backend baslatiliyor ^(Spring Boot^)...
start "SOCHEN Backend" cmd /k "cd /d "%BACKEND_DIZIN%" && mvnw.cmd spring-boot:run"
echo   Backend ayri pencerede baslatildi -^> http://localhost:8080

REM -- 3. FRONTEND ---------------------------------------------------
echo.
echo [3/3] Frontend baslatiliyor ^(React + Vite^)...
start "SOCHEN Frontend" cmd /k "cd /d "%FRONTEND_DIZIN%" && npm run dev"
echo   Frontend ayri pencerede baslatildi -^> http://localhost:5173

REM -- OZET ---------------------------------------------------------
echo.
echo ========================================
echo   Servisler ayri pencerelerde baslatildi!
echo   Veritabani : localhost:5432
echo   Backend    : http://localhost:8080
echo   Frontend   : http://localhost:5173
echo ========================================
echo   Durdurmak icin acilan pencereleri kapatin.
echo.
pause
endlocal
