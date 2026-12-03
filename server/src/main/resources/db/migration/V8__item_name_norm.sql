-- Нормализованное имя позиции (как NameNorm): нижний регистр, ё→е, сжатые пробелы.
-- Нужно для топа «продано без марки, но должно быть маркировано» и для истории марки.
ALTER TABLE receipt_item ADD COLUMN name_norm TEXT;

UPDATE receipt_item
   SET name_norm = replace(regexp_replace(lower(trim(name)), '\s+', ' ', 'g'), 'ё', 'е');

CREATE INDEX idx_item_name_norm ON receipt_item (name_norm);
CREATE INDEX idx_item_is_marked ON receipt_item (is_marked);
CREATE INDEX idx_receipt_doc_date_time ON receipt (doc_date_time);
