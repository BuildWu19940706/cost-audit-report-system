package com.pipeline.report.common;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pipeline.report.shared.jdbc.JsonCodec;

import java.util.Map;

/**
 * 过渡委托：废除内部自建的裸 {@link ObjectMapper}，全部静态门面委托至
 * {@link JsonCodec}（内部持久化 mapper 保留 Long 数字表示以兼容存量契约，HTTP 层由
 * {@code WebConfig -> JsonCodec.configure} 统一下发 Long->字符串 + BigDecimal 精确反序列化）。
 */
public final class JsonUtils {
    private JsonUtils() {}

    public static ObjectMapper mapper() {
        return JsonCodec.storageMapper();
    }

    public static String toJson(Object obj) {
        return JsonCodec.toJson(obj);
    }

    public static <T> T fromJson(String json, Class<T> clazz) {
        return JsonCodec.fromJson(json, clazz);
    }

    public static <T> T fromJson(String json, TypeReference<T> ref) {
        return JsonCodec.fromJson(json, ref);
    }

    public static Map<String, Object> parseMap(String json) {
        return JsonCodec.parseMap(json);
    }

    public static Map<String, Object> parseFilters(String json) {
        return JsonCodec.parseFilters(json);
    }

    public static Map<String, Object> parseMap(Object jsonObj) {
        return JsonCodec.parseMap(jsonObj);
    }

    public static Map<String, Object> parseMapExact(String json) {
        return JsonCodec.parseMapExact(json);
    }

    public static Map<String, Object> parseMapExact(Object jsonObj) {
        return JsonCodec.parseMapExact(jsonObj);
    }

    public static String sha256(Object obj) {
        return JsonCodec.sha256(obj);
    }
}
