#!/bin/sh
set -eu

psql \
    --username "$POSTGRES_USER" \
    --dbname "$POSTGRES_DB" \
    --set ON_ERROR_STOP=1 \
    --set app_user="$AURONIX_APP_DB_USER" \
    --set app_password="$AURONIX_APP_DB_PASSWORD" \
    --set db_name="$POSTGRES_DB" <<'SQL'
CREATE ROLE :"app_user" LOGIN PASSWORD :'app_password';
ALTER DATABASE :"db_name" OWNER TO :"app_user";
ALTER SCHEMA public OWNER TO :"app_user";
SQL

if [ -n "${AURONIX_MODEL_DB_USER:-}" ] || [ -n "${AURONIX_MODEL_DB_PASSWORD:-}" ]; then
    if [ -z "${AURONIX_MODEL_DB_USER:-}" ] || [ -z "${AURONIX_MODEL_DB_PASSWORD:-}" ]; then
        echo "Both model publisher username and password must be set together" >&2
        exit 1
    fi
    psql \
        --username "$POSTGRES_USER" \
        --dbname "$POSTGRES_DB" \
        --set ON_ERROR_STOP=1 \
        --set publisher_user="$AURONIX_MODEL_DB_USER" \
        --set publisher_password="$AURONIX_MODEL_DB_PASSWORD" \
        --set db_name="$POSTGRES_DB" <<'SQL'
CREATE ROLE :"publisher_user" LOGIN PASSWORD :'publisher_password';
GRANT CONNECT ON DATABASE :"db_name" TO :"publisher_user";
GRANT USAGE ON SCHEMA public TO :"publisher_user";
SQL
fi
