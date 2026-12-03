package ru.ofd.marking.supervisors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.ofd.marking.service.TradePointRatingService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Дневной «Рейтинг ТТ» каждому супервайзеру в личку: только его проблемные точки. */
@Service
public class SupervisorDigest {

    private static final Logger log = LoggerFactory.getLogger(SupervisorDigest.class);

    private final SupervisorService supervisors;
    private final SupervisorNotifier notifier;
    private final TradePointRatingService rating;

    public SupervisorDigest(SupervisorService supervisors, SupervisorNotifier notifier, TradePointRatingService rating) {
        this.supervisors = supervisors;
        this.notifier = notifier;
        this.rating = rating;
    }

    /** Тексты по супервайзерам (id → текст), только у кого есть проблемные точки. */
    public Map<Long, String> texts(Instant from, Instant to, String dayLabel) {
        Map<Long, String> out = new LinkedHashMap<>();
        if (!supervisors.routingEnabled()) {
            return out;
        }
        double threshold = supervisors.problemPercent();
        List<Map<String, Object>> all = rating.byTradePoint(from, to, null, null, null);
        for (Supervisor s : supervisors.supervisors()) {
            if (!s.active()) {
                continue;
            }
            List<Map<String, Object>> mine = all.stream().filter(r -> s.id().equals(r.get("supervisorId"))).toList();
            List<Map<String, Object>> problems = mine.stream()
                    .filter(r -> TradePointRatingService.isProblem(r, threshold)).toList();
            if (problems.isEmpty()) {
                continue;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("Рейтинг ТТ за ").append(dayLabel).append(" — ваши точки: проблемных ")
                    .append(problems.size()).append(" из ").append(mine.size()).append('\n');
            sb.append(String.format(Locale.ROOT, "Проблемная точка: без марки от %.0f%% или тара не сходится.%n", threshold));
            List<String> lines = new ArrayList<>();
            int limit = 30;
            for (Map<String, Object> r : problems) {
                if (lines.size() >= limit) {
                    break;
                }
                lines.add(TradePointRatingService.ratingLine(r));
            }
            sb.append(String.join("\n", lines));
            if (problems.size() > limit) {
                sb.append("\n… и ещё ").append(problems.size() - limit);
            }
            sb.append("\nМесто — в общем рейтинге всех ТТ (1 — худшая).");
            out.put(s.id(), sb.toString());
        }
        return out;
    }

    /** Разослать за день. Повторно в тот же день одному супервайзеру не шлётся. Возвращает число отправленных. */
    public int send(Instant from, Instant to, String day) {
        if (!notifier.matrixEnabled()) {
            return 0;
        }
        int sent = 0;
        for (Map.Entry<Long, String> e : texts(from, to, day).entrySet()) {
            Supervisor s = supervisors.find(e.getKey()).orElse(null);
            if (s == null) {
                continue;
            }
            SupervisorNotifier.DmResult r = notifier.dm(s, SupervisorNotifier.KIND_DAILY, day, e.getValue());
            if (r == SupervisorNotifier.DmResult.SENT) {
                sent++;
            } else if (r == SupervisorNotifier.DmResult.FAILED && supervisors.fallbackToCommon()) {
                notifier.sendCommon("Не доставлено супервайзеру " + s.name() + " в личку:\n" + e.getValue());
            }
        }
        if (sent > 0) {
            log.info("Matrix ЛС: дневной рейтинг отправлен супервайзерам: {}", sent);
        }
        return sent;
    }
}
