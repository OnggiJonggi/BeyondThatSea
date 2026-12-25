\set ON_ERROR_STOP on
BEGIN;
SET LOCAL search_path = pg_catalog;

-- 새 계정만 암호를 입력받는다. 기존 계정의 속성과 소유권은 임의로 변경하지 않는다.
SELECT NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'beyond_owner') AS new_owner,
       NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'beyond_app') AS new_app
\gset
\if :new_owner
    CREATE ROLE beyond_owner LOGIN;
    \password beyond_owner
\endif
\if :new_app
    CREATE ROLE beyond_app LOGIN;
    \password beyond_app
\endif

CREATE SCHEMA IF NOT EXISTS beyond AUTHORIZATION beyond_owner;
DO $$
BEGIN
    IF EXISTS (
        SELECT FROM pg_authid
        WHERE rolname IN ('beyond_owner', 'beyond_app')
          AND (NOT rolcanlogin OR rolpassword IS NULL OR rolsuper OR rolcreatedb
               OR rolcreaterole OR rolreplication OR rolbypassrls)
    ) OR pg_has_role('beyond_app', 'beyond_owner', 'MEMBER')
      OR (SELECT nspowner FROM pg_namespace WHERE nspname = 'beyond') <> 'beyond_owner'::regrole THEN
        RAISE EXCEPTION 'Check role attributes, membership and schema ownership';
    END IF;
END $$;

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;
GRANT CONNECT ON DATABASE :"DBNAME" TO beyond_owner, beyond_app;
GRANT USAGE ON SCHEMA beyond TO beyond_app;
ALTER ROLE beyond_owner IN DATABASE :"DBNAME" SET search_path TO beyond, public;
ALTER ROLE beyond_app IN DATABASE :"DBNAME" SET search_path TO beyond, public;
COMMIT;
