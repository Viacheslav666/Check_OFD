-- v2.5: отслеживание ККТ и чеков с ошибками приёма ФНС (API ОФД.ру разделы 5.1 и 5.2).
ALTER TABLE agent ADD COLUMN IF NOT EXISTS last_fns_error_seq BIGINT NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS fns_receipt_error (
    id                BIGSERIAL PRIMARY KEY,
    agent_id          BIGINT REFERENCES agent(id) ON DELETE SET NULL,
    dedup_key         VARCHAR(160) NOT NULL UNIQUE,
    inn               VARCHAR(12)  NOT NULL,
    kkt_reg_number    VARCHAR(32)  NOT NULL,
    kkt_id            BIGINT REFERENCES kkt(id) ON DELETE SET NULL,
    trade_point_id    BIGINT REFERENCES trade_point(id) ON DELETE SET NULL,
    zn_number         VARCHAR(64),
    fn_number         VARCHAR(64),
    doc_number        BIGINT,
    doc_date_time     TIMESTAMP WITH TIME ZONE,
    ofd_date_time     TIMESTAMP WITH TIME ZONE,
    error_code        VARCHAR(32)  NOT NULL,
    error_name        VARCHAR(500),
    error_description TEXT,
    error_solution    TEXT,
    error_count       INT          NOT NULL DEFAULT 1,
    address           VARCHAR(500),
    collected_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_fns_receipt_error_doc  ON fns_receipt_error(doc_date_time);
CREATE INDEX IF NOT EXISTS idx_fns_receipt_error_kkt  ON fns_receipt_error(kkt_reg_number);
CREATE INDEX IF NOT EXISTS idx_fns_receipt_error_code ON fns_receipt_error(error_code);
CREATE INDEX IF NOT EXISTS idx_fns_receipt_error_inn  ON fns_receipt_error(inn);
