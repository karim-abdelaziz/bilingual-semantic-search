package dev.bilingualsearch.ingestion;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class TextUploadTest {

    @Test
    void takesTheTitleFromTheRequestThenTheHeadingThenTheFileName() {
        assertThat(TextUpload.of("a.md", "Mine", "# Heading\ntext".getBytes(UTF_8)).title()).isEqualTo("Mine");
        assertThat(TextUpload.of("a.md", null, "\uFEFF# عنوان\nنص".getBytes(UTF_8)).title()).isEqualTo("عنوان");
        assertThat(TextUpload.of("C:\\docs\\a.txt", " ", "text".getBytes(UTF_8)).title()).isEqualTo("a.txt");
    }

    @Test
    void rejectsWhatIsNotReadableText() {
        assertThatThrownBy(() -> TextUpload.of("a.pdf", null, "x".getBytes(UTF_8))).hasMessageContaining(".txt and .md");
        assertThatThrownBy(() -> TextUpload.of("a.txt", null, " \n".getBytes(UTF_8))).hasMessageContaining("no text");
        assertThatThrownBy(() -> TextUpload.of("a.txt", null, new byte[] {'a', 0})).hasMessageContaining("control");
        assertThatThrownBy(() -> TextUpload.of("a.txt", null, new byte[] {(byte) 0xC3, 0x28}))
                .hasMessageContaining("UTF-8");
    }
}
