\set ON_ERROR_STOP on
BEGIN;
SET LOCAL search_path = pg_catalog;

-- 새 테이블에는 검토 없이 권한이 생기지 않도록 V1 업무 테이블만 명시한다.
GRANT SELECT, INSERT, UPDATE ON TABLE
    beyond.member, beyond.conversation, beyond.chat_turn,
    beyond.attachment, beyond.summary, beyond.inference_request
TO beyond_app;
GRANT DELETE ON TABLE beyond.summary TO beyond_app;

-- 기존에 상속받은 권한까지 검사한 뒤 확정한다.
\ir verify.sql
COMMIT;
