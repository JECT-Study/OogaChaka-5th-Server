package com.ject.oogachaka.character.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ject.oogachaka.character.dto.CharacterCreateResponse;
import com.ject.oogachaka.character.dto.CharacterDetailResponse;
import com.ject.oogachaka.character.dto.CharacterGachaResponse;
import com.ject.oogachaka.character.dto.CharacterNameResponse;
import com.ject.oogachaka.character.dto.CharacterPurchaseResponse;
import com.ject.oogachaka.character.dto.EquipmentResponse;
import com.ject.oogachaka.character.dto.GrowthResponse;
import com.ject.oogachaka.character.enums.EquipSlot;
import com.ject.oogachaka.character.service.CharacterService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.exception.GlobalExceptionHandler;
import com.ject.oogachaka.global.response.ApiResponseStatusAdvice;
import com.ject.oogachaka.global.response.PageResponse;
import com.ject.oogachaka.global.response.code.ErrorCode;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 캐릭터 API의 상태 코드, Location, 해제 204, 가챠 응답 계약을 검증한다. 서비스는 목 객체다. */
@ExtendWith(MockitoExtension.class)
class CharacterControllerTest {

    @Mock
    private CharacterService characterService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new CharacterController(characterService))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .setControllerAdvice(new GlobalExceptionHandler(), new ApiResponseStatusAdvice())
            .build();
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(3L, null, List.of()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // 생성은 201과 Location, 공통 CREATED 코드를 반환한다.
    @Test
    void 생성하면_201과_Location을_반환한다() throws Exception {
        when(characterService.create(3L, "차근이")).thenReturn(new CharacterCreateResponse(
            101L, "차근이", "EGG", 0, null, OffsetDateTime.parse("2026-10-29T13:00:00Z")));

        mvc.perform(post("/api/v1/characters").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"차근이\"}"))
            .andExpect(status().isCreated())
            .andExpect(header().string("Location", "/api/v1/characters/me"))
            .andExpect(jsonPath("$.code").value("CREATED"))
            .andExpect(jsonPath("$.data.growthStage").value("EGG"));
    }

    // 조회는 진행률과 장착 목록을 200으로 반환한다.
    @Test
    void 조회하면_성장_정보를_반환한다() throws Exception {
        when(characterService.getMine(3L)).thenReturn(new CharacterDetailResponse(
            101L, "차근이", "EGG", 0, null, OffsetDateTime.parse("2026-10-29T13:00:00Z"),
            new GrowthResponse(0, 60L, 0, false), List.of()));

        mvc.perform(get("/api/v1/characters/me"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.growth.nextStageExp").value(60))
            .andExpect(jsonPath("$.data.equipment").isEmpty());
    }

    // 이름 변경은 200이고, 없는 캐릭터는 404다.
    @Test
    void 이름을_바꾸거나_없으면_404다() throws Exception {
        when(characterService.rename(3L, "우가")).thenReturn(
            new CharacterNameResponse(101L, "우가", OffsetDateTime.parse("2026-10-29T13:10:00Z")));
        mvc.perform(patch("/api/v1/characters/me").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"우가\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.name").value("우가"));

        when(characterService.getMine(3L)).thenThrow(new BusinessException(ErrorCode.CHARACTER_NOT_FOUND));
        mvc.perform(get("/api/v1/characters/me"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CHARACTER_NOT_FOUND"));
    }

    // 장착은 200, inventoryId null 해제는 본문 없는 204다.
    @Test
    void 장착과_해제를_구분한다() throws Exception {
        when(characterService.equip(3L, "HEAD", 501L)).thenReturn(new EquipmentResponse("HEAD", 501L, 201L, "노란 모자", null));
        mvc.perform(put("/api/v1/characters/me/equipment/HEAD").contentType(MediaType.APPLICATION_JSON)
                .content("{\"inventoryId\":501}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.inventoryId").value(501));

        mvc.perform(put("/api/v1/characters/me/equipment/HEAD").contentType(MediaType.APPLICATION_JSON)
                .content("{\"inventoryId\":null}"))
            .andExpect(status().isNoContent());
        verify(characterService).unequip(3L, "HEAD");
    }

    // 문자열·불리언·객체·배열 inventoryId는 null로 강제 변환되어 해제되지 않고 거절된다.
    @Test
    void 숫자가_아닌_인벤토리_번호는_해제하지_않고_거절한다() throws Exception {
        for (String inventoryId : List.of("\"\"", "\"null\"", "\"501\"", "true", "{}", "[]", "[501]")) {
            mvc.perform(put("/api/v1/characters/me/equipment/HEAD").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"inventoryId\":" + inventoryId + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EQUIPMENT_REQUEST"));
        }
        verify(characterService, never()).unequip(any(), any());
        verify(characterService, never()).equip(any(), any(), any());
    }

    @Test
    void inventoryId_필드가_없으면_거절한다() throws Exception {
        mvc.perform(put("/api/v1/characters/me/equipment/HEAD").contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_EQUIPMENT_REQUEST"));
        verify(characterService, never()).unequip(any(), any());
        verify(characterService, never()).equip(any(), any(), any());
    }

    // 소수 inventoryId는 정수로 잘라 다른 소품을 장착하지 않는다.
    @Test
    void 소수_인벤토리_번호는_거절한다() throws Exception {
        mvc.perform(put("/api/v1/characters/me/equipment/HEAD").contentType(MediaType.APPLICATION_JSON)
                .content("{\"inventoryId\":501.9}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_EQUIPMENT_REQUEST"));
        verify(characterService, never()).equip(any(), any(), any());
    }

    // 정수와 같은 소수(501.0)는 BigDecimal로 받아 정확한 정수면 장착한다.
    @Test
    void 정수와_같은_소수_인벤토리_번호는_장착한다() throws Exception {
        when(characterService.equip(3L, "HEAD", 501L)).thenReturn(new EquipmentResponse("HEAD", 501L, 201L, "노란 모자", null));
        mvc.perform(put("/api/v1/characters/me/equipment/HEAD").contentType(MediaType.APPLICATION_JSON)
                .content("{\"inventoryId\":501.0}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.inventoryId").value(501));
        verify(characterService).equip(3L, "HEAD", 501L);
    }

    // Double로 바인딩되면 1이 되지만, BigDecimal로 받으면 소수 잔여가 남아 거절한다.
    @Test
    void 정밀도가_남은_소수_인벤토리_번호는_거절한다() throws Exception {
        mvc.perform(put("/api/v1/characters/me/equipment/HEAD").contentType(MediaType.APPLICATION_JSON)
                .content("{\"inventoryId\":1.0000000000000001}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_EQUIPMENT_REQUEST"));
        verify(characterService, never()).equip(any(), any(), any());
    }

    // BigDecimal로 받으면 long 최댓값은 정확한 정수이므로 장착한다.
    @Test
    void long_최댓값_인벤토리_번호는_장착한다() throws Exception {
        when(characterService.equip(3L, "HEAD", Long.MAX_VALUE))
            .thenReturn(new EquipmentResponse("HEAD", Long.MAX_VALUE, 201L, "노란 모자", null));
        mvc.perform(put("/api/v1/characters/me/equipment/HEAD").contentType(MediaType.APPLICATION_JSON)
                .content("{\"inventoryId\":9223372036854775807.0}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.inventoryId").value(9223372036854775807L));
        verify(characterService).equip(3L, "HEAD", Long.MAX_VALUE);
    }

    @Test
    void long_범위를_넘는_인벤토리_번호는_거절한다() throws Exception {
        mvc.perform(put("/api/v1/characters/me/equipment/HEAD").contentType(MediaType.APPLICATION_JSON)
                .content("{\"inventoryId\":9223372036854775808}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_EQUIPMENT_REQUEST"));
        verify(characterService, never()).equip(any(), any(), any());
    }

    // 구매는 멱등 키와 기대 가격을 서비스에 넘기고 201을 반환한다.
    @Test
    void 구매하면_201을_반환한다() throws Exception {
        when(characterService.purchase(3L, 201L, 300L, "11111111-1111-1111-1111-111111111111")).thenReturn(
            new CharacterPurchaseResponse(501L, 201L, 300, 700, OffsetDateTime.parse("2026-10-29T13:20:00Z")));

        mvc.perform(post("/api/v1/character-items/201/purchases")
                .header("Idempotency-Key", "11111111-1111-1111-1111-111111111111")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedPrice\":300}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.remainingPoints").value(700));
    }

    // 가챠는 멱등 키 없이도 201과 인벤토리 Location, CREATED 코드, 화면이 쓰는 소품·포인트 필드를 반환한다. 시각은 UTC 오프셋이다.
    @Test
    void 가챠는_멱등_키_없이도_201과_뽑은_소품을_반환한다() throws Exception {
        when(characterService.draw(3L, null)).thenReturn(gachaResponse());

        mvc.perform(post("/api/v1/character-items/gacha"))
            .andExpect(status().isCreated())
            .andExpect(header().string("Location", "/api/v1/characters/me/inventory"))
            .andExpect(jsonPath("$.code").value("CREATED"))
            .andExpect(jsonPath("$.data.inventoryId").value(501))
            .andExpect(jsonPath("$.data.itemId").value(203))
            .andExpect(jsonPath("$.data.name").value("별 머리띠"))
            .andExpect(jsonPath("$.data.description").isEmpty())
            .andExpect(jsonPath("$.data.imageUrl").value("/api/v1/images/character-items/203"))
            .andExpect(jsonPath("$.data.equipSlot").value("ACCESSORY"))
            .andExpect(jsonPath("$.data.spentPoints").value(100))
            .andExpect(jsonPath("$.data.remainingPoints").value(400))
            .andExpect(jsonPath("$.data.drawnAt").value("2026-10-29T13:30:00Z"));
    }

    // 멱등 키 헤더는 그대로 서비스에 넘기고 같은 201 응답을 반환한다.
    @Test
    void 가챠는_멱등_키를_서비스에_넘긴다() throws Exception {
        when(characterService.draw(3L, "11111111-1111-1111-1111-111111111111")).thenReturn(gachaResponse());

        mvc.perform(post("/api/v1/character-items/gacha").header("Idempotency-Key", "11111111-1111-1111-1111-111111111111"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.itemId").value(203));
    }

    // 설명과 이미지 URL이 없는 소품을 뽑으면 두 필드를 생략하지 않고 null로 내려준다.
    @Test
    void 가챠는_설명과_이미지가_없으면_null로_반환한다() throws Exception {
        when(characterService.draw(3L, null)).thenReturn(new CharacterGachaResponse(501L, 203L, "별 머리띠", null, null,
            EquipSlot.ACCESSORY, 100, 400, OffsetDateTime.parse("2026-10-29T13:30:00Z")));

        mvc.perform(post("/api/v1/character-items/gacha"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.description").value(nullValue()))
            .andExpect(jsonPath("$.data.imageUrl").value(nullValue()))
            .andExpect(jsonPath("$.data.itemId").value(203));
    }

    // 가챠 실패는 ErrorCode의 상태로 응답한다. 부모 403, 캐릭터 없음 404, 뽑을 소품 없음 409다.
    @Test
    void 가챠_실패는_오류_코드의_상태로_응답한다() throws Exception {
        when(characterService.draw(3L, null)).thenThrow(
            new BusinessException(ErrorCode.FORBIDDEN),
            new BusinessException(ErrorCode.CHARACTER_NOT_FOUND),
            new BusinessException(ErrorCode.NO_DRAWABLE_CHARACTER_ITEM));

        mvc.perform(post("/api/v1/character-items/gacha"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post("/api/v1/character-items/gacha"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CHARACTER_NOT_FOUND"));
        mvc.perform(post("/api/v1/character-items/gacha"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("NO_DRAWABLE_CHARACTER_ITEM"))
            .andExpect(jsonPath("$.message").value("뽑을 수 있는 캐릭터 소품이 없습니다."));
    }

    // 보유 목록이 비어도 200과 빈 items다.
    @Test
    void 빈_인벤토리는_200이다() throws Exception {
        when(characterService.listInventory(3L, null, null, null)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0));

        mvc.perform(get("/api/v1/characters/me/inventory"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items").isEmpty())
            .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    private static CharacterGachaResponse gachaResponse() {
        return new CharacterGachaResponse(501L, 203L, "별 머리띠", null, "/api/v1/images/character-items/203",
            EquipSlot.ACCESSORY, 100, 400, OffsetDateTime.parse("2026-10-29T13:30:00Z"));
    }
}
