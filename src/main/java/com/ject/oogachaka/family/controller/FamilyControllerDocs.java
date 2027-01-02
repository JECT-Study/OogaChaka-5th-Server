package com.ject.oogachaka.family.controller;

import com.ject.oogachaka.auth.dto.SocialLoginResponse;
import com.ject.oogachaka.family.dto.ChildProfileUpdateRequest;
import com.ject.oogachaka.family.dto.FamilyCreateRequest;
import com.ject.oogachaka.family.dto.FamilyInviteCodeResponse;
import com.ject.oogachaka.family.dto.FamilyJoinRequest;
import com.ject.oogachaka.family.dto.FamilyResponse;
import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.multipart.MultipartFile;

/** FamilyController의 Swagger 문서. 컨트롤러가 이 인터페이스를 구현하면 springdoc이 여기 어노테이션을 읽는다. */
@Tag(name = "가족", description = "가족 생성·조회, 자녀 입장과 초대코드 재발급")
public interface FamilyControllerDocs {

    @Operation(summary = "내 가족 자녀 프로필 부분 변경",
        description = """
            GET /api/v1/families/me의 members에서 familyRole=CHILD인 userId를 선택하고 PATCH /api/v1/families/me/children/{id}를 호출한 뒤 가족을 다시 조회한다. id는 구성원 PK가 아닌 자녀 사용자 ID다. application/json과 multipart/form-data 중 변경 방식에 맞는 Content-Type을 사용한다.
            Bearer 인증 필수. 현재 같은 가족의 이용 가능한 부모만 가능하다. 자녀 계정의 요청, 다른 가족의 자녀·부모 계정·이용 중지된 자녀를 대상으로 한 요청은 403 FORBIDDEN, 가족 미소속은 404 FAMILY_NOT_FOUND, 이용 중지된 요청자는 401 AUTH_TOKEN_INVALID다.
            application/json 본문은 필수이고 nickname(최대 30 UTF-16 단위, 이모지는 2단위), profileImageUrl(최대 2048 UTF-16 단위)은 각각 선택이다. 생략한 필드는 유지한다. 두 필드의 명시한 null·빈 문자열·전각 공백 등 유니코드 공란은 400 INVALID_REQUEST이며 사진 삭제로 처리하지 않는다. {}는 자격 확인 후 두 값을 유지하는 변경 없는 성공이다.
            JSON 예: {"nickname":"새 차카"}는 사진 유지, {"profileImageUrl":"https://example.com/child.png"}는 닉네임 유지, 두 필드를 보내면 함께 변경한다. 서버가 발급한 상대 보호 이미지 주소 /api/v1/images/{id}를 profileImageUrl에 직접 지정하면 기존 주소여도 400이다. 현재 사진을 유지하려면 해당 필드를 생략하며, 사진 파일을 바꾸려면 multipart 호출을 사용한다.
            multipart/form-data는 request(application/json)와 file 파트가 모두 필수다. request.nickname은 선택이며 생략 시 유지하고 명시한 null·빈 문자열·공란은 400이다. file은 PNG/JPEG, 1~5242880바이트, 가로·세로 각 4096 이하이며 실제 이미지 본문도 검증한다. request.profileImageUrl은 생략한다. 파일과 URL 동시 지정 또는 URL의 null·빈 문자열·공란은 400이다.
            사진 예: request={"nickname":"새 차카"}, file=child.png는 두 값을 함께 변경한다. request={}, file=child.png는 사진만 변경한다. 파일을 보내지 않는 부분 변경은 JSON으로 호출한다. 기존 파일 사진과 외부 URL을 모두 지원하고 미연결된 이전 파일 정리는 기존 프로필 교체 정책을 따른다. 저장·연결 실패 시 새 사진과 닉네임은 함께 취소되고 이전 값은 유지한다.
            자녀 사용자 ID·연결 상태·형제·역할·가족 소속·잔액·미션·기록·보상·경험치는 바꾸지 않는다. 자격 조회를 통과했더라도 가족 종료가 먼저 커밋되면 최신 요청자 자격을 확인해 401 AUTH_TOKEN_INVALID로 차단한다. 탈퇴와 프로필 변경은 가족 잠금으로 순서대로 처리하고 실패하면 닉네임·사진 모두 이전 값으로 보존한다. 반환 프로필의 /api/v1/images/{id} 사진은 Bearer 인증으로 읽는다. 사진 삭제·초기화와 자녀 계정 삭제는 지원하지 않는다.
            200 SUCCESS의 data는 userId·nickname·profileImageUrl·familyRole=CHILD다. 400 입력 오류, 401 인증 오류, 403 권한/대상 오류, 404 가족 미소속, 500 저장 실패다. 사진 크기 초과는 413이다. file의 Content-Type 미지원(예: image/gif) 또는 request 파트 Content-Type 누락·미지원은 415이고, 지원하는 image/png·image/jpeg라도 손상된 본문 또는 실제 형식 불일치는 400이다.
            응답 유실·실패 뒤 GET /api/v1/families/me로 현재 값을 재조회한다. 원하는 값이 아니면 바꿀 필드/파일만 다시 보낸다. 서로 다른 필드의 동시 변경은 두 값이 모두 남고 같은 필드는 마지막으로 잠금을 얻은 요청이 반영된다. 이전 전체 프로필을 다시 보내면 다른 변경을 덮을 수 있으므로 선택 필드만 보낸다.
            """,
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "변경된 자녀 프로필", useReturnTypeSchema = true,
            content = @Content(mediaType = "application/json", examples = @ExampleObject(value = """
                {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"userId":8,"nickname":"새 차카","profileImageUrl":"https://example.com/child.png","familyRole":"CHILD"}}
                """))),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "null·공란·길이 초과·보호 이미지 URL: INVALID_REQUEST",
            content = @Content(mediaType = "application/json", examples = @ExampleObject(value = """
                {"code":"INVALID_REQUEST","message":"올바르지 않은 요청입니다.","data":null}
                """))),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHORIZED / AUTH_TOKEN_EXPIRED / AUTH_TOKEN_INVALID"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "자녀 요청·다른 가족·자녀 외 대상: FORBIDDEN"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "FAMILY_NOT_FOUND"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "INTERNAL_SERVER_ERROR. 재조회 후 변경할 필드만 재시도")
    })
    ApiResponse<UserProfileResponse> updateChildProfile(@Parameter(hidden = true) Long userId,
        @Parameter(description = "같은 가족 자녀 사용자 ID", required = true, example = "8") Long id, ChildProfileUpdateRequest request);

    @Operation(summary = "내 가족 자녀 사진 파일과 닉네임 변경",
        description = """
            GET /api/v1/families/me의 members에서 familyRole=CHILD인 userId를 선택하고 PATCH /api/v1/families/me/children/{id}를 호출한 뒤 가족을 다시 조회한다. id는 구성원 PK가 아닌 자녀 사용자 ID다. application/json과 multipart/form-data 중 변경 방식에 맞는 Content-Type을 사용한다.
            Bearer 인증 필수. 현재 같은 가족의 이용 가능한 부모만 가능하다. 자녀 계정의 요청, 다른 가족의 자녀·부모 계정·이용 중지된 자녀를 대상으로 한 요청은 403 FORBIDDEN, 가족 미소속은 404 FAMILY_NOT_FOUND, 이용 중지된 요청자는 401 AUTH_TOKEN_INVALID다.
            application/json 본문은 필수이고 nickname(최대 30 UTF-16 단위, 이모지는 2단위), profileImageUrl(최대 2048 UTF-16 단위)은 각각 선택이다. 생략한 필드는 유지한다. 두 필드의 명시한 null·빈 문자열·전각 공백 등 유니코드 공란은 400 INVALID_REQUEST이며 사진 삭제로 처리하지 않는다. {}는 자격 확인 후 두 값을 유지하는 변경 없는 성공이다.
            JSON 예: {"nickname":"새 차카"}는 사진 유지, {"profileImageUrl":"https://example.com/child.png"}는 닉네임 유지, 두 필드를 보내면 함께 변경한다. 서버가 발급한 상대 보호 이미지 주소 /api/v1/images/{id}를 profileImageUrl에 직접 지정하면 기존 주소여도 400이다. 현재 사진을 유지하려면 해당 필드를 생략하며, 사진 파일을 바꾸려면 multipart 호출을 사용한다.
            multipart/form-data는 request(application/json)와 file 파트가 모두 필수다. request.nickname은 선택이며 생략 시 유지하고 명시한 null·빈 문자열·공란은 400이다. file은 PNG/JPEG, 1~5242880바이트, 가로·세로 각 4096 이하이며 실제 이미지 본문도 검증한다. request.profileImageUrl은 생략한다. 파일과 URL 동시 지정 또는 URL의 null·빈 문자열·공란은 400이다.
            사진 예: request={"nickname":"새 차카"}, file=child.png는 두 값을 함께 변경한다. request={}, file=child.png는 사진만 변경한다. 파일을 보내지 않는 부분 변경은 JSON으로 호출한다. 기존 파일 사진과 외부 URL을 모두 지원하고 미연결된 이전 파일 정리는 기존 프로필 교체 정책을 따른다. 저장·연결 실패 시 새 사진과 닉네임은 함께 취소되고 이전 값은 유지한다.
            자녀 사용자 ID·연결 상태·형제·역할·가족 소속·잔액·미션·기록·보상·경험치는 바꾸지 않는다. 자격 조회를 통과했더라도 가족 종료가 먼저 커밋되면 최신 요청자 자격을 확인해 401 AUTH_TOKEN_INVALID로 차단한다. 탈퇴와 프로필 변경은 가족 잠금으로 순서대로 처리하고 실패하면 닉네임·사진 모두 이전 값으로 보존한다. 반환 프로필의 /api/v1/images/{id} 사진은 Bearer 인증으로 읽는다. 사진 삭제·초기화와 자녀 계정 삭제는 지원하지 않는다.
            200 SUCCESS의 data는 userId·nickname·profileImageUrl·familyRole=CHILD다. 400 입력 오류, 401 인증 오류, 403 권한/대상 오류, 404 가족 미소속, 500 저장 실패다. 사진 크기 초과는 413이다. file의 Content-Type 미지원(예: image/gif) 또는 request 파트 Content-Type 누락·미지원은 415이고, 지원하는 image/png·image/jpeg라도 손상된 본문 또는 실제 형식 불일치는 400이다.
            응답 유실·실패 뒤 GET /api/v1/families/me로 현재 값을 재조회한다. 원하는 값이 아니면 바꿀 필드/파일만 다시 보낸다. 서로 다른 필드의 동시 변경은 두 값이 모두 남고 같은 필드는 마지막으로 잠금을 얻은 요청이 반영된다. 이전 전체 프로필을 다시 보내면 다른 변경을 덮을 수 있으므로 선택 필드만 보낸다.
            """,
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "사진과 선택 닉네임 반영", useReturnTypeSchema = true,
            content = @Content(mediaType = "application/json", examples = @ExampleObject(value = """
                {"code":"SUCCESS","message":"요청이 성공했습니다.","data":{"userId":8,"nickname":"차카","profileImageUrl":"/api/v1/images/00000000-0000-0000-0000-000000000001","familyRole":"CHILD"}}
                """))),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "INVALID_REQUEST: request/file 누락·null·공란·URL 동시 지정·이미지 본문 오류"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "UNAUTHORIZED / AUTH_TOKEN_EXPIRED / AUTH_TOKEN_INVALID"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "FORBIDDEN"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "FAMILY_NOT_FOUND"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "413", description = "IMAGE_TOO_LARGE"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "415", description = "UNSUPPORTED_MEDIA_TYPE: file Content-Type 미지원 또는 request JSON 파트 Content-Type 누락·미지원"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "INTERNAL_SERVER_ERROR. 가족 재조회 후 재시도")
    })
    ApiResponse<UserProfileResponse> uploadChildProfileImage(@Parameter(hidden = true) Long userId,
        @Parameter(description = "같은 가족 자녀 사용자 ID", required = true, example = "8") Long id,
        ChildProfileUpdateRequest request, MultipartFile file);

    @Operation(summary = "가족 생성",
        description = "요청자를 부모로 등록하고 자녀 프로필로 자녀 계정을 만든 뒤 48시간 동안 유효한 1회용 초대코드를 발급한다. "
            + "이미 가족에 속하면 409 FAMILY_ALREADY_JOINED, 입력 검증에 실패하면 400 INVALID_REQUEST를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<FamilyResponse> createFamily(@Parameter(hidden = true) Long userId, FamilyCreateRequest request);

    @Operation(summary = "자녀 사진과 함께 가족 생성",
        description = "multipart/form-data의 request(application/json: childNickname 필수)와 file(필수 PNG/JPEG, 1~5242880바이트)을 보낸다. "
            + "가족 미소속 기존 사용자를 부모로 등록하고 새 자녀 ID에 사진을 연결한다. 기존 소속 사용자는 409다. URL과 파일 동시 지정은 400이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<FamilyResponse> createFamilyWithImage(@Parameter(hidden = true) Long userId,
        FamilyCreateRequest request, MultipartFile file);

    @Operation(summary = "내 가족 조회",
        description = "이용 가능한 구성원을 가입 순서대로 반환한다. 탈퇴한 구성원의 기존 기록은 보존하며 구성원 응답에서는 제외한다. connected는 자녀가 초대코드로 입장했는지를 나타내며 부모는 항상 true다. "
            + "초대코드와 만료 시각은 부모에게만 제공하며 유효한 코드가 없으면 null이다. 속한 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<FamilyResponse> getMyFamily(@Parameter(hidden = true) Long userId);

    @Operation(summary = "자녀 입장",
        description = "1회용 초대코드로 미리 만든 자녀 계정에 연결하고 로그인한다. 코드의 대소문자와 앞뒤 공백은 무시한다. "
            + "응답은 소셜 로그인과 같은 형식이며 isNewUser는 이번 입장이 첫 연결인지 나타낸다. "
            + "입력 오류는 400 INVALID_REQUEST, 없거나 만료됐거나 이미 사용한 코드 및 이용 중지된 가족의 코드는 404 FAMILY_INVITE_CODE_NOT_FOUND를 반환한다. 마지막 부모 탈퇴와 겹쳐 토큰 발급 전에 자녀가 중지되면 401 AUTH_TOKEN_INVALID이며 재입장할 수 없다. 코드 소비 뒤 저장 실패 시 기존 부모에게 재발급받아 재시도한다.")
    ApiResponse<SocialLoginResponse> joinAsChild(FamilyJoinRequest request);

    @Operation(summary = "초대코드 재발급",
        description = "48시간 동안 유효한 새 코드와 만료 시각을 반환하고 이전 코드를 즉시 무효화한다. "
            + "부모가 아니면 403 FORBIDDEN, 속한 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다. 중지된 요청자는 401 AUTH_TOKEN_INVALID이며 중지 가족에는 새 코드를 발급하지 않는다. 마지막 부모 탈퇴와 같은 가족 잠금에서 순서대로 처리한다. 자격 조회 뒤 가족이 먼저 종료된 경우도 최신 요청자 자격을 다시 확인해 401 AUTH_TOKEN_INVALID로 차단한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<FamilyInviteCodeResponse> reissueInviteCode(@Parameter(hidden = true) Long userId);
}
