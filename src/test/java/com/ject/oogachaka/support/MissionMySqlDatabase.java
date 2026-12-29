package com.ject.oogachaka.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.mysql.MySQLContainer;

/** 기존 MySQL 8.4·앱/이관 권한 구성을 사용하고, 접속 정보는 컨테이너마다 새로 만든다. */
public final class MissionMySqlDatabase extends MySQLContainer {

    private final Credentials application = Credentials.create("app");
    private final Credentials migration = Credentials.create("migrator");

    public MissionMySqlDatabase() {
        super("mysql:8.4");
        withDatabaseName("oogachaka");
        withUsername("bootstrap_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        withPassword(UUID.randomUUID().toString());
        withCommand("--log-bin=mysql-bin", "--log-bin-trust-function-creators=0",
            "--innodb-buffer-pool-size=64M", "--max-connections=40");
        withCopyToContainer(Transferable.of(initializationSql()), "/docker-entrypoint-initdb.d/01-users.sql");
    }

    public Credentials application() {
        return application;
    }

    public Credentials migration() {
        return migration;
    }

    private String initializationSql() {
        try {
            String sql = Files.readString(Path.of("docker/mysql/init/01-users.sql"));
            sql = replaceAccount(sql, "app", application);
            return replaceAccount(sql, "migrator", migration);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static String replaceAccount(String sql, String original, Credentials credentials) {
        Pattern creation = Pattern.compile("CREATE USER '" + original + "'@'%' IDENTIFIED BY '[^']*';");
        if (!creation.matcher(sql).find()) {
            throw new IllegalStateException("기존 격리 DB 초기화 계정 형식을 확인하지 못했습니다.");
        }
        String replacement = "CREATE USER '" + credentials.username() + "'@'%' IDENTIFIED BY '" + credentials.password() + "';";
        return creation.matcher(sql).replaceFirst(Matcher.quoteReplacement(replacement))
            .replace("TO '" + original + "'@'%'", "TO '" + credentials.username() + "'@'%'");
    }

    public record Credentials(String username, String password) {
        private static Credentials create(String prefix) {
            return new Credentials(prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                UUID.randomUUID().toString());
        }

        @Override
        public String toString() {
            return "격리 시험 계정";
        }
    }
}
