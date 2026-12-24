package dev.bilingualsearch.ingestion;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A validated plain text or Markdown upload. */
record TextUpload(String title, String filename, String content) {

    private static final int MAX_TITLE = 200;
    private static final Pattern FIRST_HEADING = Pattern.compile("(?m)^#\\s+(.+?)\\s*#*\\s*$");
    private static final Pattern CONTROL_CHARACTER = Pattern.compile("[\\p{Cntrl}&&[^\\r\\n\\t]]");

    static TextUpload of(String originalFilename, String requestedTitle, byte[] bytes) {
        String filename = originalFilename == null ? "" : originalFilename.replaceAll(".*[/\\\\]", "");
        String lower = filename.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".txt") && !lower.endsWith(".md")) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Only .txt and .md files are accepted");
        }
        if (filename.length() > 255) {
            throw badRequest("The file name is longer than 255 characters");
        }
        String content = decode(bytes);
        if (content.isBlank()) {
            throw badRequest("The file has no text");
        }
        if (CONTROL_CHARACTER.matcher(content).find()) {
            throw badRequest("The file contains control characters and does not look like text");
        }
        return new TextUpload(title(requestedTitle, content, filename), filename, content);
    }

    private static String decode(byte[] bytes) {
        try {
            // A fresh decoder reports malformed input; new String(bytes, UTF_8) would silently replace it.
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw badRequest("The file is not valid UTF-8");
        }
    }

    private static String title(String requested, String content, String filename) {
        String title = requested;
        if (title == null || title.isBlank()) {
            var heading = FIRST_HEADING.matcher(content);
            title = heading.find() ? heading.group(1) : filename;
        }
        title = title.strip();
        return title.length() <= MAX_TITLE ? title : title.substring(0, MAX_TITLE);
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }
}
