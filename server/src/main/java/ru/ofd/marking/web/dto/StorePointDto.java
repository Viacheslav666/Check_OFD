package ru.ofd.marking.web.dto;

import java.util.List;

public record StorePointDto(
        Long id,
        String supervisorName,
        String entrepreneur,
        String label,
        String settlement,
        Integer storeNo,
        String hostCode,
        String hostName,
        List<String> tradePoints) {
}
