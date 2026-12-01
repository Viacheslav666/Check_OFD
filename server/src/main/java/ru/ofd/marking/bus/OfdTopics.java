package ru.ofd.marking.bus;

public final class OfdTopics {
    public static final String RECEIPTS = "ofd.receipts.v1";
    public static final String TARA = "ofd.events.tara.v1";
    public static final String MARKING = "ofd.events.marking.v1";
    public static final String HOURLY = "ofd.metrics.hourly.v1";

    private OfdTopics() {
    }

    public static String key(String rawId, String inn, String fn, Long doc) {
        if (rawId != null && !rawId.isBlank()) {
            return rawId;
        }
        return (inn == null ? "" : inn) + "|" + (fn == null ? "" : fn) + "|" + (doc == null ? "" : doc);
    }
}
