-- v2.1: тара, реквизиты RDP, секреты Matrix/Kafka, лаг ОФД.
ALTER TABLE agent ADD COLUMN rdp_host VARCHAR(255);
ALTER TABLE agent ADD COLUMN rdp_login VARCHAR(128);
ALTER TABLE agent ADD COLUMN rdp_password_enc TEXT;
ALTER TABLE agent ADD COLUMN rdp_password_set BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE receipt ADD COLUMN ofd_lag_seconds BIGINT;

-- Дополнительная уникальность фискального документа в пределах ИНН.
-- В PostgreSQL и в H2 (MODE=PostgreSQL) NULL в ключе не равен другому NULL,
-- поэтому чеки без ФН/ФД этот индекс не схлопывает.
CREATE UNIQUE INDEX uq_receipt_fiscal_inn ON receipt (user_inn, fn_number, doc_number);

CREATE TABLE pet_volume_rule (
    id              BIGSERIAL PRIMARY KEY,
    inn             VARCHAR(12)  NOT NULL,
    name_norm       VARCHAR(255) NOT NULL,
    price_rubles    NUMERIC(12, 2) NOT NULL,
    liters          NUMERIC(10, 3) NOT NULL,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    comment         TEXT,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_pet_volume UNIQUE (inn, name_norm, price_rubles)
);

CREATE TABLE draft_name_rule (
    id              BIGSERIAL PRIMARY KEY,
    inn             VARCHAR(12),
    match_kind      VARCHAR(32)  NOT NULL,
    pattern         TEXT         NOT NULL,
    priority        INT          NOT NULL DEFAULT 100,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    comment         TEXT,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE TABLE receipt_tara (
    receipt_id          BIGINT PRIMARY KEY REFERENCES receipt(id) ON DELETE CASCADE,
    beer_l              NUMERIC(14, 3) NOT NULL,
    pet_cap_l           NUMERIC(14, 3) NOT NULL,
    pet_pcs             NUMERIC(14, 3) NOT NULL,
    tara_class          VARCHAR(32)    NOT NULL,
    tolerance_applied   NUMERIC(10, 3) NOT NULL,
    underfill           BOOLEAN        NOT NULL DEFAULT FALSE,
    computed_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_receipt_tara_class ON receipt_tara(tara_class);

CREATE TABLE alert_state (
    id              BIGSERIAL PRIMARY KEY,
    receipt_id      BIGINT       NOT NULL REFERENCES receipt(id) ON DELETE CASCADE,
    alert_kind      VARCHAR(32)  NOT NULL,
    sent_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_alert_receipt UNIQUE (receipt_id, alert_kind)
);

CREATE TABLE app_secret (
    secret_key      VARCHAR(64) PRIMARY KEY,
    cipher_text     TEXT         NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

INSERT INTO app_settings(setting_key, setting_value) VALUES
    ('tara_tolerance_liters', '0.1'),
    ('tara_underfill_as_ok', 'false'),
    ('tara_alert_liters', '10'),
    ('tara_include_returns', 'false'),
    ('matrix_enabled', 'false'),
    ('matrix_homeserver', ''),
    ('matrix_room_id', ''),
    ('matrix_digest_minute', '4'),
    ('matrix_eod_hour', '23'),
    ('matrix_zone', 'Europe/Samara'),
    ('matrix_last_hour', ''),
    ('matrix_last_eod', ''),
    ('kafka_enabled', 'false'),
    ('kafka_bootstrap', ''),
    ('kafka_security_protocol', 'PLAINTEXT'),
    ('kafka_sasl_username', '');

-- Карта ИП Яковлева. Другие ИНН не заполняются.
INSERT INTO pet_volume_rule(inn, name_norm, price_rubles, liters, active, comment) VALUES
    ('631227730400', 'пэт 0,5л', 7, 0.5, TRUE, 'по названию; сверки литрами не было'),
    ('631227730400', 'пэт бут', 18, 1, TRUE, 'мода 1 л, 125 из 132'),
    ('631227730400', 'пэт бутл', 21, 1.5, TRUE, 'мода 1,5 л, 684 из 781'),
    ('631227730400', 'пэт бут', 21, 2, TRUE, 'мода 2 л, 688 из 779'),
    ('631227730400', 'пэт бут', 24, 3, TRUE, 'мода 3 л, 351 из 393');

INSERT INTO draft_name_rule(match_kind, pattern, priority, active, comment) VALUES
    ('DRAFT_IF_QTY_NOT_ONE', 'пиво жигулевское', 10, TRUE, '1 шт — фасовка, иначе разлив'),
    ('DRAFT_CONTAINS', 'бочонок', 20, TRUE, 'всегда разлив'),
    ('DRAFT_CONTAINS', 'пиво старый мельн', 21, TRUE, 'всегда разлив'),
    ('DRAFT_CONTAINS', 'пасека', 22, TRUE, 'всегда разлив'),
    ('DRAFT_CONTAINS', 'шихан', 23, TRUE, 'всегда разлив'),
    ('DRAFT_REGEX', 'венское [0-9]+', 30, TRUE, 'шаблон «венское N»'),
    ('DRAFT_REGEX', 'стаут [0-9]+', 31, TRUE, 'шаблон «стаут N»'),
    ('DRAFT_CONTAINS', 'жигулевское', 40, TRUE, 'имя разлива'),
    ('PACKAGED_IF_QTY_ONE', 'пиво ', 50, TRUE, 'фасованное «пиво …» при количестве 1'),
    ('PACKAGED_IF_QTY_ONE', 'балтика', 51, TRUE, 'фасованное «балтика …» при количестве 1');
