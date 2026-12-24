-- PostgreSQL 17. Flyway가 기본 스키마 beyond를 준비한 후 실행한다.

CREATE TABLE beyond.member (
    member_id BIGINT GENERATED ALWAYS AS IDENTITY,
    login_id VARCHAR(64) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    member_name VARCHAR(100) NOT NULL,
    member_status VARCHAR(16) NOT NULL,
    last_login_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT member_pkey PRIMARY KEY (member_id),
    CONSTRAINT member_login_id_key UNIQUE (login_id),
    CONSTRAINT member_login_id_check CHECK (login_id <> '' AND login_id = BTRIM(login_id)),
    CONSTRAINT member_password_hash_check CHECK (BTRIM(password_hash) <> ''),
    CONSTRAINT member_member_name_check CHECK (BTRIM(member_name) <> ''),
    CONSTRAINT member_member_status_check CHECK (member_status IN ('ACTIVE', 'INACTIVE', 'LOCKED'))
);

CREATE TABLE beyond.conversation (
    conversation_id BIGINT GENERATED ALWAYS AS IDENTITY,
    member_id BIGINT NOT NULL,
    current_turn_id BIGINT,
    title VARCHAR(200) NOT NULL,
    last_message_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT conversation_pkey PRIMARY KEY (conversation_id),
    CONSTRAINT conversation_member_id_fkey FOREIGN KEY (member_id)
        REFERENCES beyond.member (member_id) ON DELETE RESTRICT,
    CONSTRAINT conversation_title_check CHECK (BTRIM(title) <> ''),
    CONSTRAINT conversation_current_turn_id_check CHECK ((current_turn_id IS NULL) = (last_message_at IS NULL))
);

CREATE TABLE beyond.chat_turn (
    chat_turn_id BIGINT GENERATED ALWAYS AS IDENTITY,
    conversation_id BIGINT NOT NULL,
    previous_turn_id BIGINT,
    revised_from_turn_id BIGINT,
    question_content TEXT NOT NULL,
    answer_content TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT chat_turn_pkey PRIMARY KEY (chat_turn_id),
    CONSTRAINT chat_turn_conversation_id_fkey FOREIGN KEY (conversation_id)
        REFERENCES beyond.conversation (conversation_id) ON DELETE RESTRICT,
    CONSTRAINT chat_turn_conversation_id_chat_turn_id_key UNIQUE (conversation_id, chat_turn_id),
    CONSTRAINT chat_turn_conversation_id_previous_turn_id_fkey FOREIGN KEY (conversation_id, previous_turn_id)
        REFERENCES beyond.chat_turn (conversation_id, chat_turn_id) ON DELETE RESTRICT,
    CONSTRAINT chat_turn_conversation_id_revised_from_turn_id_fkey FOREIGN KEY (conversation_id, revised_from_turn_id)
        REFERENCES beyond.chat_turn (conversation_id, chat_turn_id) ON DELETE RESTRICT,
    CONSTRAINT chat_turn_answer_content_check CHECK (BTRIM(answer_content) <> '')
);

ALTER TABLE beyond.conversation ADD CONSTRAINT conversation_conversation_id_current_turn_id_fkey
    FOREIGN KEY (conversation_id, current_turn_id)
    REFERENCES beyond.chat_turn (conversation_id, chat_turn_id) ON DELETE RESTRICT;

-- 삽입 전에 존재하는 턴만 참조하고 연결을 고정해 순환을 막는다.
CREATE FUNCTION beyond.validate_chat_turn() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF (NEW.chat_turn_id, NEW.conversation_id, NEW.previous_turn_id, NEW.revised_from_turn_id,
            NEW.question_content, NEW.answer_content, NEW.created_at)
            IS DISTINCT FROM
           (OLD.chat_turn_id, OLD.conversation_id, OLD.previous_turn_id, OLD.revised_from_turn_id,
            OLD.question_content, OLD.answer_content, OLD.created_at) THEN
            RAISE EXCEPTION '기존 질답은 삭제 시각만 변경할 수 있습니다.';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.previous_turn_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM beyond.chat_turn
        WHERE conversation_id = NEW.conversation_id AND chat_turn_id = NEW.previous_turn_id
          AND deleted_at IS NULL
    ) THEN
        RAISE EXCEPTION '유효한 이전 턴이 필요합니다.';
    END IF;
    IF NEW.revised_from_turn_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM beyond.chat_turn
        WHERE conversation_id = NEW.conversation_id AND chat_turn_id = NEW.revised_from_turn_id
          AND deleted_at IS NULL
          AND previous_turn_id IS NOT DISTINCT FROM NEW.previous_turn_id
    ) THEN
        RAISE EXCEPTION '수정 원본과 대화 경로가 일치하지 않습니다.';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER chat_turn_validate_trg BEFORE INSERT OR UPDATE ON beyond.chat_turn
    FOR EACH ROW EXECUTE FUNCTION beyond.validate_chat_turn();

CREATE TABLE beyond.attachment (
    attachment_id BIGINT GENERATED ALWAYS AS IDENTITY,
    chat_turn_id BIGINT NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_content TEXT NOT NULL,
    display_order INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT attachment_pkey PRIMARY KEY (attachment_id),
    CONSTRAINT attachment_chat_turn_id_fkey FOREIGN KEY (chat_turn_id)
        REFERENCES beyond.chat_turn (chat_turn_id) ON DELETE RESTRICT,
    CONSTRAINT attachment_chat_turn_id_display_order_key UNIQUE (chat_turn_id, display_order),
    CONSTRAINT attachment_file_name_check CHECK (BTRIM(file_name) <> ''),
    CONSTRAINT attachment_display_order_check CHECK (display_order > 0)
);

CREATE TABLE beyond.summary (
    summary_id BIGINT GENERATED ALWAYS AS IDENTITY,
    conversation_id BIGINT NOT NULL,
    parent_summary_id BIGINT,
    summary_level INTEGER NOT NULL,
    start_turn_id BIGINT NOT NULL,
    end_turn_id BIGINT NOT NULL,
    content TEXT NOT NULL,
    token_count INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT summary_pkey PRIMARY KEY (summary_id),
    CONSTRAINT summary_conversation_id_summary_id_key UNIQUE (conversation_id, summary_id),
    CONSTRAINT summary_conversation_id_fkey FOREIGN KEY (conversation_id)
        REFERENCES beyond.conversation (conversation_id) ON DELETE RESTRICT,
    CONSTRAINT summary_conversation_id_parent_summary_id_fkey FOREIGN KEY (conversation_id, parent_summary_id)
        REFERENCES beyond.summary (conversation_id, summary_id) ON DELETE SET NULL (parent_summary_id),
    CONSTRAINT summary_conversation_id_start_turn_id_fkey FOREIGN KEY (conversation_id, start_turn_id)
        REFERENCES beyond.chat_turn (conversation_id, chat_turn_id) ON DELETE RESTRICT,
    CONSTRAINT summary_conversation_id_end_turn_id_fkey FOREIGN KEY (conversation_id, end_turn_id)
        REFERENCES beyond.chat_turn (conversation_id, chat_turn_id) ON DELETE RESTRICT,
    CONSTRAINT summary_summary_level_check CHECK (summary_level >= 1),
    CONSTRAINT summary_parent_summary_id_check CHECK (parent_summary_id IS NULL OR parent_summary_id <> summary_id),
    CONSTRAINT summary_content_check CHECK (BTRIM(content) <> ''),
    CONSTRAINT summary_token_count_check CHECK (token_count >= 0)
);

-- 종료 턴에서 시작 턴까지 역추적한다. 서로 다른 분기를 하나의 요약으로 묶을 수 없다.
CREATE FUNCTION beyond.validate_summary_path() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        WITH RECURSIVE path AS (
            SELECT chat_turn_id, previous_turn_id FROM beyond.chat_turn
            WHERE conversation_id = NEW.conversation_id AND chat_turn_id = NEW.end_turn_id AND deleted_at IS NULL
            UNION ALL
            SELECT t.chat_turn_id, t.previous_turn_id FROM beyond.chat_turn t
            JOIN path p ON t.chat_turn_id = p.previous_turn_id
            WHERE t.conversation_id = NEW.conversation_id AND t.deleted_at IS NULL
              AND p.chat_turn_id <> NEW.start_turn_id
        )
        SELECT 1 FROM path WHERE chat_turn_id = NEW.start_turn_id
    ) THEN
        RAISE EXCEPTION '요약 시작 턴과 종료 턴이 한 경로에 있어야 합니다.';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER summary_validate_path_trg
    BEFORE INSERT OR UPDATE OF conversation_id, start_turn_id, end_turn_id ON beyond.summary
    FOR EACH ROW EXECUTE FUNCTION beyond.validate_summary_path();

CREATE TABLE beyond.inference_request (
    inference_request_id BIGINT GENERATED ALWAYS AS IDENTITY,
    conversation_id BIGINT NOT NULL,
    chat_turn_id BIGINT,
    summary_id BIGINT,
    request_type VARCHAR(32) NOT NULL,
    request_status VARCHAR(32) NOT NULL,
    model_name VARCHAR(255) NOT NULL,
    provider_type VARCHAR(32) NOT NULL,
    token_count INTEGER,
    input_token_count INTEGER,
    output_token_count INTEGER,
    preprocessing_duration_ms BIGINT,
    first_content_duration_ms BIGINT,
    request_duration_ms BIGINT,
    client_first_content_duration_ms BIGINT,
    client_total_duration_ms BIGINT,
    requested_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    CONSTRAINT inference_request_pkey PRIMARY KEY (inference_request_id),
    CONSTRAINT inference_request_conversation_id_fkey FOREIGN KEY (conversation_id)
        REFERENCES beyond.conversation (conversation_id) ON DELETE RESTRICT,
    CONSTRAINT inference_request_conversation_id_chat_turn_id_fkey FOREIGN KEY (conversation_id, chat_turn_id)
        REFERENCES beyond.chat_turn (conversation_id, chat_turn_id) ON DELETE RESTRICT,
    CONSTRAINT inference_request_conversation_id_summary_id_fkey FOREIGN KEY (conversation_id, summary_id)
        REFERENCES beyond.summary (conversation_id, summary_id) ON DELETE SET NULL (summary_id),
    CONSTRAINT inference_request_chat_turn_id_key UNIQUE (chat_turn_id),
    CONSTRAINT inference_request_summary_id_key UNIQUE (summary_id),
    CONSTRAINT inference_request_request_type_check CHECK (request_type IN ('CHAT', 'REGENERATE', 'SUMMARY')),
    CONSTRAINT inference_request_request_status_check
        CHECK (request_status IN ('PROCESSING', 'SUCCESS', 'FAILED', 'CANCELLED', 'TIMEOUT')),
    CONSTRAINT inference_request_model_name_check CHECK (BTRIM(model_name) <> ''),
    CONSTRAINT inference_request_provider_type_check CHECK (provider_type IN ('MODAL')),
    CONSTRAINT inference_request_result_check CHECK (
        (chat_turn_id IS NOT NULL) = (request_status = 'SUCCESS' AND request_type IN ('CHAT', 'REGENERATE'))
        AND (summary_id IS NULL OR (request_status = 'SUCCESS' AND request_type = 'SUMMARY'))
        AND (token_count IS NOT NULL) = (chat_turn_id IS NOT NULL)
    ),
    CONSTRAINT inference_request_token_count_check CHECK (
        token_count >= 0 AND input_token_count >= 0 AND output_token_count >= 0
    ),
    CONSTRAINT inference_request_completed_at_check CHECK (
        (completed_at IS NULL) = (request_status = 'PROCESSING') AND completed_at >= requested_at
    ),
    CONSTRAINT inference_request_duration_ms_check CHECK (
        preprocessing_duration_ms >= 0 AND first_content_duration_ms >= 0 AND request_duration_ms >= 0
        AND client_first_content_duration_ms >= 0 AND client_total_duration_ms >= 0
        AND first_content_duration_ms <= request_duration_ms
        AND client_first_content_duration_ms <= client_total_duration_ms
        AND (request_status <> 'SUCCESS' OR request_duration_ms IS NOT NULL)
    )
);

-- 최초 성공 시에는 요약이 필수다. 물리 삭제 후에는 FK가 비워진 성공 이력을 허용한다.
CREATE FUNCTION beyond.validate_summary_result() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.request_type = 'SUMMARY' AND NEW.request_status = 'SUCCESS' AND NEW.summary_id IS NULL THEN
        IF TG_OP = 'INSERT' OR OLD.request_type <> 'SUMMARY' OR OLD.request_status <> 'SUCCESS'
            OR EXISTS (SELECT 1 FROM beyond.summary WHERE summary_id = OLD.summary_id) THEN
            RAISE EXCEPTION '요약 성공 시 생성한 요약을 연결해야 합니다.';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER inference_request_validate_summary_trg
    BEFORE INSERT OR UPDATE ON beyond.inference_request
    FOR EACH ROW EXECUTE FUNCTION beyond.validate_summary_result();

CREATE INDEX conversation_member_id_last_message_at_conversation_id_idx
    ON beyond.conversation (member_id, last_message_at DESC NULLS LAST, conversation_id DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX summary_conversation_id_parent_summary_id_idx
    ON beyond.summary (conversation_id, parent_summary_id);

CREATE INDEX summary_conversation_id_end_turn_id_idx
    ON beyond.summary (conversation_id, end_turn_id)
    WHERE parent_summary_id IS NULL;

CREATE INDEX chat_turn_conversation_id_previous_turn_id_idx
    ON beyond.chat_turn (conversation_id, previous_turn_id);

CREATE INDEX chat_turn_conversation_id_revised_from_turn_id_idx
    ON beyond.chat_turn (conversation_id, revised_from_turn_id) WHERE revised_from_turn_id IS NOT NULL;

CREATE INDEX inference_request_conversation_id_requested_at_idx
    ON beyond.inference_request (conversation_id, requested_at DESC);
