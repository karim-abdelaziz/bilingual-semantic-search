package dev.bilingualsearch.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;

class RankFusionTest {

    @Test
    void ranksAnItemFoundByBothSearchesAboveTheTopOfEither() {
        var fused = RankFusion.fuse(60, List.of(List.of("a", "both"), List.of("b", "both")));

        assertThat(fused.keySet()).containsExactly("both", "a", "b");
        assertThat(fused.get("both")).isCloseTo(2.0 / 62, within(1e-12));
        assertThat(fused.get("a")).isCloseTo(1.0 / 61, within(1e-12));
    }

    @Test
    void keepsTheOriginalOrderWhenOneSearchFindsNothing() {
        assertThat(RankFusion.fuse(60, List.of(List.of("x", "y", "z"), List.of())).keySet())
                .containsExactly("x", "y", "z");
    }
}
