package io.openbenchhub;

import db.migration.V28__import_legacy_collections;
import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.BenchmarkService;
import io.openbenchhub.benchmark.BenchmarkSpec;
import io.openbenchhub.common.ApiException;
import io.openbenchhub.common.Db;
import io.openbenchhub.common.Json;
import io.openbenchhub.community.AdminWorkbenchController;
import io.openbenchhub.community.CommunityController;
import io.openbenchhub.controlled.SuiteService;
import io.openbenchhub.ranking.LiveRankingService;
import io.openbenchhub.ranking.PreferenceRankingService;
import io.openbenchhub.ranking.RankingService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.api.migration.Context;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** All synthetic records use the isolated real MySQL test database. */
@SpringBootTest @ActiveProfiles("test") @Transactional
class UnifiedSuitesIntegrationTest {
    @Autowired Db db;
    @Autowired Json json;
    @Autowired SuiteService suites;
    @Autowired CommunityController collections;
    @Autowired AdminWorkbenchController workbench;
    @Autowired RankingService ranks;
    @Autowired LiveRankingService live;
    @Autowired DataSource dataSource;

    private Actor account(boolean admin) {
        String id = id();
        db.jdbc.update("insert into user_accounts(id,created_at,login,password_hash,role,disabled,display_name) values (?,?,?,?,?,false,'合并测试')",
            id, now(), "unified-" + id, "unused-fixture", admin ? "ADMIN" : "USER");
        return new Actor(id, "fixture", admin ? "ADMIN" : "USER");
    }

    private String version(Actor owner) {
        String family = id(), version = id();
        var spec = new BenchmarkSpec("合并测试题目", "Synthetic fixture", BenchmarkSpec.Category.WRITING,
            BenchmarkSpec.Kind.HOSTED, "Fixture task", "CC0-1.0", "fixture", null, null,
            List.of(), List.of(), new BenchmarkSpec.Output(BenchmarkSpec.OutputKind.TEXT, List.of()),
            new BenchmarkSpec.Permissions(false, false, false, List.of()), new BenchmarkSpec.Limits(100, 1, 1000),
            new BenchmarkSpec.EvaluationRule(BenchmarkSpec.EvaluationMode.HUMAN_RUBRIC,
                List.of(new BenchmarkSpec.Criterion("quality", "质量", "Fixture", new BigDecimal("100"))), "Fixture rules"));
        db.jdbc.update("insert into benchmarks values (?,?,?,?,true)", family, now(), owner.id(), "unified-" + family);
        db.jdbc.update("insert into benchmark_versions(id,created_at,benchmark_id,number,status,title,category,kind,spec_json,manifest_hash,review_note,published_at,revision) "
            + "values (?,?,?,'1.0.0','PUBLISHED',?,'WRITING','HOSTED',?,?,'',?,0)",
            version, now(), family, spec.title(), json.write(spec), Json.hash(version), now());
        return version;
    }

    @Test void minimalCreateDefaultsAndExistingDefinitionHashesRemainReadable() {
        var owner = account(false);
        String version = version(owner);
        var input = json.read(json.write(Map.of("title", "Only basic fields", "members", List.of(Map.of("versionId", version, "weight", 1)))), SuiteService.SuiteInput.class);
        var created = suites.create(owner, input);
        assertThat(created.slug()).startsWith("set-");
        assertThat(created.number()).isEqualTo("1.0.0");
        assertThat(created.definition().minimumRuns()).isEqualTo(3);
        assertThat(created.definition().rankingEnabled()).isTrue();
        assertThat(created.definition().description()).isEmpty();
        var oldDefinition = Map.of("slug", created.slug(), "number", created.number(), "title", created.title(),
            "members", input.members(), "minimumRuns", 3);
        String originalJson = json.write(oldDefinition), originalHash = Json.hash("original frozen definition");
        db.jdbc.update("update benchmark_suites set status='PUBLISHED',definition_json=?,definition_hash=? where id=?", originalJson, originalHash, created.id());
        var old = suites.detail(created.id(), null);
        assertThat(old.definition().rankingEnabled()).isTrue();
        assertThat(old.members()).extracting(SuiteService.SuiteMemberView::versionId).containsExactly(version);
        assertThat(old.definitionHash()).isEqualTo(originalHash);
        assertThat(json.tree(json.write(old.definition())).has("rankingEnabled")).isFalse();
        assertThat(json.tree(json.write(old.definition())).has("description")).isFalse();
        assertThat(db.jdbc.queryForObject("select definition_json from benchmark_suites where id=?", String.class, created.id())).isEqualTo(db.jdbc.queryForObject("select cast(cast(? as json) as char)", String.class, originalJson));
        assertThat(ranks.suite(created.id(), RankingService.Track.COMMUNITY).entries()).isEmpty();
    }

    @Test void legacyApiUsesOneRegistryOneReviewAndCompatiblePublicLinks() {
        var owner = account(false);
        var admin = account(true);
        String version = version(owner);
        var created = collections.create(owner, new CommunityController.CollectionInput("topic-" + id(), "主题测试", "原始简介", List.of(version)));
        assertThat(created.status()).isEqualTo("IN_REVIEW");
        assertThat(created.suiteId()).isEqualTo(created.id());
        assertThat(suites.mine(owner, 0, 20).items()).extracting(SuiteService.SuiteView::id).contains(created.id());
        // Keep this fixture inside the oldest twenty workbench items even when other test fixtures remain.
        db.jdbc.update("update benchmark_suites set created_at='2000-01-01 00:00:00' where id=?",created.id());
        assertThat(workbench.get(admin).items()).anySatisfy(item -> {
            assertThat(item.id()).isEqualTo(created.id());
            assertThat(item.href()).contains("/admin/suite-reviews");
        });
        assertThatThrownBy(() -> collections.collection(created.id(), null)).isInstanceOf(ApiException.class);
        suites.review(admin, created.id(), new SuiteService.SuiteReview(true, null));
        var published = collections.collection(created.id(), null);
        assertThat(published.description()).isEqualTo("原始简介");
        assertThat(published.versions()).extracting(BenchmarkService.VersionView::id).containsExactly(version);
        assertThat(db.jdbc.queryForObject("select count(*) from collections where id=?", Integer.class, created.id())).isZero();
        assertThatThrownBy(() -> ranks.suite(created.id(), RankingService.Track.COMMUNITY)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> live.board(LiveRankingService.Scope.SUITE, created.id(), RankingService.Track.COMMUNITY,
            LiveRankingService.Metric.PREFERENCE, PreferenceRankingService.Source.ALL)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> suites.withdraw(owner, created.id(), new BenchmarkService.Note("Fixture"))).isInstanceOf(ApiException.class);
        collections.withdraw(admin, created.id(), new BenchmarkService.Note("Fixture withdrawal"));
        assertThatThrownBy(() -> collections.collection(created.id(), null)).isInstanceOf(ApiException.class);
        assertThat(suites.reviewQueue(admin, "WITHDRAWN", 0, 20).items()).extracting(SuiteService.SuiteView::id).contains(created.id());
    }

    @Test void migrationKeepsOrderVisibilityAliasesAndExistingPublishedDefinitions() throws Exception {
        var owner = account(false);
        var other = account(false);
        var admin = account(true);
        String first = version(owner), second = version(owner), slug = "a".repeat(53)+"-"+id().substring(0,20);
        var existing = suites.create(other, new SuiteService.SuiteInput(slug, "1.0.0", "Existing set", List.of(new SuiteService.Member(first, 1)), 3));
        suites.publish(admin, existing.id());
        String existingHash = suites.detail(existing.id(), null).definitionHash();
        String published = legacy(owner, slug, "PUBLISHED", second, first);
        String draft = legacy(owner, "draft-" + id(), "DRAFT", first);
        String withdrawn = legacy(owner, "withdrawn-" + id(), "WITHDRAWN", second);
        var context = mock(Context.class);
        when(context.getConnection()).thenReturn(DataSourceUtils.getConnection(dataSource));
        var migration = new V28__import_legacy_collections();
        migration.migrate(context);
        migration.migrate(context);
        String migratedId = suites.resolveCollectionId(published);
        var migrated = suites.detail(migratedId, null);
        assertThat(migrated.slug()).isNotEqualTo(slug);
        assertThat(migrated.slug()).matches("[a-z0-9]+(?:-[a-z0-9]+)*");
        assertThat(migrated.definition().description()).isEqualTo("Frozen topic description");
        assertThat(migrated.definition().rankingEnabled()).isFalse();
        assertThat(migrated.members()).extracting(SuiteService.SuiteMemberView::versionId).containsExactly(second, first);
        assertThat(collections.collection(published, null).id()).isEqualTo(published);
        assertThat(collections.collection(published, null).suiteId()).isEqualTo(migratedId);
        assertThat(suites.detail(suites.resolveCollectionId(draft), owner).status()).isEqualTo("IN_REVIEW");
        assertThatThrownBy(() -> suites.detail(suites.resolveCollectionId(draft), other)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> collections.collection(withdrawn, null)).isInstanceOf(ApiException.class);
        assertThat(db.jdbc.queryForObject("select count(*) from collection_suite_links where collection_id in (?,?,?)", Integer.class, published, draft, withdrawn)).isEqualTo(3);
        assertThat(db.jdbc.queryForObject("select status from collections where id=?", String.class, draft)).isEqualTo("DRAFT");
        assertThat(suites.detail(existing.id(), null).definitionHash()).isEqualTo(existingHash);
        db.jdbc.update("update benchmark_versions set status='WITHDRAWN' where id=?", first);
        assertThat(suites.detail(migratedId, null).members().get(1).available()).isFalse();
        assertThat(collections.collection(published, null).versions()).extracting(BenchmarkService.VersionView::id).containsExactly(second);
    }

    @Test void descriptionsRankingAndReviewFollowVersionAndOwnerRules() {
        var owner = account(false);
        var admin = account(true);
        String version = version(owner);
        var input = new SuiteService.SuiteInput("review-" + id(), "1.0.0", "Fixture", List.of(new SuiteService.Member(version, 1)), 3, "Description", false);
        var suite = suites.create(owner, input);
        suites.requestReview(owner, suite.id());
        assertThatThrownBy(() -> suites.review(admin, suite.id(), new SuiteService.SuiteReview(false, ""))).isInstanceOf(ApiException.class);
        assertThat(suites.detail(suite.id(), owner).status()).isEqualTo("IN_REVIEW");
        var published = suites.review(admin, suite.id(), new SuiteService.SuiteReview(true, ""));
        assertThatThrownBy(() -> suites.update(owner, suite.id(), new SuiteService.SuiteUpdate(input, published.revision()))).isInstanceOf(ApiException.class);
        assertThat(suites.detail(suite.id(), null).reviewNote()).isNull();
        var next = suites.create(owner, new SuiteService.SuiteInput(input.slug(), "1.0.1", input.title(), input.members(), 3, "Next version", true));
        suites.publish(admin, next.id());
        assertThat(suites.rankingSuite(next.id()).definition().rankingEnabled()).isTrue();
        assertThat(suites.detail(suite.id(), null).definitionHash()).isEqualTo(published.definitionHash());
    }

    private String legacy(Actor owner, String slug, String status, String... versions) {
        String id = id();
        db.jdbc.update("insert into collections values (?,?,?,?,?,?,?)", id, owner.id(), slug, "Legacy topic", "Frozen topic description", status, now());
        for (int index = 0; index < versions.length; index++)
            db.jdbc.update("insert into collection_items values (?,?,?)", id, versions[index], index);
        return id;
    }
}
