package com.pipeline.report.module.template.infra;

import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

/**
 * 自定义报表类型仓储：唯一负责 {@code OOS_PC_RPT_CUSTOM_TYPE} 的 DML 写入（匹配 table_ownership.json）。
 */
// @feature template-designer @rule M03
@Slf4j
@Repository
@RequiredArgsConstructor
public class CustomTypeRepository {

    private record BuiltinType(String typeCode, String typeName, String tableType, String storageMode,
                               Long resourceGid, String description) {}

    private static final List<BuiltinType> BUILTIN_CUSTOM_TYPES = List.of(
            new BuiltinType("DIMENSION", "维度表（固定项目）", "DIMENSION", "DIM_JSON", null,
                    "固定项目与指标列配置表，支持单元格级覆盖与跨单位汇总"),
            new BuiltinType("DETAIL_JSON", "公共JSON明细表", "DETAIL", "DTL_JSON", null,
                    "动态行公共明细表，支持自定义字段、查询筛选与标准回导"),
            new BuiltinType("ENT_ACCOUNT", "实体明细 - 会计主体相关性", "DETAIL", "ENTITY", 8001L,
                    "绑定 OOS_PC_ACCOUNT_ENTITY_REL 实体物理表"),
            new BuiltinType("ENT_ASSET", "实体明细 - 特殊资产卡片", "DETAIL", "ENTITY", 8002L,
                    "绑定 OOS_PC_SPEC_ASSET_CARD 实体物理表"),
            new BuiltinType("ENT_VOUCHER", "实体明细 - 特殊凭证明细", "DETAIL", "ENTITY", 8003L,
                    "绑定 OOS_PC_AUDIT_SPEC_CERTS 实体物理表"),
            new BuiltinType("QUERY", "查询表（只读接口）", "QUERY", "QUERY_ONLY", null,
                    "仅做只读查询展示与导出，不登记为填报资料、不写入业务表")
    );

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;

    /** 幂等补录内置报表类型（CR-008），不覆盖已有类型或用户自定义类型。 */
    public void ensureBuiltinTypes() {
        Set<String> existingCodes = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT TYPE_CODE FROM OOS_PC_RPT_CUSTOM_TYPE", String.class));
        for (BuiltinType t : BUILTIN_CUSTOM_TYPES) {
            if (!existingCodes.add(t.typeCode())) continue;
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_CUSTOM_TYPE (TYPE_GID, TYPE_CODE, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, " +
                    "RESOURCE_GID, DESCRIPTION, IS_BUILTIN) VALUES (?, ?, ?, ?, ?, ?, ?, 1)",
                    idGenerator.nextId(), t.typeCode(), t.typeName(), t.tableType(), t.storageMode(),
                    t.resourceGid(), t.description());
        }
    }

    public List<Map<String, Object>> listAll() {
        return jdbcTemplate.query(
                "SELECT TYPE_GID, TYPE_CODE, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, RESOURCE_GID, DESCRIPTION, IS_BUILTIN " +
                "FROM OOS_PC_RPT_CUSTOM_TYPE ORDER BY IS_BUILTIN DESC, TYPE_GID ASC",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("typeGid", rs.getLong("TYPE_GID"));
                    m.put("typeCode", rs.getString("TYPE_CODE"));
                    m.put("typeName", rs.getString("TYPE_NAME"));
                    m.put("tableType", rs.getString("TABLE_TYPE"));
                    m.put("storageMode", rs.getString("STORAGE_MODE"));
                    m.put("resourceGid", rs.getObject("RESOURCE_GID") != null ? rs.getLong("RESOURCE_GID") : null);
                    m.put("description", rs.getString("DESCRIPTION"));
                    m.put("builtin", rs.getInt("IS_BUILTIN") == 1);
                    return m;
                });
    }

    public boolean existsByCode(String code) {
        Integer dup = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_CODE = ?", Integer.class, code);
        return dup != null && dup > 0;
    }

    public boolean isBuiltin(Long typeGid) {
        List<Integer> rows = jdbcTemplate.queryForList(
                "SELECT IS_BUILTIN FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_GID = ?", Integer.class, typeGid);
        return !rows.isEmpty() && rows.get(0) != null && rows.get(0) == 1;
    }

    public long insertCustom(String code, String name, String tableType, String storageMode,
                             Long resourceGid, String desc, Timestamp now, String user) {
        long gid = idGenerator.nextId();
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_CUSTOM_TYPE (TYPE_GID, TYPE_CODE, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, " +
                "RESOURCE_GID, DESCRIPTION, IS_BUILTIN, CRE_TIME, FOUNDER) VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?)",
                gid, code, name, tableType, storageMode, resourceGid, desc, now, user);
        return gid;
    }

    public void deleteByGid(Long typeGid) {
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_GID = ?", typeGid);
    }

    /**
     * 实体目录同步幂等 upsert 内置实体报表类型（CR-016），唯一收口 {@code OOS_PC_RPT_CUSTOM_TYPE} 写操作。
     */
    // @feature template-designer @rule AT89
    public boolean upsertBuiltinEntityType(String typeCode, String typeName, String description,
                                           long resourceGid, Timestamp now, String founder) {
        List<Map<String, Object>> current = jdbcTemplate.queryForList(
                "SELECT TYPE_GID, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, RESOURCE_GID, DESCRIPTION " +
                        "FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_CODE = ?", typeCode);
        if (!current.isEmpty()) {
            Map<String, Object> row = current.get(0);
            String curName = row.get("TYPE_NAME") == null ? "" : String.valueOf(row.get("TYPE_NAME")).trim();
            String curTableType = row.get("TABLE_TYPE") == null ? "" : String.valueOf(row.get("TABLE_TYPE")).trim();
            String curStorage = row.get("STORAGE_MODE") == null ? "" : String.valueOf(row.get("STORAGE_MODE")).trim();
            String curDesc = row.get("DESCRIPTION") == null ? "" : String.valueOf(row.get("DESCRIPTION")).trim();
            boolean same = typeName.equals(curName)
                    && "DETAIL".equals(curTableType)
                    && "ENTITY".equals(curStorage)
                    && row.get("RESOURCE_GID") != null
                    && ((Number) row.get("RESOURCE_GID")).longValue() == resourceGid
                    && Objects.equals(description, curDesc);
            if (same) return false;
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_CUSTOM_TYPE SET TYPE_NAME = ?, TABLE_TYPE = 'DETAIL', STORAGE_MODE = 'ENTITY', " +
                            "RESOURCE_GID = ?, DESCRIPTION = ?, IS_BUILTIN = 1 WHERE TYPE_CODE = ?",
                    typeName, resourceGid, description, typeCode);
            return true;
        }
        try {
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_CUSTOM_TYPE (TYPE_GID, TYPE_CODE, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, " +
                            "RESOURCE_GID, DESCRIPTION, IS_BUILTIN, CRE_TIME, FOUNDER) " +
                            "VALUES (?, ?, ?, 'DETAIL', 'ENTITY', ?, ?, 1, ?, ?)",
                    idGenerator.nextId(), typeCode, typeName, resourceGid, description, now, founder);
            return true;
        } catch (DataIntegrityViolationException e) {
            log.warn("[CR-016] 报表类型 [{}] 并发插入冲突，回退更新: {}", typeCode, e.getMessage());
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_CUSTOM_TYPE SET TYPE_NAME = ?, TABLE_TYPE = 'DETAIL', STORAGE_MODE = 'ENTITY', " +
                            "RESOURCE_GID = ?, DESCRIPTION = ?, IS_BUILTIN = 1 WHERE TYPE_CODE = ?",
                    typeName, resourceGid, description, typeCode);
            return true;
        }
    }
}
