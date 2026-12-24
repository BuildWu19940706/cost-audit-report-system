package com.pipeline.report.shared.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.error.ErrorCode;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全工程 JSON 编解码器：内部持久化与 HTTP 层职责分离、约定清晰。
 *
 * <p><b>内部持久化 mapper（{@link #storageMapper()}）</b>：开启
 * {@link DeserializationFeature#USE_BIG_DECIMAL_FOR_FLOATS}（浮点精确 {@code BigDecimal} 反序列化）
 * 与 {@link SerializationFeature#ORDER_MAP_ENTRIES_BY_KEYS}（键序稳定），但 <b>不</b> 改写
 * {@code Long} 表示，兼容存量 JSON 列中 GID 的数字形式与既有 {@code (Number) 强转} 契约。</p>
 *
 * <p><b>HTTP 层 mapper（{@link #configure(Jackson2ObjectMapperBuilder)}）</b>：在持久化约定基础上
 * 追加 {@code Long/long -> 字符串}，并开启 {@code USE_BIG_DECIMAL_FOR_FLOATS} 保证请求体高精度
 * 小数反序列化不退化为 {@code double}，19 位 GID 一律序列化为 JSON 字符串。</p>
 */
public final class JsonCodec {
    private static final ObjectMapper MAPPER = buildStorageMapper();

    private static final ObjectReader MAP_READER =
            MAPPER.readerFor(new TypeReference<Map<String, Object>>() {});

    private JsonCodec() {}

    private static ObjectMapper buildStorageMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        mapper.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        return mapper;
    }

    /** 内部持久化 mapper（JSON 列读写、审计日志、哈希规范化）：保留 Long 数字表示，兼容存量契约。 */
    public static ObjectMapper storageMapper() {
        return MAPPER;
    }

    /**
     * 将 HTTP 层序列化约定应用到 Spring 的 {@code ObjectMapper} 构造器：
     * 19 位 Long/NUMERIC(19) GID 一律序列化为 JSON 字符串、请求体高精度小数精确反序列化为
     * {@code BigDecimal}、键序稳定，防止前端 JS Number 精度丢失。
     */
    public static void configure(Jackson2ObjectMapperBuilder builder) {
        builder.serializerByType(Long.class, ToStringSerializer.instance)
                .serializerByType(Long.TYPE, ToStringSerializer.instance)
                .featuresToEnable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .featuresToEnable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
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
            Map<String, Object> filters = MAPPER
                    .readerFor(new TypeReference<Map<String, Object>>() {})
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(json);
            if (filters != null) return filters;
        } catch (JsonProcessingException ignored) {
            // 统一向调用方返回参数错误。
        }
        throw new BizException(ErrorCode.VALIDATION_ERROR, "filtersJson 必须是 JSON 对象");
    }

    public static Map<String, Object> parseMap(Object jsonObj) {
        if (jsonObj == null) return new LinkedHashMap<>();
        return parseMap(jsonObj.toString());
    }

    /** 精确解析 JSON 对象：浮点数字反序列化为 BigDecimal，避免大金额/高精度数退化为 Double 丢失精度。 */
    public static Map<String, Object> parseMapExact(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            Map<String, Object> map = MAP_READER.readValue(json);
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
