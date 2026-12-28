package com.ject.oogachaka.support;

import com.ject.oogachaka.character.service.ChildCharacterInitializer;
import com.ject.oogachaka.family.entity.Family;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import com.ject.oogachaka.family.repository.FamilyRepository;
import com.ject.oogachaka.family.repository.InviteCodeStore;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.config.JpaConfig;
import com.ject.oogachaka.global.image.service.ImageService;
import com.ject.oogachaka.global.crypto.EncryptionService;
import com.ject.oogachaka.global.crypto.TestCryptoKeys;
import com.ject.oogachaka.point.service.PointService;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.repository.UserRepository;
import com.ject.oogachaka.user.service.UserService;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * 실제 MySQL(Testcontainers)에 Flyway 마이그레이션을 적용하고 JPA 슬라이스만 띄우는 통합 테스트 공통 부모.
 * 컨테이너는 JVM에서 한 번만 띄워 모든 하위 클래스가 공유하고, 종료는 Testcontainers(Ryuk)가 맡는다.
 * Docker가 없으면 하위 클래스 전체를 건너뛴다.
 *
 * <p>계정은 로컬 도커 DB와 같이 앱 계정(app, 데이터 조회·변경)과 Flyway 계정(migrator, 스키마 변경)을 나누고,
 * JDBC URL에는 운영 설정처럼 시간대 옵션을 붙이지 않는다. Redis를 쓰는 InviteCodeStore는 목 객체다.
 * 다른 서비스가 필요하면 하위 클래스에서 {@code @Import}로 더한다.
 *
 * <p>테스트 메서드는 트랜잭션 밖에서 실행된다. 잠금·동시성 검증은 실제 커밋이 필요하므로
 * 트랜잭션이 필요하면 {@link #newTransaction()}으로 직접 연다.
 * 데이터는 테스트 사이에 지우지 않으므로 픽스처는 매번 새 사용자로 만들고, 조회는 그 사용자로 한정한다.
 */
@DataJpaTest(showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({
    JpaConfig.class, MySqlIntegrationTest.CryptoTestConfig.class,
    UserService.class, FamilyService.class, PointService.class, ImageService.class, ChildCharacterInitializer.class
})
public abstract class MySqlIntegrationTest {

    // 운영 RDS와 같은 MySQL 8 계열이며 로컬 도커 DB(docs/environment-setup.md)와 같은 8.4다.
    private static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
        .withDatabaseName("oogachaka")
        .withCopyFileToContainer(
            MountableFile.forHostPath("docker/mysql/init/01-users.sql"),
            "/docker-entrypoint-initdb.d/01-users.sql");

    static {
        MYSQL.start();
    }

    @MockitoBean
    private InviteCodeStore inviteCodeStore;

    @Autowired
    protected DataSource dataSource;

    @Autowired
    protected PlatformTransactionManager transactionManager;

    @Autowired
    protected UserRepository userRepository;

    @Autowired
    protected FamilyRepository familyRepository;

    @Autowired
    protected FamilyMemberRepository familyMemberRepository;

    /** JPA 암호화 컨버터(EncryptionConverter)가 쓰는 서비스. 테스트 더미 키로 실제 암·복호화를 한다. */
    @TestConfiguration(proxyBeanMethods = false)
    static class CryptoTestConfig {

        @Bean
        EncryptionService encryptionService() {
            return new EncryptionService(TestCryptoKeys.properties());
        }
    }

    @DynamicPropertySource
    static void mysqlProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "app");
        registry.add("spring.datasource.password", () -> "app");
        // spring.flyway.url은 application.properties에서 spring.datasource.url을 따른다.
        registry.add("spring.flyway.user", () -> "migrator");
        registry.add("spring.flyway.password", () -> "migrator");
    }

    protected TransactionTemplate newTransaction() {
        return new TransactionTemplate(transactionManager);
    }

    /** 부모 한 명과 자녀 한 명이 있는 가족을 만들고 자녀 사용자 ID를 돌려준다. 자녀 잔액은 point다. */
    protected Long saveChildWithPoint(long point) {
        return newTransaction().execute(status -> {
            User parent = userRepository.save(User.create("부모"));
            User child = User.createChild("자녀", null);
            child.changePoint(point);
            child = userRepository.save(child);
            Family family = familyRepository.save(Family.create());
            familyMemberRepository.save(FamilyMember.create(family.getId(), parent.getId(), FamilyRole.PARENT));
            familyMemberRepository.save(FamilyMember.create(family.getId(), child.getId(), FamilyRole.CHILD));
            return child.getId();
        });
    }

    /** 커밋된 잔액을 새 영속성 컨텍스트에서 읽는다. */
    protected long committedPoint(Long userId) {
        return userRepository.findById(userId).orElseThrow().getPoint();
    }

    /**
     * 풀의 커넥션을 모두 새로 맺게 한다. MySQL 드라이버는 연결할 때의 JVM 기본 시간대를 세션 시간대로 고정하므로,
     * 테스트에서 기본 시간대를 바꾼 뒤에는 이 메서드로 운영처럼 같은 시간대의 커넥션을 쓰게 한다.
     */
    protected void evictConnections() {
        try {
            HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
            if (pool != null) {
                pool.softEvictConnections();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
