-- Ручное управление торговыми точками (CRUD). Миграция только добавляет: данные и чеки не меняются.
-- manual  — точка создана вручную (а не выведена из чеков ККТ);
-- hidden  — точка скрыта из списка и рейтинга (авто-точки не удаляются, иначе они вернутся из чеков);
-- inn     — юрлицо ручной точки (у авто-точек юрлицо берётся из ККТ).
ALTER TABLE trade_point ADD COLUMN manual BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE trade_point ADD COLUMN hidden BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE trade_point ADD COLUMN inn VARCHAR(12);
ALTER TABLE trade_point ADD COLUMN updated_at TIMESTAMP WITH TIME ZONE;

-- Точка, выведенная из чеков (куда ККТ вернётся, если снять ручную привязку).
ALTER TABLE kkt ADD COLUMN auto_trade_point_id BIGINT;
UPDATE kkt SET auto_trade_point_id = trade_point_id;

-- Ручная привязка ЗН ККТ к точке. Переживает синхронизацию с ОФД. Один ЗН — одна точка.
CREATE TABLE trade_point_kkt_binding (
    serial_number   VARCHAR(64) PRIMARY KEY,
    trade_point_id  BIGINT      NOT NULL REFERENCES trade_point(id) ON DELETE CASCADE,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_tpkb_tp ON trade_point_kkt_binding(trade_point_id);