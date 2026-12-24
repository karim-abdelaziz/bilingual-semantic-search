package dev.bilingualsearch.search;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Folds spelling variants that Arabic writers use interchangeably, so that keyword search matches them. Applied to both
 * the indexed text and the query; the original text is kept for display and for the embedding.
 */
final class TextNormalizer {

    /** Harakat, Quranic marks, superscript alef and tatweel: none of them changes which word is meant. */
    private static final Pattern MARKS =
            Pattern.compile("[\\u0610-\\u061A\\u0640\\u064B-\\u065F\\u0670\\u06D6-\\u06DC\\u06DF-\\u06E8\\u06EA-\\u06ED]");
    private static final Pattern EDGE_PUNCTUATION = Pattern.compile("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$");

    /** PostgreSQL ships no Arabic stop word list, and every remaining query term must match, so drop them here. */
    private static final Set<String> ARABIC_STOP_WORDS = Stream.of(
                    "في", "من", "إلى", "على", "عن", "مع", "أن", "إن", "أو", "ثم", "لا", "لم", "لن", "قد", "كل", "بعض",
                    "ما", "ماذا", "لماذا", "كيف", "متى", "أين", "هل", "من", "كم", "أي", "هو", "هي", "هم", "هذا", "هذه",
                    "ذلك", "تلك", "التي", "الذي", "الذين", "كان", "كانت", "يكون", "تكون", "بين", "عند", "حتى", "كما")
            .map(TextNormalizer::normalize)
            .collect(Collectors.toUnmodifiableSet());

    private TextNormalizer() {
    }

    static String normalize(String text) {
        // NFKC first: it turns presentation forms and ligatures from old documents into ordinary letters.
        String marksRemoved = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).replaceAll("");
        var folded = new StringBuilder(marksRemoved.length());
        for (int i = 0; i < marksRemoved.length(); i++) {
            folded.append(fold(marksRemoved.charAt(i)));
        }
        return folded.toString().toLowerCase(Locale.ROOT);
    }

    /** The normalized query without Arabic stop words; empty when nothing is left to search for. */
    static String keywordQuery(String query) {
        return Arrays.stream(normalize(query).strip().split("\\s+"))
                .filter(word -> !ARABIC_STOP_WORDS.contains(EDGE_PUNCTUATION.matcher(word).replaceAll("")))
                .collect(Collectors.joining(" "));
    }

    private static char fold(char c) {
        if (c >= '\u0660' && c <= '\u0669') {
            return (char) ('0' + c - '\u0660');
        }
        if (c >= '\u06F0' && c <= '\u06F9') {
            return (char) ('0' + c - '\u06F0');
        }
        return switch (c) {
            case 'أ', 'إ', 'آ', 'ٱ' -> 'ا';
            case 'ى', 'ئ' -> 'ي';
            case 'ؤ' -> 'و';
            case 'ة' -> 'ه';
            default -> c;
        };
    }
}
