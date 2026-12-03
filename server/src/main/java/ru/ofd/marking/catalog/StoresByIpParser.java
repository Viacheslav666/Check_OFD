package ru.ofd.marking.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Книга «Магазины по ИП»: в колонке заголовок «ИП Фамилия», ниже адреса точек.
 * Супервайзер точки — этот ИП. Хост берётся из той же схемы, что DNS NetBird
 * ({@code galyatkin-neft1.netbird.selfhosted}).
 */
public final class StoresByIpParser {

    static final String HOST_SUFFIX = ".netbird.selfhosted";

    private static final Pattern HEADER = Pattern.compile("(?iu)^\\s*ип\\s+(\\p{L}+)\\s*(.*)$");

    public List<ParsedStore> parse(InputStream in) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(in)) {
            DataFormatter fmt = new DataFormatter();
            List<List<Draft>> sheets = new ArrayList<>();
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                sheets.add(readColumnGroups(wb.getSheetAt(i), fmt));
            }
            int catalogIdx = 0;
            for (int i = 1; i < sheets.size(); i++) {
                if (sheets.get(i).size() > sheets.get(catalogIdx).size()) {
                    catalogIdx = i;
                }
            }
            List<Draft> drafts = new ArrayList<>(sheets.get(catalogIdx));
            if (drafts.isEmpty()) {
                throw new IllegalArgumentException("В книге нет колонок «ИП …» с адресами точек");
            }
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                if (i == catalogIdx) {
                    continue;
                }
                attachAliases(drafts, wb.getSheetAt(i), fmt);
            }
            List<String> unknown = drafts.stream()
                    .filter(d -> d.parts == null)
                    .map(d -> d.label)
                    .toList();
            if (!unknown.isEmpty()) {
                throw new IllegalArgumentException("Не распознан населённый пункт: " + unknown);
            }
            return assignHosts(drafts);
        }
    }

    private static List<Draft> readColumnGroups(Sheet sheet, DataFormatter fmt) {
        int lastRow = sheet.getLastRowNum();
        int lastCol = 0;
        for (int r = 0; r <= lastRow; r++) {
            Row row = sheet.getRow(r);
            if (row != null && row.getLastCellNum() > lastCol) {
                lastCol = row.getLastCellNum();
            }
        }
        List<Draft> out = new ArrayList<>();
        for (int c = 0; c < lastCol; c++) {
            String supervisor = null;
            String entrepreneur = null;
            for (int r = 0; r <= lastRow; r++) {
                String value = cell(sheet, r, c, fmt);
                if (value.isBlank()) {
                    continue;
                }
                Header header = header(value);
                if (header != null) {
                    supervisor = header.supervisor();
                    entrepreneur = header.entrepreneur();
                    continue;
                }
                if (supervisor != null) {
                    String label = cleanLabel(value);
                    if (!label.isBlank()) {
                        out.add(new Draft(supervisor, entrepreneur, label));
                    }
                }
            }
        }
        return out;
    }

    private static void attachAliases(List<Draft> drafts, Sheet sheet, DataFormatter fmt) {
        int lastRow = sheet.getLastRowNum();
        for (int r = 0; r <= lastRow; r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }
            String supervisor = null;
            String storeText = null;
            int lastCol = row.getLastCellNum();
            for (int c = 0; c < lastCol; c++) {
                String value = cell(sheet, r, c, fmt);
                if (value.isBlank()) {
                    continue;
                }
                Header header = header(value);
                if (header != null) {
                    supervisor = header.supervisor();
                    continue;
                }
                if (storeText == null) {
                    String label = cleanLabel(value);
                    if (StoreLabels.parse(label) != null) {
                        storeText = label;
                    }
                }
            }
            if (supervisor != null && storeText != null) {
                attachAlias(drafts, supervisor, storeText);
            }
        }
    }

    private static void attachAlias(List<Draft> drafts, String supervisor, String aliasLabel) {
        StoreLabels.LabelParts alias = StoreLabels.parse(aliasLabel);
        if (alias == null) {
            return;
        }
        List<Draft> candidates = drafts.stream()
                .filter(d -> d.supervisor.equals(supervisor))
                .filter(d -> d.parts.settlementCode().equals(alias.settlementCode()))
                .filter(d -> Objects.equals(d.parts.storeNo(), alias.storeNo()))
                .toList();
        Draft target = null;
        if (candidates.size() == 1) {
            target = candidates.get(0);
        } else if (candidates.size() > 1) {
            int bestHits = 0;
            for (Draft candidate : candidates) {
                int hits = 0;
                for (String token : alias.streetTokens()) {
                    if (candidate.streetTokens.contains(token)) {
                        hits++;
                    }
                }
                if (hits > bestHits) {
                    bestHits = hits;
                    target = candidate;
                } else if (hits == bestHits) {
                    target = null;
                }
            }
            if (bestHits == 0) {
                target = null;
            }
        }
        if (target == null || TextNorm.norm(target.label).equals(TextNorm.norm(aliasLabel))) {
            return;
        }
        target.aliasLabels.add(aliasLabel);
        for (String token : alias.streetTokens()) {
            if (!target.streetTokens.contains(token)) {
                target.streetTokens.add(token);
            }
        }
        for (Integer house : alias.houseNumbers()) {
            if (!target.houseNumbers.contains(house)) {
                target.houseNumbers.add(house);
            }
        }
    }

    private static List<ParsedStore> assignHosts(List<Draft> drafts) {
        Map<String, List<Draft>> groups = new LinkedHashMap<>();
        for (Draft draft : drafts) {
            String latin = TextNorm.translit(draft.supervisor);
            String code = draft.parts.settlementCode()
                    + (draft.parts.storeNo() == null ? "" : Integer.toString(draft.parts.storeNo()));
            // В DNS точка Гарчева «Новокуйбышевск 4» записана как garchev-novok, без номера.
            if ("garchev".equals(latin) && "novok".equals(draft.parts.settlementCode())
                    && Integer.valueOf(4).equals(draft.parts.storeNo())) {
                code = "novok";
            }
            draft.latin = latin;
            draft.baseCode = code;
            groups.computeIfAbsent(latin + "|" + code, k -> new ArrayList<>()).add(draft);
        }
        for (List<Draft> group : groups.values()) {
            if (group.size() == 1) {
                group.get(0).hostCode = group.get(0).baseCode;
                continue;
            }
            for (Draft draft : group) {
                draft.hostCode = draft.baseCode + "-" + streetSlug(draft);
            }
            dedupe(group);
        }
        List<ParsedStore> stores = new ArrayList<>();
        List<String> hosts = new ArrayList<>();
        for (Draft draft : drafts) {
            String hostName = draft.latin + "-" + draft.hostCode + HOST_SUFFIX;
            if (hosts.contains(hostName)) {
                throw new IllegalArgumentException("Повторяется хост " + hostName + " для «" + draft.label + "»");
            }
            hosts.add(hostName);
            String aliases = String.join("\n", draft.aliasLabels);
            stores.add(new ParsedStore(
                    null,
                    draft.supervisor,
                    draft.entrepreneur,
                    draft.label,
                    draft.parts.settlementPhrase(),
                    draft.parts.storeNo(),
                    draft.hostCode,
                    hostName,
                    draft.latin + " " + draft.hostCode,
                    aliases,
                    TextNorm.norm(draft.supervisor) + "|" + TextNorm.norm(draft.label),
                    List.copyOf(draft.parts.settlementPhrases()),
                    List.copyOf(draft.streetTokens),
                    List.copyOf(draft.houseNumbers)));
        }
        return stores;
    }

    private static void dedupe(List<Draft> group) {
        Map<String, List<Draft>> byCode = new LinkedHashMap<>();
        for (Draft draft : group) {
            byCode.computeIfAbsent(draft.hostCode, k -> new ArrayList<>()).add(draft);
        }
        for (List<Draft> same : byCode.values()) {
            if (same.size() < 2) {
                continue;
            }
            int n = 2;
            for (Draft draft : same) {
                String house = draft.houseNumbers.isEmpty() ? "" : Integer.toString(draft.houseNumbers.get(0));
                draft.hostCode = draft.hostCode + (house.isEmpty() ? "-" + n : house);
                n++;
            }
        }
    }

    private static String streetSlug(Draft draft) {
        String token = draft.parts.streetTokens().isEmpty() ? "" : draft.parts.streetTokens().get(0);
        String slug = TextNorm.translit(token).replaceAll("[^a-z0-9]", "");
        if (slug.length() > 5) {
            slug = slug.substring(0, 5);
        }
        if (slug.isEmpty()) {
            slug = draft.houseNumbers.isEmpty() ? "x" : "h" + draft.houseNumbers.get(0);
        }
        return slug;
    }

    static String cleanLabel(String value) {
        String t = value.replace('\u00A0', ' ').trim();
        t = t.replaceAll("\\s+", " ");
        t = t.replaceAll("\\s+,", ",");
        t = t.replaceAll("\\)+\\s*$", "").trim();
        return t.replaceAll("\\s+", " ").trim();
    }

    private static Header header(String value) {
        Matcher m = HEADER.matcher(value.trim());
        if (!m.matches()) {
            return null;
        }
        String surname = TextNorm.capitalize(m.group(1));
        String rest = m.group(2).replaceAll("(?iu)\\(\\s*\\d+\\s*\\)", " ").trim();
        rest = rest.replaceAll("\\s+", " ");
        StringBuilder entrepreneur = new StringBuilder("ИП ").append(surname);
        if (!rest.isBlank()) {
            for (String part : rest.split(" ")) {
                entrepreneur.append(' ');
                if (part.indexOf('.') >= 0) {
                    entrepreneur.append(part.toUpperCase(java.util.Locale.forLanguageTag("ru")));
                } else {
                    entrepreneur.append(TextNorm.capitalize(part));
                }
            }
        }
        return new Header(surname, entrepreneur.toString());
    }

    private static String cell(Sheet sheet, int rowIdx, int col, DataFormatter fmt) {
        Row row = sheet.getRow(rowIdx);
        if (row == null) {
            return "";
        }
        Cell cell = row.getCell(col);
        if (cell == null) {
            return "";
        }
        return fmt.formatCellValue(cell).trim();
    }

    private record Header(String supervisor, String entrepreneur) {
    }

    private static final class Draft {
        private final String supervisor;
        private final String entrepreneur;
        private final String label;
        private final StoreLabels.LabelParts parts;
        private final List<String> streetTokens = new ArrayList<>();
        private final List<Integer> houseNumbers = new ArrayList<>();
        private final List<String> aliasLabels = new ArrayList<>();
        private String latin;
        private String baseCode;
        private String hostCode;

        private Draft(String supervisor, String entrepreneur, String label) {
            this.supervisor = supervisor;
            this.entrepreneur = entrepreneur;
            this.label = label;
            this.parts = StoreLabels.parse(label);
            if (parts != null) {
                streetTokens.addAll(parts.streetTokens());
                houseNumbers.addAll(parts.houseNumbers());
            }
        }
    }
}
