package com.ject.oogachaka.user.controller;

import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import com.ject.oogachaka.user.dto.UserProfileUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.multipart.MultipartFile;

/** UserController의 Swagger 문서. 컨트롤러가 이 인터페이스를 구현하면 springdoc이 여기 어노테이션을 읽는다. */
@Tag(name = "사용자", description = "로그인한 사용자의 프로필 조회·수정")
public interface UserControllerDocs {

    @Operation(summary = "본인 보호자 계정 탈퇴",
        description = """
            설정에서 탈퇴 안내와 최종 확인을 마친 뒤 DELETE /api/v1/users/me를 한 번 호출한다. Bearer access 필수이며 본인 ID는 토큰에서 읽는다. 본문·쿼리 입력은 없다.
            이용 가능한 부모 또는 가족 미소속 소셜 사용자만 가능하고 자녀는 403 FORBIDDEN이다. 로그아웃은 기기 refresh만 해제하지만 탈퇴는 본인의 모든 기기 인증·갱신·푸시 등록을 즉시 무효화한다.
            신규 탈퇴 처리는 서버에서 기본 비활성이다. 인증과 현재 이용 자격·부모 권한을 먼저 검사하고, 서버가 명시적으로 활성화하지 않았으면 변경 전에 503 ACCOUNT_WITHDRAWAL_UNAVAILABLE을 반환한다. 이때 계정·가족·인증·푸시·초대·소셜 연결은 그대로다. 로그아웃과 자녀 수정은 이 설정과 무관하다. 이미 탈퇴한 계정의 접근 차단과 새 계정 재가입 분리는 비활성 중에도 유지한다.
            다른 이용 가능한 부모가 남으면 본인만 중지하고 남은 가족의 계정·초대코드·이용을 유지한다. 마지막 부모이면 자녀를 포함한 가족 전원을 중지하고 기존 access·refresh와 초대코드 입장·재입장·재발급을 모두 차단한다.
            계정·가족·구성원·기록·사진·잔액·보상·이력은 삭제하거나 지급·차감하지 않는다. 제공사 권한 철회는 수행하지 않는다. 재가입은 소셜 로그인부터 다시 시작하며 새 사용자 ID로 가입하고 이전 가족·기록·보상을 자동 승계하지 않는다.
            200 SUCCESS의 data는 null이다. 미인증은 401 UNAUTHORIZED, 탈퇴 뒤 기존 토큰 재사용은 401 AUTH_TOKEN_INVALID다. 가족 생성과 경합하면 409 CONFLICT일 수 있다.
            실패 시 변경은 DB에서 함께 취소된다. 응답을 잃었다면 기존 토큰으로 GET /api/v1/users/me를 재조회한다. AUTH_TOKEN_EXPIRED이면 기존 refresh로 한 번 갱신하고 다시 조회한다. AUTH_TOKEN_INVALID이면 기존 인증으로 더 요청하지 않는다. 401만으로 탈퇴 완료를 단정하지 않으며 재시도 목적으로 자동 소셜 재가입하지 않는다. 200이면 탈퇴를 재시도한다. 409이면 프로필·가족을 다시 조회하고 최종 확인 후 재시도한다.
            예: DELETE /api/v1/users/me (본문 없음) → 200; 같은 access로 GET /api/v1/users/me → 401 AUTH_TOKEN_INVALID. Redis 키가 TTL까지 남아도 이용 자격 확인으로 사용할 수 없다.
            비활성 예: DELETE → 503 ACCOUNT_WITHDRAWAL_UNAVAILABLE; 기존 인증으로 내 프로필·가족을 재조회하고 잠시 후 최종 확인 뒤 다시 요청한다. 자동 반복이나 재가입으로 우회하지 않는다. Accept는 application/json을 허용해야 하며, 허용하지 않으면 406이고 탈퇴는 실행되지 않는다.
            """,
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "탈퇴 처리 완료", useReturnTypeSchema = true,
            content = @Content(mediaType = "application/json", examples = @ExampleObject(value = """
                {"code":"SUCCESS","message":"요청이 성공했습니다.","data":null}
                """))),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "인증 누락·만료·중지된 계정의 인증: UNAUTHORIZED / AUTH_TOKEN_EXPIRED / AUTH_TOKEN_INVALID",
            content = @Content(mediaType = "application/json", examples = @ExampleObject(value = """
                {"code":"AUTH_TOKEN_INVALID","message":"유효하지 않은 인증 토큰입니다.","data":null}
                """))),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "자녀 본인 탈퇴 금지: FORBIDDEN"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "가족 생성과 경합: CONFLICT. 가족 재조회 후 재시도"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "406", description = "NOT_ACCEPTABLE: Accept가 application/json을 허용하지 않음. 탈퇴는 실행하지 않음"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "신규 탈퇴 비활성: ACCOUNT_WITHDRAWAL_UNAVAILABLE. 변경 없음. 잠시 후 내 프로필 재조회와 최종 확인 뒤 재시도",
            content = @Content(mediaType = "application/json", examples = @ExampleObject(value = """
                {"code":"ACCOUNT_WITHDRAWAL_UNAVAILABLE","message":"회원 탈퇴를 일시적으로 이용할 수 없습니다. 잠시 후 내 프로필을 확인하고 최종 확인 뒤 다시 시도해 주세요.","data":null}
                """))),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "저장 실패: INTERNAL_SERVER_ERROR. 재조회로 처리 여부 확인")
    })
    ApiResponse<Void> withdraw(@Parameter(hidden = true) Long userId);

    @Operation(summary = "내 프로필 조회",
        description = "닉네임, 프로필 이미지 URL, 가족 내 역할을 조회한다. 가족이 없으면 역할은 null이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<UserProfileResponse> getMyProfile(@Parameter(hidden = true) Long userId);

    @Operation(summary = "내 프로필 수정",
        description = "닉네임과 프로필 이미지 URL 중 생략하거나 null인 항목은 바꾸지 않는다. 자녀가 요청하면 403 FORBIDDEN을 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<UserProfileResponse> updateMyProfile(@Parameter(hidden = true) Long userId, UserProfileUpdateRequest request);

    @Operation(summary = "내 프로필 이미지 업로드",
        description = "multipart/form-data의 request(application/json: nickname 선택)와 file(필수 PNG/JPEG, 1~5242880바이트)을 보낸다. "
            + "부모와 가족 미소속 사용자만 가능하며 URL과 파일을 동시에 지정할 수 없다. 저장과 프로필 변경은 함께 커밋/롤백된다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<UserProfileResponse> uploadMyProfileImage(@Parameter(hidden = true) Long userId,
        UserProfileUpdateRequest request, MultipartFile file);
}
