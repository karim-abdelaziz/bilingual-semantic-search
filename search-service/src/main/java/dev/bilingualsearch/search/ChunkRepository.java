package dev.bilingualsearch.search;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class ChunkRepository {

    record NewChunk(String content, Language language, String searchText, float[] embedding) {
    }

    record ChunkHit(long id, UUID documentId, String title, String content, Language language, double similarity) {
    }

    private static final String HIT_COLUMNS = """
            select c.id, c.document_id, c.title, c.content, l.code,
                   1 - (c.embedding <=> cast(:embedding as vector)) as similarity
            from document_chunk c join language l on l.id = c.language_id
            """;

    private final JdbcClient jdbc;
    private final SearchProperties properties;

    ChunkRepository(JdbcClient jdbc, SearchProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    Optional<Integer> processedChunkCount(UUID eventId) {
        return jdbc.sql("select chunk_count from processed_event where event_id = ?")
                .param(eventId).query(Integer.class).optional();
    }

    /**
     * Records the event and replaces the document's chunks atomically. If the same event is being processed twice at
     * once, the second insert waits on the primary key, finds the event recorded and leaves the chunks alone.
     */
    @Transactional
    public void replaceChunks(UUID eventId, UUID documentId, String title, List<NewChunk> chunks) {
        int recorded = jdbc.sql("""
                insert into processed_event (event_id, document_id, chunk_count) values (?, ?, ?)
                on conflict (event_id) do nothing
                """)
                .params(eventId, documentId, chunks.size())
                .update();
        if (recorded == 0) {
            return;
        }
        // Lock both totals in a fixed order, so that two documents indexed at the same time cannot deadlock.
        jdbc.sql("select language_id from language_embedding_total order by language_id for update")
                .query(Integer.class).list();
        updateTotals(documentId, '-');
        jdbc.sql("delete from document_chunk where document_id = ?").param(documentId).update();
        for (int i = 0; i < chunks.size(); i++) {
            NewChunk chunk = chunks.get(i);
            jdbc.sql("""
                    insert into document_chunk
                        (document_id, chunk_index, language_id, title, content, search_text, embedding)
                    values (?, ?, ?, ?, ?, ?, cast(? as vector))
                    """)
                    .params(documentId, i, chunk.language().id(), title, chunk.content(), chunk.searchText(),
                            Arrays.toString(chunk.embedding()))
                    .update();
        }
        updateTotals(documentId, '+');
    }

    private void updateTotals(UUID documentId, char operator) {
        jdbc.sql("""
                update language_embedding_total t
                set chunk_count = t.chunk_count %1$s d.chunk_count, embedding_sum = t.embedding_sum %1$s d.embedding_sum
                from (select language_id, count(*) as chunk_count, sum(embedding) as embedding_sum
                      from document_chunk where document_id = ? group by language_id) d
                where d.language_id = t.language_id
                """.formatted(operator))
                .param(documentId)
                .update();
    }

    /** The query's average similarity to all chunks of a language, for languages with at least minChunks chunks. */
    Map<Language, Double> averageSimilarity(float[] embedding, int minChunks) {
        Map<Language, Double> averages = new EnumMap<>(Language.class);
        // <#> is the negative inner product, which equals cosine similarity here because all vectors have length 1.
        jdbc.sql("""
                select l.code, -(t.embedding_sum <#> cast(? as vector)) / t.chunk_count as average
                from language_embedding_total t join language l on l.id = t.language_id
                where t.chunk_count >= ?
                """)
                .params(Arrays.toString(embedding), minChunks)
                .query(rs -> {
                    averages.put(Language.ofCode(rs.getString("code")), rs.getDouble("average"));
                });
        return averages;
    }

    /** The nearest chunks of one language by cosine distance. */
    @Transactional(readOnly = true)
    public List<ChunkHit> semanticSearch(float[] embedding, Language language) {
        jdbc.sql("select set_config('hnsw.ef_search', ?, true)")
                .param(String.valueOf(properties.hnswEfSearch()))
                .query().singleRow();
        // The id is inlined, not bound: PostgreSQL has to see the constant to pick that language's partial index.
        return jdbc.sql(HIT_COLUMNS + "where c.language_id = " + language.id()
                + " order by c.embedding <=> cast(:embedding as vector) limit :limit")
                .param("embedding", Arrays.toString(embedding))
                .param("limit", properties.candidates())
                .query(ChunkRepository::map)
                .list();
    }

    /** Chunks that contain every term of the already normalized query. */
    List<ChunkHit> keywordSearch(String normalizedQuery, float[] embedding, Language language) {
        String filter = language == null ? "" : " and c.language_id = " + language.id();
        return jdbc.sql(HIT_COLUMNS + """
                 cross join websearch_to_tsquery('bilingual', :query) q
                where c.search_vector @@ q
                """ + filter + " order by ts_rank_cd(c.search_vector, q) desc, c.id limit :limit")
                .param("embedding", Arrays.toString(embedding))
                .param("query", normalizedQuery)
                .param("limit", properties.candidates())
                .query(ChunkRepository::map)
                .list();
    }

    private static ChunkHit map(ResultSet rs, int row) throws SQLException {
        return new ChunkHit(rs.getLong("id"), rs.getObject("document_id", UUID.class), rs.getString("title"),
                rs.getString("content"), Language.ofCode(rs.getString("code")), rs.getDouble("similarity"));
    }
}
