package dev.bilingualsearch.search;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Splits plain text or Markdown into chunks of whole sentences. Neighbouring chunks share one sentence, so a passage
 * that straddles a boundary can still be found. A heading always starts a new chunk and stays with the text below it.
 */
final class TextChunker {

    private static final Pattern BLANK_LINE = Pattern.compile("\\R\\s*\\R");
    private static final Pattern HEADING_LINE = Pattern.compile("(?m)^(#{1,6}\\s.*)$");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?؟])\\s+");
    private static final Pattern INLINE_MARKUP = Pattern.compile("\\*\\*|__|`");

    private final int maxChars;

    TextChunker(int maxChars) {
        if (maxChars < 50) {
            throw new IllegalArgumentException("maxChars must be at least 50");
        }
        this.maxChars = maxChars;
    }

    List<String> chunk(String text) {
        List<String> chunks = new ArrayList<>();
        List<String> current = new ArrayList<>();
        boolean currentHasBody = false;

        // Headings may be directly followed by text, so give each one a block of its own first.
        for (String block : BLANK_LINE.split(HEADING_LINE.matcher(text).replaceAll("\n\n$1\n\n"))) {
            String line = INLINE_MARKUP.matcher(block).replaceAll("").replaceAll("\\s+", " ").strip();
            if (line.isEmpty()) {
                continue;
            }
            boolean heading = line.matches("#{1,6} .*");
            if (heading) {
                line = line.replaceFirst("^#+ ", "");
                if (currentHasBody) {
                    chunks.add(String.join(" ", current));
                    current.clear();
                    currentHasBody = false;
                }
            }
            for (String sentence : sentences(line)) {
                if (!current.isEmpty() && length(current) + 1 + sentence.length() > maxChars) {
                    chunks.add(String.join(" ", current));
                    String last = current.getLast();
                    current.clear();
                    if (last.length() + 1 + sentence.length() <= maxChars) {
                        current.add(last);
                    }
                }
                current.add(sentence);
            }
            currentHasBody |= !heading;
        }
        if (!current.isEmpty()) {
            chunks.add(String.join(" ", current));
        }
        return chunks;
    }

    private List<String> sentences(String line) {
        List<String> result = new ArrayList<>();
        for (String sentence : SENTENCE_END.split(line)) {
            String rest = sentence;
            while (rest.length() > maxChars) {
                int cut = rest.lastIndexOf(' ', maxChars);
                if (cut <= 0) {
                    cut = Character.isHighSurrogate(rest.charAt(maxChars - 1)) ? maxChars - 1 : maxChars;
                }
                result.add(rest.substring(0, cut));
                rest = rest.substring(cut).strip();
            }
            if (!rest.isEmpty()) {
                result.add(rest);
            }
        }
        return result;
    }

    private static int length(List<String> sentences) {
        return sentences.stream().mapToInt(String::length).sum() + sentences.size() - 1;
    }
}
