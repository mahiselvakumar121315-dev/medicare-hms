$ErrorActionPreference = "Stop"

$mysql = "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"
if (-not (Test-Path $mysql)) {
    $found = Get-Command mysql -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source
    if ($found) { $mysql = $found } else { throw "mysql.exe not found." }
}

$user = Read-Host "Enter MySQL username (press Enter for 'root')"
if ([string]::IsNullOrWhiteSpace($user)) { $user = "root" }

$secPwd = Read-Host "Enter MySQL password for '$user'" -AsSecureString
$bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($secPwd)
$pwd = [System.Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)

$env:MYSQL_PWD = $pwd
try {
    Write-Host "Testing MySQL connection..." -ForegroundColor Cyan
    & $mysql -u $user -e "SELECT VERSION();" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "MySQL login failed for user '$user'." }

    Write-Host "Importing sql/schema.sql..." -ForegroundColor Cyan
    Get-Content "sql\schema.sql" -Raw | & $mysql -u $user
    if ($LASTEXITCODE -ne 0) { throw "Failed to import sql/schema.sql." }

    Write-Host "Importing sql/seed.sql..." -ForegroundColor Cyan
    Get-Content "sql\seed.sql" -Raw | & $mysql -u $user
    if ($LASTEXITCODE -ne 0) { throw "Failed to import sql/seed.sql." }

    Write-Host "Updating src/main/resources/db.properties..." -ForegroundColor Cyan
    $propsPath = "src\main\resources\db.properties"
    $content = Get-Content $propsPath -Raw
    $content = $content -replace "(?m)^db\.user=.*$", "db.user=$user"
    $content = $content -replace "(?m)^db\.password=.*$", "db.password=$pwd"
    Set-Content -Path $propsPath -Value $content -NoNewline

    Write-Host "SUCCESS! MySQL medicare_db is created, seeded, and configured." -ForegroundColor Green
    Write-Host "Restart MediCare (or run .\run.ps1) and open http://localhost:8090/" -ForegroundColor Green
} finally {
    $env:MYSQL_PWD = $null
    [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
}
