-- Одноразовый перевод уже принятых чеков с «местных часов, помеченных как UTC» на истинные моменты.
--
-- До этой версии OfdMapper.parseInstant дописывал 'Z' к наивной строке ОФД:
--   doc_date_time хранил стену DocDateTime как UTC (на 4 часа позже Europe/Samara);
--   c_date_utc хранил стену CDateUtc как UTC (на 3 часа позже Europe/Moscow);
--   ofd_lag_seconds считался старым OfdLag (документ как Самара, CDate как UTC) и был около 3 часов.
-- created_at — время записи в центр, его не трогаем.
--
-- Других копий времени чека нет. Почасовая сводка, расхождения, рейтинг ТТ, топ немаркированной,
-- «нет чеков» и тексты Matrix читают receipt.doc_date_time. kkt.last_seen_at, agent.last_success_at,
-- receipt_tara.computed_at и alert_state.sent_at — часы центра, не время документа.
--
-- Flyway выполняет скрипт один раз при старте, до приёма чеков (опрос агентов включается после
-- подъёма контекста). Строки, которые новый разбор запишет уже правильными моментами, в таблицу
-- к этому моменту ещё не попали и повторно не сдвигаются. Вручную скрипт запускать нельзя:
-- второй прогон сдвинет уже исправленные строки ещё раз.

UPDATE receipt
SET doc_date_time = doc_date_time - INTERVAL '4' HOUR,
    c_date_utc = CASE
        WHEN c_date_utc IS NULL THEN NULL
        ELSE c_date_utc - INTERVAL '3' HOUR
    END;

UPDATE receipt
SET ofd_lag_seconds = CASE
        WHEN c_date_utc IS NULL OR doc_date_time IS NULL THEN NULL
        ELSE CAST(EXTRACT(EPOCH FROM c_date_utc) - EXTRACT(EPOCH FROM doc_date_time) AS BIGINT)
    END;
