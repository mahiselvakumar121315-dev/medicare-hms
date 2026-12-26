$ErrorActionPreference = "Stop"

$mvn = Get-Command mvn -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source
if (-not $mvn) {
    $wrapperMvn = Get-ChildItem "$env:USERPROFILE\.m2\wrapper\dists" -Recurse -Filter "mvn.cmd" -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName
    if ($wrapperMvn) {
        $mvn = $wrapperMvn
    } else {
        throw "Maven (mvn) not found on PATH or in ~/.m2/wrapper/dists."
    }
}

Write-Host "Building MediCare HMS with Maven..." -ForegroundColor Cyan
& $mvn -o clean package
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "Starting MediCare server..." -ForegroundColor Green
java -jar target/medicare-hms-1.0.0.jar
