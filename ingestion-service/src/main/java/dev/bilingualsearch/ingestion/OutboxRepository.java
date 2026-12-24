package dev.bilingualsearch.ingestion;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class OutboxRepository {

    record OutboxEvent(long id, String topic, String recordKey, String payload) {
    }

    private final JdbcClient jdbc;

    OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void add(String topic, String recordKey, String payload) {
        jdbc.sql("insert into outbox_event (topic, record_key, payload) values (?, ?, ?)")
                .params(topic, recordKey, payload)
                .update();
    }

    /** Row locks with SKIP LOCKED let several instances relay side by side without picking the same row. */
    List<OutboxEvent> lockNextBatch(int size) {
        return jdbc.sql("""
                select id, topic, record_key, payload from outbox_event
                order by id limit ? for update skip locked
                """)
                .param(size)
                .query(OutboxEvent.class)
                .list();
    }

    void delete(List<Long> ids) {
        jdbc.sql("delete from outbox_event where id in (:ids)").param("ids", ids).update();
    }
}
