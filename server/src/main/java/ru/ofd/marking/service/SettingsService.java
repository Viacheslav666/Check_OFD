package ru.ofd.marking.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.config.AppProperties;
import ru.ofd.marking.domain.entity.AppSetting;
import ru.ofd.marking.domain.repo.AppSettingRepository;

@Service
public class SettingsService {

    public static final String WORST_THRESHOLD = "worst_threshold_percent";
    public static final String DEFAULT_PERIOD_DAYS = "default_period_days";

    private static final Set<String> SECRET_KEYS = Set.of(
            "matrix_token", "rdp_password", "kafka_sasl_password", "ofd_api_key", "password", "token");

    private final AppSettingRepository repo;
    private final AppProperties appProperties;

    public SettingsService(AppSettingRepository repo, AppProperties appProperties) {
        this.repo = repo;
        this.appProperties = appProperties;
    }

    public Map<String, String> all() {
        Map<String, String> map = new HashMap<>();
        repo.findAll().forEach(s -> map.put(s.getKey(), s.getValue()));
        map.putIfAbsent(WORST_THRESHOLD, String.valueOf(appProperties.getDefaultWorstThresholdPercent()));
        map.putIfAbsent(DEFAULT_PERIOD_DAYS, "30");
        return map;
    }

    public double worstThreshold() {
        return Double.parseDouble(all().getOrDefault(WORST_THRESHOLD, "25.0"));
    }

    public String get(String key, String fallback) {
        String value = all().get(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    public boolean flag(String key, boolean fallback) {
        String value = all().get(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return "true".equalsIgnoreCase(value) || "1".equals(value);
    }

    public BigDecimal decimal(String key, String fallback) {
        try {
            return new BigDecimal(get(key, fallback).trim());
        } catch (Exception e) {
            return new BigDecimal(fallback);
        }
    }

    public int integer(String key, int fallback) {
        try {
            return Integer.parseInt(get(key, Integer.toString(fallback)).trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    @Transactional
    public Map<String, String> update(Map<String, String> patch) {
        for (var e : patch.entrySet()) {
            if (e.getKey() != null && SECRET_KEYS.contains(e.getKey().toLowerCase(Locale.ROOT))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Секреты не сохраняются в открытых настройках");
            }
            AppSetting s = repo.findById(e.getKey()).orElseGet(AppSetting::new);
            s.setKey(e.getKey());
            s.setValue(e.getValue());
            s.setUpdatedAt(Instant.now());
            repo.save(s);
        }
        return all();
    }
}
