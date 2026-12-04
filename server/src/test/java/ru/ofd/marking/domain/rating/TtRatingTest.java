package ru.ofd.marking.domain.rating;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.ofd.marking.domain.ProductGroup;

class TtRatingTest {

    private static final Map<Long, TtRating.TradePointInfo> POINTS = Map.of(
            1L, new TtRating.TradePointInfo(1L, "Самара, Ленина 1", "Самара, Ленина 1", "магазин"),
            2L, new TtRating.TradePointInfo(2L, "Тольятти, Мира 2", "Тольятти, Мира 2", "магазин"),
            3L, new TtRating.TradePointInfo(3L, "Сызрань, Гая 3", "Сызрань, Гая 3", "магазин"),
            4L, new TtRating.TradePointInfo(4L, "Отрадный, Сад 4", "Отрадный, Сад 4", "киоск"));

    private static TtRating.Facts facts() {
        return new TtRating.Facts(
                List.of(
                        new TtRating.ReceiptFact(1L, "111", 100, 60, 1_000_000),
                        new TtRating.ReceiptFact(2L, "111", 50, 45, 500_050),
                        new TtRating.ReceiptFact(3L, "222", 80, 10, 300_000),
                        new TtRating.ReceiptFact(4L, "222", 10, 0, 10_000)),
                List.of(
                        // ТТ1: 20 пива, 15 с маркой → 25 % без марки
                        new TtRating.ItemFact(1L, "111", ProductGroup.BEER, 20, 15),
                        new TtRating.ItemFact(1L, "111", ProductGroup.BAKALEYA, 500, 0),
                        // ТТ2: 10 пива + 10 табака, 19 с маркой → 5 %
                        new TtRating.ItemFact(2L, "111", ProductGroup.BEER, 10, 9),
                        new TtRating.ItemFact(2L, "111", ProductGroup.TOBACCO, 10, 10),
                        // ТТ3: 40 % без марки (молочка), разливное в рейтинг не входит
                        new TtRating.ItemFact(3L, "222", ProductGroup.DAIRY, 10, 6),
                        new TtRating.ItemFact(3L, "222", ProductGroup.DRAFT_BEER, 300, 0),
                        // ТТ4: продаёт только прочее → без места
                        new TtRating.ItemFact(4L, "222", ProductGroup.OTHER, 12, 0)),
                List.of(new TtRating.TaraFact(1L, "111", "pet_over", 3),
                        new TtRating.TaraFact(3L, "222", "beer_over", 2)),
                List.of(new TtRating.KktFact(1L, "0001"), new TtRating.KktFact(1L, "0002"),
                        new TtRating.KktFact(3L, "0003")),
                List.of(
                        // те же доли, что у позиций: 5/20, 1/20, 4/10 — чтобы место не путали с детализацией по позициям
                        new TtRating.MarkableReceiptFact(1L, "111", 20, 5),
                        new TtRating.MarkableReceiptFact(2L, "111", 20, 1),
                        new TtRating.MarkableReceiptFact(3L, "222", 10, 4)));
    }

    private static List<TtRating.Row> rows() {
        return TtRating.byTradePoint(facts(), POINTS, TtRating.DEFAULT_MARKED_GROUPS,
                inn -> "111".equals(inn) ? "ИП Малахов" : "ИНН " + inn);
    }

    @Test
    void ranksWorstFirstByShareOfUnmarkedReceipts() {
        List<Map<String, Object>> out = rows().stream().map(TtRating.Row::toMap).toList();
        // ТТ4: 10/10 = 100 %, ТТ3: 70/80 = 87,5 %, ТТ1: 40/100 = 40 %, ТТ2: 5/50 = 10 %
        assertThat(out).extracting(m -> m.get("tradePointId")).containsExactly(4L, 3L, 1L, 2L);
        assertThat(out).extracting(m -> m.get("rank")).containsExactly(1, 2, 3, 4);
        assertThat(out.get(0).get("unmarkedPercent")).isEqualTo(100.0);
        assertThat(out.get(1).get("unmarkedPercent")).isEqualTo(87.5);
        assertThat(out.get(2).get("unmarkedPercent")).isEqualTo(40.0);
        assertThat(out.get(3).get("unmarkedPercent")).isEqualTo(10.0);
        assertThat(out.get(2).get("plainReceipts")).isEqualTo(40L);
    }

    @Test
    void rowCarriesNameAddressKktOrgAndExistingMetrics() {
        Map<String, Object> tt1 = rows().get(2).toMap();
        assertThat(tt1.get("tradePoint")).isEqualTo("Самара, Ленина 1");
        assertThat(tt1.get("address")).isEqualTo("Самара, Ленина 1");
        assertThat(tt1.get("kkts")).isEqualTo("0001, 0002");
        assertThat(tt1.get("orgName")).isEqualTo("ИП Малахов");
        assertThat(tt1.get("receipts")).isEqualTo(100L);
        assertThat(tt1.get("markedReceipts")).isEqualTo(60L);
        assertThat(tt1.get("plainReceipts")).isEqualTo(40L);
        assertThat(tt1.get("markedReceiptsPercent")).isEqualTo(60.0);
        assertThat(tt1.get("markedGroupReceipts")).isEqualTo(20L);
        assertThat(tt1.get("unmarkedGroupReceipts")).isEqualTo(5L);
        assertThat(tt1.get("markedGroupItems")).isEqualTo(20L);
        assertThat(tt1.get("unmarkedItems")).isEqualTo(5L);
        assertThat(tt1.get("beerItems")).isEqualTo(20L);
        assertThat(tt1.get("beerUnmarked")).isEqualTo(5L);
        assertThat(tt1.get("petOver")).isEqualTo(3L);
        assertThat(tt1.get("revenueRub").toString()).isEqualTo("10000.00");
    }

    @Test
    void bestFirstKeepsUnratedAtTheEnd() {
        List<TtRating.Row> sorted = TtRating.sort(rows(), "unmarkedPercent", "asc");
        assertThat(sorted).extracting(TtRating.Row::tradePointId).containsExactly(2L, 1L, 3L, 4L);
        // место не меняется от сортировки таблицы
        assertThat(sorted).extracting(TtRating.Row::rank).containsExactly(4, 3, 2, 1);
    }

    @Test
    void sortsByAnyColumn() {
        assertThat(TtRating.sort(rows(), "receipts", "desc")).extracting(TtRating.Row::tradePointId)
                .containsExactly(1L, 3L, 2L, 4L);
        assertThat(TtRating.sort(rows(), "tradePoint", "asc")).extracting(TtRating.Row::tradePointId)
                .containsExactly(4L, 1L, 3L, 2L);
        assertThat(TtRating.sort(rows(), "rank", "asc")).extracting(TtRating.Row::tradePointId)
                .containsExactly(4L, 3L, 1L, 2L);
        assertThat(TtRating.sort(rows(), "plainReceipts", "desc")).extracting(TtRating.Row::tradePointId)
                .containsExactly(3L, 1L, 4L, 2L);
        assertThatThrownBy(() -> TtRating.sort(rows(), "drop table", "asc"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void customMarkedGroupsChangeOnlyDetailColumns() {
        // доля считается по всем чекам, список групп меняет только детализацию
        TtRating.Facts beerFacts = new TtRating.Facts(
                facts().receipts(), facts().items(), facts().tara(), facts().kkts(),
                List.of(new TtRating.MarkableReceiptFact(1L, "111", 20, 5),
                        new TtRating.MarkableReceiptFact(2L, "111", 10, 1)));
        List<TtRating.Row> beerOnly = TtRating.byTradePoint(beerFacts, POINTS, List.of(ProductGroup.BEER), i -> i);
        assertThat(beerOnly).extracting(TtRating.Row::tradePointId).containsExactly(4L, 3L, 1L, 2L);
        assertThat(beerOnly.get(2).toMap().get("unmarkedPercent")).isEqualTo(40.0);
        assertThat(beerOnly.get(1).toMap().get("markedGroupItems")).isEqualTo(0L);
        assertThat(beerOnly.get(1).rank()).isEqualTo(2);
    }

    @Test
    void unmarkedPercentUsesReceiptsNotItems() {
        // 8 позиций, 4 без марки (50 %), но только 1 чек из 4 полностью без марки (25 %)
        TtRating.Facts mixed = new TtRating.Facts(
                List.of(new TtRating.ReceiptFact(1L, "111", 4, 3, 40_000)),
                List.of(new TtRating.ItemFact(1L, "111", ProductGroup.BEER, 8, 4)),
                List.of(),
                List.of(),
                List.of(new TtRating.MarkableReceiptFact(1L, "111", 4, 1)));
        Map<String, Object> row = TtRating.byTradePoint(mixed, POINTS, TtRating.DEFAULT_MARKED_GROUPS, i -> i)
                .get(0).toMap();
        assertThat(row.get("unmarkedItems")).isEqualTo(4L);
        assertThat(row.get("markedGroupItems")).isEqualTo(8L);
        assertThat(row.get("markedGroupReceipts")).isEqualTo(4L);
        assertThat(row.get("unmarkedGroupReceipts")).isEqualTo(1L);
        assertThat(row.get("unmarkedPercent")).isEqualTo(25.0);
    }

    @Test
    void legalEntityRollupUsesNamesInsteadOfInn() {
        List<Map<String, Object>> out = TtRating.byLegalEntity(facts(), TtRating.DEFAULT_MARKED_GROUPS,
                inn -> "111".equals(inn) ? "ИП Малахов" : "ИНН " + inn).stream().map(TtRating.Row::toMap).toList();
        assertThat(out).extracting(m -> m.get("orgName")).containsExactly("ИНН 222", "ИП Малахов");
        Map<String, Object> malakhov = out.get(1);
        assertThat(malakhov.get("tradePoints")).isEqualTo(2L);
        assertThat(malakhov.get("receipts")).isEqualTo(150L);
        assertThat(malakhov.get("plainReceipts")).isEqualTo(45L);
        assertThat(malakhov.get("unmarkedPercent")).isEqualTo(30.0);
        assertThat(malakhov.get("markedGroupItems")).isEqualTo(40L);
        assertThat(malakhov.get("unmarkedItems")).isEqualTo(6L);
        assertThat(out.get(0).get("tradePoints")).isEqualTo(2L);
        assertThat(out.get(0).get("receipts")).isEqualTo(90L);
        assertThat(out.get(0).get("plainReceipts")).isEqualTo(80L);
        assertThat(out.get(0).get("unmarkedPercent")).isEqualTo(88.9);
    }
}
