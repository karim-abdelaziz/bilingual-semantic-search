package dev.bilingualsearch.search;

/** The event itself is unusable, so retrying cannot help. The message is shown to API clients. */
class InvalidDocumentException extends RuntimeException {

    InvalidDocumentException(String message) {
        super(message);
    }
}
