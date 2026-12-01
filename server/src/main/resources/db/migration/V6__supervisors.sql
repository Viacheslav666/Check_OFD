-- Супервайзеры: группировка торговых точек и личные уведомления в Matrix.
-- Точки монитора ЕСМ хранятся здесь копией (импорт только на чтение), в мониторе ничего не меняется.

CREATE TABLE supervisor (
    id              BIGSERIAL PRIMARY KEY,
    name            TEXT         NOT NULL,
    matrix_user_id  VARCHAR(255) NOT NULL UNIQUE,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    dm_room_id      VARCHAR(255),
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

-- Одна точка — один супервайзер. Нет строки — точка уходит в общий чат.
-- source: MANUAL (назначено в центре) или ESM (подсказка из монитора, ручное назначение её не перетирает).
CREATE TABLE trade_point_supervisor (
    trade_point_id  BIGINT       PRIMARY KEY REFERENCES trade_point(id) ON DELETE CASCADE,
    supervisor_id   BIGINT       NOT NULL REFERENCES supervisor(id) ON DELETE CASCADE,
    source          VARCHAR(16)  NOT NULL DEFAULT 'MANUAL',
    assigned_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_tps_supervisor ON trade_point_supervisor(supervisor_id);

-- Копия списка касс монитора ЕСМ и связь с ТТ центра.
-- match_method: SERIAL (ЗН ККТ), FN (номер ФН), ADDRESS (адрес), MANUAL (связано руками), NONE / AMBIGUOUS.
CREATE TABLE esm_point (
    id                    BIGSERIAL PRIMARY KEY,
    esm_key               VARCHAR(255) NOT NULL UNIQUE,
    account_name          TEXT,
    name                  TEXT,
    model                 TEXT,
    address               TEXT,
    serial_number         VARCHAR(64),
    fn_number             VARCHAR(64),
    hostname              TEXT,
    supervisor_name       TEXT,
    supervisor_matrix_id  VARCHAR(255),
    trade_point_id        BIGINT REFERENCES trade_point(id) ON DELETE SET NULL,
    match_method          VARCHAR(16)  NOT NULL DEFAULT 'NONE',
    match_note            TEXT,
    present               BOOLEAN      NOT NULL DEFAULT TRUE,
    imported_at           TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_esm_point_tp ON esm_point(trade_point_id);

-- Журнал личных сообщений: защита от повторов и ограничение частоты.
CREATE TABLE supervisor_notification (
    id              BIGSERIAL PRIMARY KEY,
    supervisor_id   BIGINT       NOT NULL REFERENCES supervisor(id) ON DELETE CASCADE,
    kind            VARCHAR(32)  NOT NULL,
    dedupe_key      VARCHAR(255) NOT NULL,
    sent_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_supervisor_notification UNIQUE (supervisor_id, kind, dedupe_key)
);

CREATE INDEX idx_supervisor_notification_sent ON supervisor_notification(supervisor_id, sent_at);
