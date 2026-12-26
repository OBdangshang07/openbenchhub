package db.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.openbenchhub.common.Json;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Copies historical collections into the unified registry, retaining original rows and stable aliases. */
public class V28__import_legacy_collections extends BaseJavaMigration {
    @Override public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        boolean ownTransaction = connection.getAutoCommit();
        if (ownTransaction) connection.setAutoCommit(false);
        try {
            importCollections(connection);
            if (ownTransaction) connection.commit();
        } catch (Exception failure) {
            if (ownTransaction) connection.rollback();
            throw failure;
        } finally {
            if (ownTransaction) connection.setAutoCommit(true);
        }
    }

    private void importCollections(Connection connection) throws Exception {
        Json json = new Json(new ObjectMapper());
        String query = "select c.* from collections c left join collection_suite_links l on l.collection_id=c.id "
            + "where l.collection_id is null order by c.created_at,c.id";
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(query)) {
            while (rows.next()) {
                String originalId = rows.getString("id");
                String suiteId = UUID.nameUUIDFromBytes(("openbenchhub/collection/" + originalId).getBytes(StandardCharsets.UTF_8)).toString();
                String slug = availableSlug(connection, rows.getString("slug"), originalId);
                List<Map<String,Object>> members = new ArrayList<>();
                List<Map<String,Object>> manifests = new ArrayList<>();
                try (var items = connection.prepareStatement("select i.version_id,v.manifest_hash from collection_items i "
                        + "join benchmark_versions v on v.id=i.version_id where i.collection_id=? order by i.position")) {
                    items.setString(1, originalId);
                    try (var result = items.executeQuery()) {
                        while (result.next()) {
                            members.add(Map.of("versionId", result.getString(1), "weight", 1));
                            Map<String,Object> manifest = new LinkedHashMap<>();
                            manifest.put("versionId", result.getString(1));
                            manifest.put("manifestHash", result.getString(2));
                            manifest.put("weight", 1);
                            manifests.add(manifest);
                        }
                    }
                }
                Map<String,Object> definition = Map.of("slug", slug, "number", "1.0.0", "title", rows.getString("title"),
                    "description", rows.getString("description"), "members", members, "minimumRuns", 3, "rankingEnabled", false);
                String status = rows.getString("status");
                if (status.equals("DRAFT")) status = "IN_REVIEW";
                String hash = status.equals("PUBLISHED") ? Json.hash(json.canonical(Map.of(
                    "definition", definition, "manifests", manifests, "missingPolicy", "COLLECTION_ONLY_V1"))) : null;
                try (var owner = connection.prepareStatement("insert into suite_owners(slug,owner_id) values (?,?)")) {
                    owner.setString(1, slug);
                    owner.setString(2, rows.getString("owner_id"));
                    owner.executeUpdate();
                }
                try (var suite = connection.prepareStatement("insert into benchmark_suites "
                        + "(id,slug,number,title,status,definition_json,definition_hash,created_at,revision,review_note) "
                        + "values (?,?,'1.0.0',?,?,?,?,?,0,'')")) {
                    suite.setString(1, suiteId);
                    suite.setString(2, slug);
                    suite.setString(3, rows.getString("title"));
                    suite.setString(4, status);
                    suite.setString(5, json.write(definition));
                    suite.setString(6, hash);
                    suite.setTimestamp(7, rows.getTimestamp("created_at"));
                    suite.executeUpdate();
                }
                try (var link = connection.prepareStatement("insert into collection_suite_links values (?,?)")) {
                    link.setString(1, originalId);
                    link.setString(2, suiteId);
                    link.executeUpdate();
                }
            }
        }
    }

    private String availableSlug(Connection connection, String original, String id) throws SQLException {
        String candidate = original;
        for (int attempt = 0; attempt < 100; attempt++) {
            try (var query = connection.prepareStatement("select count(*) from suite_owners where slug=?")) {
                query.setString(1, candidate);
                try (var result = query.executeQuery()) {
                    result.next();
                    if (result.getInt(1) == 0) return candidate;
                }
            }
            String prefix = original.substring(0, Math.min(original.length(), 54)).replaceAll("-+$", "");
            candidate = prefix + "-collection-" + id.replace("-", "").substring(0, 8) + "-" + attempt;
        }
        throw new SQLException("Unable to reserve a unique collection alias");
    }
}
