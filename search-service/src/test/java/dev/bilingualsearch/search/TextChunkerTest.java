package dev.bilingualsearch.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextChunkerTest {

    @Test
    void keepsShortTextInOneChunkAndRemovesMarkdown() {
        assertThat(new TextChunker(200).chunk("# Honey\nBees make **honey**.\nIt keeps for years."))
                .containsExactly("Honey Bees make honey. It keeps for years.");
    }

    @Test
    void repeatsTheLastSentenceInTheNextChunk() {
        assertThat(new TextChunker(50).chunk("First sentence is here. Second one follows. Third sentence ends it."))
                .containsExactly("First sentence is here. Second one follows.", "Second one follows. Third sentence ends it.");
    }

    @Test
    void startsANewChunkAtEachHeading() {
        assertThat(new TextChunker(200).chunk("# Title\n\n## One\nAlpha.\n\n## Two\nBeta."))
                .containsExactly("Title One Alpha.", "Two Beta.");
    }

    @Test
    void splitsArabicAtTheArabicQuestionMark() {
        assertThat(new TextChunker(50).chunk("كيف يصنع النحل العسل في الخلية؟ يجمع النحل الرحيق من الأزهار البرية."))
                .containsExactly("كيف يصنع النحل العسل في الخلية؟", "يجمع النحل الرحيق من الأزهار البرية.");
    }

    @Test
    void neverExceedsTheLimitEvenWithoutSentencesOrSpaces() {
        var chunks = new TextChunker(50).chunk("word ".repeat(40) + "x".repeat(130));
        assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.length()).isLessThanOrEqualTo(50));
        assertThat(String.join("", chunks)).contains("x".repeat(100));
    }

    @Test
    void returnsNothingForBlankText() {
        assertThat(new TextChunker(50).chunk(" \n\n \t ")).isEmpty();
    }
}
