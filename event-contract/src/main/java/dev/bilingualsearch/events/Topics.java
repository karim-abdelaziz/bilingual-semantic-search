package dev.bilingualsearch.events;

/** Kafka topics shared by the services. Records are keyed by document id, so one document stays on one partition. */
public final class Topics {

    public static final String DOCUMENT_UPLOADED = "documents.uploaded.v1";
    public static final String DOCUMENT_UPLOADED_DLT = "documents.uploaded.v1.dlt";
    public static final String DOCUMENT_PROCESSED = "documents.processed.v1";

    public static final int PARTITIONS = 3;

    private Topics() {
    }
}
