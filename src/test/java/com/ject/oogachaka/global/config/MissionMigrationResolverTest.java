package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.ClassProvider;
import org.flywaydb.core.api.Location;
import org.flywaydb.core.api.ResourceProvider;
import org.flywaydb.core.api.resource.LoadableResource;
import org.flywaydb.core.api.resolver.ResolvedMigration;
import org.flywaydb.core.internal.parser.ParsingContext;
import org.flywaydb.core.internal.resolver.CompositeMigrationResolver;
import org.flywaydb.core.internal.resolver.sql.SqlMigrationResolver;
import org.flywaydb.core.internal.resource.filesystem.FileSystemResource;
import org.flywaydb.core.internal.sqlscript.SqlScript;
import org.flywaydb.core.internal.sqlscript.SqlScriptExecutorFactory;
import org.flywaydb.core.internal.sqlscript.SqlScriptFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 이름·순서·중복은 실제 resolver로 대조하고 SQL 파서·실행기·DB는 사용하지 않는다. */
class MissionMigrationResolverTest {
    @TempDir Path directory;

    // 서로 다른 설명이라도 같은 정규화 버전은 실제 중복 검사에서 거절한다. SQL은 비민감 합성 표본이다.
    @Test
    void 같은_버전의_다른_설명은_중복을_해결하지_않는다() throws Exception {
        Files.writeString(directory.resolve("V13__first_fixture.sql"), "SELECT 1;\n");
        Files.writeString(directory.resolve("V13__second_fixture.sql"), "SELECT 2;\n");
        assertThatThrownBy(this::resolve).hasMessageContaining("version 13");
    }

    // 정렬과 체크섬은 실제 Flyway resolver의 결과이며 DB 적용 성공과 구분한다.
    @Test
    void 소품_미션_조건_탈퇴_타임라인_순서를_해석한다() throws Exception {
        for (String file : List.of("V15__timeline_fixture.sql", "V13_1__condition_fixture.sql",
                "V14__account_fixture.sql", "V13_0_1__policy_fixture.sql", "V13__seed_fixture.sql")) {
            Files.writeString(directory.resolve(file), "SELECT 1;\n");
        }
        var result = resolve();
        assertThat(result).extracting(value -> value.getVersion().getVersion())
            .containsExactly("13", "13.0.1", "13.1", "14", "15");
        assertThat(result).allSatisfy(value -> {
            assertThat(value.getChecksum()).isNotNull();
            assertThat(value.getType().name()).isEqualTo("SQL");
        });
    }

    private List<ResolvedMigration> resolve() throws Exception {
        var configuration = Flyway.configure().skipDefaultResolvers(true);
        var resources = new ResourceProvider() {
            @Override public LoadableResource getResource(String name) { return null; }
            @Override public Collection<LoadableResource> getResources(String prefix, String[] suffixes) {
                try (var paths = Files.list(directory)) {
                    return paths.filter(path -> path.getFileName().toString().startsWith(prefix))
                        .filter(path -> java.util.Arrays.stream(suffixes).anyMatch(path.toString()::endsWith))
                        .map(path -> (LoadableResource) new FileSystemResource(new Location("filesystem:" + directory),
                            path.toString(), StandardCharsets.UTF_8, false)).toList();
                } catch (java.io.IOException failure) {
                    throw new IllegalStateException("검증 리소스 조회 실패");
                }
            }
        };
        var scripts = mock(SqlScriptFactory.class);
        when(scripts.createSqlScript(any(LoadableResource.class), anyBoolean(), any(ResourceProvider.class)))
            .thenReturn(mock(SqlScript.class));
        var executors = mock(SqlScriptExecutorFactory.class);
        var context = new ParsingContext();
        var sql = new SqlMigrationResolver(resources, executors, scripts, configuration, context);
        var resolver = new CompositeMigrationResolver(resources, mock(ClassProvider.class), configuration,
            executors, scripts, context, null, sql);
        var result = List.copyOf(resolver.resolveMigrations(configuration));
        verifyNoInteractions(executors);
        return result;
    }
}
