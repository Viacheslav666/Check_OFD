package ru.ofd.marking.web.dto;

public record TradePointStatsDto(
        Long tradePointId, String displayName, String address, String place,
        String supervisorName, String catalogLabel, String hostName,
        long totalReceipts, long markedReceipts, double markedPercent) {}
