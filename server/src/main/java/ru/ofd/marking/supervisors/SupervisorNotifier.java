package ru.ofd.marking.supervisors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.ofd.marking.notify.MatrixSender;
import ru.ofd.marking.security.SecretStore;
import ru.ofd.marking.service.SettingsService;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * Куда отправить сообщение о проблемной точке: в личку её супервайзеру или в общий чат.
 * <ul>
 *   <li>у точки нет активного супервайзера (или маршрутизация выключена) — общий чат, как раньше;</li>
 *   <li>есть — личное сообщение супервайзеру; в общий чат только если включено «дублировать в общий чат»;</li>
 *   <li>личка не доставлена (ошибка сервера) — общий чат, если включён запасной путь;</li>
 *   <li>превышен лимит личных сообщений в час — сообщение откладывается (вернётся следующим проходом).</li>
 * </ul>
 */
@Service
public class SupervisorNotifier {

    private static final Logger log = LoggerFactory.getLogger(SupervisorNotifier.class);

    public static final String KIND_IMMEDIATE = "IMMEDIATE";
    public static final String KIND_DAILY = "DAILY_RATING";

    public enum DmResult { SENT, DUPLICATE, RATE_LIMITED, FAILED }

    private final SupervisorService supervisors;
    private final SupervisorDao dao;
    private final MatrixDirectMessenger direct;
    private final MatrixSender common;
    private final SettingsService settings;
    private final SecretStore secrets;

    public SupervisorNotifier(SupervisorService supervisors, SupervisorDao dao, MatrixDirectMessenger direct,
                              MatrixSender common, SettingsService settings, SecretStore secrets) {
        this.supervisors = supervisors;
        this.dao = dao;
        this.direct = direct;
        this.common = common;
        this.settings = settings;
        this.secrets = secrets;
    }

    public boolean matrixEnabled() {
        return settings.flag("matrix_enabled", false);
    }

    /** Сообщение в общий чат (комната из настроек Matrix). */
    public boolean sendCommon(String text) {
        if (!matrixEnabled()) {
            return false;
        }
        return common.send(settings.get("matrix_homeserver", ""), settings.get("matrix_room_id", ""),
                secrets.get(SecretStore.MATRIX_TOKEN), text);
    }

    /**
     * Срочное сообщение по точке. true — доставлено хотя бы одним путём (тогда вызывающий помечает алерт
     * отправленным); false — не доставлено или отложено лимитом, повторится при следующем проходе.
     */
    public boolean immediate(Long tradePointId, String text, String dedupeKey) {
        if (!matrixEnabled()) {
            return false;
        }
        Optional<Supervisor> sup = supervisors.activeSupervisorFor(tradePointId);
        if (sup.isEmpty()) {
            return sendCommon(text);
        }
        DmResult dm = dm(sup.get(), KIND_IMMEDIATE, dedupeKey, text);
        boolean delivered = dm == DmResult.SENT || dm == DmResult.DUPLICATE;
        if (supervisors.detailsToCommon()) {
            boolean c = sendCommon(text + "\nСупервайзер: " + sup.get().name());
            delivered = delivered || c;
        } else if (dm == DmResult.FAILED && supervisors.fallbackToCommon()) {
            delivered = sendCommon(text + "\n(не доставлено супервайзеру " + sup.get().name() + " в личку)");
        }
        return delivered;
    }

    /** Личное сообщение с защитой от повторов и лимитом в час. */
    public DmResult dm(Supervisor s, String kind, String dedupeKey, String text) {
        if (dao.alreadySent(s.id(), kind, dedupeKey)) {
            return DmResult.DUPLICATE;
        }
        int sentHour = dao.sentSince(s.id(), Instant.now().minus(1, ChronoUnit.HOURS));
        if (sentHour >= supervisors.dmPerHour()) {
            log.warn("Matrix ЛС: лимит {} сообщений в час для супервайзера id={}, отложено", supervisors.dmPerHour(), s.id());
            return DmResult.RATE_LIMITED;
        }
        // свежая запись: комната могла появиться после предыдущей отправки
        Supervisor fresh = dao.supervisor(s.id()).orElse(s);
        boolean ok = direct.send(settings.get("matrix_homeserver", ""), secrets.get(SecretStore.MATRIX_TOKEN), fresh, text);
        if (ok) {
            dao.markSent(s.id(), kind, dedupeKey);
            return DmResult.SENT;
        }
        return DmResult.FAILED;
    }
}
