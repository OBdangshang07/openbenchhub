package io.openbenchhub.review;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.*;
import io.openbenchhub.storage.Assets;
import io.openbenchhub.submission.Submission;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Account-wide content identity, independent of a submission ID or device. */
@Service
public class ComparisonExposureService {
    private final Db db;
    private final Assets assets;
    public ComparisonExposureService(Db db, Assets assets) { this.db=db; this.assets=assets; }

    // All round operations and detail exposures use this lock first, so a source
    // disclosure and a vote cannot race across tabs/devices.
    public void lockUser(Actor actor) {
        if (actor == null || actor.agentGrantId() != null) throw ApiException.forbidden();
        db.one("select id from user_accounts where id=? for update", actor.id());
    }
    public String key(Submission submission) {
        if (submission.assetId != null)
            return "file:" + assets.findById(submission.assetId).orElseThrow(ApiException::missing).sha256;
        return "text:" + Json.hash(Objects.requireNonNullElse(submission.textContent, ""));
    }
    public Set<String> known(Actor actor) {
        if (actor == null) return Set.of();
        var known=new HashSet<>(db.jdbc.queryForList("select artifact_key from comparison_exposures where user_id=?",String.class,actor.id()));
        known.addAll(db.jdbc.queryForList("""
            select distinct case when s.asset_id is not null then concat('file:',a.sha256)
                else concat('text:',lower(sha2(s.text_content,256))) end
            from submissions s left join assets a on a.id=s.asset_id
            where s.owner_id=? and (a.sha256 is not null or s.text_content is not null)
            """, String.class, actor.id()));
        return known;
    }
    public void record(Actor actor, Submission submission, String source) {
        db.jdbc.update("insert ignore into comparison_exposures(user_id,artifact_key,source,created_at) values(?,?,?,?)",
            actor.id(),key(submission),source,Db.now());
    }
    @Transactional public void detailViewed(Actor actor, Submission submission) {
        if (actor == null || actor.agentGrantId()!=null || !submission.status.equals("SEALED")) return;
        lockUser(actor); record(actor,submission,"DETAIL_VIEW");
    }
}
