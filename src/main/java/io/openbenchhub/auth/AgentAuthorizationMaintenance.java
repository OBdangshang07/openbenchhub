package io.openbenchhub.auth;

import io.openbenchhub.common.Db;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Only short-lived device requests are pruned. Grants, audits and write receipts remain intact. */
@Service
public class AgentAuthorizationMaintenance {
    private final Db db;
    private final int retentionDays;
    private final int batchSize;

    public AgentAuthorizationMaintenance(Db db,
            @Value("${app.agent-access.device-retention-days:7}") int retentionDays,
            @Value("${app.agent-access.cleanup-batch-size:500}") int batchSize) {
        if(retentionDays<1 || retentionDays>90 || batchSize<1 || batchSize>5000)
            throw new IllegalArgumentException("Agent request retention must be 1–90 days and cleanup batch size 1–5000");
        this.db=db;this.retentionDays=retentionDays;this.batchSize=batchSize;
    }

    @Scheduled(fixedDelayString="${app.agent-access.cleanup-delay-ms:3600000}",
               initialDelayString="${app.agent-access.cleanup-initial-delay-ms:3600000}")
    @Transactional
    public int cleanup() {
        // Bound transaction size; an old pending/approved request is also unclaimable after expiry.
        var cutoff=Timestamp.from(Instant.now().minus(retentionDays,ChronoUnit.DAYS));
        return db.jdbc.update("delete from agent_device_authorizations where expires_at<? order by expires_at,id limit ?",cutoff,batchSize);
    }
}
