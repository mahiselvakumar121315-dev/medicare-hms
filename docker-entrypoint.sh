#!/usr/bin/env bash
set -e

mkdir -p /tmp/uploads/medical_records /tmp/test_sms_inbox /run/mysqld
if [ -d /app/uploads_seed/medical_records ]; then
    cp -rn /app/uploads_seed/medical_records/. /tmp/uploads/medical_records/ 2>/dev/null || true
fi

# Start built-in demo MariaDB only when external MEDICARE_DB_URL is not configured
if [ -z "${MEDICARE_DB_URL:-}" ]; then
    echo "[MediCare] Starting pre-seeded container database fallback..."
    rm -rf /tmp/mysql_data
    cp -r /var/lib/mysql_seed /tmp/mysql_data
    mariadbd --user=root --datadir=/tmp/mysql_data --socket=/run/mysqld/mysqld.sock --skip-networking=0 --port=3306 --bind-address=127.0.0.1 &
    for i in $(seq 1 30); do
        if mariadb-admin --protocol=tcp -h 127.0.0.1 -P 3306 -u medicare -pmedicare_container_db ping --silent 2>/dev/null; then
            break
        fi
        sleep 0.4
    done
    export MEDICARE_DB_URL="jdbc:mysql://127.0.0.1:3306/medicare_db?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Kolkata&connectTimeout=3000&socketTimeout=8000"
    export MEDICARE_DB_USER="medicare"
    export MEDICARE_DB_PASSWORD="medicare_container_db"
else
    echo "[MediCare] Connecting to configured external cloud MySQL database..."
fi

export MEDICARE_PORT="${PORT:-80}"
echo "[MediCare] Launching Embedded Tomcat on port ${MEDICARE_PORT}..."
exec java -Xmx512m -Djava.security.egd=file:/dev/urandom -jar /app/medicare-hms.jar
