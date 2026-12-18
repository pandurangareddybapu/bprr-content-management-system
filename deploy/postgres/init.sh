#!/bin/sh
# Creates the application owner role. It is NOT a superuser, so PostgreSQL row-level
# security (FORCE RLS) applies to every application connection.
set -e
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" <<SQL
CREATE ROLE ecm LOGIN PASSWORD '${ECM_DB_PASSWORD}' NOSUPERUSER NOCREATEROLE NOBYPASSRLS;
CREATE DATABASE ecm OWNER ecm;
SQL
