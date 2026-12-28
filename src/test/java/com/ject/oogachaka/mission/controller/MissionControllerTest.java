package com.ject.oogachaka.mission.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.exception.GlobalExceptionHandler;
import com.ject.oogachaka.global.response.ApiResponseStatusAdvice;
import com.ject.oogachaka.mission.dto.MissionCreateRequest;
import com.ject.oogachaka.mission.dto.MissionDetailResponse;
import com.ject.oogachaka.mission.dto.MissionHistoryResponse;
import com.ject.oogachaka.mission.dto.MissionResponse;
import com.ject.oogachaka.mission.dto.MissionSearchRequest;
import com.ject.oogachaka.mission.dto.MissionUserResponse;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.enums.MissionListView;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.mission.service.MissionService;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.configuration.SpringDocSecurityConfiguration;
import org.springdoc.core.configuration.SpringDocSpecPropertiesConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 실제 MVC의 요청·응답과 생성 OpenAPI를 검증한다. 서비스·DB는 목으로 대체하며 실제 MVC 바인딩과 OpenAPI를 검증한다. */
@WebMvcTest(controllers = MissionController.class)
@AutoConfigureMockMvc(addFilters = false)
@ImportAutoConfiguration({SpringDocConfiguration.class, SpringDocConfigProperties.class, SpringDocSecurityConfiguration.class,
    SpringDocWebMvcConfiguration.class, SpringDocSpecPropertiesConfiguration.class})
@Import({OpenApiConfig.class, GlobalExceptionHandler.class, ApiResponseStatusAdvice.class})
class MissionControllerTest {

    private static final String MISSIONS = "/api/v1/missions";
    private static final LocalDate DATE = LocalDate.of(2026, 11, 22);

    @MockitoBean
    private MissionService service;

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(7L, null, List.of()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // 인증 사용자의 생성 요청을 서비스에 전달하고 201 CREATED와 yyyy-MM-dd 형식의 날짜로 응답한다.
    @Test
    void 생성하면_인증_사용자의_미션을_201로_반환한다() throws Exception {
        MissionCreateRequest request = new MissionCreateRequest("책 읽기", null, DATE, 30L, 8L);
        when(service.createMission(7L, request))
            .thenReturn(new MissionResponse(10L, "책 읽기", 30L, MissionStatus.TODO, DATE, DATE));

        mvc.perform(post(MISSIONS).contentType(MediaType.APPLICATION_JSON).content(createBody("책 읽기", 30)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.code").value("CREATED"))
            .andExpect(jsonPath("$.message").value("생성이 완료되었습니다."))
            .andExpect(jsonPath("$.data.startDate").value("2026-11-22"))
            .andExpect(jsonPath("$.data.endDate").value("2026-11-22"))
            .andExpect(jsonPath("$.data.status").value("TODO"));
    }

    // 기존 제목 길이·음수 보상 검증이 연결되어 있어 잘못된 생성 입력은 공통 400 응답을 반환한다.
    @Test
    void 잘못된_생성_입력은_400을_반환한다() throws Exception {
        for (String body : List.of(createBody("책".repeat(65), 30), createBody("책 읽기", -1))) {
            mvc.perform(post(MISSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.data").value(nullValue()));
        }
    }

    // 자녀 ID 누락은 역할에 따라 허용 여부가 다르므로 서비스에 전달한다.
    @Test
    void 생성의_자녀ID_누락은_서비스에서_판단한다() throws Exception {
        MissionCreateRequest request = new MissionCreateRequest("책 읽기", null, DATE, 30L, null);
        when(service.createMission(7L, request))
            .thenReturn(new MissionResponse(10L, "책 읽기", 30L, MissionStatus.PROPOSED, DATE, DATE));

        mvc.perform(post(MISSIONS).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"title":"책 읽기","endDate":"2026-11-22","rewardPoint":30}
                    """))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("PROPOSED"));
        verify(service).createMission(7L, request);
    }

    // 두 결정 API 모두 승인 여부가 빠지면 언박싱 오류 대신 400 INVALID_REQUEST를 반환한다.
    @Test
    void 승인_여부가_빠진_결정은_400을_반환한다() throws Exception {
        for (String path : List.of("registration-decision", "completion-decision")) {
            mvc.perform(post(MISSIONS + "/10/" + path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
    }

    // 상세·이력 JSON은 날짜를 yyyy-MM-dd, 시각을 오프셋 포함 문자열로 내보내고 사용자 역할·null·반려 사유를 보존한다.
    @Test
    void 상세와_이력의_날짜_시각_역할과_null을_직렬화한다() throws Exception {
        MissionUserResponse parent = new MissionUserResponse(7L, "우가", FamilyRole.PARENT);
        MissionUserResponse child = new MissionUserResponse(8L, "차카", FamilyRole.CHILD);
        OffsetDateTime instant = OffsetDateTime.parse("2026-11-22T07:00:00Z");
        when(service.getMission(7L, 10L)).thenReturn(new MissionDetailResponse(10L, "책 읽기", null, DATE, DATE,
            30L, MissionStatus.VERIFICATION_REQUESTED, parent, child, null, "book.jpg", null, instant, "사진 보완"));
        when(service.listMissionHistories(7L, 10L)).thenReturn(List.of(new MissionHistoryResponse(20L,
            MissionActionType.COMPLETION_REQUESTED, child, null, "book.jpg", instant)));

        mvc.perform(get(MISSIONS + "/10")).andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.startDate").value("2026-11-22"))
            .andExpect(jsonPath("$.data.completionRequestedAt").value("2026-11-22T07:00:00Z"))
            .andExpect(jsonPath("$.data.completedAt").value(nullValue()))
            .andExpect(jsonPath("$.data.createdBy.familyRole").value("PARENT"))
            .andExpect(jsonPath("$.data.assignedChild.familyRole").value("CHILD"))
            .andExpect(jsonPath("$.data.rejectionReason").value("사진 보완"));
        mvc.perform(get(MISSIONS + "/10/histories")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].actionType").value("COMPLETION_REQUESTED"))
            .andExpect(jsonPath("$.data[0].actor.nickname").value("차카"))
            .andExpect(jsonPath("$.data[0].createdAt").value("2026-11-22T07:00:00Z"))
            .andExpect(jsonPath("$.data[0].message").value(nullValue()));
    }

    // 목록·요약의 날짜 생략·빈 값 요청마다 서비스를 한 번 호출하고, 오늘로 대체하지 않은 date=null을 전달한다.
    @Test
    void 목록과_요약의_날짜는_선택값이다() throws Exception {
        for (String path : List.of("", "/summary")) {
            for (var request : List.of(get(MISSIONS + path), get(MISSIONS + path).param("date", ""))) {
                clearInvocations(service);
                ArgumentCaptor<MissionSearchRequest> search = ArgumentCaptor.forClass(MissionSearchRequest.class);

                mvc.perform(request).andExpect(status().isOk());

                if (path.isEmpty()) {
                    verify(service, times(1)).listMissions(eq(7L), search.capture(), isNull());
                } else {
                    verify(service, times(1)).getMissionSummary(eq(7L), search.capture(), isNull());
                }
                assertThat(search.getValue().date()).isNull();
                verifyNoMoreInteractions(service);
            }
        }
    }

    // 잘못된 날짜와 존재하지 않는 상태는 공유 조회 DTO로 바인딩하지 못하고 400으로 응답한다.
    @Test
    void 잘못된_날짜와_상태는_400을_반환한다() throws Exception {
        mvc.perform(get(MISSIONS).param("date", "2026-02-30"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(get(MISSIONS + "/completion-requests").param("statuses", "DONE"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        for (String path : List.of("", "/summary")) {
            mvc.perform(get(MISSIONS + path).param("view", "DONE"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
    }

    // 화면 분류와 저장 상태·날짜는 서로 다른 조건이며 목록과 요약 모두 같은 값으로 바인딩한다.
    @Test
    void 화면_분류와_날짜_상태를_함께_전달한다() throws Exception {
        for (String path : List.of("", "/summary")) {
            mvc.perform(get(MISSIONS + path).param("date", "2026-11-22")
                    .param("statuses", "TODO", "REJECTED").param("view", "ENDED"))
                .andExpect(status().isOk());
        }
        MissionSearchRequest request = new MissionSearchRequest(DATE, List.of(MissionStatus.TODO, MissionStatus.REJECTED));
        verify(service).listMissions(7L, request, MissionListView.ENDED);
        verify(service).getMissionSummary(7L, request, MissionListView.ENDED);
    }

    // 생성된 문서의 날짜·상태 필수 여부와 네 조회의 200/400 응답 스키마, 생성 201을 함께 검증한다.
    @Test
    void 생성_OpenAPI의_입력과_응답_계약을_검증한다() throws Exception {
        var response = mvc.perform(get("/api/v3/api-docs")).andExpect(status().isOk());
        for (String path : List.of("", "/summary", "/registration-requests", "/completion-requests")) {
            String operation = "$.paths['" + MISSIONS + path + "'].get";
            String parameters = operation + ".parameters";
            boolean requiredDate = false;
            response.andExpect(jsonPath(parameters + "[?(@.name == 'date')].required").value(contains(requiredDate)))
                .andExpect(jsonPath(parameters + "[?(@.name == 'date')].schema.format").value(contains("date")))
                .andExpect(jsonPath(operation + ".responses['200'].content['*/*'].schema['$ref']")
                    .value("#/components/schemas/ApiResponse" + (path.equals("/summary") ? "MissionSummaryResponse" : "ListMissionResponse")))
                .andExpect(jsonPath(operation + ".responses['400'].content['application/json'].schema['$ref']")
                    .value("#/components/schemas/ApiResponse"));
            response.andExpect(jsonPath(parameters + "[?(@.name == 'statuses')].required").value(contains(false)));
            if (path.isEmpty() || path.equals("/summary")) {
                response.andExpect(jsonPath(parameters + "[?(@.name == 'view')].required").value(contains(false)))
                    .andExpect(jsonPath(parameters + "[?(@.name == 'view')].schema.enum")
                        .value(contains(List.of("ALL", "IN_PROGRESS", "ENDED"))));
            }
        }
        response.andExpect(jsonPath("$.paths['" + MISSIONS + "'].post.responses['201'].content['*/*'].schema['$ref']")
                .value("#/components/schemas/ApiResponseMissionResponse"))
            .andExpect(jsonPath("$.paths['" + MISSIONS + "'].post.responses['200']").doesNotExist());
    }

    // 목록·요약과 두 요청 목록은 각각의 조회로 연결되고, 목록의 date·statuses는 조회 조건으로 묶여 전달된다.
    @Test
    void 이름이_있는_조회_경로와_조회_조건을_구분한다() throws Exception {
        mvc.perform(get(MISSIONS).param("date", "2026-11-22")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/summary").param("date", "2026-11-22")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/registration-requests")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/registration-requests").param("date", "2026-11-22")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/completion-requests")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/registration-requests").param("date", "2026-11-22")
            .param("statuses", "PROPOSED", "PROPOSAL_REJECTED")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/completion-requests").param("statuses", "COMPLETED")).andExpect(status().isOk());

        verify(service).listMissions(7L, new MissionSearchRequest(DATE, null), null);
        verify(service).getMissionSummary(7L, new MissionSearchRequest(DATE, null), null);
        verify(service).listRegistrationRequests(7L, new MissionSearchRequest(null, null));
        verify(service).listRegistrationRequests(7L, new MissionSearchRequest(DATE, null));
        verify(service).listCompletionRequests(7L, new MissionSearchRequest(null, null));
        verify(service).listRegistrationRequests(7L,
            new MissionSearchRequest(DATE, List.of(MissionStatus.PROPOSED, MissionStatus.PROPOSAL_REJECTED)));
        verify(service).listCompletionRequests(7L, new MissionSearchRequest(null, List.of(MissionStatus.COMPLETED)));
    }

    private String createBody(String title, long rewardPoint) {
        return """
            {"title":"%s","endDate":"2026-11-22","rewardPoint":%d,"assignedChildId":8}
            """.formatted(title, rewardPoint);
    }
}
