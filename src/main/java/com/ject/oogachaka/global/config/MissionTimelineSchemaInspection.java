package com.ject.oogachaka.global.config;

import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;

/** 승인한 선택적 이관만 허용하며 일반 기동에서는 한정된 구조·최근 데이터만 읽는다. */
final class MissionTimelineSchemaInspection {
    private static final String SCRIPT = "V15__add_mission_text_timeline.sql";
    private static final String SHA256 = "310d430b780bae8bef624b4f92cdd8244858713dd3542622076d75b52a289273";
    private static final int CHECKSUM = -1780045290;
    private static final String TABLES = "('mission_timeline_counter','mission_timeline_item')";
    record State(boolean applied, boolean possible, boolean accountPossible) {
        String status() { return applied ? "complete" : possible ? "pending" : "absent"; }
    }

    private MissionTimelineSchemaInspection() { }

    static State inspect(Connection connection, Flyway readonly, Map<String, MissionSchemaProbeCommand.Applied> applied,
                         String capability) throws Exception {
        boolean resource = approvedResource(readonly.getConfiguration().getClassLoader());
        boolean possible = false, account = false;
        Integer predecessorChecksum = null;
        for (var migration : readonly.info().all()) {
            if (migration.getVersion() == null) continue;
            var version = migration.getVersion();
            if (version.compareTo(MigrationVersion.fromVersion("15")) > 0) throw invalid();
            if (version.compareTo(MigrationVersion.fromVersion("14")) == 0) {
                account = true;
                predecessorChecksum = migration.getChecksum();
            }
            if (version.compareTo(MigrationVersion.fromVersion("15")) == 0) {
                if (possible || !resource || !SCRIPT.equals(migration.getScript())
                    || !Objects.equals(CHECKSUM, migration.getChecksum())) throw invalid();
                possible = true;
            }
        }
        if (resource != possible || (possible && (!Objects.equals(1170336307, predecessorChecksum)
            || !MissionTimelineCapabilityProbe.VERSION.equals(capability)))) throw invalid();
        boolean tables = hasTables(connection);
        if (exists(connection, "SELECT 1 FROM information_schema.triggers WHERE trigger_schema=DATABASE() AND "
            + "(trigger_name='mission_hist_timeline_insert' OR event_object_table IN "
            + "('mission_hist','mission_timeline_counter','mission_timeline_item')) LIMIT 1")) throw invalid();
        var current = applied.get("15");
        if (current == null) {
            if (tables) throw invalid();
            return new State(false, possible, account);
        }
        var v13 = applied.get("13");
        var v131 = applied.get("13.1");
        var v14 = applied.get("14");
        if (!possible || !SCRIPT.equals(current.script()) || v13 == null || v131 == null || v14 == null
            || !(v13.rank() < v131.rank() && v131.rank() < v14.rank() && v14.rank() < current.rank())) throw invalid();
        verifyStructure(connection);
        verifyRecentSnapshot(connection);
        return new State(true, true, account);
    }

    static boolean approvedResource(ClassLoader loader) throws Exception {
        var resources = loader.getResources("db/migration/" + SCRIPT);
        if (!resources.hasMoreElements()) return false;
        var resource = resources.nextElement();
        if (resources.hasMoreElements()) throw invalid();
        try (var stream = resource.openStream()) {
            if (!SHA256.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes())))) {
                throw invalid();
            }
        }
        return true;
    }

    private static boolean hasTables(Connection connection) throws Exception {
        return exists(connection, "SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN " + TABLES + " LIMIT 1");
    }

    private static void verifyStructure(Connection connection) throws Exception {
        Map<String, String> columns = new HashMap<>();
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            try (var rows = statement.executeQuery("SELECT table_name,column_name,column_type,is_nullable,column_default,character_set_name,collation_name,extra "
                + "FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name IN " + TABLES)) {
                while (rows.next()) columns.put(rows.getString(1) + "." + rows.getString(2),
                    rows.getString(3).toLowerCase(Locale.ROOT) + "|" + rows.getString(4) + "|" + rows.getString(5)
                    + "|" + rows.getString(6) + "|" + rows.getString(7) + "|" + rows.getString(8));
            }
        }
        Map<String, String> expected = new HashMap<>();
        for (String name : List.of("mission_id", "last_sequence")) expected.put("mission_timeline_counter." + name, "bigint|NO|null|null|null|");
        for (String name : List.of("mission_id", "sequence_no", "sender_user_id")) expected.put("mission_timeline_item." + name, "bigint|NO|null|null|null|");
        expected.put("mission_timeline_item.id", "bigint|NO|null|null|null|auto_increment");
        expected.put("mission_timeline_item.history_id", "bigint|YES|null|null|null|");
        expected.put("mission_timeline_item.kind", "varchar(16)|NO|null|ascii|ascii_bin|");
        expected.put("mission_timeline_item.sender_role", "varchar(16)|NO|null|ascii|ascii_bin|");
        expected.put("mission_timeline_item.client_message_id", "varchar(64)|YES|null|ascii|ascii_bin|");
        expected.put("mission_timeline_item.text", "varchar(1000)|YES|null|utf8mb4|utf8mb4_bin|");
        expected.put("mission_timeline_item.created_at", "datetime(6)|NO|null|null|null|");
        if (!columns.equals(expected)) throw invalid();
        if (exists(connection, "SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN " + TABLES
            + " AND (table_type <> 'BASE TABLE' OR engine <> 'InnoDB') LIMIT 1")) throw invalid();
        Map<String, List<String>> indexes = new HashMap<>();
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            try (var rows = statement.executeQuery("SELECT table_name,index_name,column_name,sub_part,expression,index_type,is_visible "
                + "FROM information_schema.statistics WHERE table_schema=DATABASE() AND non_unique=0 AND table_name IN " + TABLES
                + " ORDER BY table_name,index_name,seq_in_index")) {
                while (rows.next()) {
                    if (rows.getObject(4) != null || rows.getObject(5) != null || !"BTREE".equals(rows.getString(6)) || !"YES".equals(rows.getString(7))) throw invalid();
                    indexes.computeIfAbsent(rows.getString(1) + "." + rows.getString(2), key -> new ArrayList<>()).add(rows.getString(3));
                }
            }
        }
        if (!indexes.equals(Map.of("mission_timeline_counter.PRIMARY", List.of("mission_id"),
            "mission_timeline_item.PRIMARY", List.of("id"),
            "mission_timeline_item.uk_timeline_mission_sequence", List.of("mission_id", "sequence_no"),
            "mission_timeline_item.uk_timeline_history", List.of("history_id"),
            "mission_timeline_item.uk_timeline_client", List.of("mission_id", "sender_user_id", "client_message_id")))) throw invalid();
        Map<String, String> foreignKeys = new HashMap<>();
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            try (var rows = statement.executeQuery("SELECT k.constraint_name,k.column_name,k.referenced_table_name,k.referenced_column_name,"
                + "k.referenced_table_schema=DATABASE(),r.update_rule,r.delete_rule FROM information_schema.key_column_usage k "
                + "JOIN information_schema.referential_constraints r ON r.constraint_schema=k.constraint_schema AND r.constraint_name=k.constraint_name "
                + "WHERE k.table_schema=DATABASE() AND k.table_name IN " + TABLES + " AND k.referenced_table_name IS NOT NULL")) {
                while (rows.next()) {
                    if (!rows.getBoolean(5) || !Set.of("RESTRICT", "NO ACTION").contains(rows.getString(6))
                        || !Set.of("RESTRICT", "NO ACTION").contains(rows.getString(7)) || foreignKeys.put(rows.getString(1),
                        rows.getString(2) + ":" + rows.getString(3) + ":" + rows.getString(4)) != null) throw invalid();
                }
            }
        }
        if (!foreignKeys.equals(Map.of("fk_timeline_counter_mission", "mission_id:mission:id",
            "fk_timeline_item_mission", "mission_id:mission:id", "fk_timeline_item_history", "history_id:mission_hist:id"))) throw invalid();
        Map<String, String> checks = new HashMap<>();
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            try (var rows = statement.executeQuery("SELECT t.constraint_name,c.check_clause,t.enforced FROM information_schema.table_constraints t "
                + "JOIN information_schema.check_constraints c ON c.constraint_schema=t.constraint_schema AND c.constraint_name=t.constraint_name "
                + "WHERE t.table_schema=DATABASE() AND t.table_name IN " + TABLES + " AND t.constraint_type='CHECK'")) {
                while (rows.next()) {
                    if (!"YES".equals(rows.getString(3)) || checks.put(rows.getString(1), canonicalCheck(rows.getString(2))) != null) throw invalid();
                }
            }
        }
        if (!checks.equals(Map.of("chk_timeline_counter_sequence", canonicalCheck("last_sequence >= 0"),
            "chk_timeline_item_sequence", canonicalCheck("sequence_no > 0"),
            "chk_timeline_item_role", canonicalCheck("sender_role IN ('PARENT','CHILD')"),
            "chk_timeline_item_kind", canonicalCheck("(kind='HISTORY' AND history_id IS NOT NULL AND client_message_id IS NULL AND text IS NULL)"
                + " OR (kind='TEXT' AND history_id IS NULL AND client_message_id IS NOT NULL AND CHAR_LENGTH(client_message_id) BETWEEN 1 AND 64"
                + " AND text IS NOT NULL AND CHAR_LENGTH(text) BETWEEN 1 AND 1000)")))) throw invalid();
    }

    private static void verifyRecentSnapshot(Connection connection) throws Exception {
        boolean autoCommit = connection.getAutoCommit();
        int isolation = connection.getTransactionIsolation();
        if (!autoCommit) throw invalid();
        try {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            // 각 원본의 기본 키 역순 최대 64개만 조사하고 연결은 고유·기본 키로 조회한다.
            if (exists(connection, "SELECT 1 FROM (SELECT * FROM mission_hist ORDER BY id DESC LIMIT 64) h "
                + "LEFT JOIN mission_timeline_item i ON i.history_id=h.id LEFT JOIN mission m ON m.id=h.mission_id "
                + "WHERE i.id IS NULL OR i.kind<>'HISTORY' OR i.mission_id<>h.mission_id OR i.sender_user_id<>h.actor_user_id "
                + "OR NOT (i.created_at <=> h.created_at) OR i.sender_role<>CASE WHEN h.actor_user_id=m.assigned_child_id THEN 'CHILD' ELSE 'PARENT' END LIMIT 1")) throw invalid();
            if (exists(connection, "SELECT 1 FROM (SELECT * FROM mission_timeline_item ORDER BY id DESC LIMIT 64) i "
                + "LEFT JOIN mission_hist h ON h.id=i.history_id LEFT JOIN mission_timeline_counter c ON c.mission_id=i.mission_id "
                + "WHERE c.mission_id IS NULL OR c.last_sequence<i.sequence_no OR (i.kind='HISTORY' AND "
                + "(h.id IS NULL OR h.mission_id<>i.mission_id OR h.actor_user_id<>i.sender_user_id OR NOT (h.created_at <=> i.created_at))) LIMIT 1")) throw invalid();
            if (exists(connection, "SELECT 1 FROM (SELECT * FROM mission_timeline_counter ORDER BY mission_id DESC LIMIT 64) c "
                + "WHERE c.last_sequence<>COALESCE((SELECT MAX(i.sequence_no) FROM mission_timeline_item i WHERE i.mission_id=c.mission_id),0) LIMIT 1")) throw invalid();
        } finally {
            connection.rollback();
            connection.setAutoCommit(autoCommit);
            connection.setTransactionIsolation(isolation);
        }
    }

    private static boolean exists(Connection connection, String query) throws Exception {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            try (ResultSet rows = statement.executeQuery(query)) { return rows.next(); }
        }
    }

    static String canonicalCheck(String expression) {
        return new CheckParser(expression).parse();
    }

    private record Node(String operator, List<Node> children, String atom) {
        static Node combine(String operator, List<Node> children) {
            if (children.size() == 1) return children.get(0);
            List<Node> flattened = new ArrayList<>();
            for (Node child : children) {
                if (operator.equals(child.operator)) flattened.addAll(child.children);
                else flattened.add(child);
            }
            return new Node(operator, flattened, null);
        }
        String canonical() { return atom != null ? atom : operator + children.stream().map(Node::canonical).toList(); }
    }

    private static final class CheckParser {
        private static final Pattern TOKEN = Pattern.compile("'(?:''|[^'])*'|>=|<=|<>|!=|[a-zA-Z_][a-zA-Z_0-9]*|[0-9]+|[=><(),]");
        private final List<String> tokens = new ArrayList<>();
        private int index;
        CheckParser(String value) {
            String expression = value.replace("`", "");
            var matcher = TOKEN.matcher(expression);
            int end = 0;
            while (matcher.find()) {
                if (!expression.substring(end, matcher.start()).isBlank()) throw invalid();
                String token = matcher.group();
                end = matcher.end();
                if (Set.of("_ascii", "_utf8mb4", "_utf8mb3", "_utf8").contains(token.toLowerCase(Locale.ROOT))) continue;
                tokens.add(token.startsWith("'") ? token : token.toLowerCase(Locale.ROOT));
            }
            if (!expression.substring(end).isBlank()) throw invalid();
        }
        String parse() {
            Node result = or();
            if (index != tokens.size()) throw invalid();
            return result.canonical();
        }
        Node or() {
            List<Node> nodes = new ArrayList<>();nodes.add(and());
            while (take("or")) nodes.add(and());
            return Node.combine("or", nodes);
        }
        Node and() {
            List<Node> nodes = new ArrayList<>();nodes.add(term());
            while (take("and")) nodes.add(term());
            return Node.combine("and", nodes);
        }
        Node term() {
            if (take("(")) {
                Node nested = or();
                if (!take(")")) throw invalid();
                return nested;
            }
            List<String> atom = new ArrayList<>();int depth = 0;boolean between = false;
            while (index < tokens.size()) {
                String token = tokens.get(index);
                if (depth == 0 && (token.equals(")") || token.equals("or") || token.equals("and") && !between)) break;
                index++;atom.add(token);
                if (token.equals("(")) depth++;
                if (token.equals(")")) depth--;
                if (depth == 0 && token.equals("between")) between = true;
                else if (depth == 0 && token.equals("and")) between = false;
            }
            if (atom.isEmpty() || depth != 0 || between) throw invalid();
            return new Node(null, List.of(), String.join(" ", atom));
        }
        boolean take(String token) {
            if (index < tokens.size() && tokens.get(index).equals(token)) { index++;return true; }
            return false;
        }
    }

    private static IllegalStateException invalid() {
        return new IllegalStateException("승인된 타임라인 이관·구조·무결성 조건을 입증하지 못했습니다.");
    }
}
