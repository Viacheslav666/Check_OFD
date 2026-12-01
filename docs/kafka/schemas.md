# Сообщения Kafka (v2.1)

Поставщик — центр, после записи чека или расчёта часовой сводки. Переключатель `kafka_enabled` по умолчанию выключен: брокер не открывается, сбор чеков от него не зависит. Гарантия at-least-once; потребитель дедуплицирует по ключу.

Ключ сообщения чека и событий — `DocRawId`, а если его нет — `ИНН|ФН|ФД`. Ключ часовой сводки — `from|to` (ISO-8601, границы часа в UTC).

Код маркировки (тег 1163) в топик `ofd.receipts.v1` попадает как JSON позиции. В лог центра он не пишется. Доступ к топику нужно ограничить на брокере.

## `ofd.receipts.v1`

```json
{
  "rawId": "string",
  "inn": "string",
  "fn": "string",
  "docNumber": 0,
  "kktRegNumber": "string",
  "tradePoint": "string",
  "docDateTime": "2026-11-24T16:42:00Z",
  "cDateUtc": "2026-11-24T12:42:30Z",
  "ofdLagSeconds": 30,
  "totalSumKopecks": 0,
  "operationType": "Income",
  "hasMarkedGoods": false,
  "items": [
    {
      "name": "string",
      "priceKopecks": 0,
      "quantity": 0,
      "totalKopecks": 0,
      "subjectType": 0,
      "marked": false,
      "productCode": "{}"
    }
  ]
}
```

## `ofd.events.tara.v1`

Публикуется, если класс не `none`.

```json
{
  "rawId": "string",
  "inn": "string",
  "fn": "string",
  "docNumber": 0,
  "class": "ok | pet_over | beer_over | unknown_volume",
  "beerLiters": 0,
  "petCapacityLiters": 0,
  "petPieces": 0,
  "toleranceLiters": 0.1,
  "underfill": false
}
```

## `ofd.events.marking.v1`

Публикуется для чека без марки или с позицией SubjectType 30/32.

```json
{
  "rawId": "string",
  "inn": "string",
  "fn": "string",
  "docNumber": 0,
  "hasMarkedGoods": false,
  "subjectTypes30or32": [30]
}
```

## `ofd.metrics.hourly.v1`

Та же часовая сводка, что уходит в Matrix (текст). Публикуется и когда Matrix выключен, если включена Kafka.

```json
{
  "from": "2026-11-24T13:00:00Z",
  "to": "2026-11-24T14:00:00Z",
  "text": "ОФД · час ..."
}
```
