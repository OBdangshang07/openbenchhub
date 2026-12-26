package io.openbenchhub.ranking;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class EvidenceScoreTest {
    @Test void additionalEvidenceReducesAdjustmentWithoutInflatingObservedPerformance() {
        double sparse=EvidenceScore.calculate(100,1,3).score();
        double strong=EvidenceScore.calculate(95,5,12).score();
        assertThat(strong).isGreaterThan(sparse).isLessThan(95);
        assertThat(EvidenceScore.calculate(60,5,12).score()).isLessThan(sparse);
        assertThat(EvidenceScore.calculate(100,2,3).score()).isGreaterThan(sparse);
        assertThat(EvidenceScore.calculate(100,1,12).score()).isGreaterThan(sparse);
        assertThat(EvidenceScore.calculate(100,1,1000000).score()).isLessThan(85);
    }
    @Test void genuineZerosRemainZeroAndMissingEvidenceCannotGenerateAPerfectRank() {
        assertThat(EvidenceScore.calculate(0,1,3).score()).isZero();
        assertThat(EvidenceScore.calculate(10,1,3).score()).isZero();
        assertThatThrownBy(()->EvidenceScore.calculate(100,0,3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->EvidenceScore.calculate(100,1,0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->EvidenceScore.calculate(Double.NaN,1,3)).isInstanceOf(IllegalArgumentException.class);
    }
}
