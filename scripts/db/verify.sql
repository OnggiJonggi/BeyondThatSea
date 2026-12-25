\set ON_ERROR_STOP on
DO $$
DECLARE
    target regclass;
    privilege text;
    expected boolean;
BEGIN
    IF NOT EXISTS (
        SELECT FROM beyond.flyway_schema_history
        WHERE version = '1' AND success AND installed_by = 'beyond_owner'
    ) THEN
        RAISE EXCEPTION 'Expected Flyway V1 installed by beyond_owner';
    END IF;

    IF NOT has_schema_privilege('beyond_app', 'beyond', 'USAGE')
       OR has_schema_privilege('beyond_app', 'beyond', 'CREATE')
       OR has_schema_privilege('beyond_app', 'public', 'CREATE')
       OR has_database_privilege('beyond_app', current_database(), 'CREATE')
       OR pg_has_role('beyond_app', 'beyond_owner', 'MEMBER') THEN
        RAISE EXCEPTION 'Unexpected schema or role privileges for beyond_app';
    END IF;

    FOREACH target IN ARRAY ARRAY[
        'beyond.member', 'beyond.conversation', 'beyond.chat_turn', 'beyond.attachment',
        'beyond.summary', 'beyond.inference_request', 'beyond.flyway_schema_history'
    ]::regclass[] LOOP
        IF (SELECT relowner FROM pg_class WHERE oid = target) <> 'beyond_owner'::regrole THEN
            RAISE EXCEPTION 'Unexpected owner of %', target;
        END IF;
        FOREACH privilege IN ARRAY ARRAY[
            'SELECT', 'INSERT', 'UPDATE', 'DELETE', 'TRUNCATE', 'REFERENCES', 'TRIGGER', 'MAINTAIN'
        ] LOOP
            expected := (target <> 'beyond.flyway_schema_history'::regclass
                         AND privilege IN ('SELECT', 'INSERT', 'UPDATE'))
                     OR (target = 'beyond.summary'::regclass AND privilege = 'DELETE');
            IF has_table_privilege('beyond_app', target, privilege) <> expected THEN
                RAISE EXCEPTION 'Expected beyond_app % on % to be %', privilege, target, expected;
            END IF;
        END LOOP;
    END LOOP;
END $$;
