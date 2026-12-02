package com.ject.oogachaka.market.service;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.market.storage.MarketImages;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 상품 multipart의 request JSON. 빠진 필드와 null을 구분한다. */
final class MarketProductJson {

    private static final Set<String> CREATE_FIELDS = Set.of("name", "price", "description", "purchaseMessage");
    private static final Set<String> UPDATE_FIELDS = Set.of("name", "price", "description", "purchaseMessage", "isActive");

    private MarketProductJson() {
    }

    static ProductFields parseCreate(ObjectMapper objectMapper, byte[] body) {
        JsonNode node = readObject(objectMapper, body, CREATE_FIELDS);
        String name = requiredName(node);
        long price = requiredPrice(node);
        return new ProductFields(name, price, optionalText(node, "description", MarketImages.MAX_DESCRIPTION_LENGTH),
            optionalText(node, "purchaseMessage", MarketImages.MAX_MESSAGE_LENGTH), true);
    }

    static ProductPatch parseUpdate(ObjectMapper objectMapper, byte[] body) {
        if (body == null || body.length == 0) {
            return new ProductPatch();
        }
        JsonNode node = readObject(objectMapper, body, UPDATE_FIELDS);
        ProductPatch patch = new ProductPatch();
        if (node.has("name")) {
            patch.name = requiredName(node);
            patch.namePresent = true;
        }
        if (node.has("price")) {
            patch.price = requiredPrice(node);
            patch.pricePresent = true;
        }
        if (node.has("description")) {
            patch.description = optionalText(node, "description", MarketImages.MAX_DESCRIPTION_LENGTH);
            patch.descriptionPresent = true;
        }
        if (node.has("purchaseMessage")) {
            patch.purchaseMessage = optionalText(node, "purchaseMessage", MarketImages.MAX_MESSAGE_LENGTH);
            patch.messagePresent = true;
        }
        if (node.has("isActive")) {
            JsonNode active = node.get("isActive");
            if (active == null || active.isNull() || !active.isBoolean()) {
                throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
            }
            patch.active = active.booleanValue();
            patch.activePresent = true;
        }
        return patch;
    }

    private static JsonNode readObject(ObjectMapper objectMapper, byte[] body, Set<String> allowed) {
        if (body == null || body.length == 0) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(body);
        } catch (JacksonException exception) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        if (node == null || !node.isObject()) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        node.propertyNames().forEach(name -> {
            if (!allowed.contains(name)) {
                throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
            }
        });
        return node;
    }

    private static String requiredName(JsonNode node) {
        JsonNode name = node.get("name");
        if (name == null || !name.isString()) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        String trimmed = name.asString().trim();
        if (trimmed.isEmpty() || trimmed.length() > MarketImages.MAX_NAME_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        return trimmed;
    }

    private static long requiredPrice(JsonNode node) {
        JsonNode price = node.get("price");
        if (price == null || price.isNull() || !price.isIntegralNumber() || !price.canConvertToLong()) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        long value = price.longValue();
        if (value < 1 || value > MarketImages.MAX_PRICE) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        return value;
    }

    private static String optionalText(JsonNode node, String field, int maxLength) {
        if (!node.has(field) || node.get(field).isNull()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (!value.isString()) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        String trimmed = value.asString().trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLength) {
            throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
        }
        return trimmed;
    }

    record ProductFields(String name, long price, String description, String purchaseMessage, boolean active) {
    }

    static final class ProductPatch {
        private String name;
        private long price;
        private String description;
        private String purchaseMessage;
        private boolean active;
        private boolean namePresent;
        private boolean pricePresent;
        private boolean descriptionPresent;
        private boolean messagePresent;
        private boolean activePresent;

        boolean namePresent() {
            return namePresent;
        }

        String name() {
            return name;
        }

        boolean pricePresent() {
            return pricePresent;
        }

        long price() {
            return price;
        }

        boolean descriptionPresent() {
            return descriptionPresent;
        }

        String description() {
            return description;
        }

        boolean messagePresent() {
            return messagePresent;
        }

        String purchaseMessage() {
            return purchaseMessage;
        }

        boolean activePresent() {
            return activePresent;
        }

        boolean active() {
            return active;
        }
    }
}
