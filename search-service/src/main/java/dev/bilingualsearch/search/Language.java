package dev.bilingualsearch.search;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

/** Mirrors the language lookup table. */
enum Language {

    ARABIC(1, "ar"),
    ENGLISH(2, "en");

    private final int id;
    private final String code;

    Language(int id, String code) {
        this.id = id;
        this.code = code;
    }

    int id() {
        return id;
    }

    @JsonValue
    String code() {
        return code;
    }

    static Language ofCode(String code) {
        return Arrays.stream(values()).filter(l -> l.code.equalsIgnoreCase(code)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unsupported language: " + code));
    }

    /** With only two supported languages the dominant script decides; anything not Arabic counts as English. */
    static Language detect(String text) {
        long letters = text.codePoints().filter(Character::isLetter).count();
        long arabic = text.codePoints().filter(Character::isLetter)
                .filter(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.ARABIC).count();
        return arabic * 2 > letters ? ARABIC : ENGLISH;
    }

    /** Lets request parameters use the short codes. */
    @Component
    static class FromCode implements Converter<String, Language> {

        @Override
        public Language convert(String code) {
            return ofCode(code);
        }
    }
}
