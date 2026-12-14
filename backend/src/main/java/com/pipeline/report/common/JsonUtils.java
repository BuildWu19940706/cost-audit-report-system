package com.pipeline.report.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

public final class JsonUtils {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private static final ObjectReader EXACT_MAP_READER = MAPPER
            .readerFor(new TypeReference<Map<String, Object>>() {})
            .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private JsonUtils() {}

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    public static String toJson(Object obj) {
        if (obj == null) return null;
        try {
            return MAPPER.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON serialize failed", e);
        }
    }

    public static <T> T fromJson(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readValue(json, clazz);
        } catch (Exception e) {
            throw new IllegalStateException("JSON parse failed: " + e.getMessage(), e);
        }
    }

    public static <T> T fromJson(String json, TypeReference<T> ref) {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readValue(json, ref);
        } catch (Exception e) {
            throw new IllegalStateException("JSON parse failed: " + e.getMessage(), e);
        }
    }

    public static Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        return fromJson(json, new TypeReference<>() {});
    }

    public static Map<String, Object> parseFilters(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            Map<String, Object> filters = MAPPER.readerFor(new TypeReference<Map<String, Object>>() {})
                    .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(json);
            if (filters != null) return filters;
        } catch (JsonProcessingException ignored) {
            // 统一向调用方返回参数错误。
        }
        throw new BizException("VALIDATION_ERROR", "filtersJson 必须是 JSON 对象");
    }

    public static Map<String, Object> parseMap(Object jsonObj) {
        if (jsonObj == null) return new LinkedHashMap<>();
        return parseMap(jsonObj.toString());
    }

    /** 精确解析 JSON 对象：浮点数字反序列化为 BigDecimal，避免大金额/高精度数退化为 Double 丢失精度。 */
    // @feature fetch @rule AT50
    public static Map<String, Object> parseMapExact(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            Map<String, Object> map = EXACT_MAP_READER.readValue(json);
            return map != null ? map : new LinkedHashMap<>();
        } catch (Exception e) {
            throw new IllegalStateException("JSON parse failed: " + e.getMessage(), e);
        }
    }

    public static Map<String, Object> parseMapExact(Object jsonObj) {
        if (jsonObj == null) return new LinkedHashMap<>();
        return parseMapExact(jsonObj.toString());
    }

    public static String sha256(Object obj) {
        String canonical = (obj instanceof String s) ? s : toJson(obj);
        if (canonical == null) canonical = "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
