package com.ject.oogachaka.character.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import java.math.BigDecimal;

/** inventoryId가 있으면 장착하고, 명시적 null이면 해제한다. 필드가 없으면 잘못된 요청이다. */
public class EquipmentUpdateRequest {

    private BigDecimal inventoryId;
    private boolean inventoryIdPresent;

    @JsonSetter("inventoryId")
    public void setInventoryId(BigDecimal inventoryId) {
        this.inventoryIdPresent = true;
        this.inventoryId = inventoryId;
    }

    public boolean inventoryIdPresent() {
        return inventoryIdPresent;
    }

    public BigDecimal inventoryId() {
        return inventoryId;
    }
}
