package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ject.oogachaka.auth.enums.AuthProvider;
import com.ject.oogachaka.auth.service.SocialAccountService;
import com.ject.oogachaka.auth.token.JwtTokenProvider;
import com.ject.oogachaka.character.entity.Character;
import com.ject.oogachaka.character.repository.CharacterRepository;
import com.ject.oogachaka.family.entity.*;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.*;
import com.ject.oogachaka.global.crypto.TestCryptoKeys;
import com.ject.oogachaka.support.MissionMySqlDatabase;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.repository.UserRepository;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 탈퇴 API·Spring 커밋·MySQL·Redis·JWT HTTP/SSE를 확인한다. 외부 OAuth 제공자는 호출하지 않는다. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
    "server.address=127.0.0.1", "spring.flyway.baseline-on-migrate=false",
    "spring.datasource.hikari.maximum-pool-size=6", "spring.datasource.hikari.minimum-idle=1",
    "app.fcm.enabled=false", "app.fcm.service-account-json=", "app.account-withdrawal.enabled=true",
    "app.oauth.providers.google.client-id=", "app.oauth.providers.google.client-secret=",
    "app.oauth.providers.kakao.client-id=", "app.oauth.providers.kakao.client-secret="})
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@ActiveProfiles("mission-chat-test")
@Testcontainers(disabledWithoutDocker=true)
@Import(MissionConversationWithdrawalIntegrationTest.PollGateConfiguration.class)
class MissionConversationWithdrawalIntegrationTest {
    @Container static final MissionMySqlDatabase MYSQL=new MissionMySqlDatabase();
    @Container static final GenericContainer<?> REDIS=new GenericContainer<>("redis:8.0-alpine")
        .withExposedPorts(6379).withCommand("redis-server","--save","","--appendonly","no","--maxmemory","16mb");
    static final String ENCRYPTOR_PASSWORD=UUID.randomUUID().toString();
    static final JsonMapper JSON=JsonMapper.builder().build();
    @LocalServerPort int port;
    @Autowired JwtTokenProvider tokens;
    @Autowired UserRepository users;
    @Autowired FamilyRepository families;
    @Autowired FamilyMemberRepository members;
    @Autowired CharacterRepository characters;
    @Autowired SocialAccountService accounts;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    long parent,departing,child,family,mission;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url",MYSQL::getJdbcUrl);
        p.add("spring.datasource.username",()->MYSQL.application().username());p.add("spring.datasource.password",()->MYSQL.application().password());
        p.add("spring.flyway.user",()->MYSQL.migration().username());p.add("spring.flyway.password",()->MYSQL.migration().password());
        p.add("spring.data.redis.host",REDIS::getHost);p.add("spring.data.redis.port",()->REDIS.getMappedPort(6379));p.add("spring.data.redis.password",()->"");
        p.add("jasypt.encryptor.password",()->ENCRYPTOR_PASSWORD);p.add("spring.security.user.password",()->ENCRYPTOR_PASSWORD);p.add("app.jwt.secret",()->TestCryptoKeys.dummyKey(4));
        p.add("app.crypto.aes-keys.v1",()->TestCryptoKeys.dummyKey(1));p.add("app.crypto.hmac-social-id-key",()->TestCryptoKeys.dummyKey(2));
        p.add("app.crypto.hmac-device-token-key",()->TestCryptoKeys.dummyKey(3));
    }

    // 행과 이름이 남는 실제 탈퇴 뒤 양측 조회·기존 및 재접속 스트림·재가입 격리·마지막 보호자 탈퇴를 대조한다.
    @Test
    void 실제_탈퇴와_재가입에도_이력과_순번은_보존하고_이름과_접근권한을_분리한다() throws Exception {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='users' AND column_name='deactivated_at'",Integer.class)).isEqualTo(1);
        String hash=UUID.randomUUID().toString().replace("-","").repeat(2);
        departing=accounts.findOrCreate(AuthProvider.GOOGLE,hash,"탈퇴 전 보호자",null).userId();
        new TransactionTemplate(transactions).executeWithoutResult(status->{
            parent=users.save(User.create("남은 보호자")).getId();child=users.save(User.createChild("담당 자녀",null)).getId();
            family=families.save(Family.create()).getId();
            members.save(FamilyMember.create(family,parent,FamilyRole.PARENT));members.save(FamilyMember.create(family,departing,FamilyRole.PARENT));
            members.save(FamilyMember.create(family,child,FamilyRole.CHILD));characters.save(Character.create(child,"차근이"));
        });
        mission=call(departing,"POST","/api/v1/missions",Map.of("title","탈퇴 뒤 대화","assignedChildId",child,"endDate",LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(1).toString(),"category","OTHER","difficulty","LOW","rewardPoint",100),201).path("missionId").asLong();
        String path="/api/v1/missions/"+mission;
        String cursor=call(child,"GET",path+"/timeline",null,200).path("nextCursor").asText();
        try(var first=new Stream(parent,cursor);var second=new Stream(child,cursor);var withdrawn=new Stream(departing,cursor)) {
            var gate=PollGateConfiguration.pause(Set.of(parent,child,departing));
            try {
                assertThat(gate.entered.await(4,TimeUnit.SECONDS)).isTrue();
                assertThat(gate.arrived).containsExactlyInAnyOrder(parent,child,departing);
                call(departing,"POST",path+"/messages",Map.of("clientMessageId","before-withdrawal","text","남기는 문자"),200);
                call(child,"POST",path+"/completion-requests",Map.of("imageUrl","https://example.test/withdrawal-proof.jpg","message","인증"),200);
                call(departing,"POST",path+"/completion-decision",Map.of("approved",true),200);
                var beforeWithdrawal=preservedFields(call(parent,"GET",path+"/timeline",null,200));
                call(departing,"DELETE","/api/v1/users/me",null,200);
                assertThat(jdbc.queryForObject("SELECT nickname FROM users WHERE id=?",String.class,departing)).isEqualTo("탈퇴 전 보호자");
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM family_member WHERE user_id=?",Integer.class,departing)).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND deactivated_at IS NOT NULL",Integer.class,departing)).isEqualTo(1);
                for(long viewer:List.of(parent,child)) {
                    var after=call(viewer,"GET",path+"/timeline",null,200);
                    assertFormerNamesHidden(after,4);assertThat(preservedFields(after)).isEqualTo(beforeWithdrawal);
                }
            } finally { gate.resume(); }
            for(long sequence=2;sequence<=4;sequence++) {
                JsonNode a=first.next(),b=second.next();assertThat(a).isEqualTo(b);assertThat(a.path("sequence").asLong()).isEqualTo(sequence);
                if(a.path("senderUserId").asLong()==departing)assertThat(a.path("senderNickname").isNull()).isTrue();
            }
            withdrawn.ended();
            call(departing,"GET",path+"/timeline",null,401);
            call(departing,"POST",path+"/messages",Map.of("clientMessageId","before-withdrawal","text","남기는 문자"),401);
            try(var resumedParent=new Stream(parent,MissionConversationService.encode(mission,0));var resumedChild=new Stream(child,MissionConversationService.encode(mission,0))) {
                for(long sequence=1;sequence<=4;sequence++) {
                    JsonNode a=resumedParent.next(),b=resumedChild.next();assertThat(a).isEqualTo(b);assertThat(a.path("sequence").asLong()).isEqualTo(sequence);
                    if(a.path("senderUserId").asLong()==departing)assertThat(a.path("senderNickname").isNull()).isTrue();
                }
                call(parent,"POST",path+"/messages",Map.of("clientMessageId","after-withdrawal","text","다음 문자"),200);
                for(Stream stream:List.of(first,second,resumedParent,resumedChild))assertThat(stream.next().path("sequence").asLong()).isEqualTo(5);
                long rejoined=accounts.findOrCreate(AuthProvider.GOOGLE,hash,"재가입 보호자",null).userId();
                assertThat(rejoined).isNotEqualTo(departing);
                call(rejoined,"GET",path+"/timeline",null,404);
                assertFormerNamesHidden(call(parent,"GET",path+"/timeline",null,200),5);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mission_hist WHERE mission_id=?",Integer.class,mission)).isEqualTo(3);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM point_hist WHERE user_id=? AND point_reference_id=?",Integer.class,child,mission)).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT last_sequence FROM mission_timeline_counter WHERE mission_id=?",Long.class,mission)).isEqualTo(5);
                call(parent,"DELETE","/api/v1/users/me",null,200);
                for(Stream stream:List.of(first,second,resumedParent,resumedChild))stream.ended();
                call(parent,"GET",path+"/timeline",null,401);call(child,"GET",path+"/timeline",null,401);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM family WHERE id=? AND closed_at IS NOT NULL",Integer.class,family)).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mission_timeline_item WHERE mission_id=?",Integer.class,mission)).isEqualTo(5);
            }
        } finally { PollGateConfiguration.resume(); }
    }

    List<List<String>> preservedFields(JsonNode page) {
        var records=new ArrayList<List<String>>();
        for(JsonNode item:page.path("items")) {
            var fields=new ArrayList<String>();
            for(String field:List.of("id","missionId","sequence","kind","senderUserId","senderRole","createdAt","text","clientMessageId","historyId","actionType","imageUrl"))fields.add(item.path(field).toString());
            records.add(fields);
        }
        return records;
    }
    void assertFormerNamesHidden(JsonNode page,int count) {
        assertThat(page.path("items")).hasSize(count);
        for(JsonNode item:page.path("items"))if(item.path("senderUserId").asLong()==departing) {
            assertThat(item.path("senderNickname").isNull()).isTrue();assertThat(item.path("senderRole").asText()).isEqualTo("PARENT");
        }
    }
    JsonNode call(long actor,String method,String path,Object body,int expected)throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(15))
            .header("Authorization","Bearer "+tokens.issuePair(actor).access().value());
        if(body==null)builder.method(method,HttpRequest.BodyPublishers.noBody());
        else builder.header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response=HttpClient.newHttpClient().send(builder.build(),HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(method+" "+path).isEqualTo(expected);return JSON.readTree(response.body()).path("data");
    }
    final class Stream implements AutoCloseable {
        final java.io.InputStream input;final Thread reader;final BlockingQueue<JsonNode> queue=new LinkedBlockingQueue<>(32);
        final CountDownLatch ended=new CountDownLatch(1);final AtomicReference<Throwable> failure=new AtomicReference<>();volatile boolean closed;
        Stream(long user,String cursor)throws Exception {
            var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/missions/"+mission+"/timeline/stream"))
                .header("Authorization","Bearer "+tokens.issuePair(user).access().value()).header("Last-Event-ID",cursor).GET().build();
            var response=HttpClient.newHttpClient().send(request,HttpResponse.BodyHandlers.ofInputStream());assertThat(response.statusCode()).isEqualTo(200);input=response.body();
            reader=new Thread(()->{try(var lines=new java.io.BufferedReader(new java.io.InputStreamReader(input,StandardCharsets.UTF_8))) {
                String data=null,line;while((line=lines.readLine())!=null) {
                    if(line.startsWith("data: "))data=line.substring(6);
                    else if(line.isEmpty()&&data!=null){if(!queue.offer(JSON.readTree(data).path("data")))throw new IllegalStateException("시험 수신 큐 상한");data=null;}
                }
            }catch(Exception e){if(!closed)failure.set(e);}finally{ended.countDown();}},"withdrawal-stream-test-client");reader.setDaemon(true);reader.start();
        }
        JsonNode next()throws Exception {var item=queue.poll(8,TimeUnit.SECONDS);assertThat(failure.get()).isNull();assertThat(item).isNotNull();return item;}
        void ended()throws Exception {assertThat(ended.await(8,TimeUnit.SECONDS)).isTrue();assertThat(failure.get()).isNull();}
        @Override public void close()throws Exception {closed=true;input.close();reader.join(1000);assertThat(reader.isAlive()).isFalse();}
    }
    /** SSE 조회 직전에만 멈추며 트랜잭션이나 DB 잠금을 잡은 채 HTTP 탈퇴를 기다리지 않는다. */
    @TestConfiguration(proxyBeanMethods=false)
    static class PollGateConfiguration {
        static volatile Gate current=new Gate(Set.of());
        static Gate pause(Set<Long> subscribers){var next=new Gate(subscribers);current=next;return next;}
        static void resume(){current.resume();}

        // 이 시험은 서로 다른 세 사용자의 구독을 하나씩 열므로 사용자 ID마다 도착을 한 번만 센다.
        static final class Gate {
            final Set<Long> expected;
            final Set<Long> arrived=ConcurrentHashMap.newKeySet();
            final CountDownLatch entered,release;
            Gate(Set<Long> subscribers){
                expected=Set.copyOf(subscribers);entered=new CountDownLatch(expected.size());
                release=new CountDownLatch(expected.isEmpty()?0:1);
            }
            void arriveAndAwait(Long userId)throws InterruptedException {
                if(!expected.contains(userId))return;
                if(arrived.add(userId))entered.countDown();
                if(!release.await(20,TimeUnit.SECONDS))throw new IllegalStateException("시험 조회 재개 시간 초과");
            }
            void resume(){release.countDown();}
        }
        @Bean static org.springframework.beans.factory.config.BeanPostProcessor pollGate(){
            return new org.springframework.beans.factory.config.BeanPostProcessor(){
                @Override public Object postProcessAfterInitialization(Object bean,String name){
                    if(!(bean instanceof MissionConversationService))return bean;
                    var proxy=new org.springframework.aop.framework.ProxyFactory();proxy.setTarget(bean);proxy.setProxyTargetClass(true);
                    proxy.addAdvice((org.aopalliance.intercept.MethodInterceptor) invocation->{
                        if(invocation.getMethod().getName().equals("list")&&Thread.currentThread().getName().equals("mission-timeline-stream")) {
                            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                            Gate observed=current;
                            observed.arriveAndAwait((Long)invocation.getArguments()[0]);
                        }
                        return invocation.proceed();
                    });return proxy.getProxy();
                }
            };
        }
    }
}
