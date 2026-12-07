#!/bin/bash
set -e

echo "Configuring openGauss-server for PostgreSQL JDBC compatibility (md5/sha256)..."
gs_guc reload -D "$PGDATA" -c "password_encryption_type = 1" || true
gsql -v ON_ERROR_STOP=1 --username omm --dbname postgres <<-EOSQL
    SET password_encryption_type = 1;
    DO \$\$
    BEGIN
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'report_user') THEN
            CREATE USER report_user WITH SYSADMIN IDENTIFIED BY 'Report@2026GaussDB';
        ELSE
            ALTER USER report_user IDENTIFIED BY 'Report@2026GaussDB' REPLACE 'Report@2026GaussDB';
        END IF;
    END
    \$\$;
EOSQL

gsql -v ON_ERROR_STOP=1 --username omm --dbname postgres -tc "SELECT 1 FROM pg_database WHERE datname = 'report_system'" | grep -q 1 || \
    gsql -v ON_ERROR_STOP=1 --username omm --dbname postgres -c "CREATE DATABASE report_system OWNER report_user ENCODING 'UTF8';"

echo "openGauss-server JDBC auth & database ready."
