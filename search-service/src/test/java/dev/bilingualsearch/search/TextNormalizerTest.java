package dev.bilingualsearch.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TextNormalizerTest {

    @ParameterizedTest
    @CsvSource({
            "أحمد, احمد", "إلى, الي", "آثار, اثار",    // alef with hamza or madda, alef maqsura
            "مدرسة, مدرسه",                            // taa marbuta
            "مسؤول, مسوول", "بيئة, بييه",              // hamza carriers
            "كِتَابٌ, كتاب", "كتـــاب, كتاب",             // harakat, tatweel
            "ﻻ, لا",                                   // presentation form
            "٢٠٢٤, 2024", "۲۰۲۴, 2024",                // Arabic-Indic and Persian digits
            "Solar PANELS, solar panels"
    })
    void foldsSpellingVariants(String input, String expected) {
        assertThat(TextNormalizer.normalize(input)).isEqualTo(expected);
    }

    @Test
    void dropsArabicStopWordsFromQueriesOnly() {
        assertThat(TextNormalizer.keywordQuery("كيف يصنع النحل العسل؟")).isEqualTo("يصنع النحل العسل؟");
        assertThat(TextNormalizer.keywordQuery("ما هو؟")).isEmpty();
        assertThat(TextNormalizer.normalize("كيف يصنع")).isEqualTo("كيف يصنع");
    }
}
