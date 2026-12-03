package ru.ofd.marking.domain.tara;

/** Класс сверки литров разлива и ёмкости ПЭТ. {@code NONE} в сверке объёмов не участвует. */
public enum TaraClass {
    NONE("none"),
    OK("ok"),
    PET_OVER("pet_over"),
    BEER_OVER("beer_over"),
    UNKNOWN_VOLUME("unknown_volume");

    private final String wire;

    TaraClass(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    public static TaraClass fromWire(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        for (TaraClass c : values()) {
            if (c.wire.equalsIgnoreCase(value) || c.name().equalsIgnoreCase(value)) {
                return c;
            }
        }
        return null;
    }
}
