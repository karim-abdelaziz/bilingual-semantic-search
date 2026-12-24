package dev.bilingualsearch.ingestion;

/** Mirrors the document_status lookup table. */
enum DocumentStatus {

    PENDING(1),
    INDEXED(2),
    FAILED(3);

    private final int id;

    DocumentStatus(int id) {
        this.id = id;
    }

    int id() {
        return id;
    }
}
