package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ject.oogachaka.auth.token.JwtTokenProvider;
import com.ject.oogachaka.character.entity.Character;
import com.ject.oogachaka.character.repository.CharacterRepository;
import com.ject.oogachaka.family.entity.Family;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import com.ject.oogachaka.family.repository.FamilyRepository;
import com.ject.oogachaka.global.crypto.TestCryptoKeys;
import com.ject.oogachaka.support.MissionMySqlDatabase;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.repository.UserRepository;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 TCP HTTP·JWT 필터·서비스·격리 MySQL 8.4·Redis로 권한·원자성·페이지 경계를 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1", "spring.flyway.baseline-on-migrate=false",
    "spring.datasource.hikari.maximum-pool-size=6", "spring.datasource.hikari.minimum-idle=1",
    "app.fcm.enabled=false", "app.fcm.service-account-json=",
    "app.oauth.providers.google.client-id=", "app.oauth.providers.google.client-secret=",
    "app.oauth.providers.kakao.client-id=", "app.oauth.providers.kakao.client-secret=",
    "app.account-withdrawal.enabled=true"
})
@org.springframework.context.annotation.Import(MissionConversationHttpIntegrationTest.NicknameFailureProbeConfig.class)
@ActiveProfiles("mission-chat-test")
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
class MissionConversationHttpIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ENCRYPTOR_PASSWORD = UUID.randomUUID().toString();
    private static final String ROOT = "/api/v1/missions/";
    @Container private static final MissionMySqlDatabase MYSQL = new MissionMySqlDatabase();
    @Container private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.0-alpine")
        .withExposedPorts(6379).withCommand("redis-server", "--save", "", "--appendonly", "no", "--maxmemory", "16mb");
    private final HttpClient client = HttpClient.newHttpClient();
    @LocalServerPort private int port;
    @Autowired private JwtTokenProvider tokens;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private FamilyRepository families;
    @Autowired private FamilyMemberRepository members;
    @Autowired private CharacterRepository characters;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private Flyway flyway;
    @Autowired private MissionConversationService conversation;
    private long parent;
    private long secondParent;
    private long child;
    private long sibling;
    private long outsider;
    private long mission;

    @DynamicPropertySource
    static void isolatedProperties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", () -> MYSQL.application().username());
        properties.add("spring.datasource.password", () -> MYSQL.application().password());
        properties.add("spring.flyway.user", () -> MYSQL.migration().username());
        properties.add("spring.flyway.password", () -> MYSQL.migration().password());
        properties.add("spring.data.redis.host", REDIS::getHost);
        properties.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        properties.add("spring.data.redis.password", () -> "");
        properties.add("jasypt.encryptor.password", () -> ENCRYPTOR_PASSWORD);
        properties.add("spring.security.user.password", () -> ENCRYPTOR_PASSWORD);
        properties.add("app.jwt.secret", () -> TestCryptoKeys.dummyKey(4));
        properties.add("app.crypto.aes-keys.v1", () -> TestCryptoKeys.dummyKey(1));
        properties.add("app.crypto.hmac-social-id-key", () -> TestCryptoKeys.dummyKey(2));
        properties.add("app.crypto.hmac-device-token-key", () -> TestCryptoKeys.dummyKey(3));
    }

    @BeforeEach
    void fixture() throws Exception {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            parent = users.save(User.create("보호자 가")).getId();
            secondParent = users.save(User.create("보호자 나")).getId();
            child = users.save(User.createChild("담당 자녀", null)).getId();
            sibling = users.save(User.createChild("형제자매", null)).getId();
            outsider = users.save(User.create("다른 가족")).getId();
            long family = families.save(Family.create()).getId();
            members.save(FamilyMember.create(family, parent, FamilyRole.PARENT));
            members.save(FamilyMember.create(family, secondParent, FamilyRole.PARENT));
            members.save(FamilyMember.create(family, child, FamilyRole.CHILD));
            members.save(FamilyMember.create(family, sibling, FamilyRole.CHILD));
            members.save(FamilyMember.create(families.save(Family.create()).getId(), outsider, FamilyRole.PARENT));
            characters.save(Character.create(child, "차근이"));
        });
        mission = create(parent);
    }

    // 문자·인증 URL·재인증 파일·반려·승인·완료 뒤 답장과 보상 1회를 양측 재조회로 확인한다.
    @Test
    void 문자_인증A_반려_문자_재인증B_승인_양쪽답장_재접속을_보존한다() throws Exception {
        text(child, "first", "시작할게요", 200);
        call(child, "POST", ROOT + mission + "/completion-requests",
            Map.of("imageUrl", "https://example.test/proof-a.jpg", "message", "인증 A"), 200);
        decision(false, 200);
        text(child, "retry", "다시 해 볼게요", 200);
        uploadProof("인증 B");
        decision(true, 200);
        var rewarded = businessSnapshot();
        text(parent, "encourage", "수고했어", 200);
        text(child, "thanks", "고마워요", 200);
        assertThat(businessSnapshot()).isEqualTo(rewarded);
        List<JsonNode> timeline = items(parent, "");
        assertThat(timeline).extracting(item -> item.path("sequence").asLong()).containsExactly(1L,2L,3L,4L,5L,6L,7L,8L,9L);
        assertThat(timeline).extracting(item -> item.path("kind").asText())
            .containsExactly("HISTORY","TEXT","HISTORY","HISTORY","TEXT","HISTORY","HISTORY","TEXT","TEXT");
        assertThat(timeline.get(2).path("imageUrl").asText()).isEqualTo("https://example.test/proof-a.jpg");
        String protectedImage = timeline.get(5).path("imageUrl").asText();
        assertThat(protectedImage).startsWith("/api/v1/images/");
        var imageRequest = HttpRequest.newBuilder(URI.create(base() + protectedImage)).header("Authorization", bearer(parent)).GET().build();
        assertThat(client.send(imageRequest, HttpResponse.BodyHandlers.ofByteArray()).statusCode()).isEqualTo(200);
        assertThat(items(child, "")).isEqualTo(timeline);
        assertThat(items(secondParent, "")).isEqualTo(timeline);
        JsonNode page = call(child, "GET", ROOT + mission + "/timeline", null, 200).data();
        assertThat(items(parent, "?cursor=" + page.path("nextCursor").asText())).isEmpty();
        var beforeRetry = businessSnapshot();
        text(child, "感謝", "고마워요", 400); // 클라이언트 키는 ASCII다.
        decision(true, 409);
        assertThat(businessSnapshot()).isEqualTo(beforeRetry);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM point_hist WHERE user_id=? AND point_reference_id=?", Long.class, child, mission)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT point FROM users WHERE id=?", Long.class, child)).isEqualTo(100);
        assertThat(jdbc.queryForObject("SELECT exp FROM characters WHERE user_id=?", Integer.class, child)).isBetween(8,12);
        assertThat(call(child,"GET",ROOT + mission + "/histories",null,200).data()).hasSize(5);
    }

    // 같은 키의 동시 재전송과 응답 유실 뒤 재시도는 한 항목이고 다른 본문은 충돌해야 한다.
    @Test
    void 응답유실_재시도와_동시동일키는_원래한건을_반환한다() throws Exception {
        for (int round = 0; round < 5; round++) {
            String key = "retry-" + round;
            List<Reply> replies = parallel(8, () -> text(child, key, "같은 내용", 200));
            assertThat(replies).extracting(Reply::data).containsOnly(replies.get(0).data());
            assertThat(text(child, key, "같은 내용", 200).data()).isEqualTo(replies.get(0).data());
            text(child, key, "다른 내용", 409);
        }
        assertThat(items(child, "")).hasSize(6);
    }

    // 키와 발신자가 다르면 별건이며 대소문자와 본문 앞뒤 공백을 보존해야 한다.
    @Test
    void 다른키와_다른발신자는_별개이고_키대소문자와_본문공백을_보존한다() throws Exception {
        text(child, "key", " 내용 ", 200);
        text(child, "KEY", " 내용 ", 200);
        text(parent, "key", " 내용 ", 200);
        text(secondParent, "key", " 내용 ", 200);
        text(child, "key", "내용", 409);
        assertThat(items(child, "")).hasSize(5);
    }

    // 현재 보호자 전원과 담당 자녀만 접근하고 위조·형제·타 가족·타 미션 커서를 거절해야 한다.
    @Test
    void 현재보호자전원과_담당자녀만_가능하고_위조와_타미션커서를_거절한다() throws Exception {
        for (long actor : List.of(parent, secondParent, child)) text(actor, "same", "가능", 200);
        for (long actor : List.of(sibling, outsider)) {
            call(actor,"GET",ROOT + mission + "/timeline",null,404);
            text(actor,"same","가능",404);
            text(actor,"same","충돌조차 공개하지 않음",404);
        }
        call(null,"GET",ROOT + mission + "/timeline",null,401);
        call(null,"POST",ROOT + mission + "/messages",Map.of("text","내용","clientMessageId","key"),401);
        call(child,"POST",ROOT + mission + "/messages",Map.of("text","위조","clientMessageId","fake","senderUserId",parent),400);
        String cursor = call(parent,"GET",ROOT + mission + "/timeline",null,200).data().path("nextCursor").asText();
        long other = create(parent);
        call(parent,"GET",ROOT + other + "/timeline?cursor=" + cursor,null,400);
        call(sibling,"GET",ROOT + mission + "/timeline?cursor=invalid&size=0",null,404);
        assertThat(items(child, "")).hasSize(4);
    }

    // 유니코드 코드 포인트 길이와 공백·비가시 입력을 거절하되 정상 이모지 조합은 보존해야 한다.
    @Test
    void 본문_1000코드포인트와_공백경계를_실제저장값으로_검증한다() throws Exception {
        String emoji = "😀".repeat(1000);
        assertThat(text(child,"emoji",emoji,200).data().path("text").asText()).isEqualTo(emoji);
        assertThat(jdbc.queryForObject("SELECT CHAR_LENGTH(text) FROM mission_timeline_item WHERE mission_id=? AND client_message_id='emoji'",Integer.class,mission)).isEqualTo(1000);
        for (String body : List.of("", " ", "\t\r\n", "\u00a0\u3000\u0085", "\u200b\u200d\ufeff\ufe0f",
            "\u034f\u115f\u1160\u3164\uffa0\u2800", "a".repeat(1001), emoji + "😀")) {
            text(child, UUID.randomUUID().toString(), body,400);
        }
        // UTF-8 전송기가 잘못된 서로게이트를 물음표로 바꾸기 전에 JSON 이스케이프로 전송한다.
        for (String escaped : List.of("\\ud800", "\\udc00")) {
            var request = HttpRequest.newBuilder(URI.create(base()+ROOT+mission+"/messages"))
                .header("Authorization",bearer(child)).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"clientMessageId\":\"surrogate\",\"text\":\""+escaped+"\"}")).build();
            assertThat(client.send(request,HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
        }
        text(child,"a".repeat(64),"가".repeat(1000),200);
        String composedEmoji = "👩‍👩‍👧‍👦 👍🏽 1️⃣ 🇰🇷";
        assertThat(text(child,"emoji-sequence",composedEmoji,200).data().path("text").asText()).isEqualTo(composedEmoji);
        text(child,"a".repeat(65),"내용",400);
        text(child,"", "내용",400);
        call(child,"POST",ROOT + mission + "/messages",Map.of("text","내용"),400);
        call(child,"POST",ROOT + mission + "/messages",Map.of("clientMessageId","missing"),400);
        assertThat(items(child, "")).hasSize(4);
    }

    // 선택자만 있거나 비가시 문자와 섞인 본문은 거절하고 실제 문자·결합 기호·보충 평면 선택자의 원문은 보존한다.
    @Test
    void 변형선택자만_있는_본문은_거절하고_실제문자와의_조합은_원문으로_보존한다() throws Exception {
        var selectors = new StringBuilder();
        for (int code : new int[]{0x180B, 0x180C, 0x180D, 0x180F}) selectors.appendCodePoint(code);
        for (int code = 0xFE00; code <= 0xFE0F; code++) selectors.appendCodePoint(code);
        for (int code = 0xE0100; code <= 0xE01EF; code++) selectors.appendCodePoint(code);
        String allSelectors = selectors.toString();
        long rowsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM mission_timeline_item WHERE mission_id=?", Long.class, mission);
        for (String body : List.of("\u180b", "\u180c", "\u180d", "\u180f", "\ufe00", "\ufe0f",
            new String(java.lang.Character.toChars(0xE0100)), new String(java.lang.Character.toChars(0xE01EF)), allSelectors,
            "\u200b\u034f \u3000" + allSelectors + "\u200d")) {
            text(child, UUID.randomUUID().toString(), body, 400);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mission_timeline_item WHERE mission_id=?", Long.class, mission))
            .isEqualTo(rowsBefore);
        var validBodies = List.of("\u1820\u180b", "\u1820\u180f", "漢" + new String(java.lang.Character.toChars(0xE0100)),
            "漢" + new String(java.lang.Character.toChars(0xE01EF)), "❤️", "e\u0301", "\u0301", "\u1820" + allSelectors);
        for (int index = 0; index < validBodies.size(); index++) {
            String key = "selector-valid-" + index;
            String body = validBodies.get(index);
            assertThat(text(child, key, body, 200).data().path("text").asText()).isEqualTo(body);
            assertThat(jdbc.queryForObject("SELECT text FROM mission_timeline_item WHERE mission_id=? AND client_message_id=?",
                String.class, mission, key)).isEqualTo(body);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mission_timeline_item WHERE mission_id=?", Long.class, mission))
            .isEqualTo(rowsBefore + validBodies.size());
    }

    // 마감 뒤와 인증 반려·완료 상태에서도 문자를 허용하고 상태·사진·보상을 바꾸지 않아야 한다.
    @ParameterizedTest
    @ValueSource(strings = {"TODO", "REJECTED", "VERIFICATION_REQUESTED", "COMPLETED"})
    void 배정뒤_마감과_반려와_완료에_관계없이_문자는_업무값을_바꾸지않는다(String status) throws Exception {
        jdbc.update("UPDATE mission SET status=?, end_at='2020-01-01 00:00:00' WHERE id=?",status,mission);
        var before = businessSnapshot();
        text(child, "late", "마감 뒤에도 대화",200);
        text(parent, "late", "완료 뒤에도 대화",200);
        assertThat(businessSnapshot()).isEqualTo(before);
    }

    // 제안 피드백과 일반 대화가 별도 기록이며 재제안·승인 뒤에도 같은 순서로 이어져야 한다.
    // 제안·반려·재제안·승인 사이 일반 문자를 별도 기록하고 업무 상태를 보존해야 한다.
    @Test
    void 제안_문자_반려_양쪽문자_재제안_승인뒤까지_순서와_업무값을_보존한다() throws Exception {
        mission = create(child);
        var proposed = businessSnapshot();
        text(child,"proposal-start","이 미션을 하고 싶어요",200);
        assertThat(businessSnapshot()).isEqualTo(proposed);
        call(parent,"POST",ROOT+mission+"/registration-decision",Map.of("approved",false,"message","내용을 다듬어 보자"),200);
        var rejected = businessSnapshot();
        text(parent,"proposal-feedback","같이 생각해 보자",200);
        text(child,"proposal-reply","다시 제안할게요",200);
        assertThat(businessSnapshot()).isEqualTo(rejected);
        call(child,"POST",ROOT+mission+"/registration-requests",creationBody(),200);
        call(parent,"POST",ROOT+mission+"/registration-decision",Map.of("approved",true),200);
        var assigned = businessSnapshot();
        text(secondParent,"proposal-approved","응원할게",200);
        text(child,"proposal-after","시작할게요",200);
        assertThat(businessSnapshot()).isEqualTo(assigned);
        assertThat(items(child, "")).extracting(item->item.path("sequence").asLong())
            .containsExactly(1L,2L,3L,4L,5L,6L,7L,8L,9L);
        assertThat(items(parent, "")).isEqualTo(items(child, ""));
        assertThat(jdbc.queryForObject("SELECT point FROM users WHERE id=?",Long.class,child)).isZero();
        assertThat(jdbc.queryForObject("SELECT exp FROM characters WHERE user_id=?",Integer.class,child)).isZero();
    }

    // 제안 반려 중 같은 키 재시도도 현재 자격과 담당 자녀가 사라지면 차단해야 한다.
    @Test
    void 제안반려에서도_문자재시도를_허용하지만_자격과_실제담당자녀가_사라지면_차단한다() throws Exception {
        mission = create(child);
        call(parent,"POST",ROOT+mission+"/registration-decision",Map.of("approved",false,"message","다시 제안해 보자"),200);
        JsonNode original = text(secondParent,"proposal-retry","함께할게",200).data();
        assertThat(text(secondParent,"proposal-retry","함께할게",200).data()).isEqualTo(original);
        text(child,"proposal-child","네",200);
        text(sibling,"proposal-child","볼 수 없어야 함",404);
        // 단독 서버에는 탈퇴 API가 없으므로 현재 가족 자격 상실을 격리 픽스처에서 만든다.
        jdbc.update("DELETE FROM family_member WHERE user_id=?",secondParent);
        text(secondParent,"proposal-retry","함께할게",404);
        call(secondParent,"GET",ROOT+mission+"/timeline",null,404);
        jdbc.update("DELETE FROM family_member WHERE user_id=?",child);
        text(parent,"missing-child","담당 자녀 없음",404);
        call(parent,"GET",ROOT+mission+"/timeline",null,404);
    }

    // 동시 문자를 여러 페이지로 읽고 재접속해도 공통 순번이 연속이고 누락·중복이 없어야 한다.
    @Test
    void 페이지경계와_동시전송_재접속에서_누락중복이없다() throws Exception {
        List<Callable<Reply>> sends = new ArrayList<>();
        for(int index=0; index<41; index++) {
            String key="page-"+index;
            sends.add(() -> text(child,key,key,200));
        }
        parallelCalls(sends);
        assertThat(call(parent,"GET",ROOT+mission+"/timeline",null,200).data().path("items")).hasSize(30);
        String cursor="";
        List<Long> sequences=new ArrayList<>();
        while(true) {
            JsonNode page=call(parent,"GET",ROOT+mission+"/timeline?size=7"+(cursor.isEmpty()?"":"&cursor="+cursor),null,200).data();
            page.path("items").forEach(item -> sequences.add(item.path("sequence").asLong()));
            cursor=page.path("nextCursor").asText();
            if(!page.path("hasMore").asBoolean()) break;
        }
        assertThat(sequences).containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1,42).boxed().toList());
        assertThat(items(child,"?cursor="+cursor)).isEmpty();
        text(secondParent,"reconnect","새 메시지",200);
        assertThat(items(child,"?cursor="+cursor)).extracting(item -> item.path("sequence").asLong()).containsExactly(43L);
        for(String query:List.of("?size=0","?size=101","?cursor=bad","?cursor="+Base64.getUrlEncoder().withoutPadding().encodeToString(("v1:"+mission+":99999").getBytes(StandardCharsets.US_ASCII)))) {
            call(child,"GET",ROOT+mission+"/timeline"+query,null,400);
        }
        assertThat(items(parent,"?size=100")).hasSize(43);
    }

    // 문자·사진·승인 연결이 실패하면 순번과 모든 업무 행을 함께 원복한 뒤 정상 재시도해야 한다.
    @Test
    void 문자와_인증사진과_승인이력_저장실패는_순번과_업무행을_함께원복한다() throws Exception {
        var before=businessSnapshot();
        long counter=counter();
        ddl("ALTER TABLE mission_timeline_item ADD CONSTRAINT chk_text_storage_failure CHECK (text IS NULL OR text <> '실패 주입')");
        try { text(child,"rollback","실패 주입",500); }
        finally { ddl("ALTER TABLE mission_timeline_item DROP CHECK chk_text_storage_failure"); }
        assertThat(counter()).isEqualTo(counter);
        assertThat(businessSnapshot()).isEqualTo(before);
        assertThat(items(child, "")).hasSize(1);
        assertThat(text(child,"rollback","실패 주입",200).data().path("sequence").asLong()).isEqualTo(counter+1);

        // 제한 이관 계정으로 CHECK만 추가한다. 트리거·SUPER·전역 설정 변경을 사용하지 않는다.
        var beforePhoto = businessSnapshot();
        long beforePhotoSequence = counter();
        rejectNextSequence();
        try { uploadProof("저장 실패 사진",500); }
        finally { ddl("ALTER TABLE mission_timeline_item DROP CHECK chk_history_storage_failure"); }
        assertThat(businessSnapshot()).isEqualTo(beforePhoto);
        assertThat(counter()).isEqualTo(beforePhotoSequence);
        uploadProof("정상 사진");

        var beforeApproval = businessSnapshot();
        long beforeApprovalSequence = counter();
        rejectNextSequence();
        try { decision(true,500); }
        finally { ddl("ALTER TABLE mission_timeline_item DROP CHECK chk_history_storage_failure"); }
        assertThat(businessSnapshot()).isEqualTo(beforeApproval);
        assertThat(counter()).isEqualTo(beforeApprovalSequence);
        decision(true,200);
        assertThat(counter()).isEqualTo(beforeApprovalSequence+1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM point_hist WHERE user_id=? AND point_reference_id=?",Long.class,child,mission)).isEqualTo(1);
    }

    // 두 보호자의 동시 승인과 문자가 경합해도 지급 1회와 연속 순번을 보존해야 한다.
    @Test
    void 동시승인과_문자는_단일보상과_연속순번을_보존한다() throws Exception {
        call(child,"POST",ROOT+mission+"/completion-requests",Map.of("imageUrl","https://example.test/race.jpg"),200);
        List<Callable<Reply>> actions=List.of(
            ()->call(parent,"POST",ROOT+mission+"/completion-decision",Map.of("approved",true),null),
            ()->call(secondParent,"POST",ROOT+mission+"/completion-decision",Map.of("approved",true),null),
            ()->text(child,"race","승인 중 문자",200));
        List<Reply> replies=parallelCalls(actions);
        assertThat(replies.subList(0,2)).extracting(Reply::status).containsExactlyInAnyOrder(200,409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM point_hist WHERE user_id=? AND point_reference_id=?",Long.class,child,mission)).isEqualTo(1);
        assertThat(items(parent, "")).extracting(item->item.path("sequence").asLong()).containsExactly(1L,2L,3L,4L);
    }

    // 생성 OpenAPI의 입력·권한·성공 예시와 실제 인증 HTTP 응답 필드가 일치해야 한다.
    @Test
    void 생성OpenAPI와_실제HTTP의_입력_응답_권한_설명이_일치한다() throws Exception {
        JsonNode specification=call(null,"GET","/api/v3/api-docs",null,200).json();
        JsonNode post=specification.path("paths").path("/api/v1/missions/{id}/messages").path("post");
        assertThat(post.path("description").asText()).contains("1000", "clientMessageId", "완료", "재시도", "409", "보호자 전원");
        assertThat(post.path("responses").propertyNames()).contains("200","400","401","404","409","415","500");
        JsonNode request=specification.path("components").path("schemas").path("MissionTextRequest");
        assertThat(request.path("required")).contains(JSON.readTree("\"clientMessageId\""),JSON.readTree("\"text\""));
        assertThat(request.path("properties").path("text").path("maxLength").asInt()).isEqualTo(1000);
        JsonNode get=specification.path("paths").path("/api/v1/missions/{id}/timeline").path("get");
        assertThat(get.path("description").asText()).contains("기본 30", "100", "nextCursor", "재접속");
        JsonNode examples = get.path("responses").path("200").path("content").path("application/json").path("examples");
        assertThat(examples.propertyNames()).contains("일반_문자_페이지","빈_페이지","혼합_이력과_다음_커서");
        assertThat(java.util.Arrays.stream(flyway.getConfiguration().getIgnoreMigrationPatterns()).map(Object::toString).toList().toString())
            .contains("pending").doesNotContain("future");
        JsonNode stream=specification.path("paths").path("/api/v1/missions/{id}/timeline/stream").path("get");
        assertThat(stream.path("description").asText()).contains("Authorization", "Last-Event-ID", "120초", "135초", "커밋", "닉네임",
            "AUTH_TOKEN_EXPIRED", "갱신 요청 하나", "정상 연결된 시점", "최초 커서", "최대 3회");
        assertThat(stream.path("responses").path("200").path("content").has("text/event-stream")).isTrue();
        assertThat(stream.path("responses").propertyNames()).contains("200","400","401","404","409","500");
        text(child,"openapi","문서와 같은 계약",200);
        var actualFields = items(child, "").get(1).propertyNames();
        assertThat(actualFields).contains("id","missionId","sequence","kind","senderUserId","senderRole","createdAt","text","clientMessageId","historyId","actionType","imageUrl","senderNickname");
        for (String name : List.of("일반_문자_페이지","빈_페이지","혼합_이력과_다음_커서")) {
            JsonNode example = examples.path(name).path("value");
            if (example.isTextual()) example = JSON.readTree(example.asText());
            assertThat(example.path("code").asText()).isEqualTo("SUCCESS");
            assertThat(example.path("data").path("items").isArray()).isTrue();
            assertThat(example.path("data").path("nextCursor").asText()).isNotBlank();
            for (JsonNode item : example.path("data").path("items")) {
                assertThat(item.propertyNames()).containsExactlyInAnyOrderElementsOf(actualFields);
            }
            if (name.equals("빈_페이지")) assertThat(example.path("data").path("items")).isEmpty();
            if (name.equals("혼합_이력과_다음_커서")) assertThat(example.path("data").path("hasMore").asBoolean()).isTrue();
        }
    }

    // 인증 클라이언트 두 개가 새로고침 없이 문자·사진·반려 사유·재인증·승인·완료 뒤 문자를 같은 순서로 받는다.
    @Test
    void 두_인증클라이언트가_SSE로_문자와_사진과_반려와_완료뒤까지_받는다() throws Exception {
        String resume=currentCursor();
        try(var first=new StreamClient(parent,resume);var second=new StreamClient(child,resume)) {
            text(child,"stream-first","시작할게요",200);
            both(first,second,2L,"TEXT");
            call(child,"POST",ROOT+mission+"/completion-requests",Map.of("imageUrl","https://example.test/stream-a.jpg","message","인증 A"),200);
            assertThat(both(first,second,3L,"HISTORY").path("imageUrl").asText()).isEqualTo("https://example.test/stream-a.jpg");
            decision(false,200);
            assertThat(both(first,second,4L,"HISTORY").path("text").asText()).isEqualTo("다시 찍어 주세요");
            text(child,"stream-retry","다시 할게요",200);both(first,second,5L,"TEXT");
            uploadProof("재인증 B");
            assertThat(both(first,second,6L,"HISTORY").path("imageUrl").asText()).startsWith("/api/v1/images/");
            decision(true,200);both(first,second,7L,"HISTORY");
            var before=businessSnapshot();
            text(secondParent,"stream-done","수고했어",200);both(first,second,8L,"TEXT");
            text(child,"stream-thanks","고마워요",200);both(first,second,9L,"TEXT");
            assertThat(businessSnapshot()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM point_hist WHERE user_id=? AND point_reference_id=?",Long.class,child,mission)).isEqualTo(1);
        }
    }

    // 조회와 구독 사이·단절 중 생긴 항목을 재생하고 같은 키 동시 재시도는 스트림에서도 한 항목이어야 한다.
    @Test
    void SSE_조회뒤_빈구간과_단절중_문자를_복구하고_동시재시도는_한번만_보낸다() throws Exception {
        String resume=currentCursor();
        text(child,"between-get-and-stream","조회 뒤 문자",200);
        String received;
        try(var first=new StreamClient(parent,resume)) {
            var event=first.next();assertThat(event.data().path("sequence").asLong()).isEqualTo(2);received=event.id();
        }
        text(parent,"offline-parent","단절 중 보호자",200);
        text(child,"offline-child","단절 중 자녀",200);
        try(var restarted=new StreamClient(parent,received)) {
            assertThat(restarted.next().data().path("sequence").asLong()).isEqualTo(3);
            assertThat(restarted.next().data().path("sequence").asLong()).isEqualTo(4);
            parallel(8,()->text(child,"stream-same","같은 요청",200));
            assertThat(restarted.next().data().path("sequence").asLong()).isEqualTo(5);
            restarted.quiet();
            text(child,"stream-same","다른 내용",409);
            restarted.quiet();
        }
    }

    // 타임라인 연결 실패로 취소된 문자·사진·승인을 보내지 않고 정상 재시도만 다음 순번으로 전달한다.
    @Test
    void SSE는_원복된_문자와_사진과_승인을_보내지_않는다() throws Exception {
        try(var stream=new StreamClient(child,currentCursor())) {
            var before=businessSnapshot();
            ddl("ALTER TABLE mission_timeline_item ADD CONSTRAINT chk_sse_text_failure CHECK (mission_id <> "+mission+" OR text IS NULL OR text <> '스트림 실패')");
            try{text(child,"stream-rollback","스트림 실패",500);stream.quiet();}
            finally{ddl("ALTER TABLE mission_timeline_item DROP CHECK chk_sse_text_failure");}
            assertThat(businessSnapshot()).isEqualTo(before);assertThat(counter()).isEqualTo(1);
            text(child,"stream-rollback","스트림 실패",200);assertThat(stream.next().data().path("sequence").asLong()).isEqualTo(2);
            var photoBefore=businessSnapshot();rejectNextSequence();
            try{uploadProof("원복 사진",500);stream.quiet();}
            finally{ddl("ALTER TABLE mission_timeline_item DROP CHECK chk_history_storage_failure");}
            assertThat(businessSnapshot()).isEqualTo(photoBefore);assertThat(counter()).isEqualTo(2);
            uploadProof("정상 사진");assertThat(stream.next().data().path("sequence").asLong()).isEqualTo(3);
            var approvalBefore=businessSnapshot();rejectNextSequence();
            try{decision(true,500);stream.quiet();}
            finally{ddl("ALTER TABLE mission_timeline_item DROP CHECK chk_history_storage_failure");}
            assertThat(businessSnapshot()).isEqualTo(approvalBefore);assertThat(counter()).isEqualTo(3);
            decision(true,200);assertThat(stream.next().data().path("sequence").asLong()).isEqualTo(4);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM point_hist WHERE user_id=? AND point_reference_id=?",Long.class,child,mission)).isEqualTo(1);
        }
    }

    // 자격이 없어진 구독은 닫고 그 뒤 항목을 보내지 않으며 남은 보호자·자녀의 스트림은 유지한다.
    @Test
    void SSE_자격상실은_연결을_종료하고_다른_보호자의_대화를_누출하지_않는다() throws Exception {
        try(var removed=new StreamClient(secondParent,currentCursor());var allowed=new StreamClient(child,currentCursor())) {
            // 단독 서버에는 탈퇴 API가 없어 현재 소속 상실만 만든다. 탈퇴·중지 API 경합은 결합 시험이다.
            jdbc.update("DELETE FROM family_member WHERE user_id=?",secondParent);
            removed.ended();
            text(parent,"stream-after-revoke","접근 가능한 대화",200);
            assertThat(allowed.next().data().path("sequence").asLong()).isEqualTo(2);
            assertThat(removed.events).isEmpty();
            text(secondParent,"stream-old-key","거절",404);
            jdbc.update("DELETE FROM family_member WHERE user_id=?",child);
            allowed.ended();
            assertThat(allowed.events).isEmpty();
        }
    }

    // 토큰 만료는 열린 스트림도 종료하며 URL 토큰·다른 미션 커서·권한 없는 구독은 시작 전에 거절한다.
    @Test
    void SSE_인증만료와_URL토큰과_커서위조를_거절한다() throws Exception {
        var shortIssuer=new JwtTokenProvider(new com.ject.oogachaka.global.config.JwtProperties(TestCryptoKeys.dummyKey(4),
            java.time.Duration.ofSeconds(4),java.time.Duration.ofDays(1)),java.time.Clock.systemUTC());
        try(var stream=new StreamClient(child,currentCursor(),"Bearer "+shortIssuer.issuePair(child).access().value())) {
            stream.ended();assertThat(stream.events).isEmpty();
        }
        for(String query:List.of("?access_token=forbidden","?cursor=invalid")) {
            var request=HttpRequest.newBuilder(URI.create(base()+ROOT+mission+"/timeline/stream"+query))
                .header("Authorization",bearer(child)).header("Accept","text/event-stream").GET().build();
            assertThat(client.send(request,HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
        }
        var request=HttpRequest.newBuilder(URI.create(base()+ROOT+mission+"/timeline/stream?cursor=invalid"))
            .header("Authorization",bearer(sibling)).header("Accept","text/event-stream").GET().build();
        assertThat(client.send(request,HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
    }

    // 이름을 복제 저장하지 않아 두 보호자의 현재 이름과 변경된 자녀 이름을 같은 항목 ID에서 조회한다.
    @Test
    void 발신자_현재닉네임은_조회때_반영하고_저장항목의_식별자는_바꾸지않는다() throws Exception {
        JsonNode original=text(child,"nickname","내용",200).data();
        text(parent,"parent-name","보호자 가",200);text(secondParent,"other-parent-name","보호자 나",200);
        jdbc.update("UPDATE users SET nickname='바뀐 자녀' WHERE id=?",child);
        List<JsonNode> page=items(parent,"");
        JsonNode same=page.stream().filter(x->x.path("id").asLong()==original.path("id").asLong()).findFirst().orElseThrow();
        assertThat(same.path("senderNickname").asText()).isEqualTo("바뀐 자녀");
        assertThat(same.path("sequence")).isEqualTo(original.path("sequence"));
        assertThat(same.path("createdAt")).isEqualTo(original.path("createdAt"));
        assertThat(page).extracting(x->x.path("senderNickname").asText()).contains("보호자 가","보호자 나","바뀐 자녀");
        try(var stream=new StreamClient(parent,currentCursor())) {
            text(child,"changed-name-stream","바뀐 이름으로 전송",200);
            assertThat(stream.next().data().path("senderNickname").asText()).isEqualTo("바뀐 자녀");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='mission_timeline_item' AND column_name='sender_nickname'",Integer.class)).isZero();
    }

    // 다른 가족으로 옮긴 발신자와 담당이 아닌 형제의 이름은 null이고 원래 역할·본문만 유지한다.
    @Test
    void 발신자_소속과_담당자녀가_다르면_닉네임을_노출하지않는다() throws Exception {
        long message=text(secondParent,"former-parent","역할로 표시",200).data().path("id").asLong();
        jdbc.update("UPDATE family_member SET family_id=(SELECT f FROM (SELECT family_id f FROM family_member WHERE user_id=?) ids) WHERE user_id=?",outsider,secondParent);
        JsonNode hidden=items(parent,"").stream().filter(x->x.path("id").asLong()==message).findFirst().orElseThrow();
        assertThat(hidden.path("senderNickname").isNull()).isTrue();assertThat(hidden.path("senderRole").asText()).isEqualTo("PARENT");
        // 허용된 전송으로는 만들 수 없는 발신자 참조를 격리 픽스처에서 만들어 조회의 이름 보호도 검증한다.
        jdbc.update("UPDATE mission_timeline_item SET sender_user_id=?,sender_role='CHILD' WHERE id=?",sibling,message);
        hidden=items(parent,"").stream().filter(x->x.path("id").asLong()==message).findFirst().orElseThrow();
        assertThat(hidden.path("senderNickname").isNull()).isTrue();
    }

    // 네 번째 연결이 가장 오래된 연결을 끝내도 다른 세 연결은 새 문자를 한 번씩 받아야 한다.
    @Test
    void 실제_SSE_재접속은_오래된_자기구독만_교체한다() throws Exception {
        String cursor=currentCursor();
        try(var oldest=new StreamClient(parent,cursor);var second=new StreamClient(parent,cursor);
            var third=new StreamClient(parent,cursor);var childStream=new StreamClient(child,cursor);
            var replacement=new StreamClient(parent,cursor)) {
            oldest.ended();
            text(child,"after-replacement","교체 뒤 문자",200);
            assertThat(second.next().data().path("sequence").asLong()).isEqualTo(2);
            assertThat(third.next().data().path("sequence").asLong()).isEqualTo(2);
            both(childStream,replacement,2L,"TEXT");
            assertThat(oldest.events).isEmpty();
        }
    }

    // 실제 서비스 트랜잭션을 커밋한 뒤 과거 발신자 소속이 없어도 두 HTTP 조회와 기존·재접속 SSE가 이어져야 한다.
    @Test
    void 과거_발신자_구성원이_없어도_HTTP_커밋과_SSE_연속수신은_성공한다() throws Exception {
        String before=currentCursor();
        try(var parentStream=new StreamClient(parent,before);var childStream=new StreamClient(child,before)) {
            var saved=new TransactionTemplate(transactionManager).execute(status -> {
                var item=conversation.sendText(secondParent,mission,new com.ject.oogachaka.mission.dto.MissionTextRequest("absent-sender","이름 대신 역할"));
                jdbc.update("DELETE FROM family_member WHERE user_id=?",secondParent);
                return item;
            });
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            var both=List.of(parent,child);
            for(long viewer:both) {
                JsonNode historical=items(viewer,"").stream().filter(x->x.path("id").asLong()==saved.id()).findFirst().orElseThrow();
                assertThat(historical.path("senderNickname").isNull()).isTrue();
                assertThat(historical.path("senderRole").asText()).isEqualTo("PARENT");
                assertThat(historical.path("sequence").asLong()).isEqualTo(saved.sequence());
                assertThat(java.time.OffsetDateTime.parse(historical.path("createdAt").asText())).isEqualTo(saved.createdAt());
            }
            JsonNode received=both(parentStream,childStream,2L,"TEXT");
            assertThat(received.path("senderNickname").isNull()).isTrue();
            try(var resumedParent=new StreamClient(parent,before);var resumedChild=new StreamClient(child,before)) {
                assertThat(both(resumedParent,resumedChild,2L,"TEXT").path("senderNickname").isNull()).isTrue();
                text(parent,"after-absent","다음 문자",200);
                both(parentStream,childStream,3L,"TEXT");
                both(resumedParent,resumedChild,3L,"TEXT");
            }
            text(secondParent,"absent-sender","이름 대신 역할",404);
            call(outsider,"GET",ROOT+mission+"/timeline",null,404);
        }
    }

    // 실제 MySQL 조회 오류를 주입하면 HTTP는 500이고 열린 SSE도 닫힌다. 정상 재조회는 계속 가능해야 한다.
    @Test
    void 닉네임_보기의_DB오류와_접근거절을_성공이나_null로_숨기지않는다() throws Exception {
        String before=currentCursor();
        try(var stream=new StreamClient(parent,before)) {
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    conversation.sendText(secondParent,mission,new com.ject.oogachaka.mission.dto.MissionTextRequest("database-failure","저장된 항목"));
                    NicknameFailureProbeConfig.failingChild.set(child);
                });
                call(parent,"GET",ROOT+mission+"/timeline",null,500);
                stream.ended();assertThat(stream.events).isEmpty();
                call(outsider,"GET",ROOT+mission+"/timeline",null,404);
            } finally { NicknameFailureProbeConfig.failingChild.set(0); }
            assertThat(items(parent,"")).hasSize(2);
            text(child,"after-database-error","다음 정상 요청",200);
            assertThat(items(child,"")).hasSize(3);
        }
    }

    /** 데이터 오류 시험에서만 실제 DB에 실패하는 SELECT를 실행한다. 서비스·트랜잭션·응답은 대체하지 않는다. */
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    static class NicknameFailureProbeConfig {
        static final java.util.concurrent.atomic.AtomicLong failingChild=new java.util.concurrent.atomic.AtomicLong();
        @org.springframework.context.annotation.Bean
        static org.springframework.beans.factory.config.BeanPostProcessor nicknameReadFailureProbe(
            org.springframework.beans.factory.config.ConfigurableListableBeanFactory beans) {
            return new org.springframework.beans.factory.config.BeanPostProcessor() {
                @Override public Object postProcessAfterInitialization(Object bean,String name) {
                    if(!(bean instanceof com.ject.oogachaka.family.service.FamilyService))return bean;
                    var proxy=new org.springframework.aop.framework.ProxyFactory();
                    proxy.setTarget(bean);proxy.setProxyTargetClass(true);
                    proxy.addAdvice((org.aopalliance.intercept.MethodInterceptor) invocation -> {
                        if(invocation.getMethod().getName().equals("getMyFamily")
                            && failingChild.get()!=0 && invocation.getArguments()[0].equals(failingChild.get())) {
                            new JdbcTemplate(beans.getBean(javax.sql.DataSource.class)).queryForObject(
                                "SELECT COUNT(*) FROM intentionally_missing_nickname_probe",Long.class);
                        }
                        return invocation.proceed();
                    });
                    return proxy.getProxy();
                }
            };
        }
    }

    private String currentCursor() throws Exception {
        return call(child,"GET",ROOT+mission+"/timeline",null,200).data().path("nextCursor").asText();
    }
    private JsonNode both(StreamClient first,StreamClient second,long sequence,String kind) throws Exception {
        JsonNode a=first.next().data(),b=second.next().data();assertThat(a).isEqualTo(b);
        assertThat(a.path("sequence").asLong()).isEqualTo(sequence);assertThat(a.path("kind").asText()).isEqualTo(kind);return a;
    }
    private record StreamEvent(String id,JsonNode data) { }
    private final class StreamClient implements AutoCloseable {
        private final java.io.InputStream input;
        private final Thread reader;
        private final java.util.concurrent.BlockingQueue<StreamEvent> events=new java.util.concurrent.LinkedBlockingQueue<>(256);
        private final java.util.concurrent.CountDownLatch end=new java.util.concurrent.CountDownLatch(1);
        private final java.util.concurrent.atomic.AtomicReference<Throwable> failure=new java.util.concurrent.atomic.AtomicReference<>();
        private volatile boolean closed;
        StreamClient(long actor,String resume)throws Exception {this(actor,resume,bearer(actor));}
        StreamClient(long actor,String resume,String authorization)throws Exception {
            var builder=HttpRequest.newBuilder(URI.create(base()+ROOT+mission+"/timeline/stream"))
                .timeout(java.time.Duration.ofSeconds(15)).header("Authorization",authorization)
                .header("Accept","text/event-stream").GET();
            if(resume!=null)builder.header("Last-Event-ID",resume);
            var response=HttpClient.newHttpClient().send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
            input=response.body();
            reader=new Thread(()->{
                try(var lines=new java.io.BufferedReader(new java.io.InputStreamReader(input,StandardCharsets.UTF_8))) {
                    String id=null,event=null,data=null,line;
                    while((line=lines.readLine())!=null) {
                        if(line.startsWith("id: "))id=line.substring(4);
                        else if(line.startsWith("event: "))event=line.substring(7);
                        else if(line.startsWith("data: "))data=line.substring(6);
                        else if(line.isEmpty()) {
                            if("timeline".equals(event)&&data!=null&&!events.offer(new StreamEvent(id,JSON.readTree(data).path("data"))))throw new IllegalStateException("시험 수신 큐 상한");
                            id=null;event=null;data=null;
                        }
                    }
                }catch(Exception error){if(!closed)failure.set(error);}finally{end.countDown();}
            },"mission-stream-test-client");reader.setDaemon(true);reader.start();
        }
        StreamEvent next()throws Exception {
            StreamEvent event=events.poll(8,TimeUnit.SECONDS);assertThat(failure.get()).isNull();assertThat(event).isNotNull();return event;
        }
        void quiet()throws Exception {assertThat(events.poll(1500,TimeUnit.MILLISECONDS)).isNull();assertThat(failure.get()).isNull();}
        void ended()throws Exception {assertThat(end.await(8,TimeUnit.SECONDS)).isTrue();assertThat(failure.get()).isNull();}
        @Override public void close()throws Exception {closed=true;input.close();reader.join(1000);assertThat(reader.isAlive()).isFalse();}
    }

    private String base() { return "http://127.0.0.1:"+port; }
    private String bearer(long user) { return "Bearer "+tokens.issuePair(user).access().value(); }
    private long create(long actor) throws Exception {
        return call(actor,"POST","/api/v1/missions",creationBody(),201).data().path("missionId").asLong();
    }
    private Map<String,Object> creationBody() {
        Map<String,Object> body=new java.util.HashMap<>(Map.of("title","문자 검증","content","독립 시험","endDate",LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(1).toString(),"rewardPoint",100,"assignedChildId",child));
        // 미션 생성 요청은 분류와 난이도도 함께 지정한다.
        body.put("category","OTHER"); body.put("difficulty","LOW");
        return body;
    }
    private Reply text(long actor,String key,String text,int expected) throws Exception {
        return call(actor,"POST",ROOT+mission+"/messages",Map.of("clientMessageId",key,"text",text),expected);
    }
    private void decision(boolean approved,int expected) throws Exception {
        call(parent,"POST",ROOT+mission+"/completion-decision",approved?Map.of("approved",true):Map.of("approved",false,"message","다시 찍어 주세요"),expected);
    }
    private List<JsonNode> items(long actor,String query) throws Exception {
        List<JsonNode> result=new ArrayList<>();
        call(actor,"GET",ROOT+mission+"/timeline"+query,null,200).data().path("items").forEach(result::add);
        return result;
    }
    private Reply call(Long actor,String method,String path,Object body,Integer expected) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create(base()+path)).timeout(java.time.Duration.ofSeconds(30));
        if(actor!=null) builder.header("Authorization",bearer(actor));
        if(body==null) builder.method(method,HttpRequest.BodyPublishers.noBody());
        else builder.header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
        if(expected!=null) assertThat(response.statusCode()).as(method+" "+path+" "+response.body()).isEqualTo(expected);
        JsonNode json=JSON.readTree(response.body());
        System.out.printf("실제 HTTP %s %s -> %d %s%n",method,path,response.statusCode(),json.path("code").asText());
        return new Reply(response.statusCode(),json);
    }
    private List<Object> businessSnapshot() {
        return List.of(jdbc.queryForList("SELECT * FROM mission WHERE id=?",mission),
            jdbc.queryForList("SELECT * FROM mission_hist WHERE mission_id=? ORDER BY id",mission),
            jdbc.queryForList("SELECT point FROM users WHERE id=?",child),
            jdbc.queryForList("SELECT * FROM characters WHERE user_id=?",child),
            jdbc.queryForList("SELECT * FROM point_hist WHERE user_id=? ORDER BY id",child),
            jdbc.queryForList("SELECT * FROM image_file ORDER BY id"),jdbc.queryForList("SELECT id,SHA2(content,256) AS digest FROM image_content ORDER BY id"));
    }
    private long counter() { return jdbc.queryForObject("SELECT last_sequence FROM mission_timeline_counter WHERE mission_id=?",Long.class,mission); }
    private void ddl(String sql) throws Exception {
        try(var connection=flyway.getConfiguration().getDataSource().getConnection();var statement=connection.createStatement()) { statement.execute(sql); }
    }
    private void rejectNextSequence() throws Exception {
        ddl("ALTER TABLE mission_timeline_item ADD CONSTRAINT chk_history_storage_failure CHECK (mission_id <> "
            + mission + " OR sequence_no <> " + (counter()+1) + ")");
    }
    private <T> List<T> parallel(int count,Callable<T> action) throws Exception {
        return parallelCalls(java.util.stream.IntStream.range(0,count).mapToObj(index->action).toList());
    }
    private <T> List<T> parallelCalls(List<Callable<T>> actions) throws Exception {
        var executor=Executors.newFixedThreadPool(Math.min(actions.size(),8));
        var gate = actions.size() <= 8 ? new CyclicBarrier(actions.size()) : null;
        try {
            List<java.util.concurrent.Future<T>> futures=new ArrayList<>();
            for(var action:actions) futures.add(executor.submit(() -> {
                if (gate != null) gate.await(10,TimeUnit.SECONDS);
                return action.call();
            }));
            List<T> results=new ArrayList<>();
            for(var future:futures) results.add(future.get(45,TimeUnit.SECONDS));
            return results;
        } finally { executor.shutdownNow(); }
    }
    private void uploadProof(String message) throws Exception {
        uploadProof(message,200);
    }
    private void uploadProof(String message, int expected) throws Exception {
        String boundary="mission-chat-"+UUID.randomUUID();
        var bytes=new ByteArrayOutputStream();
        bytes.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"request\"\r\nContent-Type: application/json\r\n\r\n"+JSON.writeValueAsString(Map.of("message",message))+"\r\n--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"proof.png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        bytes.write(Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/lKsAAAAASUVORK5CYII="));
        bytes.write(("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8));
        var request=HttpRequest.newBuilder(URI.create(base()+ROOT+mission+"/completion-requests"))
            .header("Authorization",bearer(child)).header("Content-Type","multipart/form-data; boundary="+boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(bytes.toByteArray())).build();
        var response=client.send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expected);
    }
    private record Reply(int status,JsonNode json) { JsonNode data() { return json.path("data"); } }
}
