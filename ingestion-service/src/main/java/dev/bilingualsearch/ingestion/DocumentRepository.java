package dev.bilingualsearch.ingestion;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class DocumentRepository {

    private final JdbcClient jdbc;

    DocumentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insertPending(UUID id, TextUpload upload) {
        jdbc.sql("""
                insert into document (id, title, filename, content, status_id)
                values (:id, :title, :filename, :content, :status)
                """)
                .param("id", id)
                .param("title", upload.title())
                .param("filename", upload.filename())
                .param("content", upload.content())
                .param("status", DocumentStatus.PENDING.id())
                .update();
    }

    Optional<Document> find(UUID id) {
        return jdbc.sql("""
                select d.id, d.title, d.filename, s.code, d.chunk_count, d.failure_reason, d.created_at, d.updated_at
                from document d join document_status s on s.id = d.status_id
                where d.id = :id
                """)
                .param("id", id)
                .query(DocumentRepository::map)
                .optional();
    }

    /**
     * INDEXED is final: a late or redelivered FAILED must not overwrite it. FAILED can still become INDEXED, which is
     * what happens when a dead-lettered event is replayed.
     */
    void updateStatus(UUID id, DocumentStatus status, Integer chunkCount, String failureReason) {
        jdbc.sql("""
                update document
                set status_id = :status, chunk_count = :chunkCount, failure_reason = :failureReason, updated_at = now()
                where id = :id and status_id <> :indexed
                """)
                .param("status", status.id())
                .param("chunkCount", chunkCount)
                .param("failureReason", failureReason)
                .param("id", id)
                .param("indexed", DocumentStatus.INDEXED.id())
                .update();
    }

    private static Document map(ResultSet rs, int row) throws SQLException {
        return new Document(
                rs.getObject("id", UUID.class),
                rs.getString("title"),
                rs.getString("filename"),
                DocumentStatus.valueOf(rs.getString("code")),
                rs.getObject("chunk_count", Integer.class),
                rs.getString("failure_reason"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
