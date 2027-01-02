package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class MissionTimelineCheckQuotingTest {
    static final String KIND = "(kind='HISTORY' AND history_id IS NOT NULL AND client_message_id IS NULL AND text IS NULL)"
        + " OR (kind='TEXT' AND history_id IS NULL AND client_message_id IS NOT NULL AND CHAR_LENGTH(client_message_id) BETWEEN 1 AND 64"
        + " AND text IS NOT NULL AND CHAR_LENGTH(text) BETWEEN 1 AND 1000)";

    // 정상 전체 메타데이터를 먼저 통과시킨 뒤 HISTORY 내부의 백틱 한 글자만 바꾼다.
    @Test
    void HISTORY_리터럴의_백틱_한_글자는_실제_구조_검사에서_거절한다() throws Exception {
        var normal = new Metadata(KIND);
        inspect(normal);
        assertThat(normal.queries).hasSize(5).endsWith("CHECK");
        var changed = new Metadata(KIND.replace("HISTORY", "HIS`TORY"));
        Exception rejection = null;
        try { inspect(changed); } catch (IllegalStateException expected) { rejection = expected; }
        assertThat(changed.queries).isEqualTo(normal.queries);
        assertThat(changed.checkValues).containsExactlyElementsOf(normal.checkValues.stream()
            .map(value -> value.replace("HISTORY", "HIS`TORY")).toList());
        assertThat(rejection).isInstanceOf(IllegalStateException.class);
    }

    // 공개 범위를 늘리지 않고 원래 inspect가 사용하는 구조 검사의 CHECK 비교까지 호출한다.
    private static void inspect(Metadata metadata) throws Exception {
        var method = MissionTimelineSchemaInspection.class.getDeclaredMethod("verifyStructure", Connection.class);
        method.setAccessible(true);
        try { method.invoke(null, metadata.connection()); }
        catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception cause) throw cause;
            throw failure;
        }
    }

    private static final class Metadata {
        final String kind;
        final List<String> queries = new ArrayList<>(), checkValues = new ArrayList<>();
        Metadata(String kind) { this.kind = kind; }
        Connection connection() {
            return proxy(Connection.class, (method, args) -> {
                if (method.equals("createStatement")) return proxy(Statement.class, (name, values) -> {
                    if (name.equals("setQueryTimeout")) { assertThat(values[0]).isEqualTo(10); return null; }
                    if (name.equals("executeQuery")) return query((String) values[0]);
                    if (name.equals("close")) return null;
                    throw new AssertionError("허용되지 않은 메타데이터 호출");
                });
                throw new AssertionError("허용되지 않은 연결 호출");
            });
        }
        ResultSet query(String sql) {
            List<Object[]> data = new ArrayList<>(); boolean checks = false;
            if (sql.contains("information_schema.columns")) {
                queries.add("COLUMNS");
                for (String name : List.of("mission_id", "last_sequence")) data.add(column("mission_timeline_counter", name, "bigint", "NO", null, null, ""));
                for (String name : List.of("mission_id", "sequence_no", "sender_user_id")) data.add(column("mission_timeline_item", name, "bigint", "NO", null, null, ""));
                data.add(column("mission_timeline_item", "id", "bigint", "NO", null, null, "auto_increment"));
                data.add(column("mission_timeline_item", "history_id", "bigint", "YES", null, null, ""));
                for (String name : List.of("kind", "sender_role")) data.add(column("mission_timeline_item", name, "varchar(16)", "NO", "ascii", "ascii_bin", ""));
                data.add(column("mission_timeline_item", "client_message_id", "varchar(64)", "YES", "ascii", "ascii_bin", ""));
                data.add(column("mission_timeline_item", "text", "varchar(1000)", "YES", "utf8mb4", "utf8mb4_bin", ""));
                data.add(column("mission_timeline_item", "created_at", "datetime(6)", "NO", null, null, ""));
            } else if (sql.contains("information_schema.tables")) queries.add("TABLE_TYPE");
            else if (sql.contains("information_schema.statistics")) {
                queries.add("INDEXES");
                index(data,"mission_timeline_counter","PRIMARY","mission_id");
                index(data,"mission_timeline_item","PRIMARY","id");
                index(data,"mission_timeline_item","uk_timeline_mission_sequence","mission_id","sequence_no");
                index(data,"mission_timeline_item","uk_timeline_history","history_id");
                index(data,"mission_timeline_item","uk_timeline_client","mission_id","sender_user_id","client_message_id");
            } else if (sql.contains("information_schema.key_column_usage")) {
                queries.add("FOREIGN_KEYS");
                data.add(new Object[]{"fk_timeline_counter_mission","mission_id","mission","id",true,"RESTRICT","RESTRICT"});
                data.add(new Object[]{"fk_timeline_item_mission","mission_id","mission","id",true,"RESTRICT","RESTRICT"});
                data.add(new Object[]{"fk_timeline_item_history","history_id","mission_hist","id",true,"RESTRICT","RESTRICT"});
            } else if (sql.contains("information_schema.check_constraints")) {
                queries.add("CHECK"); checks = true;
                Map<String,String> values = new LinkedHashMap<>();
                values.put("chk_timeline_counter_sequence","last_sequence >= 0");
                values.put("chk_timeline_item_sequence","sequence_no > 0");
                values.put("chk_timeline_item_role","sender_role IN ('PARENT','CHILD')");
                values.put("chk_timeline_item_kind",kind);
                values.forEach((name,value)->data.add(new Object[]{name,value,"YES"}));
            } else throw new AssertionError("미지원 메타데이터 조회");
            AtomicInteger cursor = new AtomicInteger(-1); boolean isChecks = checks;
            return proxy(ResultSet.class, (name,args)->{
                if (name.equals("next")) return cursor.incrementAndGet()<data.size();
                if (name.equals("close")) return null;
                if (List.of("getString","getObject","getBoolean").contains(name)) {
                    Object value=data.get(cursor.get())[(int)args[0]-1];
                    if (isChecks && name.equals("getString") && args[0].equals(2)) checkValues.add((String)value);
                    return value;
                }
                throw new AssertionError("미지원 메타데이터 값 조회");
            });
        }
        static Object[] column(String table,String name,String type,String nullable,String charset,String collation,String extra) { return new Object[]{table,name,type,nullable,null,charset,collation,extra}; }
        static void index(List<Object[]> rows,String table,String name,String... columns) { for(String column:columns) rows.add(new Object[]{table,name,column,null,null,"BTREE","YES"}); }
    }
    private interface Call { Object invoke(String method,Object[] args); }
    private static <T> T proxy(Class<T> type,Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(p,m,a)->call.invoke(m.getName(),a)));
    }
}
