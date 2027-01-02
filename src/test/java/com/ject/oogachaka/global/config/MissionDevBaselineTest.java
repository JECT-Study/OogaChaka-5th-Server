package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationInfoService;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.core.api.output.ValidateResult;
import org.flywaydb.core.internal.database.base.Schema;
import org.flywaydb.core.internal.jdbc.JdbcTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.flyway.autoconfigure.FlywayProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.util.TestPropertyValues;

/** 실제 dev 설정 원본만 바인딩하고 모든 JDBC·이관 쓰기는 대역으로 제한한다. */
class MissionDevBaselineTest {
    @TempDir Path temporary;
    enum Shape { FRESH, BEFORE12, SEED, COMPLETE, TABLE, EVENT, ROUTINE, TRIGGER, HIDDEN, QUERY_ERROR, CLOSE_ERROR }

    // 선택적 기능의 실제 발견은 별도 결합 회귀에서 유지한다. 이 대역은 기존 34 이미지의 범위만 고정한다.
    private static ClassLoader baselineImageLoader() {
        var excluded = Set.of("db/migration/" + MissionMigrationContract.ACCOUNT.script(),
            "db/migration/" + MissionMigrationContract.TIMELINE.script(),
            "com/ject/oogachaka/mission/timeline/MissionTimelineCapability.class");
        return new ClassLoader(MissionDevBaselineTest.class.getClassLoader()) {
            @Override public java.net.URL getResource(String name) {
                return excluded.contains(name) ? null : super.getResource(name);
            }
            @Override public Enumeration<java.net.URL> getResources(String name) throws java.io.IOException {
                return excluded.contains(name) ? Collections.emptyEnumeration() : super.getResources(name);
            }
        };
    }

    private boolean actualDevBaseline() throws Exception {
        Path empty = Files.createTempFile(temporary, "personal-", ".properties");
        boolean[] actual = {false};
        new ApplicationContextRunner().withInitializer(context -> {
            var environment = context.getEnvironment();
            environment.getPropertySources().remove("systemEnvironment");
            environment.getPropertySources().remove("systemProperties");
            TestPropertyValues.of("spring.profiles.active=dev", "app.local-config=" + empty.toUri()).applyTo(context);
            new ConfigDataApplicationContextInitializer().initialize(context);
        }).run(context -> {
            assertThat(context).hasNotFailed();
            actual[0] = Binder.get(context.getEnvironment()).bind("spring.flyway", FlywayProperties.class)
                .get().isBaselineOnMigrate();
            assertThat(actual[0]).isTrue();
            var name = org.springframework.boot.context.properties.source.ConfigurationPropertyName.of("spring.flyway.baseline-on-migrate");
            boolean original = false;
            for (var source : org.springframework.boot.context.properties.source.ConfigurationPropertySources.get(context.getEnvironment())) {
                var property = source.getConfigurationProperty(name);
                if (property != null) {
                    original = property.getOrigin() != null && property.getOrigin().toString().contains("application.properties");
                    break;
                }
            }
            assertThat(original).isTrue();
        });
        return actual[0];
    }

    // 부모에서도 같은 진입점·표본을 사용해 실제 dev true와 프로브 기본 false의 판정 차이를 재현한다.
    @Test void 실제_dev_설정과_프로브의_첫_전환_판정은_같다() throws Exception {
        var app = new Harness(Shape.FRESH, actualDevBaseline());
        var probe = new Harness(Shape.FRESH, new FluentConfiguration().isBaselineOnMigrate());
        assertThat(probe.configuration.isBaselineOnMigrate()).isFalse();
        assertThat(probe.probe()).contains("\"state\":\"fresh\"");
        assertThat(app.inspect()).isEqualTo("fresh");
        assertThat(app.applicationGrantQueries.get()).isZero();
        assertThat(app.migrationGrantQueries.get()).isPositive();
        app.start();
        verify(app.flyway).migrate();
        verify(app.flyway, never()).baseline();
    }

    // 설정값을 임의 true로 주입하지 않고 실제 dev 바인딩을 모든 정상 상태에 반복 사용한다.
    @Test void 실제_dev의_정상_기존_상태는_기동과_프로브를_허용한다() throws Exception {
        boolean dev = actualDevBaseline();
        for (var shape : List.of(Shape.BEFORE12, Shape.SEED, Shape.COMPLETE)) {
            String expected = shape == Shape.COMPLETE ? "complete" : "pre-v13";
            var app = new Harness(shape, dev); var probe = new Harness(shape, false);
            assertThat(app.inspect()).isEqualTo(expected);
            assertThat(probe.probe()).contains("\"state\":\"" + expected + "\"");
            app.start(); verify(app.flyway).migrate(); verify(app.flyway, never()).baseline();
            assertThat(app.writes.get()).isZero();
        }
    }

    // 기본 baseline 회귀는 V15 이전 이미지 입력이다. 결합 클래스패스는 별도 정합 입력으로 검사한다.
    @Test void 현재_이미지의_선택적_이관_목록은_실제_리소스와_함께_검사한다() throws Exception {
        var loader = getClass().getClassLoader();
        var app = new Harness(Shape.FRESH, actualDevBaseline(), loader);
        var probe = new Harness(Shape.FRESH, false, loader);
        assertThat(app.inspect()).isEqualTo("fresh");
        assertThat(probe.probe()).contains("\"state\":\"fresh\"");
        app.start();
        verify(app.flyway).migrate();
        verify(app.flyway, never()).baseline();
        assertThat(app.writes.get()).isZero();
    }

    @Test void 현재_이미지와_해석_목록의_V15_불일치는_첫_쓰기_전에_거절한다() throws Exception {
        var loader = getClass().getClassLoader();
        for (boolean deployProbe : List.of(false, true)) {
            var harness = new Harness(Shape.FRESH, actualDevBaseline(), loader);
            var inconsistent = new ArrayList<>(MissionMigrationContract.PREDECESSORS);
            if (loader.getResource("db/migration/" + MissionMigrationContract.TIMELINE.script()) == null) {
                inconsistent.add(MissionMigrationContract.ACCOUNT);
                inconsistent.add(MissionMigrationContract.TIMELINE);
            }
            var inconsistentMigrations = inconsistent.stream()
                .map(MissionMigrationFixtures::resolved).toArray(MigrationInfo[]::new);
            when(harness.readonly.info().all()).thenReturn(inconsistentMigrations);
            if (deployProbe) assertThatThrownBy(harness::probe).isInstanceOf(IllegalStateException.class);
            else assertThatThrownBy(harness::start).isInstanceOf(IllegalStateException.class);
            harness.noWrites();
        }
    }

    // 표가 없는 이벤트 전용 스키마도 별도 프로브와 앱 모두 baseline·migrate·첫 쓰기 전에 거절한다.
    @Test void 이벤트만_있는_스키마는_두_진입에서_첫_쓰기_전에_거절한다() throws Exception {
        var probe = new Harness(Shape.EVENT, false);
        assertThatThrownBy(probe::probe).isInstanceOf(IllegalStateException.class);
        var app = new Harness(Shape.EVENT, actualDevBaseline());
        assertThatThrownBy(app::start).isInstanceOf(IllegalStateException.class);
        assertThat(probe.sql.stream().anyMatch(q -> q.contains("information_schema.events"))).isTrue();
        app.noWrites(); probe.noWrites();
    }

    // 이력 없는 표·루틴·트리거, 조회 실패·닫기 실패와 가시성 불명은 새 설치로 분류하지 않는다.
    @Test void 이력_없는_업무_객체와_가시성_불명은_쓰기_전에_거절한다() throws Exception {
        boolean dev = actualDevBaseline();
        for (var shape : List.of(Shape.TABLE, Shape.ROUTINE, Shape.TRIGGER, Shape.HIDDEN, Shape.QUERY_ERROR, Shape.CLOSE_ERROR)) {
            var app = new Harness(shape, dev); var probe = new Harness(shape, false);
            assertThatThrownBy(app::start).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(probe::probe).isInstanceOf(Exception.class);
            app.noWrites(); probe.noWrites();
        }
    }

    // 현재 설정의 순서·최신 대상 보호와 별도 프로브의 환경 옵션 제한은 유지한다.
    @Test void 순서와_프로브_설정_우회는_계속_차단한다() throws Exception {
        for (boolean outOfOrder : List.of(false, true)) {
            var app = new Harness(Shape.FRESH, actualDevBaseline());
            if (outOfOrder) app.configuration.outOfOrder(true); else app.configuration.target("12");
            assertThatThrownBy(app::start).isInstanceOf(IllegalStateException.class);
            app.noWrites();
        }
        var probe = new Harness(Shape.FRESH, false);
        var forbidden = new HashMap<>(probe.environment());
        forbidden.put("SPRING_FLYWAY_BASELINE_ON_MIGRATE", "true");
        assertThatThrownBy(() -> MissionSchemaProbeCommand.probe(forbidden)).isInstanceOf(IllegalStateException.class);
        probe.noWrites();
    }

    // 고정 Flyway 구현을 실제로 호출하되 SQL 응답만 대역화해 이벤트 조회 포함/미포함을 구분한다.
    @Test void 고정_Flyway의_이벤트_전용_스키마_판별을_대조한다() throws Exception {
        for (boolean queryable : List.of(true, false)) {
            var jdbc = mock(JdbcTemplate.class);
            Class<?> databaseType = Class.forName("org.flywaydb.database.mysql.MySQLDatabase");
            Class<?> schemaType = Class.forName("org.flywaydb.database.mysql.MySQLSchema");
            var database = mock(databaseType);
            var field = databaseType.getDeclaredField("eventSchedulerQueryable");
            field.setAccessible(true); field.setBoolean(database, queryable);
            var queries = new ArrayList<String>();
            when(jdbc.queryForInt(anyString(), any(String[].class))).thenAnswer(invocation -> {
                String query = invocation.getArgument(0); queries.add(query);
                return query.contains("information_schema.events") ? 1 : 0;
            });
            Constructor<?> constructor = schemaType.getDeclaredConstructor(JdbcTemplate.class, databaseType, String.class);
            constructor.setAccessible(true);
            Schema<?, ?> schema = (Schema<?, ?>) constructor.newInstance(jdbc, database, "fixture");
            assertThat(schema.empty()).isEqualTo(!queryable);
            assertThat(queries).hasSize(1);
            assertThat(queries.get(0).contains("information_schema.events")).isEqualTo(queryable);
        }
    }

    // 새 가시성 증명도 모드별 전체 DB 리터럴만 인정하고 패턴·다른 DB·불명은 거절한다.
    @Test void 빈_스키마의_권한_범위는_정확한_DB와_서버_모드를_요구한다() throws Exception {
        boolean dev = actualDevBaseline();
        for (int mode : List.of(0, 1)) {
            var app = new Harness(Shape.FRESH, dev);
            app.database = "fixture_db"; app.partialRevokes = mode;
            app.grant = "GRANT SELECT, EXECUTE, EVENT ON `" + (mode == 0 ? "fixture\\_db" : "fixture_db") + "`.* TO 'redacted'";
            assertThat(app.inspect()).isEqualTo("fresh");
        }
        for (var grant : List.of("GRANT ALL PRIVILEGES ON `other`.* TO 'redacted'",
            "GRANT ALL PRIVILEGES ON `fixture_db`.* TO 'redacted'",
            "GRANT ALL PRIVILEGES ON `fixture%db`.* TO 'redacted'",
            "GRANT ALL PRIVILEGES ON `fixture\\\\_db`.* TO 'redacted'",
            "GRANT ALL PRIVILEGES ON `fixture\\_db`.`table` TO 'redacted'")) {
            var app = new Harness(Shape.FRESH, dev); app.database = "fixture_db"; app.grant = grant;
            assertThatThrownBy(app::start).isInstanceOf(IllegalStateException.class); app.noWrites();
        }
        var revoked = new Harness(Shape.FRESH, dev); revoked.partialRevokes = 1;
        revoked.grant = "GRANT ALL PRIVILEGES ON *.* TO 'redacted'";
        assertThatThrownBy(revoked::start).isInstanceOf(IllegalStateException.class); revoked.noWrites();
    }

    private static final class Harness {
        String database = "fixture"; String grant; int partialRevokes = 0;
        final Shape shape; final DataSource application = mock(DataSource.class), migration = mock(DataSource.class);
        final Flyway flyway = mock(Flyway.class), readonly = mock(Flyway.class);
        final FluentConfiguration configuration;
        final FluentConfiguration readonlyBuilder = mock(FluentConfiguration.class, RETURNS_SELF);
        final List<String> sql = new ArrayList<>();
        final AtomicInteger writes = new AtomicInteger();
        final AtomicInteger applicationGrantQueries = new AtomicInteger(), migrationGrantQueries = new AtomicInteger();
        Harness(Shape shape, boolean baseline) throws Exception {
            this(shape, baseline, baselineImageLoader());
        }
        Harness(Shape shape, boolean baseline, ClassLoader imageLoader) throws Exception {
            this.shape = shape;
            configuration = new FluentConfiguration(imageLoader).dataSource(migration).baselineOnMigrate(baseline);
            when(application.getConnection()).thenAnswer(i -> connection(false));
            when(migration.getConnection()).thenAnswer(i -> connection(true));
            when(flyway.getConfiguration()).thenReturn(configuration);
            when(readonly.getConfiguration()).thenReturn(configuration);
            when(readonlyBuilder.load()).thenReturn(readonly);
            var validation = new ValidateResult("12.4.0", "fixture", null, true, 0, List.of(), List.of());
            when(readonly.validateWithResult()).thenReturn(validation);
            var info = mock(MigrationInfoService.class);
            var resolved = new ArrayList<>(MissionMigrationContract.PREDECESSORS);
            for (var optional : List.of(MissionMigrationContract.ACCOUNT, MissionMigrationContract.TIMELINE)) {
                if (imageLoader.getResource("db/migration/" + optional.script()) != null) resolved.add(optional);
            }
            MigrationInfo[] required = resolved.stream().map(MissionMigrationFixtures::resolved).toArray(MigrationInfo[]::new);
            when(info.all()).thenReturn(required); when(readonly.info()).thenReturn(info);
        }
        String inspect() throws Exception {
            try (var factory = mockStatic(Flyway.class)) {
                factory.when(Flyway::configure).thenReturn(readonlyBuilder);
                return MissionSchemaProbeCommand.inspect(application, flyway);
            }
        }
        void start() {
            try (var factory = mockStatic(Flyway.class)) {
                factory.when(Flyway::configure).thenReturn(readonlyBuilder);
                MissionSchemaMigrationConfig.migrateAfterInspection(application, flyway);
            }
        }
        Map<String,String> environment() {
            return Map.of("SPRING_DATASOURCE_URL","jdbc:mysql://fixture.invalid/example","SPRING_DATASOURCE_USERNAME","fixture_app",
                "SPRING_DATASOURCE_PASSWORD","fixture-only","SPRING_FLYWAY_USER","fixture_migration","SPRING_FLYWAY_PASSWORD","fixture-only");
        }
        String probe() throws Exception {
            var configured = mock(FluentConfiguration.class, RETURNS_SELF);
            when(configured.load()).thenReturn(flyway);
            try (var driver = mockStatic(DriverManager.class); var factory = mockStatic(Flyway.class)) {
                driver.when(() -> DriverManager.getConnection(anyString(), anyString(), anyString())).thenAnswer(i -> connection("fixture_migration".equals(i.getArgument(1))));
                factory.when(Flyway::configure).thenReturn(configured, readonlyBuilder);
                return MissionSchemaProbeCommand.probe(environment());
            }
        }
        void noWrites() {
            verify(flyway, never()).migrate(); verify(flyway, never()).baseline();
            assertThat(writes.get()).isZero();
        }
        Connection connection(boolean migrationRole) throws Exception {
            var connection = mock(Connection.class);
            when(connection.createStatement()).thenAnswer(i -> {
                var statement = mock(Statement.class);
                when(statement.executeQuery(anyString())).thenAnswer(q -> query(q.getArgument(0), migrationRole));
                when(statement.execute(anyString())).thenAnswer(q -> { writes.incrementAndGet(); throw new AssertionError("SQL write forbidden"); });
                when(statement.executeUpdate(anyString())).thenAnswer(q -> { writes.incrementAndGet(); throw new AssertionError("SQL write forbidden"); });
                return statement;
            });
            when(connection.prepareStatement(anyString())).thenAnswer(i -> {
                String query = i.getArgument(0);
                if (!query.startsWith("SELECT GET_LOCK(") && !query.startsWith("SELECT RELEASE_LOCK(")) {
                    writes.incrementAndGet(); throw new AssertionError("Prepared write forbidden");
                }
                var statement = mock(PreparedStatement.class);
                when(statement.executeQuery()).thenAnswer(q -> rows(List.<Object[]>of(new Object[]{1}), false));
                return statement;
            });
            return connection;
        }
        ResultSet query(String query, boolean migrationRole) throws Exception {
            sql.add(query);
            if (query.equals("SELECT @@server_uuid, DATABASE()")) return rows(List.<Object[]>of(new Object[]{"fixture-server",database}), false);
            if (query.equals("SELECT DATABASE()")) return rows(List.<Object[]>of(new Object[]{database}), false);
            if (query.equals("SELECT @@partial_revokes")) return rows(List.<Object[]>of(new Object[]{partialRevokes}), false);
            if (query.equals("SHOW GRANTS")) {
                (migrationRole ? migrationGrantQueries : applicationGrantQueries).incrementAndGet();
                String privileges = migrationRole ? "ALL PRIVILEGES" : "SELECT, INSERT, UPDATE, DELETE";
                return rows(List.<Object[]>of(new Object[]{grant != null ? grant : shape == Shape.HIDDEN
                    ? "GRANT SELECT ON `fixture`.* TO 'redacted'" : "GRANT " + privileges + " ON `fixture`.* TO 'redacted'"}), false);
            }
            if (query.startsWith("SELECT table_name FROM information_schema.tables")) {
                var names = shape == Shape.TABLE ? List.of("business") : hasHistory()
                    ? List.of("flyway_schema_history","mission","mission_hist") : List.<String>of();
                return rows(names.stream().map(name -> new Object[]{name}).toList(), false);
            }
            if (query.startsWith("SELECT installed_rank,")) {
                var values = new ArrayList<Object[]>();
                values.add(new Object[]{13,"12","V12__add_character_inventory_user_id_index.sql","add character inventory user id index","SQL",1452172551,true});
                if (shape == Shape.SEED || shape == Shape.COMPLETE) values.add(applied(MissionMigrationContract.SEED,14));
                if (shape == Shape.COMPLETE) { values.add(applied(MissionMigrationContract.POLICY,15)); values.add(applied(MissionMigrationContract.CONDITION,16)); }
                return rows(values,false);
            }
            if (query.startsWith("SELECT column_name,data_type")) {
                if (shape != Shape.COMPLETE) return rows(List.of(),false);
                return rows(List.of(new Object[]{"category","varchar","NO","OTHER",32,0},new Object[]{"difficulty","varchar","YES",null,32,0},
                    new Object[]{"assigned_parent_id","bigint","YES",null,0,0},new Object[]{"first_completion_requested_at","datetime","YES",null,0,6},
                    new Object[]{"deleted_at","datetime","YES",null,0,6},new Object[]{"condition_version","bigint","NO","0",0,0}),false);
            }
            if (query.startsWith("SELECT column_name,non_unique")) return rows(shape == Shape.COMPLETE
                ? List.of(new Object[]{"mission_id",1},new Object[]{"action_type",1}) : List.of(),false);
            if (query.startsWith("SELECT COUNT(*) FROM mission")) return rows(List.<Object[]>of(new Object[]{0}),false);
            if (query.startsWith("SELECT 1 FROM information_schema.routines")) {
                if (shape == Shape.QUERY_ERROR) throw new SQLException("fixture query failure");
                boolean exists = shape == Shape.EVENT || shape == Shape.ROUTINE || shape == Shape.TRIGGER;
                return rows(exists ? List.<Object[]>of(new Object[]{1}) : List.of(), shape == Shape.CLOSE_ERROR);
            }
            if (query.startsWith("SELECT 1 FROM information_schema.tables") || query.startsWith("SELECT 1 FROM information_schema.triggers")) return rows(List.of(),false);
            throw new AssertionError("Unspecified read-only fixture query");
        }
        boolean hasHistory() { return shape == Shape.BEFORE12 || shape == Shape.SEED || shape == Shape.COMPLETE; }
        Object[] applied(MissionMigrationContract.Spec spec,int rank) { return new Object[]{rank,spec.version(),spec.script(),spec.description(),"SQL",spec.checksum(),true}; }
        ResultSet rows(List<Object[]> data, boolean closeError) {
            int[] index = {-1}; boolean[] wasNull = {false};
            return mock(ResultSet.class, invocation -> {
                String method = invocation.getMethod().getName();
                if (method.equals("next")) return ++index[0] < data.size();
                if (method.equals("wasNull")) return wasNull[0];
                if (method.equals("close") && closeError) throw new SQLException("fixture close failure");
                if (Set.of("getString","getObject","getInt","getLong","getBoolean").contains(method)) {
                    Object value = data.get(index[0])[(int)invocation.getArgument(0)-1]; wasNull[0] = value == null;
                    return switch (method) {
                        case "getString" -> value == null ? null : value.toString();
                        case "getInt" -> value == null ? 0 : ((Number)value).intValue();
                        case "getLong" -> value == null ? 0L : ((Number)value).longValue();
                        case "getBoolean" -> value != null && (value instanceof Boolean b ? b : ((Number)value).intValue()!=0);
                        default -> value;
                    };
                }
                return RETURNS_DEFAULTS.answer(invocation);
            });
        }
    }
}
