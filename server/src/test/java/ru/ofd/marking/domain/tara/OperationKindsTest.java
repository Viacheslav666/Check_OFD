package ru.ofd.marking.domain.tara;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OperationKindsTest {

    @Test
    void salesStayInDigestAndReturnsAreExcluded() {
        assertThat(OperationKinds.inTaraDigest("Income", false)).isTrue();
        assertThat(OperationKinds.inTaraDigest("IncomeReturn", false)).isFalse();
        assertThat(OperationKinds.inTaraDigest("Refund income", false)).isFalse();
        assertThat(OperationKinds.inTaraDigest("Refund income", true)).isTrue();
        assertThat(OperationKinds.inTaraDigest(null, false)).isTrue();
    }
}
