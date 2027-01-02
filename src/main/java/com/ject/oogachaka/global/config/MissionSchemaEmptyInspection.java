package com.ject.oogachaka.global.config;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** 이력표가 없을 때만 현재 권한의 가시성과 실제 객체 부재를 읽기 전용으로 확인한다. */
final class MissionSchemaEmptyInspection {
    private MissionSchemaEmptyInspection() { }

    static void requireEmpty(Connection connection, String database) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            int mode;
            try (var rows = statement.executeQuery("SELECT @@partial_revokes")) {
                if (!rows.next()) throw unknown();
                mode = rows.getInt(1);
                if (rows.wasNull() || (mode != 0 && mode != 1) || rows.next()) throw unknown();
            }
            Set<String> visible = new HashSet<>();
            var pattern = Pattern.compile("^GRANT (.+?) ON (.+?) TO .+$");
            try (var rows = statement.executeQuery("SHOW GRANTS")) {
                while (rows.next()) {
                    String value = rows.getString(1);
                    if (value == null) throw unknown();
                    var grant = pattern.matcher(value);
                    if (!grant.matches() || !scope(grant.group(2), database, mode)) continue;
                    for (String privilege : grant.group(1).split(",")) visible.add(privilege.trim());
                }
            }
            // DB 전체 SELECT는 숨은 표·뷰를, EXECUTE와 EVENT는 루틴·이벤트의 가시성을 입증한다.
            // 표가 전혀 없음이 입증되면 그 표에 속한 트리거도 존재할 수 없다.
            if (!visible.contains("ALL PRIVILEGES")
                && !visible.containsAll(Set.of("SELECT", "EXECUTE", "EVENT"))) throw unknown();
            try (var rows = statement.executeQuery("SELECT 1 FROM information_schema.routines WHERE routine_schema=DATABASE()"
                + " UNION ALL SELECT 1 FROM information_schema.events WHERE event_schema=DATABASE()"
                + " UNION ALL SELECT 1 FROM information_schema.triggers WHERE trigger_schema=DATABASE() LIMIT 1")) {
                if (rows.next()) throw new IllegalStateException("이력 없는 스키마의 업무 객체가 존재합니다.");
            }
        }
    }

    private static boolean scope(String scope, String database, int mode) {
        if (database == null || database.isBlank()) return false;
        // 부분 회수가 켜진 전역 권한은 이 대상의 가시성 증거로 대체하지 않는다.
        if (scope.equals("*.*")) return mode == 0;
        if (mode == 1) return scope.equals("`" + database.replace("`", "``") + "`.*");
        if (scope.isEmpty() || scope.charAt(0) != '`') return false;
        var name = new StringBuilder();
        int index = 1;
        while (index < scope.length()) {
            char value = scope.charAt(index++);
            if (value == '`') {
                if (index < scope.length() && scope.charAt(index) == '`') {
                    name.append('`'); index++; continue;
                }
                return scope.substring(index).equals(".*") && database.contentEquals(name);
            }
            if (value == '\\') {
                if (index >= scope.length() || scope.charAt(index++) != '_') return false;
                name.append('_');
            } else {
                if (value == '_' || value == '%') return false;
                name.append(value);
            }
        }
        return false;
    }

    private static IllegalStateException unknown() {
        return new IllegalStateException("이력 없는 스키마의 전체 객체 가시성을 입증하지 못했습니다.");
    }
}
