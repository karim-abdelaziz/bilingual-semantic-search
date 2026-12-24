package dev.bilingualsearch.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LanguageTest {

    @Test
    void usesTheDominantScript() {
        assertThat(Language.detect("النحل يصنع العسل (honey)")).isEqualTo(Language.ARABIC);
        assertThat(Language.detect("The word نحل means bees")).isEqualTo(Language.ENGLISH);
        assertThat(Language.detect("1234")).isEqualTo(Language.ENGLISH);
    }
}
