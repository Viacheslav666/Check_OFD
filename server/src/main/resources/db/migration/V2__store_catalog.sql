CREATE TABLE store_point (
    id               BIGSERIAL PRIMARY KEY,
    supervisor_name  TEXT         NOT NULL,
    entrepreneur     TEXT         NOT NULL,
    label            TEXT         NOT NULL,
    settlement       TEXT         NOT NULL,
    store_no         INT,
    host_code        TEXT         NOT NULL,
    host_name        TEXT         NOT NULL,
    aliases          TEXT,
    label_key        TEXT         NOT NULL UNIQUE
);

CREATE INDEX idx_store_point_host ON store_point (host_name);

ALTER TABLE trade_point
    ADD COLUMN store_point_id BIGINT REFERENCES store_point (id);

CREATE INDEX idx_trade_point_store ON trade_point (store_point_id);
