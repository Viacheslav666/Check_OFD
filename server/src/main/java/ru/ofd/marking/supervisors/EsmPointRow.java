package ru.ofd.marking.supervisors;

/**
 * Касса/точка из монитора ЕСМ (или из файла выгрузки).
 * key — устойчивый ключ: ЗН, а если его нет — «кабинет|название|адрес».
 */
public record EsmPointRow(String accountName, String name, String model, String address, String serialNumber,
                          String fnNumber, String hostname, String supervisorName, String supervisorMatrixId) {

    public String key() {
        String zn = AddressNorm.serial(serialNumber);
        if (!zn.isEmpty()) {
            return "zn:" + zn;
        }
        String raw = (nz(accountName) + "|" + nz(name) + "|" + nz(address)).toLowerCase(java.util.Locale.ROOT)
                .replaceAll("\\s+", " ").trim();
        return raw.length() > 250 ? raw.substring(0, 250) : raw;
    }

    public EsmPointRow withSupervisor(String supName, String matrixId) {
        return new EsmPointRow(accountName, name, model, address, serialNumber, fnNumber, hostname, supName, matrixId);
    }

    static String nz(String s) {
        return s == null ? "" : s.trim();
    }
}
