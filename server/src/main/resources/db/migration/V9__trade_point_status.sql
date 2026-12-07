-- Статусы торговых точек: закрыта / на ремонте (для списка «нет чеков»).
-- date_to — исключительная граница: статус действует, пока date_from <= сегодня и (date_to пусто или > сегодня).
CREATE TABLE trade_point_status (
    id              BIGSERIAL PRIMARY KEY,
    trade_point_id  BIGINT      NOT NULL REFERENCES trade_point(id) ON DELETE CASCADE,
    status          VARCHAR(16) NOT NULL,
    date_from       DATE        NOT NULL,
    date_to         DATE,
    comment         TEXT,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_by      VARCHAR(100),
    CONSTRAINT chk_tp_status CHECK (status IN ('ACTIVE', 'CLOSED', 'REPAIR')),
    CONSTRAINT chk_tp_status_dates CHECK (date_to IS NULL OR date_to >= date_from)
);

CREATE INDEX idx_tps_point ON trade_point_status(trade_point_id);
CREATE INDEX idx_tps_window ON trade_point_status(status, date_from, date_to);
