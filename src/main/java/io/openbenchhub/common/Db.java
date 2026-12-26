package io.openbenchhub.common;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Small SQL helper for append-only records and the durable work queue. */
@Component
public class Db {
    public final JdbcTemplate jdbc;
    public Db(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    /** Invalidate public ranking reads atomically; never touch sealed evidence. */
    public void rankingsChanged() {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            if (org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations().stream().anyMatch(RankingChange.class::isInstance)) return;
            touchRankingRevision();
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new RankingChange());
        } else touchRankingRevision();
    }
    private void touchRankingRevision(){
        int shard=java.util.concurrent.ThreadLocalRandom.current().nextInt(1,65);
        if(jdbc.update("update ranking_read_revision set revision=revision+1 where id=?",shard)!=1)throw new IllegalStateException("Ranking revision metadata missing");
    }
    private static class RankingChange implements org.springframework.transaction.support.TransactionSynchronization {}
    public Map<String,Object> one(String sql, Object... args) {
        var rows = jdbc.queryForList(sql, args);
        if (rows.isEmpty()) throw ApiException.missing();
        return rows.getFirst();
    }
    public static String id() { return UUID.randomUUID().toString(); }
    public static Timestamp now() { return Timestamp.from(Instant.now()); }
    public static String str(Map<String,Object> row, String key) { return Objects.toString(row.get(key), null); }
    public static Instant instant(Map<String,Object> row, String key) {
        Object value = row.get(key);
        if (value == null) return null;
        if (value instanceof Timestamp time) return time.toInstant();
        return ((java.time.LocalDateTime)value).toInstant(java.time.ZoneOffset.UTC);
    }
    public static int offset(int page, int size) {
        if (page < 0 || page > 10000 || size < 1 || size > 100) throw ApiException.bad("Invalid pagination");
        return page * size;
    }
}
