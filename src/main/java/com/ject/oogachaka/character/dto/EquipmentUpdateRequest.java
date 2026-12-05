package com.ject.oogachaka.character.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * inventoryId가 JSON 숫자면 장착하고, 명시적 JSON null이면 해제한다. 필드가 없으면 잘못된 요청이다.
 * 문자열("", "null", "501")·불리언·객체·배열은 null로 강제 변환되지 않도록 숫자가 아닌 값으로 표시해 거절한다.
 */
public class EquipmentUpdateRequest {

    private BigDecimal inventoryId;
    private boolean inventoryIdPresent;
    private boolean inventoryIdNumericOrNull = true;

    @JsonSetter("inventoryId")
    @Schema(name = "inventoryId", type = "integer", format = "int64", nullable = true,
        description = "장착할 인벤토리 ID. null이면 해제한다.")
    public void setInventoryId(InventoryIdToken token) {
        this.inventoryIdPresent = true;
        if (token == null) {
            this.inventoryId = null;
            this.inventoryIdNumericOrNull = true;
            return;
        }
        this.inventoryId = token.value();
        this.inventoryIdNumericOrNull = token.numeric();
    }

    public boolean inventoryIdPresent() {
        return inventoryIdPresent;
    }

    /** JSON 숫자 또는 명시적 JSON null이면 true다. */
    public boolean inventoryIdNumericOrNull() {
        return inventoryIdNumericOrNull;
    }

    public BigDecimal inventoryId() {
        return inventoryId;
    }

    /** inventoryId 토큰을 숫자 여부와 함께 받는다. JSON null은 역직렬화기를 거치지 않고 null로 전달된다. */
    @JsonDeserialize(using = InventoryIdTokenDeserializer.class)
    public record InventoryIdToken(BigDecimal value, boolean numeric) {
    }

    static class InventoryIdTokenDeserializer extends ValueDeserializer<InventoryIdToken> {

        @Override
        public InventoryIdToken deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken().isNumeric()) {
                // 소수도 원문 그대로 BigDecimal로 읽어 정밀도를 잃지 않는다.
                return new InventoryIdToken(parser.getDecimalValue(), true);
            }
            parser.skipChildren();
            return new InventoryIdToken(null, false);
        }
    }
}
