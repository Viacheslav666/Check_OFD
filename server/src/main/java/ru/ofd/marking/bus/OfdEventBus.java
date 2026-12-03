package ru.ofd.marking.bus;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Properties;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.ofd.marking.security.SecretStore;
import ru.ofd.marking.service.SettingsService;

/**
 * Необязательная публикация. Пока переключатель выключен, брокер не открывается и сбор не зависит от Kafka.
 */
@Service
public class OfdEventBus {

    private static final Logger log = LoggerFactory.getLogger(OfdEventBus.class);

    private final SettingsService settings;
    private final SecretStore secrets;
    private final ObjectMapper mapper;
    private volatile KafkaProducer<String, String> producer;
    private volatile String openKey = "";

    public OfdEventBus(SettingsService settings, SecretStore secrets, ObjectMapper mapper) {
        this.settings = settings;
        this.secrets = secrets;
        this.mapper = mapper;
    }

    public void publish(String topic, String key, Map<String, Object> body) {
        if (!settings.flag("kafka_enabled", false)) {
            close();
            return;
        }
        String bootstrap = settings.get("kafka_bootstrap", "");
        if (bootstrap.isBlank()) {
            log.warn("Kafka включена, адрес брокера пуст — сообщение не отправлено");
            return;
        }
        try {
            KafkaProducer<String, String> current = producer(bootstrap);
            current.send(new ProducerRecord<>(topic, key, mapper.writeValueAsString(body)), (meta, ex) -> {
                if (ex != null) {
                    log.warn("Kafka: ошибка публикации в {}, {}", topic, ex.getClass().getSimpleName());
                }
            });
        } catch (Exception e) {
            log.warn("Kafka: не отправлено в {}, {}", topic, e.getClass().getSimpleName());
        }
    }

    private KafkaProducer<String, String> producer(String bootstrap) {
        String protocol = settings.get("kafka_security_protocol", "PLAINTEXT");
        String username = settings.get("kafka_sasl_username", "");
        String signature = bootstrap + "|" + protocol + "|" + username + "|" + secrets.present(SecretStore.KAFKA_PASSWORD);
        KafkaProducer<String, String> current = producer;
        if (current != null && signature.equals(openKey)) {
            return current;
        }
        synchronized (this) {
            if (producer != null && signature.equals(openKey)) {
                return producer;
            }
            close();
            Properties props = new Properties();
            props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
            props.put(ProducerConfig.CLIENT_ID_CONFIG, "ofd-center");
            props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
            props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
            props.put(ProducerConfig.ACKS_CONFIG, "all");
            props.put(ProducerConfig.RETRIES_CONFIG, 3);
            props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 3000);
            props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000);
            if (protocol != null && !protocol.isBlank()) {
                props.put("security.protocol", protocol);
            }
            if (protocol != null && protocol.toUpperCase().contains("SASL")) {
                String password = secrets.get(SecretStore.KAFKA_PASSWORD);
                props.put("sasl.mechanism", "PLAIN");
                props.put("sasl.jaas.config", "org.apache.kafka.common.security.plain.PlainLoginModule required "
                        + "username=\"" + username.replace("\"", "") + "\" password=\""
                        + (password == null ? "" : password.replace("\"", "")) + "\";");
            }
            producer = new KafkaProducer<>(props);
            openKey = signature;
            return producer;
        }
    }

    private void close() {
        KafkaProducer<String, String> current = producer;
        producer = null;
        openKey = "";
        if (current != null) {
            try {
                current.close();
            } catch (Exception ignored) {
            }
        }
    }
}
