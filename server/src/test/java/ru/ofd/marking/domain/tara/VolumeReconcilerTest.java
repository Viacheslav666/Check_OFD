package ru.ofd.marking.domain.tara;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class VolumeReconcilerTest {

    private final VolumeReconciler reconciler = new VolumeReconciler();
    private final VolumeCatalog volumes = new VolumeCatalog(YakovlevCatalog.volumeRules());
    private final DraftClassifier drafts = new DraftClassifier(YakovlevCatalog.draftRules());

    @Test
    void pricePairNotPriceAlone() {
        assertThat(volumes.litersPerBottle(YakovlevCatalog.INN, "пэт бут", 21L)).isEqualByComparingTo("2");
        assertThat(volumes.litersPerBottle(YakovlevCatalog.INN, "пэт бутл", 21L)).isEqualByComparingTo("1.5");
        assertThat(volumes.litersPerBottle(YakovlevCatalog.INN, "пэт бут", 2100L)).isEqualByComparingTo("2");
        assertThat(volumes.litersPerBottle("000000000000", "пэт бут", 18L)).isNull();
    }

    @Test
    void examplesFromVolumeNote() {
        assertClass(31782L, List.of(line("пэт бут", 24, 80)), TaraClass.PET_OVER, "240");
        assertClass(8557L, List.of(line("жигулевское", 100, 15), line("пэт бутл", 21, 20)), TaraClass.PET_OVER, "15");
        assertClass(16202L, List.of(line("пэт бут", 18, 15)), TaraClass.PET_OVER, "15");
        assertClass(31877L, List.of(line("пэт бут", 24, 3)), TaraClass.PET_OVER, "9");
        assertClass(18940L, List.of(line("пэт бут", 21, 4)), TaraClass.PET_OVER, "8");
        assertClass(8853L, List.of(line("пэт бутл", 21, 5)), TaraClass.PET_OVER, "7.5");
        assertClass(13617L, List.of(
                line("жигулевское", 100, 27),
                line("пэт 0,5л", 7, 5),
                line("пэт бут", 24, 9),
                line("пэт бут", 21, 2)), TaraClass.PET_OVER, "6.5");
        assertClass(32507L, List.of(
                line("жигулевское", 100, 1),
                line("пэт 0,5л", 7, 2),
                line("пэт бут", 21, 3)), TaraClass.PET_OVER, "6");
        assertClass(31575L, List.of(line("жигулевское", 100, "16.5")), TaraClass.BEER_OVER, "-16.5");
        assertClass(8558L, List.of(line("бочонок", 100, 15)), TaraClass.BEER_OVER, "-15");
        assertClass(31720L, List.of(line("шихан", 100, 15), line("пэт бут", 24, 2)), TaraClass.BEER_OVER, "-9");
    }

    @Test
    void fd31782IsImmediatePetOver() {
        TaraOutcome out = reconcile(List.of(line("ПЭТ Бут", 2400, 80)));
        assertThat(out.taraClass()).isEqualTo(TaraClass.PET_OVER);
        assertThat(out.petCapacityLiters()).isEqualByComparingTo("240");
        assertThat(out.beerLiters()).isEqualByComparingTo("0");
        assertThat(out.immediate(new BigDecimal("10"))).isTrue();
    }

    @Test
    void matchingVolumesAreOk() {
        assertThat(reconcile(List.of(line("витязь", 90, 1), line("пэт бут", 18, 1))).taraClass()).isEqualTo(TaraClass.OK);
        assertThat(reconcile(List.of(line("пиво витязь", 70, 1))).taraClass()).isEqualTo(TaraClass.NONE);
        assertThat(reconcile(List.of(line("жигулевское", 90, 1), line("пэт бут", 18, 1))).taraClass()).isEqualTo(TaraClass.OK);
        assertThat(reconcile(List.of(line("венское 5", 90, "1.5"), line("пэт бутл", 21, 1))).taraClass()).isEqualTo(TaraClass.OK);
        assertThat(reconcile(List.of(line("стаут 3", 90, 3), line("пэт бутл", 21, 2))).taraClass()).isEqualTo(TaraClass.OK);
        assertThat(reconcile(List.of(line("пасека", 90, 3), line("пэт бут", 24, 1))).taraClass()).isEqualTo(TaraClass.OK);
        // 5,2 л и две бутылки (2+3 л): разница ровно 0,2 = допуск. Десятичное «≤» — ok.
        assertThat(reconcile(List.of(line("бочонок", 100, "5.2"), line("пэт бут", 24, 1), line("пэт бут", 21, 1)))
                .taraClass()).isEqualTo(TaraClass.OK);
        TaraOutcome near = reconcile(List.of(line("жигулевское", 90, "1.05"), line("пэт бут", 18, 1)));
        assertThat(near.taraClass()).isEqualTo(TaraClass.OK);
        TaraOutcome far = reconcile(List.of(line("жигулевское", 90, "1.2"), line("пэт бут", 18, 1)));
        assertThat(far.taraClass()).isEqualTo(TaraClass.BEER_OVER);
    }

    @Test
    void packagedBeerAndSnackAreNotDraftOrPet() {
        TaraOutcome bottled = reconcile(List.of(line("пиво жигулевское", 80, 1), line("балтика 7", 90, 1)));
        assertThat(bottled.taraClass()).isEqualTo(TaraClass.NONE);
        TaraOutcome draftQty = reconcile(List.of(line("пиво жигулевское", 80, 2)));
        assertThat(draftQty.taraClass()).isEqualTo(TaraClass.BEER_OVER);
        TaraOutcome snack = reconcile(List.of(line("тара для снек", 10, 1), line("пакет", 5, 1)));
        assertThat(snack.taraClass()).isEqualTo(TaraClass.NONE);
        TaraOutcome unknown = reconcile(List.of(line("пэт бут", 99, 1)));
        assertThat(unknown.taraClass()).isEqualTo(TaraClass.UNKNOWN_VOLUME);
    }

    @Test
    void underfillStaysPetOverUntilSwitch() {
        List<TaraLine> lines = List.of(line("жигулевское", 90, "2.6"), line("пэт бут", 24, 1));
        assertThat(reconcile(lines).taraClass()).isEqualTo(TaraClass.PET_OVER);
        TaraOutcome asOk = reconciler.reconcile(YakovlevCatalog.INN, lines, volumes, drafts,
                new TaraSettings(new BigDecimal("0.1"), true));
        assertThat(asOk.taraClass()).isEqualTo(TaraClass.OK);
        assertThat(asOk.underfill()).isTrue();
    }

    @Test
    void fullYakovlevExportMatchesDecimalClasses() throws Exception {
        Path csv = yakovlevCsv();
        Assumptions.assumeTrue(csv != null && Files.isRegularFile(csv),
                "Репозиторий публичный: CSV не коммитится. Задайте YAKOVLEV_POSITIONS на файл doc;name;price;qty");
        Map<String, List<TaraLine>> byDoc = new LinkedHashMap<>();
        List<String[]> rows = readSemicolon(Files.readString(csv));
        for (String[] p : rows) {
            if (p.length < 4 || p[0].isBlank() || p[0].startsWith("doc") || p[0].startsWith("\uFEFFdoc")) {
                continue;
            }
            BigDecimal price = new BigDecimal(p[2].trim().replace(',', '.'));
            byDoc.computeIfAbsent(p[0].trim(), k -> new ArrayList<>())
                    .add(new TaraLine(p[1], price.longValue(), new BigDecimal(p[3].trim().replace(',', '.'))));
        }
        int ok = 0;
        int pet = 0;
        int beer = 0;
        int other = 0;
        for (List<TaraLine> lines : byDoc.values()) {
            switch (reconcile(lines).taraClass()) {
                case OK -> ok++;
                case PET_OVER -> pet++;
                case BEER_OVER -> beer++;
                default -> other++;
            }
        }
        assertThat(byDoc).hasSize(3953);
        assertThat(other).as("чеки без разлива и без ПЭТ").isEqualTo(3953 - 2519);
        // volume_match.py на float даёт ok 2127 / beer_over 207 / pet_over 185.
        // На 32 чеках |пиво − ПЭТ| ровно равно допуску 0,1×бутылок (например 5,2 л и 5,0 л при двух бутылках).
        // float("5.2") − 5 чуть больше 0,2, поэтому скрипт ставит beer_over. Десятичное «≤ допуск» ставит ok.
        assertThat(ok).isEqualTo(2159);
        assertThat(pet).isEqualTo(185);
        assertThat(beer).isEqualTo(175);
    }

    /** Кавычки и перевод строки внутри наименования (сигареты) не режут запись. */
    private static List<String[]> readSemicolon(String text) {
        List<String[]> rows = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ';') {
                fields.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n') {
                fields.add(cell.toString());
                cell.setLength(0);
                rows.add(fields.toArray(String[]::new));
                fields = new ArrayList<>();
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        if (!cell.isEmpty() || !fields.isEmpty()) {
            fields.add(cell.toString());
            rows.add(fields.toArray(String[]::new));
        }
        return rows;
    }

    /** Публичный репозиторий: файл читается из YAKOVLEV_POSITIONS, иначе из test/resources, если его положили локально. */
    static Path yakovlevCsv() {
        String env = System.getenv("YAKOVLEV_POSITIONS");
        if (env != null && !env.isBlank()) {
            return Path.of(env);
        }
        Path bundled = Path.of("src/test/resources/tara/yakovlev-positions.csv");
        return Files.isRegularFile(bundled) ? bundled : null;
    }

    private void assertClass(long doc, List<TaraLine> lines, TaraClass expected, String saldo) {
        TaraOutcome out = reconcile(lines);
        assertThat(out.taraClass()).as("ФД " + doc).isEqualTo(expected);
        assertThat(out.gapLiters()).as("ФД " + doc).isEqualByComparingTo(saldo);
    }

    private TaraOutcome reconcile(List<TaraLine> lines) {
        return reconciler.reconcile(YakovlevCatalog.INN, lines, volumes, drafts, TaraSettings.defaults());
    }

    private static TaraLine line(String name, long rubles, int qty) {
        return new TaraLine(name, rubles, BigDecimal.valueOf(qty));
    }

    private static TaraLine line(String name, long rubles, String qty) {
        return new TaraLine(name, rubles, new BigDecimal(qty));
    }
}
