package com.pipeline.report.module.template;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.module.calc.FormulaExpressionEngine;
import com.pipeline.report.module.job.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TemplateService {

    /** 默认初始化为横向预置表（预置列）的参考表标识，后续均可在草稿中通过 presetTable 开关动态调整 */
    private static final Set<String> DEFAULT_PRESET_TABLE_CODES = Set.of(
            "COST_0e182f78_S19", "COST_0e182f78_S25", "COST_0e182f78_S32",
            "S19", "S25", "S32", "T_4_3", "T_4_9", "T_4_16"
    );

    private static final Set<String> TABLE_4_3_CODES = Set.of("COST_0e182f78_S19", "S19", "T_4_3");
    private static final Set<String> TABLE_4_9_CODES = Set.of("COST_0e182f78_S25", "S25", "T_4_9");

    /** 系统预置查询模板编码（{@link #ensureDefaultQueryTemplate()} 缺省时自动补建），不参与删除。 */
    private static final String DEFAULT_QUERY_TMPL_CODE = "QRY_TRUST_REVENUE";

    /** CR-016：实体目录声明的物理表名格式（拒绝拼接任意表名）。 */
    private static final java.util.regex.Pattern ENTITY_TABLE_NAME = java.util.regex.Pattern.compile("^OOS_PC_[A-Z0-9_]+$");

    /**
     * 内置报表类型兜底定义，与 V5 迁移种子保持一致（CR-008）。
     * <p>历史库若未执行 V5 种子插入，新建模板时「报表类型」下拉将无数据可选，启动或查询时按编码幂等补录。
     */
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

    private record BuiltinType(String typeCode, String typeName, String tableType, String storageMode,
                               Long resourceGid, String description) {
    }

    private final JdbcTemplate jdbcTemplate;
    private final SnowflakeIdGenerator idGenerator;
    private final MenuAuthAdapter authAdapter;
    private final AuditLogService auditLogService;

    private final Map<Long, List<Map<String, Object>>> publishedBlocks = Collections.synchronizedMap(
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, List<Map<String, Object>>> eldest) {
                    return size() > 256;
                }
            });

    @Value("${report.t1-template-path:}")
    private String t1TemplatePath;

    public long countTemplates() {
        ensureDefaultQueryTemplate();
        return jdbcTemplate.queryForObject("SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE", Long.class);
    }

    public List<Map<String, Object>> listTemplates(String keyword, String scopeType, String tableType, Long ownerTaskGid) {
        ensureDefaultQueryTemplate();
        StringBuilder sql = new StringBuilder(
                "SELECT t.TMPL_GID, t.TMPL_CODE, t.TMPL_NAME, t.SCOPE_TYPE, t.OWNER_TASK_GID, " +
                "t.LATEST_VERSION_GID, t.COPIED_FROM_VERSION_GID, t.TEMPLATE_REV, t.LAST_UP_TIME, " +
                "(SELECT MAX(v.VERSION_NO) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'PUBLISHED') AS LATEST_VER_NO, " +
                "(SELECT MAX(v.PUBLISHED_AT) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'PUBLISHED') AS LATEST_PUB_AT, " +
                "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID, " +
                "(SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'PUBLISHED') AS PUBLISHED_COUNT " +
                "FROM OOS_PC_RPT_TEMPLATE t WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (LOWER(t.TMPL_CODE) LIKE ? OR LOWER(t.TMPL_NAME) LIKE ?)");
            String like = "%" + keyword.trim().toLowerCase() + "%";
            args.add(like);
            args.add(like);
        }
        if (scopeType != null && !scopeType.isBlank()) {
            sql.append(" AND t.SCOPE_TYPE = ?");
            args.add(scopeType);
        }
        if (ownerTaskGid != null) {
            sql.append(" AND (t.SCOPE_TYPE = 'COMMON' OR t.OWNER_TASK_GID = ?)");
            args.add(ownerTaskGid);
        }
        sql.append(" ORDER BY t.LAST_UP_TIME DESC, t.TMPL_GID DESC");

        List<Map<String, Object>> list = jdbcTemplate.query(sql.toString(), (rs, i) -> {
            long tmplGid = rs.getLong("TMPL_GID");
            Long latestVerGid = rs.getObject("LATEST_VERSION_GID") != null ? rs.getLong("LATEST_VERSION_GID") : null;
            Long draftVerGid = rs.getObject("DRAFT_VER_GID") != null ? rs.getLong("DRAFT_VER_GID") : null;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("tmplGid", tmplGid);
            m.put("tmplCode", rs.getString("TMPL_CODE"));
            m.put("tmplName", rs.getString("TMPL_NAME"));
            m.put("scopeType", rs.getString("SCOPE_TYPE"));
            m.put("ownerTaskGid", rs.getObject("OWNER_TASK_GID") != null ? rs.getLong("OWNER_TASK_GID") : null);
            m.put("latestVersionGid", latestVerGid);
            m.put("latestVersionNo", rs.getObject("LATEST_VER_NO") != null ? rs.getInt("LATEST_VER_NO") : null);
            m.put("latestPublishedAt", rs.getTimestamp("LATEST_PUB_AT") != null ? rs.getTimestamp("LATEST_PUB_AT").toInstant() : null);
            m.put("draftVersionGid", draftVerGid);
            m.put("publishedCount", rs.getInt("PUBLISHED_COUNT"));
            m.put("templateRev", rs.getInt("TEMPLATE_REV"));
            m.put("lastUpTime", rs.getTimestamp("LAST_UP_TIME") != null ? rs.getTimestamp("LAST_UP_TIME").toInstant() : null);
            return m;
        }, args.toArray());

        record BlockMeta(String type, String storageMode) {}
        Map<Long, List<BlockMeta>> blocksByVersion = new HashMap<>();
        BatchQuery.forEach(jdbcTemplate,
                "SELECT TMPL_VERSION_GID, TABLE_TYPE, STORAGE_MODE FROM OOS_PC_RPT_TMPL_BLOCK " +
                "WHERE TMPL_VERSION_GID IN (:ids) ORDER BY TMPL_VERSION_GID, SORT_NO",
                list.stream().map(this::activeVersion).toList(), Map.of(),
                rs -> blocksByVersion.computeIfAbsent(rs.getLong("TMPL_VERSION_GID"), k -> new ArrayList<>())
                        .add(new BlockMeta(rs.getString("TABLE_TYPE"), rs.getString("STORAGE_MODE"))));
        Map<Long, Integer> bindingsByTemplate = new HashMap<>();
        BatchQuery.forEach(jdbcTemplate,
                "SELECT v.TMPL_GID, COUNT(1) AS CNT FROM OOS_PC_RPT_TASK_BINDING b " +
                "JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                "WHERE v.TMPL_GID IN (:ids) GROUP BY v.TMPL_GID",
                list.stream().map(t -> t.get("tmplGid")).toList(), Map.of(),
                rs -> bindingsByTemplate.put(rs.getLong("TMPL_GID"), rs.getInt("CNT")));
        Map<Long, Integer> profileRefsByTemplate = new HashMap<>();
        BatchQuery.forEach(jdbcTemplate,
                "SELECT TMPL_GID, COUNT(1) AS CNT FROM OOS_PC_RPT_FETCH_PROFILE_ITEM " +
                "WHERE TMPL_GID IN (:ids) GROUP BY TMPL_GID",
                list.stream().map(t -> t.get("tmplGid")).toList(), Map.of(),
                rs -> profileRefsByTemplate.put(rs.getLong("TMPL_GID"), rs.getInt("CNT")));
        Map<Long, List<String>> externalRefsByTemplate = externalTemplateRefs();
        for (Map<String, Object> template : list) {
            List<BlockMeta> blocks = blocksByVersion.getOrDefault(activeVersion(template), List.of());
            boolean queryOnly = !blocks.isEmpty() && blocks.stream().allMatch(b -> "QUERY".equals(b.type()));
            String primaryType = blocks.isEmpty() ? "DIMENSION" : blocks.get(0).type();
            if (blocks.size() > 1) primaryType = queryOnly ? "QUERY" : "MULTI";
            template.put("blockCount", blocks.size());
            template.put("primaryTableType", primaryType);
            template.put("queryOnly", queryOnly);
            template.put("storageMode", blocks.isEmpty() ? "DIM_JSON" : blocks.get(0).storageMode());
            int boundTaskCount = bindingsByTemplate.getOrDefault(template.get("tmplGid"), 0);
            int fetchProfileRefCount = profileRefsByTemplate.getOrDefault(template.get("tmplGid"), 0);
            int externalRefCount = externalRefsByTemplate.getOrDefault(template.get("tmplGid"), List.of()).size();
            boolean systemPreset = DEFAULT_QUERY_TMPL_CODE.equals(template.get("tmplCode"));
            String deleteBlockedReason = systemPreset ? "系统预置查询模板，不能删除"
                    : boundTaskCount > 0 ? "已被 " + boundTaskCount + " 条任务资料绑定采用"
                    : fetchProfileRefCount > 0 ? "已被 " + fetchProfileRefCount + " 条取数方案路由引用"
                    : externalRefCount > 0 ? "已被 " + externalRefCount + " 条模板规则作为外部来源引用"
                    : null;
            template.put("boundTaskCount", boundTaskCount);
            template.put("fetchProfileRefCount", fetchProfileRefCount);
            template.put("externalRefCount", externalRefCount);
            // 未被任务采用、未被取数方案路由、未被其他模板规则作为外部来源引用时才允许删除（CR-008）
            template.put("deletable", deleteBlockedReason == null);
            template.put("deleteBlockedReason", deleteBlockedReason);
        }

        if (tableType != null && !tableType.isBlank()) {
            return list.stream().filter(x -> tableType.equals(x.get("primaryTableType"))).toList();
        }
        return list;
    }

    private Long activeVersion(Map<String, Object> template) {
        Long draft = (Long) template.get("draftVersionGid");
        return draft != null ? draft : (Long) template.get("latestVersionGid");
    }

    /**
     * 其他模板规则通过 {@code EXTERNAL_TEMPLATE} 来源引用的模板明细（CR-008）：被引用模板 GID → 引用方描述。
     * <p>模板删除前必须确认没有外部来源引用，否则删除会让引用方发布校验失败；描述用于在拒绝删除时提示具体引用方。
     */
    // @feature template-designer @rule M33
    private Map<Long, List<String>> externalTemplateRefs() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT t.TMPL_NAME, r.RULE_KEY, r.RULE_NAME, r.EXPRESSION_JSON FROM OOS_PC_RPT_RULE r " +
                "JOIN OOS_PC_RPT_TMPL_VERSION v ON v.TMPL_VERSION_GID = r.TMPL_VERSION_GID " +
                "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                "WHERE r.EXPRESSION_JSON IS NOT NULL");
        // 被引用模板 → (引用规则身份 → 引用方描述)，按规则身份去重，草稿/已发布副本不重复计数
        Map<Long, Map<String, String>> refs = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Object json = row.get("EXPRESSION_JSON");
            if (json == null || json.toString().isBlank()) continue;
            Map<String, Object> expr;
            try {
                expr = JsonUtils.parseMap(json.toString());
            } catch (RuntimeException ignored) {
                continue;
            }
            if (!(expr.get("sources") instanceof List<?> sources)) continue;
            Set<Long> seen = new HashSet<>();
            String ruleIdentity = describeRuleIdentity(row);
            String consumer = describeConsumer(row);
            for (Object sObj : sources) {
                if (!(sObj instanceof Map<?, ?> sm) || !"EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) continue;
                Object gidObj = sm.get("sourceTmplGid");
                if (gidObj == null || gidObj.toString().isBlank()) continue;
                long gid;
                try {
                    gid = Long.parseLong(gidObj.toString().trim());
                } catch (NumberFormatException ignored) {
                    continue;
                }
                // 同一规则重复引用同一模板只算一次
                if (seen.add(gid)) {
                    refs.computeIfAbsent(gid, k -> new LinkedHashMap<>()).putIfAbsent(ruleIdentity, consumer);
                }
            }
        }
        Map<Long, List<String>> consumersByTemplate = new HashMap<>();
        refs.forEach((gid, byRule) -> consumersByTemplate.put(gid, new ArrayList<>(byRule.values())));
        return consumersByTemplate;
    }

    /** 引用规则身份：模板 + 规则键；跨版本副本保持稳定，用于去重计数。 */
    private static String describeRuleIdentity(Map<String, Object> ruleRow) {
        String tmplName = ruleRow.get("TMPL_NAME") != null ? ruleRow.get("TMPL_NAME").toString().trim() : "";
        Object ruleKey = ruleRow.get("RULE_KEY");
        if (ruleKey != null && !ruleKey.toString().isBlank()) return tmplName + "|" + ruleKey.toString().trim();
        return describeConsumer(ruleRow);
    }

    /** 外部引用方描述：引用模板名 + 规则名。 */
    private static String describeConsumer(Map<String, Object> ruleRow) {
        String tmplName = ruleRow.get("TMPL_NAME") != null ? ruleRow.get("TMPL_NAME").toString().trim() : "";
        String ruleName = ruleRow.get("RULE_NAME") != null ? ruleRow.get("RULE_NAME").toString().trim() : "";
        if (!tmplName.isEmpty() && !ruleName.isEmpty()) return tmplName + " / " + ruleName;
        if (!tmplName.isEmpty()) return tmplName;
        return ruleName.isEmpty() ? "未命名规则" : ruleName;
    }

    public List<Map<String, Object>> listTemplates(String keyword, String scopeType, Long ownerTaskGid) {
        return listTemplates(keyword, scopeType, null, ownerTaskGid);
    }

    /**
     * 模型发布中心总览（P-01：待发布草稿清单 + 已发布模型台账与任务采用统计）。
     */
    public Map<String, Object> getPublishOverview() {
        requireTemplateViewMenu();
        ensureDefaultQueryTemplate();
        List<Map<String, Object>> drafts = jdbcTemplate.query(
                "SELECT v.TMPL_VERSION_GID, v.TMPL_GID, v.VERSION_NO, v.DRAFT_REV, v.LAST_UP_TIME, " +
                "t.TMPL_CODE, t.TMPL_NAME, t.SCOPE_TYPE, t.LATEST_VERSION_GID, " +
                "(SELECT lv.VERSION_NO FROM OOS_PC_RPT_TMPL_VERSION lv WHERE lv.TMPL_VERSION_GID = t.LATEST_VERSION_GID) AS LATEST_VER_NO, " +
                "(SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_BLOCK b WHERE b.TMPL_VERSION_GID = v.TMPL_VERSION_GID) AS BLOCK_COUNT, " +
                "(SELECT COUNT(1) FROM OOS_PC_RPT_DIM_ITEM i WHERE i.TMPL_VERSION_GID = v.TMPL_VERSION_GID) AS ITEM_COUNT " +
                "FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                "WHERE v.VERSION_STATE = 'DRAFT' ORDER BY v.LAST_UP_TIME DESC",
                (rs, i) -> {
                    long verGid = rs.getLong("TMPL_VERSION_GID");
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tmplVersionGid", verGid);
                    m.put("tmplGid", rs.getLong("TMPL_GID"));
                    m.put("tmplCode", rs.getString("TMPL_CODE"));
                    m.put("tmplName", rs.getString("TMPL_NAME"));
                    m.put("scopeType", rs.getString("SCOPE_TYPE"));
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("draftRev", rs.getInt("DRAFT_REV"));
                    m.put("latestVersionNo", rs.getObject("LATEST_VER_NO") != null ? rs.getInt("LATEST_VER_NO") : null);
                    m.put("blockCount", rs.getInt("BLOCK_COUNT"));
                    m.put("itemCount", rs.getInt("ITEM_COUNT"));
                    m.put("lastUpTime", rs.getTimestamp("LAST_UP_TIME") != null ? rs.getTimestamp("LAST_UP_TIME").toInstant() : null);
                    return m;
                }
        );

        List<Object> draftIds = drafts.stream().map(d -> d.get("tmplVersionGid")).toList();
        Map<Long, Integer> fieldCounts = new HashMap<>();
        for (String table : List.of("OOS_PC_RPT_DIM_FIELD", "OOS_PC_RPT_DTL_FIELD", "OOS_PC_RPT_BOUND_FIELD")) {
            BatchQuery.forEach(jdbcTemplate,
                    "SELECT TMPL_VERSION_GID, COUNT(1) AS CNT FROM " + table +
                    " WHERE TMPL_VERSION_GID IN (:ids) GROUP BY TMPL_VERSION_GID", draftIds, Map.of(),
                    rs -> fieldCounts.merge(rs.getLong("TMPL_VERSION_GID"), rs.getInt("CNT"), Integer::sum));
        }
        drafts.forEach(d -> d.put("fieldCount", fieldCounts.getOrDefault(d.get("tmplVersionGid"), 0)));

        List<Map<String, Object>> published = jdbcTemplate.query(
                "SELECT v.TMPL_VERSION_GID, v.TMPL_GID, v.VERSION_NO, v.PUBLISHED_AT, v.PUBLISHED_BY, " +
                "t.TMPL_CODE, t.TMPL_NAME, t.SCOPE_TYPE, t.LATEST_VERSION_GID, " +
                "(SELECT COUNT(1) FROM OOS_PC_RPT_TASK_BINDING b WHERE b.TMPL_VERSION_GID = v.TMPL_VERSION_GID) AS BOUND_COUNT " +
                "FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                "WHERE v.VERSION_STATE = 'PUBLISHED' ORDER BY v.PUBLISHED_AT DESC, v.TMPL_VERSION_GID DESC",
                (rs, i) -> {
                    long verGid = rs.getLong("TMPL_VERSION_GID");
                    Long latestGid = rs.getObject("LATEST_VERSION_GID") != null ? rs.getLong("LATEST_VERSION_GID") : null;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tmplVersionGid", verGid);
                    m.put("tmplGid", rs.getLong("TMPL_GID"));
                    m.put("tmplCode", rs.getString("TMPL_CODE"));
                    m.put("tmplName", rs.getString("TMPL_NAME"));
                    m.put("scopeType", rs.getString("SCOPE_TYPE"));
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("isLatest", latestGid != null && latestGid == verGid);
                    m.put("boundCount", rs.getInt("BOUND_COUNT"));
                    m.put("publishedAt", rs.getTimestamp("PUBLISHED_AT") != null ? rs.getTimestamp("PUBLISHED_AT").toInstant() : null);
                    m.put("publishedBy", rs.getString("PUBLISHED_BY"));
                    return m;
                }
        );
        return Map.of("drafts", drafts, "published", published);
    }

    /**
     * 幂等补录内置报表类型（CR-008）：历史库缺少 V5 种子时，新建模板弹窗的「报表类型」会无数据可选。
     * 仅在缺失时按 {@code TYPE_CODE} 补录，不覆盖已有内置类型或用户自定义类型。
     */
    // @feature template-designer @rule M03
    private void ensureBuiltinCustomTypes() {
        // 按编码判缺失：内置类型总数相同但缺某个编码时同样要补齐；已有名称与自定义类型一律不动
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

    /**
     * 自定义报表类型管理（T-02）。
     */
    public List<Map<String, Object>> listCustomTypes() {
        ensureBuiltinCustomTypes();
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
                }
        );
    }

    @Transactional
    public Map<String, Object> createCustomType(Map<String, Object> req) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        String code = reqString(req, "typeCode", "类型编码不能为空").toUpperCase();
        String name = reqString(req, "typeName", "类型名称不能为空");
        String tableType = reqString(req, "tableType", "基础分类不能为空");
        String storageMode = req.get("storageMode") != null && !req.get("storageMode").toString().isBlank()
                ? req.get("storageMode").toString()
                : ("DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON"));
        Long resourceGid = req.get("resourceGid") != null && !req.get("resourceGid").toString().isBlank()
                ? Long.parseLong(req.get("resourceGid").toString()) : null;
        String desc = req.get("description") != null ? req.get("description").toString() : "";

        Integer dup = jdbcTemplate.queryForObject("SELECT COUNT(1) FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_CODE = ?", Integer.class, code);
        if (dup != null && dup > 0) {
            throw new BizException("DUPLICATE_KEY", "报表类型编码已存在: " + code);
        }
        long gid = idGenerator.nextId();
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_CUSTOM_TYPE (TYPE_GID, TYPE_CODE, TYPE_NAME, TABLE_TYPE, STORAGE_MODE, RESOURCE_GID, DESCRIPTION, IS_BUILTIN, CRE_TIME, FOUNDER) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?)",
                gid, code, name, tableType, storageMode, resourceGid, desc, Timestamp.from(Instant.now()), UserContext.require().getUsername()
        );
        return Map.of("typeGid", gid, "typeCode", code, "typeName", name, "tableType", tableType, "storageMode", storageMode);
    }

    @Transactional
    public void deleteCustomType(Long typeGid) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        Integer builtin = jdbcTemplate.queryForObject("SELECT IS_BUILTIN FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_GID = ?", Integer.class, typeGid);
        if (builtin != null && builtin == 1) {
            throw new BizException("FORBIDDEN", "系统内置报表类型不能删除");
        }
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_CUSTOM_TYPE WHERE TYPE_GID = ?", typeGid);
    }

    /**
     * 判断模板版本是否为纯查询类模板（全部数据块均为 QUERY）。
     */
    public boolean isQueryOnlyVersion(Long tmplVersionGid) {
        if (tmplVersionGid == null) return false;
        List<String> types = jdbcTemplate.queryForList(
                "SELECT TABLE_TYPE FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ?",
                String.class, tmplVersionGid);
        return !types.isEmpty() && types.stream().allMatch("QUERY"::equals);
    }

    /** 为历史草稿版本补齐表 4-3、表 4-9 的预置配置；已发布版本一律不动（版本不可变），保留管理员已保存的替换规则。 */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void ensureTable49PresetStructure() {
        ensureDynamicHeaderPreset(true);
        ensureDynamicHeaderPreset(false);
    }

    @SuppressWarnings("unchecked")
    private void ensureDynamicHeaderPreset(boolean table49) {
        String templateFilter = table49
                ? "t.TMPL_CODE IN ('COST_0e182f78_S25', 'S25', 'T_4_9') OR t.TMPL_NAME LIKE '%4-9%社会保险%'"
                : "t.TMPL_CODE IN ('COST_0e182f78_S19', 'S19', 'T_4_3') OR t.TMPL_NAME LIKE '%4-3%'";
        record PresetBlock(long gid, long versionGid, String key, String storageMode,
                           String blockConfig, String aggConfig) {}
        List<PresetBlock> blocks = jdbcTemplate.query(
                "SELECT b.TMPL_BLOCK_GID, b.TMPL_VERSION_GID, b.BLOCK_KEY, b.STORAGE_MODE, " +
                "b.BLOCK_CONFIG_JSON, b.AGG_CONFIG_JSON FROM OOS_PC_RPT_TMPL_BLOCK b " +
                "WHERE b.TABLE_TYPE = 'DIMENSION' AND EXISTS (SELECT 1 FROM OOS_PC_RPT_TMPL_VERSION v " +
                "JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                "WHERE v.TMPL_VERSION_GID = b.TMPL_VERSION_GID AND v.VERSION_STATE = 'DRAFT' AND (" + templateFilter + ")) " +
                "ORDER BY b.TMPL_BLOCK_GID FOR UPDATE",
                (rs, i) -> new PresetBlock(rs.getLong("TMPL_BLOCK_GID"), rs.getLong("TMPL_VERSION_GID"),
                        rs.getString("BLOCK_KEY"), rs.getString("STORAGE_MODE"),
                        rs.getString("BLOCK_CONFIG_JSON"), rs.getString("AGG_CONFIG_JSON")));
        Timestamp now = Timestamp.from(Instant.now());
        for (PresetBlock block : blocks) {
            // 复查版本状态：查询与写入之间若被并发发布，不得再改已发布版本（否则 DEFINITION_HASH 与快照不一致）
            List<String> states = jdbcTemplate.queryForList(
                    "SELECT VERSION_STATE FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?",
                    String.class, block.versionGid());
            if (states.isEmpty() || !"DRAFT".equals(states.get(0))) continue;
            String sourceCode = table49 ? "PLACE_NAME" : "ASSET_NAME";
            List<Map<String, Object>> sourceItems = jdbcTemplate.query(
                    "SELECT ITEM_KEY, ITEM_CODE FROM OOS_PC_RPT_DIM_ITEM " +
                    "WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? AND ITEM_CODE = ?",
                    (rs, i) -> Map.of("itemKey", rs.getString("ITEM_KEY"), "itemCode", rs.getString("ITEM_CODE")),
                    block.versionGid(), block.key(), sourceCode);
            if (sourceItems.isEmpty()) {
                if (!table49) continue;
                Map<String, Object> item = buildTable49PlaceNameItem(
                        loadBlockFields(block.versionGid(), block.key(), "DIMENSION", block.storageMode()));
                jdbcTemplate.update(
                        "UPDATE OOS_PC_RPT_DIM_ITEM SET SORT_NO = SORT_NO + 1 WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ?",
                        block.versionGid(), block.key());
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DIM_ITEM (DIM_ITEM_GID, TMPL_VERSION_GID, BLOCK_KEY, ITEM_KEY, ITEM_CODE, " +
                        "SORT_NO, ITEM_ATTR_JSON, CELL_CONFIG_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                        "VALUES (?, ?, ?, ?, ?, 1, ?, ?, ?, 'system', ?, 'system')",
                        idGenerator.nextId(), block.versionGid(), block.key(), item.get("itemKey"), item.get("itemCode"),
                        JsonUtils.toJson(item.get("attrs")), JsonUtils.toJson(item.get("cellConfig")), now, now);
                sourceItems = List.of(item);
            }
            Map<String, Object> blockConfig = new LinkedHashMap<>(JsonUtils.parseMap(block.blockConfig()));
            Map<String, Object> reportInfo = blockConfig.get("reportInfo") instanceof Map<?, ?> info
                    ? new LinkedHashMap<>((Map<String, Object>) info) : new LinkedHashMap<>();
            if (reportInfo.containsKey("dynamicHeaderExport")) continue;

            reportInfo.put("dynamicHeaderExport", table49
                    ? defaultTable49DynamicHeaderExport(sourceItems) : defaultTable43DynamicHeaderExport(sourceItems));
            reportInfo.put("presetTable", true);
            reportInfo.put("allowColumnExpansion", true);
            blockConfig.put("reportInfo", reportInfo);
            Map<String, Object> aggConfig = new LinkedHashMap<>(JsonUtils.parseMap(block.aggConfig()));
            aggConfig.put("enabled", false);
            aggConfig.put("forbidden", true);
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_TMPL_BLOCK SET BLOCK_CONFIG_JSON = ?, AGG_CONFIG_JSON = ?, LAST_UP_TIME = ?, " +
                    "LS_MODIFIER = 'system' WHERE TMPL_BLOCK_GID = ?",
                    JsonUtils.toJson(blockConfig), JsonUtils.toJson(aggConfig), now, block.gid());
        }
    }

    private Map<String, Object> defaultTable43DynamicHeaderExport(List<Map<String, Object>> items) {
        return defaultDynamicHeaderExport(items, "ASSET_NAME", "", "LEAF_HEADER", false);
    }

    private Map<String, Object> defaultTable49DynamicHeaderExport(List<Map<String, Object>> items) {
        return defaultDynamicHeaderExport(items, "PLACE_NAME", "IK_PLACE_NAME", "GROUP_HEADER", true);
    }

    private Map<String, Object> defaultDynamicHeaderExport(List<Map<String, Object>> items, String sourceCode,
                                                            String fallbackKey, String target, boolean stripPrefix) {
        String sourceKey = items.stream().filter(it -> sourceCode.equals(it.get("itemCode")))
                .map(it -> Objects.toString(it.get("itemKey"), "")).filter(key -> !key.isBlank())
                .findFirst().orElse(fallbackKey);
        return Map.of("enabled", true, "sourceItemKey", sourceKey, "sourceItemCode", sourceCode,
                "replaceTarget", target, "stripLeafGroupPrefix", stripPrefix, "hideSourceRow", true,
                "emptySlotPolicy", "HIDE_EMPTY_COLUMNS");
    }

    private boolean isFixedItemField(Map<String, Object> field) {
        String role = Objects.toString(field.get("role"), "");
        return Set.of("ITEM_CODE", "ITEM_NAME", "FIXED_ITEM").contains(role) || Boolean.TRUE.equals(field.get("fixedItem"));
    }

    private Map<String, Object> buildTable49PlaceNameItem(List<Map<String, Object>> fields) {
        Map<String, Object> cellConfig = new LinkedHashMap<>();
        // 按上层表头分组收集非固定数据列
        Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        List<Map<String, Object>> standalone = new ArrayList<>();
        for (Map<String, Object> f : fields) {
            if (isFixedItemField(f)) {
                continue;
            }
            String hp = normalizeHeaderPathString(f.get("headerPath"));
            if (!hp.isEmpty()) {
                groups.computeIfAbsent(hp, k -> new ArrayList<>()).add(f);
            } else {
                standalone.add(f);
            }
        }
        for (List<Map<String, Object>> cols : groups.values()) {
            for (int i = 0; i < cols.size(); i++) {
                String fk = String.valueOf(cols.get(i).get("fieldKey"));
                if (i == 0) {
                    cellConfig.put(fk, buildCellCfg("INPUT", "TEXT", false, ""));
                } else {
                    cellConfig.put(fk, buildCellCfg("FIXED_TEXT", "TEXT", true, "—"));
                }
            }
        }
        for (Map<String, Object> f : standalone) {
            if ("NUMBER".equals(String.valueOf(f.get("dataType")))) {
                cellConfig.put(String.valueOf(f.get("fieldKey")), buildCellCfg("FIXED_TEXT", "TEXT", true, "—"));
            }
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("itemKey", "IK_PLACE_NAME");
        item.put("itemCode", "PLACE_NAME");
        item.put("itemName", "主要社保缴纳地");
        item.put("attrs", Map.of("itemName", "主要社保缴纳地"));
        item.put("cellConfig", cellConfig);
        return item;
    }

    private String normalizeHeaderPathString(Object hp) {
        if (hp == null) return "";
        if (hp instanceof List<?> l) {
            return l.stream().map(x -> x == null ? "" : x.toString().trim()).filter(s -> !s.isEmpty()).reduce((a, b) -> a + "/" + b).orElse("");
        }
        return hp.toString().trim();
    }

    private Map<String, Object> buildCellCfg(String kind, String dataType, boolean readonly, String defaultValue) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("kind", kind);
        c.put("dataType", dataType);
        c.put("readonly", readonly);
        c.put("required", false);
        c.put("allowManualOverride", false);
        c.put("displayFormat", "PLAIN");
        c.put("displayScale", 2);
        c.put("unit", "");
        c.put("defaultValue", defaultValue);
        return c;
    }

    /**
     * 确保系统内置至少一张已发布的标准「查询表」模板，供报送设置登记及编制台账穿透查询开箱即用。
     */
    public Long ensureDefaultQueryTemplate() {
        List<Long> existed = jdbcTemplate.queryForList(
                "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'QRY_TRUST_REVENUE' AND LATEST_VERSION_GID IS NOT NULL",
                Long.class);
        if (!existed.isEmpty()) return existed.get(0);
        try {
            long tmplGid = idGenerator.nextId();
            long verGid = idGenerator.nextId();
            Timestamp now = Timestamp.from(Instant.now());
            Map<String, Object> manifest = Map.of("tmplCode", "QRY_TRUST_REVENUE", "tmplName", "中台受托运维收入查询表", "unitInfo", "单位：万元");
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_TEMPLATE (TMPL_GID, TMPL_CODE, TMPL_NAME, SCOPE_TYPE, OWNER_TASK_GID, LATEST_VERSION_GID, TEMPLATE_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, 'QRY_TRUST_REVENUE', '中台受托运维收入查询表', 'COMMON', NULL, NULL, 1, ?, 'system', ?, 'system')",
                    tmplGid, now, now);
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_TMPL_VERSION (TMPL_VERSION_GID, TMPL_GID, VERSION_NO, VERSION_STATE, DRAFT_REV, DEFINITION_HASH, MANIFEST_JSON, PUBLISHED_AT, PUBLISHED_BY, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, 1, 'PUBLISHED', 1, ?, ?, ?, 'system', ?, 'system', ?, 'system')",
                    verGid, tmplGid, JsonUtils.sha256(manifest), JsonUtils.toJson(manifest), now, now, now);
            Map<String, Object> blkCfg = new LinkedHashMap<>();
            blkCfg.put("matchFields", List.of());
            blkCfg.put("reportInfo", Map.of("title", "中台受托运维收入明细查询", "unitInfo", "单位：万元", "instructions", "只读查询中台受托运维合同收入明细，支持条件筛选与导出。"));
            blkCfg.put("queryConfig", Map.of(
                    "pagination", true, "multiple", true, "exportAll", true, "allowMultiOrgSelect", true,
                    "pageSizes", List.of(20, 50, 200, 500), "defaultPageSize", 20,
                    "fixedParams", List.of(Map.of("paramKey", "year", "label", "查询年度", "value", "2025"))
            ));
            blkCfg.put("queryInterface", Map.of(
                    "resourceCode", "IF_MID_TRUST_REVENUE",
                    "paramMappings", List.of(
                            Map.of("paramName", "compCode", "sourceType", "CTX_ORG", "fieldCode", ""),
                            Map.of("paramName", "year", "sourceType", "FIXED", "fieldCode", "2025")
                    ),
                    "resultMappings", List.of(
                            Map.of("sourceField", "contractNo", "targetField", "contractNo"),
                            Map.of("sourceField", "customerName", "targetField", "customerName"),
                            Map.of("sourceField", "serviceType", "targetField", "serviceType"),
                            Map.of("sourceField", "revenueAmt", "targetField", "revenueAmt"),
                            Map.of("sourceField", "taxRate", "targetField", "taxRate"),
                            Map.of("sourceField", "remark", "targetField", "remark")
                    )
            ));
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_TMPL_BLOCK (TMPL_BLOCK_GID, TMPL_VERSION_GID, BLOCK_KEY, BLOCK_NAME, TABLE_TYPE, STORAGE_MODE, BUSINESS_TYPE, RESOURCE_GID, SORT_NO, BLOCK_CONFIG_JSON, AGG_CONFIG_JSON, LAYOUT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, 'BLK_QRY', '受托运维收入查询', 'QUERY', 'QUERY_ONLY', 'QUERY', 8202, 1, ?, '{}', '{}', ?, 'system', ?, 'system')",
                    idGenerator.nextId(), verGid, JsonUtils.toJson(blkCfg), now, now);
            List<Map<String, Object>> qFields = List.of(
                    Map.of("fieldKey", "FK_Q1", "fieldCode", "contractNo", "fieldName", "合同编号", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", true, "queryMode", "LIKE"),
                    Map.of("fieldKey", "FK_Q2", "fieldCode", "customerName", "fieldName", "客户名称", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", true, "queryMode", "LIKE"),
                    Map.of("fieldKey", "FK_Q3", "fieldCode", "serviceType", "fieldName", "运维服务类型", "dataType", "ENUM", "enumCode", "SERVICE_TYPE", "visible", true, "exportable", true, "queryable", true, "queryMode", "EQ"),
                    Map.of("fieldKey", "FK_Q4", "fieldCode", "revenueAmt", "fieldName", "收入金额(万元)", "dataType", "NUMBER", "displayFormat", "THOUSANDS", "displayScale", 2, "visible", true, "exportable", true, "queryable", true, "queryMode", "RANGE"),
                    Map.of("fieldKey", "FK_Q5", "fieldCode", "taxRate", "fieldName", "适用税率", "dataType", "NUMBER", "displayFormat", "PERCENT", "displayScale", 2, "visible", true, "exportable", true, "queryable", false),
                    Map.of("fieldKey", "FK_Q6", "fieldCode", "remark", "fieldName", "备注说明", "dataType", "TEXT", "visible", true, "exportable", true, "queryable", false)
            );
            saveBlockFields(verGid, "BLK_QRY", "QUERY", "QUERY_ONLY", 8202L, qFields, "system", now);
            jdbcTemplate.update("UPDATE OOS_PC_RPT_TEMPLATE SET LATEST_VERSION_GID = ? WHERE TMPL_GID = ?", verGid, tmplGid);
            return verGid;
        } catch (Exception ignored) {
            // Concurrent seed race ignored
            List<Long> retry = jdbcTemplate.queryForList(
                    "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = 'QRY_TRUST_REVENUE' AND LATEST_VERSION_GID IS NOT NULL",
                    Long.class);
            return retry.isEmpty() ? null : retry.get(0);
        }
    }

    public List<Map<String, Object>> listVersions(Long tmplGid) {
        return jdbcTemplate.query(
                "SELECT TMPL_VERSION_GID, TMPL_GID, VERSION_NO, VERSION_STATE, DRAFT_REV, DEFINITION_HASH, " +
                "PUBLISHED_AT, PUBLISHED_BY, LAST_UP_TIME " +
                "FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ? ORDER BY VERSION_NO DESC",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tmplVersionGid", rs.getLong("TMPL_VERSION_GID"));
                    m.put("tmplGid", rs.getLong("TMPL_GID"));
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("versionState", rs.getString("VERSION_STATE"));
                    m.put("draftRev", rs.getInt("DRAFT_REV"));
                    m.put("definitionHash", rs.getString("DEFINITION_HASH"));
                    m.put("publishedAt", rs.getTimestamp("PUBLISHED_AT") != null ? rs.getTimestamp("PUBLISHED_AT").toInstant() : null);
                    m.put("publishedBy", rs.getString("PUBLISHED_BY"));
                    return m;
                },
                tmplGid
        );
    }

    /**
     * 空白新建或复制已发布模板（M01 / M02 / M04 / AT01 / AT21）。
     */
    @Transactional
    public Map<String, Object> createTemplate(Map<String, Object> req) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        String user = UserContext.require().getUsername();
        String tmplCode = reqString(req, "tmplCode", "模板编码不能为空");
        String tmplName = reqString(req, "tmplName", "模板名称不能为空");
        String scopeType = req.get("scopeType") != null ? req.get("scopeType").toString() : "COMMON";
        Long ownerTaskGid = req.get("ownerTaskGid") != null && !req.get("ownerTaskGid").toString().isBlank()
                ? Long.parseLong(req.get("ownerTaskGid").toString()) : null;
        if ("TASK".equals(scopeType) && ownerTaskGid == null) {
            throw new BizException("VALIDATION_ERROR", "任务专用模板必须明确所属监审任务");
        }
        if ("COMMON".equals(scopeType)) {
            ownerTaskGid = null;
        }
        checkTemplateCodeUnique(tmplCode, scopeType, ownerTaskGid, null);

        Long copiedFromVerGid = req.get("copyFromVersionGid") != null && !req.get("copyFromVersionGid").toString().isBlank()
                ? Long.parseLong(req.get("copyFromVersionGid").toString()) : null;
        if (copiedFromVerGid != null) {
            String state = jdbcTemplate.queryForObject(
                    "SELECT VERSION_STATE FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?",
                    String.class, copiedFromVerGid);
            if (!"PUBLISHED".equals(state)) {
                throw new BizException("VALIDATION_ERROR", "只能从已发布的模板版本复制");
            }
            // 复制前置校验：作用域与 checkDraft 同口径，外部模板引用必须可达，避免保存成功却在发布时报错
            validateCopySource(copiedFromVerGid, scopeType, ownerTaskGid);
        }

        long tmplGid = idGenerator.nextId();
        long verGid = idGenerator.nextId();
        Timestamp now = Timestamp.from(Instant.now());

        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_TEMPLATE (TMPL_GID, TMPL_CODE, TMPL_NAME, SCOPE_TYPE, OWNER_TASK_GID, " +
                "LATEST_VERSION_GID, COPIED_FROM_VERSION_GID, TEMPLATE_REV, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, ?, ?, NULL, ?, 1, ?, ?, ?, ?)",
                tmplGid, tmplCode, tmplName, scopeType, ownerTaskGid, copiedFromVerGid, now, user, now, user
        );

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("tmplCode", tmplCode);
        manifest.put("tmplName", tmplName);
        manifest.put("reportTitle", req.getOrDefault("reportTitle", tmplName));
        manifest.put("unitInfo", req.getOrDefault("unitInfo", "单位：万元"));
        manifest.put("instructions", req.getOrDefault("instructions", ""));

        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_TMPL_VERSION (TMPL_VERSION_GID, TMPL_GID, VERSION_NO, VERSION_STATE, DRAFT_REV, " +
                "DEFINITION_HASH, MANIFEST_JSON, LAYOUT_RESOURCE_GID, PUBLISH_REQUEST_ID, PUBLISH_REQUEST_HASH, " +
                "PUBLISHED_AT, PUBLISHED_BY, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, 1, 'DRAFT', 1, NULL, ?, NULL, NULL, NULL, NULL, NULL, ?, ?, ?, ?)",
                verGid, tmplGid, JsonUtils.toJson(manifest), now, user, now, user
        );

        if (copiedFromVerGid != null) {
            Map<String, Object> overrideManifest = new LinkedHashMap<>();
            overrideManifest.put("tmplCode", tmplCode);
            overrideManifest.put("tmplName", tmplName);
            overrideManifest.put("reportTitle",
                    req.get("reportTitle") != null && !req.get("reportTitle").toString().isBlank()
                            ? req.get("reportTitle") : tmplName);
            if (req.containsKey("unitInfo") && req.get("unitInfo") != null) {
                overrideManifest.put("unitInfo", req.get("unitInfo"));
            }
            if (req.containsKey("instructions") && req.get("instructions") != null) {
                overrideManifest.put("instructions", req.get("instructions"));
            }
            copyVersionContent(copiedFromVerGid, verGid, user, overrideManifest);
        } else {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> blocks = (List<Map<String, Object>>) req.get("blocks");
            if (blocks == null || blocks.isEmpty()) {
                String tableType = req.get("tableType") != null ? req.get("tableType").toString() : "DIMENSION";
                String storageMode = req.get("storageMode") != null ? req.get("storageMode").toString()
                        : ("DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON"));
                Map<String, Object> defaultBlock = new LinkedHashMap<>();
                defaultBlock.put("blockKey", "BLK_MAIN");
                defaultBlock.put("blockName", tmplName);
                defaultBlock.put("tableType", tableType);
                defaultBlock.put("storageMode", storageMode);
                defaultBlock.put("businessType", req.getOrDefault("businessType", tableType));
                defaultBlock.put("resourceGid", req.get("resourceGid"));
                blocks = List.of(defaultBlock);
            }
            initBlocks(verGid, blocks, user);
        }

        auditLogService.record(ownerTaskGid, null, null, "TEMPLATE", String.valueOf(tmplGid), null, null,
                null, Map.of("tmplCode", tmplCode, "tmplName", tmplName, "versionGid", verGid), "创建模板草稿");
        return getVersionDetail(verGid);
    }

    /**
     * 删除未被引用的模板（CR-008 / M33）。
     * <p>「被引用」判定口径：已被任务资料绑定采用、被取数方案路由指定、被其他模板规则作为
     * {@code EXTERNAL_TEMPLATE} 外部来源引用；任一命中即拒绝删除并返回 {@code TMPL_REFERENCED}。
     * 未被引用时连同全部版本、版本下数据块／字段／固定项目／规则／取数方案／绑定字段一并清理。
     */
    @Transactional
    // @feature template-designer @rule M33
    public Map<String, Object> deleteTemplate(Long tmplGid) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT TMPL_CODE, TMPL_NAME, SCOPE_TYPE, OWNER_TASK_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?",
                tmplGid);
        if (rows.isEmpty()) {
            throw new BizException("NOT_FOUND", "模板不存在: " + tmplGid);
        }
        Map<String, Object> tmpl = rows.get(0);
        String tmplCode = String.valueOf(tmpl.get("TMPL_CODE"));
        String tmplName = String.valueOf(tmpl.get("TMPL_NAME"));
        String scopeType = String.valueOf(tmpl.get("SCOPE_TYPE"));
        Long ownerTaskGid = tmpl.get("OWNER_TASK_GID") != null ? ((Number) tmpl.get("OWNER_TASK_GID")).longValue() : null;

        if (DEFAULT_QUERY_TMPL_CODE.equals(tmplCode)) {
            throw new BizException("TMPL_REFERENCED", "模板 [" + tmplName + "] 为系统预置查询模板，不能删除");
        }

        List<String> boundMaterials = boundMaterialNames(tmplGid);
        if (!boundMaterials.isEmpty()) {
            throw new BizException("TMPL_REFERENCED",
                    "模板 [" + tmplName + "] 已被任务资料 " + summarizeRefs(boundMaterials)
                            + " 绑定采用，不能删除；请先在报送设置中换版或解除采用");
        }

        List<String> profileRefs = fetchProfileReferrers(tmplGid);
        if (!profileRefs.isEmpty()) {
            throw new BizException("TMPL_REFERENCED",
                    "模板 [" + tmplName + "] 已被取数方案 " + summarizeRefs(profileRefs)
                            + " 引用，不能删除；请先解除取数方案绑定");
        }

        List<String> externalRefs = externalTemplateRefs().getOrDefault(tmplGid, List.of());
        if (!externalRefs.isEmpty()) {
            throw new BizException("TMPL_REFERENCED",
                    "模板 [" + tmplName + "] 已被其他模板 " + summarizeRefs(externalRefs)
                            + " 作为外部来源引用，不能删除；请先调整引用方规则");
        }

        List<Long> verGids = jdbcTemplate.queryForList(
                "SELECT TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ?", Long.class, tmplGid);
        for (Long verGid : verGids) {
            deleteVersionContent(verGid);
        }
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ?", tmplGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", tmplGid);
        if (!verGids.isEmpty()) {
            publishedBlocks.keySet().removeAll(verGids);
        }

        auditLogService.record(ownerTaskGid, null, null, "TEMPLATE_DELETE", String.valueOf(tmplGid), null, null,
                Map.of("tmplCode", tmplCode, "tmplName", tmplName, "scopeType", scopeType, "versionCount", verGids.size()),
                null, "删除未被引用的模板");
        return Map.of("deleted", true, "tmplGid", tmplGid, "tmplCode", tmplCode, "versionCount", verGids.size());
    }

    /** 已采用该模板的任务资料名称，用于拒绝删除时定位需要换版或解除采用的资料。 */
    private List<String> boundMaterialNames(Long tmplGid) {
        return jdbcTemplate.query(
                "SELECT b.SOURCE_INDEX_GID, idx.PRJ_NAME, idx.COST_MONITOR_ID FROM OOS_PC_RPT_TASK_BINDING b " +
                "JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                "LEFT JOIN OOS_PC_SOURCE_INDEX idx ON idx.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                "WHERE v.TMPL_GID = ? ORDER BY idx.COST_MONITOR_ID",
                (rs, i) -> {
                    String name = rs.getString("PRJ_NAME");
                    if (name != null && !name.isBlank()) return name.trim();
                    String code = rs.getString("COST_MONITOR_ID");
                    return code != null && !code.isBlank() ? "资料 " + code.trim() : "资料#" + rs.getLong("SOURCE_INDEX_GID");
                }, tmplGid);
    }

    /** 引用该模板的取数方案路由（方案名（块键）），用于拒绝删除时定位需要解绑的取数方案。 */
    private List<String> fetchProfileReferrers(Long tmplGid) {
        return jdbcTemplate.query(
                "SELECT i.PROFILE_GID, i.BLOCK_KEY, p.PROFILE_NAME FROM OOS_PC_RPT_FETCH_PROFILE_ITEM i " +
                "LEFT JOIN OOS_PC_RPT_FETCH_PROFILE p ON p.PROFILE_GID = i.PROFILE_GID " +
                "WHERE i.TMPL_GID = ? ORDER BY i.BLOCK_KEY",
                (rs, i) -> {
                    String name = rs.getString("PROFILE_NAME");
                    String label = name != null && !name.isBlank() ? name.trim() : "取数方案#" + rs.getLong("PROFILE_GID");
                    String blockKey = rs.getString("BLOCK_KEY");
                    return blockKey != null && !blockKey.isBlank() ? label + "（块 " + blockKey.trim() + "）" : label;
                }, tmplGid);
    }

    /** CR-012：供一次性重建做守卫检查——引用该模板的取数方案路由描述。 */
    public List<String> fetchProfileReferrersForRebuild(Long tmplGid) {
        return fetchProfileReferrers(tmplGid);
    }

    /** 项目范围归一：空白与 CURRENT 视为整列通配。 */
    private static String normalizeItemKey(Object raw) {
        String value = raw != null ? raw.toString().trim() : "";
        return value.isEmpty() || "CURRENT".equals(value) ? "*" : value;
    }

    /**
     * 同字段同时存在通配范围与指定项目的 CALC 规则时给 WARNING。
     * 不按 aggPhase 分组：汇总阶段会把整列 RECALCULATE 目标排除求和，阶段差异无法隔离两条规则。
     */
    // @feature template-designer @rule AT88
    private void checkCalcScopeOverlap(String blockKey, List<Map<String, Object>> fields,
                                       Map<String, List<Map<String, Object>>> calcRulesByField,
                                       List<ValidationIssue> issues) {
        for (Map.Entry<String, List<Map<String, Object>>> fieldEntry : calcRulesByField.entrySet()) {
            List<Map<String, Object>> fieldRules = fieldEntry.getValue();
            List<String> wildcardNames = new ArrayList<>();
            List<String> itemNames = new ArrayList<>();
            for (Map<String, Object> tracked : fieldRules) {
                String label = String.valueOf(tracked.get("ruleName"));
                if ("*".equals(tracked.get("itemKey"))) {
                    wildcardNames.add(label);
                } else {
                    itemNames.add(label);
                }
            }
            if (wildcardNames.isEmpty() || itemNames.isEmpty()) continue;
            Map<String, Object> latestRule = fieldRules.get(fieldRules.size() - 1);
            String fieldLabel = fields.stream()
                    .filter(fd -> fieldEntry.getKey().equals(String.valueOf(fd.get("fieldKey"))))
                    .map(fd -> String.valueOf(fd.getOrDefault("fieldName", fd.get("fieldCode"))))
                    .findFirst().orElse(fieldEntry.getKey());
            issues.add(ValidationIssue.builder().severity("WARNING").code("CALC_SCOPE_OVERLAP").blockKey(blockKey)
                    .fieldKey(fieldEntry.getKey())
                    .ruleKey(latestRule.get("ruleKey") != null ? latestRule.get("ruleKey").toString() : null)
                    .ruleName(String.valueOf(latestRule.get("ruleName")))
                    .message("字段 [" + fieldLabel + "] 同时存在全列计算规则 [" + String.join("、", wildcardNames)
                            + "] 与指定项目计算规则 [" + String.join("、", itemNames)
                            + "]，按规则列表顺序后者覆盖前置，请确认覆盖方向").build());
        }
    }

    /**
     * 保存草稿前拦截同块规则编码重复，避免数据库唯一索引冲突被兜底成 INTERNAL_ERROR。
     * 规则编码为空时由落库逻辑自动生成，不参与判重。
     */
    // @feature template-designer @rule AT88
    private void ensureRuleKeysUniquePerBlock(List<Map<String, Object>> blocks) {
        for (Map<String, Object> b : blocks) {
            if (!(b.get("rules") instanceof List<?> rules)) continue;
            String blockKey = b.get("blockKey") != null ? b.get("blockKey").toString().trim() : "";
            String blockLabel = blockKey.isEmpty() ? "当前数据块" : blockKey;
            Set<String> seen = new HashSet<>();
            for (Object ro : rules) {
                if (!(ro instanceof Map<?, ?> rule) || rule.get("ruleKey") == null) continue;
                String ruleKey = rule.get("ruleKey").toString().trim();
                if (ruleKey.isEmpty()) continue;
                if (!seen.add(ruleKey)) {
                    throw new BizException("DUPLICATE_KEY", "同一数据块内规则编码重复: " + blockLabel + " / " + ruleKey);
                }
            }
        }
    }

    /**
     * 保存草稿前拦截"被取数方案引用的规则编码消失"（改名与删除都表现为旧编码消失）。
     * 未配置取数方案的模板不受影响；换版/发布另有目标版本预检兜底。
     */
    // @feature fetch @rule AT83
    private void ensureReferencedRuleKeysKept(Long verGid, Long tmplGid, List<Map<String, Object>> blocks) {
        List<Map<String, Object>> existing = jdbcTemplate.query(
                "SELECT BLOCK_KEY, PLAN_KEY FROM OOS_PC_RPT_FETCH_PLAN WHERE TMPL_VERSION_GID = ?",
                (rs, i) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("blockKey", rs.getString("BLOCK_KEY"));
                    row.put("planKey", rs.getString("PLAN_KEY"));
                    return row;
                }, verGid);

        Set<String> requested = new HashSet<>();
        for (int i = 0; i < blocks.size(); i++) {
            Map<String, Object> b = blocks.get(i);
            String blockKey = b.get("blockKey") != null && !b.get("blockKey").toString().isBlank()
                    ? b.get("blockKey").toString().trim() : ("BLK_" + (i + 1));
            if (b.get("fetchPlans") instanceof List<?> plans) {
                for (Object o : plans) {
                    if (o instanceof Map<?, ?> pm && pm.get("planKey") != null && !pm.get("planKey").toString().isBlank()) {
                        requested.add(blockKey + "#" + pm.get("planKey").toString().trim());
                    }
                }
            }
        }

        for (Map<String, Object> row : existing) {
            String blockKey = String.valueOf(row.get("blockKey"));
            String planKey = String.valueOf(row.get("planKey"));
            if (requested.contains(blockKey + "#" + planKey)) continue;
            List<String> referrers = jdbcTemplate.query(
                    "SELECT p.PROFILE_GID, p.PROFILE_NAME, i.BLOCK_KEY " +
                    "FROM OOS_PC_RPT_FETCH_PROFILE_ITEM i " +
                    "LEFT JOIN OOS_PC_RPT_FETCH_PROFILE p ON p.PROFILE_GID = i.PROFILE_GID " +
                    "WHERE i.TMPL_GID = ? AND i.BLOCK_KEY = ? AND i.PLAN_KEY = ? ORDER BY i.PROFILE_GID",
                    (rs, i) -> {
                        String name = rs.getString("PROFILE_NAME");
                        String label = name != null && !name.isBlank() ? name.trim() : "取数方案#" + rs.getLong("PROFILE_GID");
                        String bk = rs.getString("BLOCK_KEY");
                        return bk != null && !bk.isBlank() ? label + "（块 " + bk.trim() + "）" : label;
                    }, tmplGid, blockKey, planKey);
            if (!referrers.isEmpty()) {
                throw new BizException("FETCH_PLAN_REFERENCED",
                        "取数规则 [" + planKey + "]（块 " + blockKey + "）已被取数方案 " + summarizeRefs(referrers)
                                + " 引用，不能改名或删除；请先在取数方案中改选规则或移除该路由项");
            }
        }
    }

    /**
     * 发布预检（CR-009）：本模板被取数方案引用的每个 (块, 规则编码) 必须在新发布版本中存在，
     * 否则新版本一发布，新采用资料就会在取数时找不到规则；缺失即硬阻断发布。
     */
    // @feature fetch @rule AT83
    private void ensurePublishedVersionKeepsRoutedRules(Long verGid, Long tmplGid) {
        List<Map<String, Object>> refs = jdbcTemplate.query(
                "SELECT i.BLOCK_KEY, i.PLAN_KEY, p.PROFILE_GID, p.PROFILE_NAME " +
                "FROM OOS_PC_RPT_FETCH_PROFILE_ITEM i " +
                "LEFT JOIN OOS_PC_RPT_FETCH_PROFILE p ON p.PROFILE_GID = i.PROFILE_GID " +
                "WHERE i.TMPL_GID = ? ORDER BY i.BLOCK_KEY, i.PLAN_KEY",
                (rs, i) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("blockKey", rs.getString("BLOCK_KEY"));
                    row.put("planKey", rs.getString("PLAN_KEY"));
                    row.put("profileGid", rs.getLong("PROFILE_GID"));
                    row.put("profileName", rs.getString("PROFILE_NAME"));
                    return row;
                }, tmplGid);
        if (refs.isEmpty()) return;

        List<String> missing = new ArrayList<>();
        for (Map<String, Object> ref : refs) {
            String blockKey = String.valueOf(ref.get("blockKey"));
            String planKey = ref.get("planKey") != null ? String.valueOf(ref.get("planKey")) : "";
            // 历史零命中路由项没有规则编码：发布无法修复，交由取数方案页补选，不阻断发布
            if (planKey.isBlank()) continue;
            String label = (ref.get("profileName") != null && !String.valueOf(ref.get("profileName")).isBlank()
                    ? String.valueOf(ref.get("profileName")) : "取数方案#" + ref.get("profileGid"))
                    + "（块 " + blockKey + " · 规则 " + planKey + "）";
            Integer blockExists = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ?",
                    Integer.class, verGid, blockKey);
            if (blockExists == null || blockExists == 0) {
                missing.add(label + "：目标版本缺少该数据块");
                continue;
            }
            Integer planExists = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_FETCH_PLAN WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? AND PLAN_KEY = ?",
                    Integer.class, verGid, blockKey, planKey);
            if (planExists == null || planExists == 0) {
                missing.add(label + "：目标版本缺少该取数规则");
            }
        }
        if (!missing.isEmpty()) {
            throw new BizException("FETCH_PLAN_MISSING",
                    "模板发布被阻断：取数方案路由引用的规则在待发布版本中不存在 "
                            + summarizeRefs(missing) + "；请保留同名规则，或先在取数方案中调整路由后再发布");
        }
    }

    /** 引用方提示：最多列 3 项，其余以数量概括，避免异常消息过长。 */
    private static String summarizeRefs(List<String> refs) {
        List<String> head = refs.size() <= 3 ? refs : refs.subList(0, 3);
        return "[" + String.join("、", head) + (refs.size() > 3 ? " 等 " + refs.size() + " 项" : "") + "]";
    }

    /** 清理版本下的块、字段、固定项目、规则与取数方案定义（草稿重写与模板删除共用）。 */
    private void deleteVersionContent(Long tmplVersionGid) {
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_FETCH_PLAN WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_RULE WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_DIM_ITEM WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_DIM_FIELD WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_DTL_FIELD WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_BOUND_FIELD WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        jdbcTemplate.update("DELETE FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
    }

    /**
     * 复制草稿前置校验（CR-006 4.12）：来源模板作用域必须满足目标作用域规则，且来源版本引用的外部模板在当前环境可达。
     * <p>作用域规则与 {@code checkDraft} 的 {@code EXT_SCOPE_FORBIDDEN} 完全一致：
     * 公共模板只能从公共模板复制；任务专用模板可以从公共模板或同任务专用模板复制。
     */
    @SuppressWarnings("unchecked")
    // @feature template-designer
    private void validateCopySource(Long sourceVerGid, String targetScopeType, Long targetOwnerTaskGid) {
        List<Map<String, Object>> srcRows = jdbcTemplate.queryForList(
                "SELECT t.TMPL_GID, t.TMPL_NAME, t.SCOPE_TYPE, t.OWNER_TASK_GID " +
                "FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON t.TMPL_GID = v.TMPL_GID " +
                "WHERE v.TMPL_VERSION_GID = ?", sourceVerGid);
        if (srcRows.isEmpty()) {
            throw new BizException("NOT_FOUND", "来源模板版本不存在: " + sourceVerGid);
        }
        Map<String, Object> src = srcRows.get(0);
        String srcScope = String.valueOf(src.get("SCOPE_TYPE"));
        Long srcOwner = src.get("OWNER_TASK_GID") != null ? ((Number) src.get("OWNER_TASK_GID")).longValue() : null;
        String srcName = String.valueOf(src.get("TMPL_NAME"));
        if ("COMMON".equals(targetScopeType) && !"COMMON".equals(srcScope)) {
            throw new BizException("EXT_SCOPE_FORBIDDEN", "公共模板不能从任务专用模板 [" + srcName + "] 复制");
        }
        if ("TASK".equals(targetScopeType) && "TASK".equals(srcScope) && !Objects.equals(targetOwnerTaskGid, srcOwner)) {
            throw new BizException("EXT_SCOPE_FORBIDDEN", "任务专用模板不能跨任务复制其他任务的私有模板 [" + srcName + "]");
        }

        Map<String, Object> sourceDef = getVersionDetail(sourceVerGid);
        Set<Long> externalTmplGids = new LinkedHashSet<>();
        for (Map<String, Object> block : (List<Map<String, Object>>) sourceDef.getOrDefault("blocks", List.of())) {
            for (Map<String, Object> rule : (List<Map<String, Object>>) block.getOrDefault("rules", List.of())) {
                if (!(rule.get("expression") instanceof Map<?, ?> expr)) continue;
                if (!(expr.get("sources") instanceof List<?> sources)) continue;
                for (Object sObj : sources) {
                    if (!(sObj instanceof Map<?, ?> sm) || !"EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) continue;
                    if (sm.get("sourceTmplGid") == null) continue;
                    externalTmplGids.add(((Number) sm.get("sourceTmplGid")).longValue());
                }
            }
        }
        for (Long extGid : externalTmplGids) {
            List<Map<String, Object>> extRows = jdbcTemplate.queryForList(
                    "SELECT TMPL_NAME, LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?", extGid);
            if (extRows.isEmpty()) {
                throw new BizException("MISSING_EXT_TMPL", "来源模板引用的外部模板不存在: " + extGid);
            }
            if (extRows.get(0).get("LATEST_VERSION_GID") == null) {
                throw new BizException("MISSING_EXT_TMPL",
                        "来源模板引用的外部模板 [" + extRows.get(0).get("TMPL_NAME") + "] 尚未发布");
            }
        }
    }

    /**
     * 基于已发布版本创建新的调整草稿（M18 / AT24：历史版本只读不可直接改写）。
     */
    @Transactional
    public Map<String, Object> createDraftFromPublished(Long tmplGid, Long fromVersionGid) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        String user = UserContext.require().getUsername();
        Integer existingDraft = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ? AND VERSION_STATE = 'DRAFT'",
                Integer.class, tmplGid);
        if (existingDraft != null && existingDraft > 0) {
            Long draftGid = jdbcTemplate.queryForObject(
                    "SELECT TMPL_VERSION_GID FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ? AND VERSION_STATE = 'DRAFT' ORDER BY VERSION_NO DESC LIMIT 1",
                    Long.class, tmplGid);
            return getVersionDetail(draftGid);
        }
        Long sourceVerGid = fromVersionGid;
        if (sourceVerGid == null) {
            sourceVerGid = jdbcTemplate.queryForObject(
                    "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?",
                    Long.class, tmplGid);
        }
        if (sourceVerGid == null) {
            throw new BizException("NOT_FOUND", "模板暂无已发布版本可作为草稿起点");
        }
        // M18/AT24：作为草稿起点的版本必须属于本模板且为已发布版本，防止跨模板定义被灌入当前模板
        Map<String, Object> sourceVer = jdbcTemplate.queryForMap(
                "SELECT TMPL_GID, VERSION_STATE FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?", sourceVerGid);
        if (((Number) sourceVer.get("TMPL_GID")).longValue() != tmplGid
                || !"PUBLISHED".equals(String.valueOf(sourceVer.get("VERSION_STATE")))) {
            throw new BizException("VALIDATION_ERROR", "草稿起点必须是本模板的已发布版本: " + sourceVerGid);
        }
        Integer maxVerNo = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(VERSION_NO), 0) FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_GID = ?",
                Integer.class, tmplGid);
        String manifestJson = jdbcTemplate.queryForObject(
                "SELECT MANIFEST_JSON FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?",
                String.class, sourceVerGid);

        long newVerGid = idGenerator.nextId();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                "INSERT INTO OOS_PC_RPT_TMPL_VERSION (TMPL_VERSION_GID, TMPL_GID, VERSION_NO, VERSION_STATE, DRAFT_REV, " +
                "MANIFEST_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                "VALUES (?, ?, ?, 'DRAFT', 1, ?, ?, ?, ?, ?)",
                newVerGid, tmplGid, (maxVerNo == null ? 0 : maxVerNo) + 1, manifestJson, now, user, now, user
        );
        copyVersionContent(sourceVerGid, newVerGid, user, null);
        return getVersionDetail(newVerGid);
    }

    /**
     * 读取模板某版本完整定义（含块、字段、多层表头组装结果、固定项目、规则、取数方案）。
     */
    public Map<String, Object> getVersionDetail(Long tmplVersionGid) {
        List<Map<String, Object>> vers = jdbcTemplate.query(
                "SELECT v.TMPL_VERSION_GID, v.TMPL_GID, v.VERSION_NO, v.VERSION_STATE, v.DRAFT_REV, v.DEFINITION_HASH, " +
                "v.MANIFEST_JSON, v.PUBLISHED_AT, v.PUBLISHED_BY, " +
                "t.TMPL_CODE, t.TMPL_NAME, t.SCOPE_TYPE, t.OWNER_TASK_GID, t.LATEST_VERSION_GID " +
                "FROM OOS_PC_RPT_TMPL_VERSION v JOIN OOS_PC_RPT_TEMPLATE t ON v.TMPL_GID = t.TMPL_GID " +
                "WHERE v.TMPL_VERSION_GID = ?",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tmplVersionGid", rs.getLong("TMPL_VERSION_GID"));
                    m.put("tmplGid", rs.getLong("TMPL_GID"));
                    m.put("tmplCode", rs.getString("TMPL_CODE"));
                    m.put("tmplName", rs.getString("TMPL_NAME"));
                    m.put("scopeType", rs.getString("SCOPE_TYPE"));
                    m.put("ownerTaskGid", rs.getObject("OWNER_TASK_GID") != null ? rs.getLong("OWNER_TASK_GID") : null);
                    m.put("versionNo", rs.getInt("VERSION_NO"));
                    m.put("versionState", rs.getString("VERSION_STATE"));
                    m.put("readOnly", !"DRAFT".equals(rs.getString("VERSION_STATE")));
                    m.put("draftRev", rs.getInt("DRAFT_REV"));
                    m.put("definitionHash", rs.getString("DEFINITION_HASH"));
                    m.put("manifest", JsonUtils.parseMap(rs.getString("MANIFEST_JSON")));
                    m.put("publishedAt", rs.getTimestamp("PUBLISHED_AT") != null ? rs.getTimestamp("PUBLISHED_AT").toInstant() : null);
                    m.put("publishedBy", rs.getString("PUBLISHED_BY"));
                    return m;
                },
                tmplVersionGid
        );
        if (vers.isEmpty()) {
            throw new BizException("NOT_FOUND", "模板版本不存在: " + tmplVersionGid);
        }
        Map<String, Object> ver = vers.get(0);

        // 模板名称属于可编辑的主表，每次读取；缓存仅保存发布后不可变的版本定义。
        boolean published = "PUBLISHED".equals(ver.get("versionState"));
        List<Map<String, Object>> cached = published ? publishedBlocks.get(tmplVersionGid) : null;
        if (cached != null) {
            ver.put("blocks", copyDefinition(cached));
            return ver;
        }
        List<Map<String, Object>> blocks = jdbcTemplate.query(
                "SELECT TMPL_BLOCK_GID, BLOCK_KEY, BLOCK_NAME, TABLE_TYPE, STORAGE_MODE, BUSINESS_TYPE, " +
                "RESOURCE_GID, SORT_NO, BLOCK_CONFIG_JSON, AGG_CONFIG_JSON, LAYOUT_JSON " +
                "FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ? ORDER BY SORT_NO, TMPL_BLOCK_GID",
                (rs, i) -> {
                    String bKey = rs.getString("BLOCK_KEY");
                    String tableType = rs.getString("TABLE_TYPE");
                    String storageMode = rs.getString("STORAGE_MODE");
                    Map<String, Object> blkCfg = JsonUtils.parseMap(rs.getString("BLOCK_CONFIG_JSON"));
                    Map<String, Object> b = new LinkedHashMap<>();
                    b.put("tmplBlockGid", rs.getLong("TMPL_BLOCK_GID"));
                    b.put("blockKey", bKey);
                    b.put("blockName", rs.getString("BLOCK_NAME"));
                    b.put("tableType", tableType);
                    b.put("storageMode", storageMode);
                    b.put("businessType", rs.getString("BUSINESS_TYPE"));
                    b.put("resourceGid", rs.getObject("RESOURCE_GID") != null ? rs.getLong("RESOURCE_GID") : null);
                    b.put("sortNo", rs.getInt("SORT_NO"));
                    b.put("matchFields", blkCfg.getOrDefault("matchFields", List.of()));
                    Map<String, Object> reportInfoMap = blkCfg.get("reportInfo") instanceof Map<?, ?> rm
                            ? new LinkedHashMap<>((Map<String, Object>) rm) : new LinkedHashMap<>();
                    boolean isPresetTable = Boolean.TRUE.equals(reportInfoMap.get("presetTable"));
                    Map<String, Object> aggMap = new LinkedHashMap<>(JsonUtils.parseMap(rs.getString("AGG_CONFIG_JSON")));
                    aggMap.put("forbidden", isPresetTable);
                    if (isPresetTable) {
                        aggMap.put("enabled", false);
                    }
                    b.put("unitAggregation", aggMap);
                    b.put("reportInfo", reportInfoMap);
                    Map<String, Object> loadedQueryCfg = blkCfg.get("queryConfig") instanceof Map<?, ?> rawQc
                            ? new LinkedHashMap<>((Map<String, Object>) rawQc)
                            : new LinkedHashMap<>(defaultQueryConfig(tableType));
                    if ("DETAIL".equals(tableType)) {
                        normalizeDetailQueryConfig(loadedQueryCfg);
                    }
                    b.put("queryConfig", loadedQueryCfg);
                    b.put("queryInterface", blkCfg.getOrDefault("queryInterface", Map.of(
                            "resourceCode", "",
                            "paramMappings", List.of(),
                            "resultMappings", List.of()
                    )));
                    b.put("layout", JsonUtils.parseMap(rs.getString("LAYOUT_JSON")));

                    List<Map<String, Object>> fields = loadBlockFields(tmplVersionGid, bKey, tableType, storageMode);
                    b.put("fields", fields);
                    b.put("assembledHeader", HeaderAssembler.assemble(fields, false));
                    b.put("exportHeader", HeaderAssembler.assemble(fields, true));
                    if ("DIMENSION".equals(tableType)) {
                        b.put("items", loadDimItems(tmplVersionGid, bKey));
                    } else {
                        b.put("items", List.of());
                    }
                    b.put("rules", loadRules(tmplVersionGid, bKey));
                    b.put("fetchPlans", loadFetchPlans(tmplVersionGid, bKey));
                    return b;
                },
                tmplVersionGid
        );
        // 事务内可能刚刚发布；待提交后的读取再填充，避免回滚的定义进入共享缓存。
        if (published && !TransactionSynchronizationManager.isActualTransactionActive()) {
            publishedBlocks.put(tmplVersionGid, blocks);
            ver.put("blocks", copyDefinition(blocks));
            return ver;
        }
        ver.put("blocks", blocks);
        return ver;
    }

    /**
     * 保存模板草稿（M03～M32 / AT21 / AT23 / AT24 / AT34～AT36）。
     * 严禁直接修改已发布历史版本（AT24）。
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> saveDraft(Long tmplVersionGid, Map<String, Object> req) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        String user = UserContext.require().getUsername();
        Map<String, Object> verRow = jdbcTemplate.queryForMap(
                "SELECT TMPL_GID, VERSION_STATE, DRAFT_REV FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?",
                tmplVersionGid);
        if (!"DRAFT".equals(verRow.get("VERSION_STATE"))) {
            throw new BizException("FORBIDDEN", "已发布的历史模板版本只读，禁止直接保存或覆盖；请新建调整草稿发布新版");
        }
        Integer curDraftRev = ((Number) verRow.get("DRAFT_REV")).intValue();
        if (req.get("expectedDraftRev") != null) {
            int expected = Integer.parseInt(req.get("expectedDraftRev").toString());
            if (expected != curDraftRev) {
                throw new BizException("REV_CONFLICT", "模板草稿已被他人修改，请刷新后重试", null, true);
            }
        }

        Timestamp now = Timestamp.from(Instant.now());
        int verUpdated;
        if (req.get("manifest") != null) {
            verUpdated = jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_TMPL_VERSION SET MANIFEST_JSON = ?, DRAFT_REV = DRAFT_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                    "WHERE TMPL_VERSION_GID = ? AND VERSION_STATE = 'DRAFT' AND DRAFT_REV = ?",
                    JsonUtils.toJson(req.get("manifest")), now, user, tmplVersionGid, curDraftRev
            );
            if (verUpdated == 0) {
                throw new BizException("REV_CONFLICT", "模板草稿已被他人并发修改或已发布，请刷新后重试", null, true);
            }
            if (req.get("manifest") instanceof Map<?, ?> mm && mm.get("tmplName") != null && !mm.get("tmplName").toString().isBlank()) {
                jdbcTemplate.update(
                        "UPDATE OOS_PC_RPT_TEMPLATE SET TMPL_NAME = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE TMPL_GID = ?",
                        mm.get("tmplName").toString().trim(), now, user, ((Number) verRow.get("TMPL_GID")).longValue()
                );
            }
        } else {
            verUpdated = jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_TMPL_VERSION SET DRAFT_REV = DRAFT_REV + 1, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                    "WHERE TMPL_VERSION_GID = ? AND VERSION_STATE = 'DRAFT' AND DRAFT_REV = ?",
                    now, user, tmplVersionGid, curDraftRev
            );
            if (verUpdated == 0) {
                throw new BizException("REV_CONFLICT", "模板草稿已被他人并发修改或已发布，请刷新后重试", null, true);
            }
        }

        List<Map<String, Object>> blocks = (List<Map<String, Object>>) req.get("blocks");
        if (blocks != null) {
            if (blocks.isEmpty()) {
                throw new BizException("VALIDATION_ERROR", "模板至少需要保留一个数据块");
            }
            // Clear and rewrite draft child definitions atomically (keeping stable keys)
            ensureRuleKeysUniquePerBlock(blocks);
            ensureReferencedRuleKeysKept(tmplVersionGid, ((Number) verRow.get("TMPL_GID")).longValue(), blocks);
            writeVersionBlocks(tmplVersionGid, blocks, user, now);
        }
        auditLogService.record(null, null, null, "TEMPLATE_SAVE", String.valueOf(tmplVersionGid),
                null, null, null, Map.of("tmplVersionGid", tmplVersionGid, "blockCount", blocks != null ? blocks.size() : 0), "保存模板草稿");
        return getVersionDetail(tmplVersionGid);
    }

    @SuppressWarnings("unchecked")
    private void writeVersionBlocks(Long tmplVersionGid, List<Map<String, Object>> blocks, String user, Timestamp now) {
        deleteVersionContent(tmplVersionGid);

        int sortNo = 1;
        for (Map<String, Object> b : blocks) {
            String blockKey = b.get("blockKey") != null && !b.get("blockKey").toString().isBlank()
                    ? b.get("blockKey").toString().trim() : ("BLK_" + sortNo);
            String blockName = b.get("blockName") != null ? b.get("blockName").toString() : blockKey;
            String tableType = b.get("tableType") != null ? b.get("tableType").toString() : "DIMENSION";
            String storageMode = b.get("storageMode") != null ? b.get("storageMode").toString()
                    : ("DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON"));
            String businessType = b.get("businessType") != null ? b.get("businessType").toString() : tableType;
            Long resourceGid = b.get("resourceGid") != null && !b.get("resourceGid").toString().isBlank()
                    ? Long.parseLong(b.get("resourceGid").toString()) : null;

            // R41 / AT23: 固定匹配字段保留用户保存结果（删除后不自动补回）
            Object mfObj = b.get("matchFields");
            List<String> matchFields = mfObj instanceof List<?> l
                    ? l.stream().map(Object::toString).toList() : List.of();

            Map<String, Object> blkCfg = new LinkedHashMap<>();
            blkCfg.put("matchFields", matchFields);
            blkCfg.put("reportInfo", b.getOrDefault("reportInfo", Map.of()));
            if (b.get("queryConfig") instanceof Map<?, ?> qcMap) {
                Map<String, Object> qc = new LinkedHashMap<>();
                qcMap.forEach((k, v) -> qc.put(String.valueOf(k), v));
                if ("DETAIL".equals(tableType)) {
                    normalizeDetailQueryConfig(qc);
                }
                blkCfg.put("queryConfig", qc);
            } else if ("DETAIL".equals(tableType)) {
                Map<String, Object> qc = new LinkedHashMap<>(defaultQueryConfig(tableType));
                normalizeDetailQueryConfig(qc);
                blkCfg.put("queryConfig", qc);
            }
            if (b.get("queryInterface") != null) {
                blkCfg.put("queryInterface", b.get("queryInterface"));
            }

            Map<String, Object> aggCfg = b.get("unitAggregation") instanceof Map<?, ?> am
                    ? new LinkedHashMap<>((Map<String, Object>) am) : new LinkedHashMap<>(Map.of("enabled", false));
            boolean isPresetBlk = b.get("reportInfo") instanceof Map<?, ?> rm && Boolean.TRUE.equals(rm.get("presetTable"));
            aggCfg.put("forbidden", isPresetBlk);

            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_TMPL_BLOCK (TMPL_BLOCK_GID, TMPL_VERSION_GID, BLOCK_KEY, BLOCK_NAME, " +
                    "TABLE_TYPE, STORAGE_MODE, BUSINESS_TYPE, RESOURCE_GID, SORT_NO, BLOCK_CONFIG_JSON, " +
                    "AGG_CONFIG_JSON, LAYOUT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), tmplVersionGid, blockKey, blockName, tableType, storageMode, businessType,
                    resourceGid, sortNo++, JsonUtils.toJson(blkCfg),
                    JsonUtils.toJson(aggCfg),
                    JsonUtils.toJson(b.getOrDefault("layout", Map.of())),
                    now, user, now, user
            );

            List<Map<String, Object>> fields = (List<Map<String, Object>>) b.getOrDefault("fields", List.of());
            saveBlockFields(tmplVersionGid, blockKey, tableType, storageMode, resourceGid, businessType, fields, user, now);

            if ("DIMENSION".equals(tableType)) {
                List<Map<String, Object>> items = (List<Map<String, Object>>) b.getOrDefault("items", List.of());
                saveDimItems(tmplVersionGid, blockKey, items, user, now);
            }
            List<Map<String, Object>> rules = (List<Map<String, Object>>) b.getOrDefault("rules", List.of());
            saveRules(tmplVersionGid, blockKey, rules, user, now);

            List<Map<String, Object>> plans = (List<Map<String, Object>>) b.getOrDefault("fetchPlans", List.of());
            saveFetchPlans(tmplVersionGid, blockKey, plans, user, now);
        }
    }

    /**
     * 发布前全量定义检查（M19 / AT45 / 编码唯一 / 引用 / 循环依赖 / 实体约束）。
     */
    @SuppressWarnings("unchecked")
    public List<ValidationIssue> checkDraft(Long tmplVersionGid) {
        requireTemplateViewMenu();
        Map<String, Object> detail = getVersionDetail(tmplVersionGid);
        Long curTmplGid = ((Number) detail.get("tmplGid")).longValue();
        String curScopeType = String.valueOf(detail.getOrDefault("scopeType", "COMMON"));
        Long curOwnerTaskGid = detail.get("ownerTaskGid") != null ? ((Number) detail.get("ownerTaskGid")).longValue() : null;
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) detail.get("blocks");
        List<ValidationIssue> issues = new ArrayList<>();

        if (blocks == null || blocks.isEmpty()) {
            issues.add(ValidationIssue.builder().severity("BLOCKING").code("NO_BLOCKS").message("模板至少包含一个数据块").build());
            return issues;
        }

        boolean hasQueryBlock = blocks.stream().anyMatch(b -> "QUERY".equals(b.get("tableType")));
        boolean hasFillBlock = blocks.stream().anyMatch(b -> !"QUERY".equals(b.get("tableType")));
        if (hasQueryBlock && hasFillBlock) {
            issues.add(ValidationIssue.builder().severity("BLOCKING").code("MIXED_QUERY_BLOCK")
                    .message("查询表数据块不能与维度/明细填报数据块混装在同一模板中，请拆分建表").build());
        }

        Map<String, Map<String, Object>> blockByKey = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            blockByKey.put(String.valueOf(b.get("blockKey")), b);
        }
        Map<String, Set<String>> wholeTemplateDepGraph = new HashMap<>();
        Set<Long> referencedExternalTmpls = new LinkedHashSet<>();

        // 预加载可用枚举字典与查询接口资源编码供发布前强校验
        Set<String> validEnumCodes = new HashSet<>();
        Set<String> validResourceCodes = new HashSet<>();
        for (Map<String, Object> rr : jdbcTemplate.queryForList(
                "SELECT RESOURCE_CODE, RESOURCE_KIND, CONTRACT_JSON FROM OOS_PC_RPT_RESOURCE WHERE IS_ENABLED = 1")) {
            String rc = String.valueOf(rr.get("RESOURCE_CODE"));
            validResourceCodes.add(rc);
            if ("ENUM_DICT".equals(rr.get("RESOURCE_KIND"))) {
                validEnumCodes.add(rc);
                Map<String, Object> c = JsonUtils.parseMap(rr.get("CONTRACT_JSON"));
                if (c.get("aliases") instanceof List<?> als) {
                    for (Object a : als) {
                        if (a != null) validEnumCodes.add(a.toString());
                    }
                }
            }
        }

        Set<String> blockKeys = new HashSet<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            String tableType = String.valueOf(b.get("tableType"));
            String storageMode = String.valueOf(b.get("storageMode"));
            if (!blockKeys.add(bk)) {
                issues.add(ValidationIssue.builder().severity("BLOCKING").code("DUPLICATE_BLOCK").blockKey(bk)
                        .message("数据块编码重复: " + bk).build());
            }

            // 动态按“是否为预置表/预置列”及块类型控制跨单位汇总（AT74）
            Map<String, Object> agg = (Map<String, Object>) b.get("unitAggregation");
            Map<String, Object> rInfo = (Map<String, Object>) b.getOrDefault("reportInfo", Map.of());
            boolean isPreset = Boolean.TRUE.equals(rInfo.get("presetTable"));
            boolean aggEnabled = agg != null && Boolean.TRUE.equals(agg.get("enabled"));
            if (aggEnabled) {
                if (!"DIMENSION".equals(tableType)) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("DETAIL_AGG_FORBIDDEN").blockKey(bk)
                            .message("明细或查询数据块禁止开启跨单位物理归集汇总，请使用多单位穿透查看或规则跨单位聚合").build());
                } else if (isPreset || Boolean.TRUE.equals(agg.get("forbidden"))) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("AGG_FORBIDDEN").blockKey(bk)
                            .message("当前数据块已开启预置表/预置列模式，不能同时开启跨单位维度汇总开关").build());
                }
            }

            // 校验查询配置：固定查询参数（全部类型）与分页档位（明细/查询）
            Map<String, Object> qCfg = (Map<String, Object>) b.getOrDefault("queryConfig", Map.of());
            if (qCfg.get("fixedParams") instanceof List<?> fps) {
                Set<String> seenFp = new HashSet<>();
                for (Object fpObj : fps) {
                    if (!(fpObj instanceof Map<?, ?> fp)) continue;
                    String pKey = fp.get("paramKey") != null ? fp.get("paramKey").toString().trim() : "";
                    String pVal = fp.get("value") != null ? fp.get("value").toString().trim() : "";
                    if (pKey.isEmpty() || pVal.isEmpty()) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("INVALID_FIXED_PARAM").blockKey(bk)
                                .message("固定查询参数必须填写参数名称和固定值").build());
                    } else if (!seenFp.add(pKey)) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("DUP_FIXED_PARAM").blockKey(bk)
                                .message("固定查询参数名称重复: " + pKey).build());
                    }
                }
            }
            if (!"DIMENSION".equals(tableType) && Boolean.TRUE.equals(qCfg.get("pagination"))) {
                List<Integer> sizes = new ArrayList<>();
                boolean badSize = false;
                if (qCfg.get("pageSizes") instanceof List<?> psList) {
                    Set<Integer> uniq = new HashSet<>();
                    for (Object sObj : psList) {
                        try {
                            int n = Integer.parseInt(String.valueOf(sObj));
                            if (n < 1 || n > 10000 || !uniq.add(n)) {
                                badSize = true;
                            } else {
                                sizes.add(n);
                            }
                        } catch (Exception ex) {
                            badSize = true;
                        }
                    }
                }
                int defSize = qCfg.get("defaultPageSize") != null ? Integer.parseInt(String.valueOf(qCfg.get("defaultPageSize"))) : 0;
                if (badSize || sizes.isEmpty() || !sizes.contains(defSize)) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("INVALID_PAGE_SIZE").blockKey(bk)
                            .message("分页档位须为 1~10000 的唯一整数，且默认每页条数须包含在分页档位中").build());
                }
            }

            List<Map<String, Object>> fields = (List<Map<String, Object>>) b.get("fields");
            if ("QUERY".equals(tableType)) {
                Map<String, Object> qi = b.get("queryInterface") instanceof Map<?, ?> qm ? (Map<String, Object>) qm : Map.of();
                String qResCode = qi.get("resourceCode") != null ? qi.get("resourceCode").toString().trim() : "";
                if (qResCode.isEmpty()) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_QUERY_INTERFACE").blockKey(bk)
                            .message("查询表数据块发布前必须先在「查询接口配置」中绑定有效接口资源").build());
                } else if (!validResourceCodes.contains(qResCode)) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("INVALID_QUERY_INTERFACE").blockKey(bk)
                            .message("查询表绑定的接口资源编码不存在或未启用: " + qResCode).build());
                }
            }

            List<Map<String, Object>> items = (List<Map<String, Object>>) b.get("items");
            if (rInfo.get("dynamicHeaderExport") instanceof Map<?, ?> config && Boolean.TRUE.equals(config.get("enabled"))) {
                checkDynamicHeaderExport(bk, tableType, isPreset, config, fields, items, issues);
            }
            if (fields == null || fields.isEmpty()) {
                issues.add(ValidationIssue.builder().severity("BLOCKING").code("NO_FIELDS").blockKey(bk)
                        .message("数据块未配置任何字段").build());
                continue;
            }
            Set<String> fCodes = new HashSet<>();
            Set<String> fKeys = new HashSet<>();
            boolean hasItemCodeRole = false;
            for (Map<String, Object> f : fields) {
                String fk = String.valueOf(f.get("fieldKey"));
                String fc = String.valueOf(f.get("fieldCode"));
                if (!fKeys.add(fk)) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("DUP_FIELD_KEY").blockKey(bk).fieldKey(fk)
                            .message("字段内部身份重复: " + fk).build());
                }
                if (!fCodes.add(fc)) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("DUP_FIELD_CODE").blockKey(bk).fieldKey(fk)
                            .message("字段业务编码重复: " + fc).build());
                }
                if ("ITEM_CODE".equals(f.get("role")) || "itemCode".equals(fc) || "ITEM_CODE".equalsIgnoreCase(fc)) {
                    hasItemCodeRole = true;
                }
                if ("DTL_JSON".equals(storageMode) && Set.of("REL_UNIT_GID", "TASK_GID", "DATA_VERSION_GID", "RECORD_KEY").contains(fc.toUpperCase())) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("RESERVED_SYSTEM_CODE").blockKey(bk).fieldKey(fk)
                            .message("公共JSON明细业务字段不能占用系统保留编码: " + fc).build());
                }
                if ("ENUM".equals(f.get("dataType"))) {
                    String ec = f.get("enumCode") != null && !f.get("enumCode").toString().isBlank()
                            ? f.get("enumCode").toString().trim()
                            : (f.get("dictCode") != null ? f.get("dictCode").toString().trim() : "");
                    if (ec.isEmpty()) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_ENUM_CODE").blockKey(bk).fieldKey(fk)
                                .message("枚举字段 [" + f.get("fieldName") + "] 未绑定枚举字典编码").build());
                    } else if (!validEnumCodes.contains(ec)) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("INVALID_ENUM_CODE").blockKey(bk).fieldKey(fk)
                                .message("枚举字段 [" + f.get("fieldName") + "] 绑定的枚举字典不存在或未启用: " + ec).build());
                    }
                }
            }

            // CR-012：实体块发布前严格校验目录全列、物理列编码与类型/存储路径
            if ("ENTITY".equals(storageMode)) {
                checkEntityBlockFields(bk, b, fields, issues);
            }

            Set<String> resolvedAggFieldKeys = new HashSet<>();
            if (aggEnabled && "DIMENSION".equals(tableType) && !isPreset) {
                Map<String, String> codeToKey = new HashMap<>();
                Set<String> numberFieldKeys = new HashSet<>();
                for (Map<String, Object> f : fields) {
                    String fk = String.valueOf(f.get("fieldKey"));
                    String fc = String.valueOf(f.get("fieldCode"));
                    codeToKey.put(fc, fk);
                    if ("NUMBER".equals(f.get("dataType"))) {
                        numberFieldKeys.add(fk);
                    }
                }
                if (agg.get("fields") instanceof List<?> aggFList) {
                    for (Object af : aggFList) {
                        if (af == null) continue;
                        String raw = af.toString().trim();
                        if (raw.isEmpty()) continue;
                        String fk = numberFieldKeys.contains(raw) ? raw : codeToKey.get(raw);
                        if (fk != null && numberFieldKeys.contains(fk)) {
                            resolvedAggFieldKeys.add(fk);
                        }
                    }
                }
                if (resolvedAggFieldKeys.isEmpty()) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_AGG_FIELDS").blockKey(bk)
                            .message("已启用跨单位维度汇总，但尚未选择任何有效的参与汇总数值字段").build());
                }
            }

            if ("DIMENSION".equals(tableType) && items != null && !items.isEmpty()) {
                if (!hasItemCodeRole) {
                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_ITEM_CODE_FIELD").blockKey(bk)
                            .message("包含固定项目的维度块不能删除项目编码角色字段").build());
                }
                Set<String> iCodes = new HashSet<>();
                Set<String> iKeys = new HashSet<>();
                for (Map<String, Object> it : items) {
                    String ik = String.valueOf(it.get("itemKey"));
                    String ic = String.valueOf(it.get("itemCode"));
                    if (!iKeys.add(ik)) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("DUP_ITEM_KEY").blockKey(bk).itemKey(ik)
                                .message("项目稳定身份重复: " + ik).build());
                    }
                    if (!iCodes.add(ic)) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("DUP_ITEM_CODE").blockKey(bk).itemKey(ik)
                                .message("项目编码重复: " + ic).build());
                    }
                }
            }

            // 规则重复目标、本表跨块/跨外部表来源校验与依赖采集
            List<Map<String, Object>> rules = (List<Map<String, Object>>) b.get("rules");
            if (rules != null) {
                Set<String> calcTargets = new HashSet<>();
                Map<String, String> calcTargetRuleNames = new HashMap<>();
                Map<String, List<Map<String, Object>>> calcRulesByField = new LinkedHashMap<>();
                for (Map<String, Object> r : rules) {
                    String rName = String.valueOf(r.getOrDefault("ruleName", r.get("ruleKey")));
                    Map<String, Object> expr = (Map<String, Object>) r.get("expression");
                    if (expr != null && "EXPR_TEXT".equals(expr.get("type")) && expr.get("text") != null && !expr.get("text").toString().isBlank()) {
                        try {
                            Set<String> usedIdentifiers = FormulaExpressionEngine.collectIdentifiers(expr.get("text").toString());
                            // 未声明标识符阻断发布：运行时未知变量会按空值策略静默变 0，必须在此拦截
                            Set<String> declaredAliases = new HashSet<>();
                            if (expr.get("sources") instanceof List<?> declSrcs) {
                                for (Object ds : declSrcs) {
                                    if (ds instanceof Map<?, ?> dsm && dsm.get("alias") != null
                                            && !dsm.get("alias").toString().isBlank()) {
                                        declaredAliases.add(dsm.get("alias").toString().trim());
                                    }
                                }
                            }
                            Set<String> undeclared = new LinkedHashSet<>(usedIdentifiers);
                            // 运行时表达式环境默认注入当前行全部字段编码，故块内 fieldCode 视为已声明
                            for (Map<String, Object> fd : fields) {
                                if (fd.get("fieldCode") != null && !fd.get("fieldCode").toString().isBlank()) {
                                    declaredAliases.add(fd.get("fieldCode").toString().trim());
                                }
                            }
                            undeclared.removeAll(declaredAliases);
                            if (!undeclared.isEmpty()) {
                                issues.add(ValidationIssue.builder().severity("BLOCKING").code("UNDECLARED_IDENTIFIER").blockKey(bk)
                                        .message("规则 [" + rName + "] 公式包含未声明的变量: " + String.join(", ", undeclared)
                                                + "（已声明: " + (declaredAliases.isEmpty() ? "无" : String.join(", ", declaredAliases)) + "）").build());
                            }
                        } catch (BizException ex) {
                            issues.add(ValidationIssue.builder().severity("BLOCKING").code("INVALID_FORMULA_SYNTAX").blockKey(bk)
                                    .message("规则 [" + rName + "] 公式语法错误：" + ex.getMessage()).build());
                        }
                    }
                    // 校验 EXPR_TEXT 的来源变量（本表其他块 / 外部已发布模板）
                    if (expr != null && expr.get("sources") instanceof List<?> srcs) {
                        for (Object sObj : srcs) {
                            if (!(sObj instanceof Map<?, ?> sm)) continue;
                            String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                            if ("OTHER_BLOCK".equals(srcKind)) {
                                String srcBk = sm.get("sourceBlockKey") != null ? sm.get("sourceBlockKey").toString() : "";
                                if (srcBk.isBlank() || srcBk.equals(bk)) {
                                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("INVALID_OTHER_BLOCK").blockKey(bk)
                                            .message("规则 [" + rName + "] 的“本表其他数据块”来源必须选择非当前数据块").build());
                                } else {
                                    Map<String, Object> targetBlk = blockByKey.get(srcBk);
                                    if (targetBlk == null) {
                                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_SOURCE_BLOCK").blockKey(bk)
                                                .message("规则 [" + rName + "] 引用的本表数据块不存在: " + srcBk).build());
                                    } else if ("QUERY".equals(targetBlk.get("tableType"))) {
                                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("QUERY_BLOCK_SOURCE").blockKey(bk)
                                                .message("规则 [" + rName + "] 不能引用查询类数据块: " + srcBk).build());
                                    } else {
                                        String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                                        String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                                        List<Map<String, Object>> tFields = (List<Map<String, Object>>) targetBlk.getOrDefault("fields", List.of());
                                        boolean fieldFound = tFields.stream().anyMatch(f ->
                                                (!fk.isBlank() && fk.equals(String.valueOf(f.get("fieldKey")))) ||
                                                (!fc.isBlank() && fc.equals(String.valueOf(f.get("fieldCode")))));
                                        if (!fieldFound) {
                                            issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_SOURCE_FIELD").blockKey(bk)
                                                    .message("规则 [" + rName + "] 在数据块 [" + srcBk + "] 中引用的字段不存在: " + fc).build());
                                        }
                                    }
                                }
                            } else if ("EXTERNAL_TEMPLATE".equals(srcKind)) {
                                Object extIdObj = sm.get("sourceTmplGid");
                                if (extIdObj == null || extIdObj.toString().isBlank()) {
                                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_EXT_TMPL").blockKey(bk)
                                            .message("规则 [" + rName + "] 尚未选择外部来源模板").build());
                                    continue;
                                }
                                Long extTmplGid = Long.parseLong(extIdObj.toString());
                                if (extTmplGid.equals(curTmplGid)) {
                                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("EXT_SELF_REF").blockKey(bk)
                                            .message("规则 [" + rName + "] 的外部来源模板不能选择当前模板自身，请使用本表其他数据块或本块记录集").build());
                                    continue;
                                }
                                List<Map<String, Object>> extRows = jdbcTemplate.queryForList(
                                        "SELECT TMPL_GID, TMPL_NAME, SCOPE_TYPE, OWNER_TASK_GID, LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ?",
                                        extTmplGid);
                                if (extRows.isEmpty()) {
                                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_EXT_TMPL").blockKey(bk)
                                            .message("规则 [" + rName + "] 引用的外部模板不存在: " + extTmplGid).build());
                                    continue;
                                }
                                Map<String, Object> ext = extRows.get(0);
                                String extName = String.valueOf(ext.get("TMPL_NAME"));
                                if (ext.get("LATEST_VERSION_GID") == null) {
                                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("EXT_NOT_PUBLISHED").blockKey(bk)
                                            .message("规则 [" + rName + "] 引用的外部模板 [" + extName + "] 尚未发布").build());
                                    continue;
                                }
                                String extScope = String.valueOf(ext.get("SCOPE_TYPE"));
                                Long extOwner = ext.get("OWNER_TASK_GID") != null ? ((Number) ext.get("OWNER_TASK_GID")).longValue() : null;
                                // 作用域规则（选项A）：公共模板仅允许引用公共模板；任务专用模板允许引用公共模板及同任务专用模板
                                if ("COMMON".equals(curScopeType) && !"COMMON".equals(extScope)) {
                                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("EXT_SCOPE_FORBIDDEN").blockKey(bk)
                                            .message("公共模板不能引用任务专用外部模板 [" + extName + "]").build());
                                    continue;
                                }
                                if ("TASK".equals(curScopeType) && "TASK".equals(extScope) && !Objects.equals(curOwnerTaskGid, extOwner)) {
                                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("EXT_SCOPE_FORBIDDEN").blockKey(bk)
                                            .message("任务专用模板不能跨任务引用其他任务的私有模板 [" + extName + "]").build());
                                    continue;
                                }
                                Long extLatestVer = ((Number) ext.get("LATEST_VERSION_GID")).longValue();
                                Map<String, Object> extDef = getVersionDetail(extLatestVer);
                                List<Map<String, Object>> extBlocks = (List<Map<String, Object>>) extDef.getOrDefault("blocks", List.of());
                                String srcBk = sm.get("sourceBlockKey") != null ? sm.get("sourceBlockKey").toString() : "";
                                Map<String, Object> extBlk = extBlocks.stream()
                                        .filter(eb -> srcBk.equals(eb.get("blockKey"))).findFirst().orElse(null);
                                if (extBlk == null) {
                                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_EXT_BLOCK").blockKey(bk)
                                            .message("规则 [" + rName + "] 引用的外部模板 [" + extName + "] 中不存在数据块: " + srcBk).build());
                                } else if ("QUERY".equals(extBlk.get("tableType"))) {
                                    issues.add(ValidationIssue.builder().severity("BLOCKING").code("EXT_QUERY_FORBIDDEN").blockKey(bk)
                                            .message("规则 [" + rName + "] 不能引用外部查询类数据块").build());
                                } else {
                                    String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                                    String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                                    List<Map<String, Object>> extFields = (List<Map<String, Object>>) extBlk.getOrDefault("fields", List.of());
                                    boolean fieldFound = extFields.stream().anyMatch(f ->
                                            (!fk.isBlank() && fk.equals(String.valueOf(f.get("fieldKey")))) ||
                                            (!fc.isBlank() && fc.equals(String.valueOf(f.get("fieldCode")))));
                                    if (!fieldFound) {
                                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_EXT_FIELD").blockKey(bk)
                                                .message("规则 [" + rName + "] 在外部模板 [" + extName + "] 数据块 [" + srcBk + "] 中引用的字段不存在: " + fc).build());
                                    }
                                }
                                referencedExternalTmpls.add(extTmplGid);
                            }
                        }
                    }

                    if (!"CALC".equals(r.get("rulePurpose"))) continue;
                    Map<String, Object> target = (Map<String, Object>) r.get("target");
                    if (target == null) continue;
                    if (aggEnabled && "DIMENSION".equals(tableType) && "SOURCE_SUM".equals(r.get("aggPhase"))) {
                        String tfk = target.get("fieldKey") != null ? target.get("fieldKey").toString() : "";
                        if (!tfk.isEmpty() && !resolvedAggFieldKeys.contains(tfk)) {
                            issues.add(ValidationIssue.builder().severity("BLOCKING").code("SOURCE_SUM_NOT_IN_AGG_FIELDS")
                                    .blockKey(bk).fieldKey(tfk)
                                    .message("计算规则 [" + rName + "] 设置为「直接汇总来源值」，但其目标字段未勾选进「参与汇总字段」，跨单位汇总将漏算").build());
                        }
                    }
                    String tgtItemNorm = normalizeItemKey(target.get("itemKey"));
                    String tNode = bk + ":" + tgtItemNorm + ":" + target.get("fieldKey");
                    if (!calcTargets.add(tNode)) {
                        String firstLabel = calcTargetRuleNames.getOrDefault(tNode, "未知规则");
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("DUP_CALC_TARGET").blockKey(bk)
                                .itemKey(tgtItemNorm).fieldKey(String.valueOf(target.get("fieldKey")))
                                .ruleKey(r.get("ruleKey") != null ? r.get("ruleKey").toString() : null)
                                .ruleName(rName)
                                .message("存在重复计算目标: " + tNode + "（规则 [" + firstLabel + "] 与 [" + rName + "] 写同一单元格，按列表顺序后者覆盖前者）").build());
                    } else {
                        calcTargetRuleNames.put(tNode, rName);
                    }
                    // 汇总阶段按整列排除求和，故范围重叠不按 aggPhase 分组
                    String calcFieldKey = target.get("fieldKey") != null ? target.get("fieldKey").toString() : "";
                    if (!"QUERY".equals(tableType) && !calcFieldKey.isBlank()) {
                        Map<String, Object> tracked = new LinkedHashMap<>();
                        tracked.put("itemKey", tgtItemNorm);
                        tracked.put("ruleKey", r.get("ruleKey"));
                        tracked.put("ruleName", rName);
                        calcRulesByField.computeIfAbsent(calcFieldKey, k -> new ArrayList<>()).add(tracked);
                    }
                    Set<String> deps = extractRuleDeps(bk, expr, blockByKey);
                    if (deps.contains(tNode)) {
                        issues.add(ValidationIssue.builder().severity("BLOCKING").code("SELF_REF_RULE").blockKey(bk)
                                .message("计算规则存在自引用: " + rName).build());
                    }
                    wholeTemplateDepGraph.computeIfAbsent(tNode, k -> new HashSet<>()).addAll(deps);
                }
                // @feature template-designer @rule AT88：同字段通配规则与指定项目规则范围相交，只提醒不阻断
                checkCalcScopeOverlap(bk, fields, calcRulesByField, issues);
            }
        }

        // 整表跨块循环依赖检查
        if (hasCycle(wholeTemplateDepGraph)) {
            issues.add(ValidationIssue.builder().severity("BLOCKING").code("CYCLE_RULE")
                    .message("模板内（含跨数据块）计算规则存在循环依赖，禁止发布").build());
        }

        // 跨外部模板循环依赖检查（DFS 递归检查是否最终回到 curTmplGid）
        for (Long extTmplGid : referencedExternalTmpls) {
            if (hasExternalTemplateCycle(curTmplGid, extTmplGid, new HashSet<>())) {
                issues.add(ValidationIssue.builder().severity("BLOCKING").code("EXT_CYCLE_RULE")
                        .message("外部模板引用存在跨表循环依赖（模板间形成闭环），禁止发布").build());
                break;
            }
        }
        return issues;
    }

    private void checkDynamicHeaderExport(String blockKey, String tableType, boolean preset, Map<?, ?> config,
                                          List<Map<String, Object>> fields, List<Map<String, Object>> items,
                                          List<ValidationIssue> issues) {
        if (!"DIMENSION".equals(tableType) || !preset) {
            issues.add(ValidationIssue.builder().severity("BLOCKING").code("INVALID_DYNAMIC_HEADER_EXPORT").blockKey(blockKey)
                    .message("替换表头合并导出仅适用于已开启预置表的维度数据块").build());
        }
        String sourceKey = Objects.toString(config.get("sourceItemKey"), "").trim();
        String sourceCode = Objects.toString(config.get("sourceItemCode"), "").trim();
        if (items == null || items.stream().noneMatch(it ->
                (!sourceKey.isEmpty() && sourceKey.equals(it.get("itemKey"))) ||
                (!sourceCode.isEmpty() && sourceCode.equals(it.get("itemCode"))))) {
            issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_HEADER_SOURCE_ITEM").blockKey(blockKey)
                    .message("请从当前数据块的固定项目中选择表头名称标识行").build());
        }
        Object target = config.get("replaceTarget");
        if (!"LEAF_HEADER".equals(target) && !"GROUP_HEADER".equals(target)) {
            issues.add(ValidationIssue.builder().severity("BLOCKING").code("INVALID_HEADER_REPLACE_TARGET").blockKey(blockKey)
                    .message("请选择末级列头或上层分组头作为替换目标").build());
        } else if ("GROUP_HEADER".equals(target) && (fields == null || fields.stream()
                .noneMatch(f -> !isFixedItemField(f) && !HeaderAssembler.parseHeaderPath(f.get("headerPath")).isEmpty()))) {
            issues.add(ValidationIssue.builder().severity("BLOCKING").code("MISSING_HEADER_GROUP_PATH").blockKey(blockKey)
                    .message("替换上层分组头需要至少一列业务字段配置上层表头路径").build());
        }
    }

    @SuppressWarnings("unchecked")
    private boolean hasExternalTemplateCycle(Long originTmplGid, Long currentTmplGid, Set<Long> visited) {
        if (originTmplGid.equals(currentTmplGid)) return true;
        if (!visited.add(currentTmplGid)) return false;
        List<Long> latestVers = jdbcTemplate.queryForList(
                "SELECT LATEST_VERSION_GID FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_GID = ? AND LATEST_VERSION_GID IS NOT NULL",
                Long.class, currentTmplGid);
        if (latestVers.isEmpty()) return false;
        List<String> exprJsons = jdbcTemplate.queryForList(
                "SELECT EXPRESSION_JSON FROM OOS_PC_RPT_RULE WHERE TMPL_VERSION_GID = ?",
                String.class, latestVers.get(0));
        for (String ej : exprJsons) {
            Map<String, Object> expr = JsonUtils.parseMap(ej);
            if (expr.get("sources") instanceof List<?> srcs) {
                for (Object sObj : srcs) {
                    if (sObj instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind")) && sm.get("sourceTmplGid") != null) {
                        Long nextTmplGid = Long.parseLong(sm.get("sourceTmplGid").toString());
                        if (hasExternalTemplateCycle(originTmplGid, nextTmplGid, visited)) return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * 幂等发布完整模板版本（M18 / F02 / AT02 / AT24）。
     */
    @Transactional
    public Map<String, Object> publishDraft(Long tmplVersionGid, Integer expectedDraftRev, String requestId) {
        authAdapter.requireMenu("TEMPLATE_PUBLISH");
        String user = UserContext.require().getUsername();
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("PUB-" + UUID.randomUUID());

        Map<String, Object> ver = jdbcTemplate.queryForMap(
                "SELECT TMPL_GID, VERSION_STATE, DRAFT_REV, PUBLISH_REQUEST_ID, PUBLISH_REQUEST_HASH " +
                "FROM OOS_PC_RPT_TMPL_VERSION WHERE TMPL_VERSION_GID = ?", tmplVersionGid);
        Long tmplGid = ((Number) ver.get("TMPL_GID")).longValue();
        String reqHash = JsonUtils.sha256(Map.of("tmplVersionGid", tmplVersionGid, "expectedDraftRev", expectedDraftRev == null ? -1 : expectedDraftRev));

        // 幂等检查：按 TMPL_GID + PUBLISH_REQUEST_ID 查已发布记录
        List<Map<String, Object>> existed = jdbcTemplate.queryForList(
                "SELECT TMPL_VERSION_GID, PUBLISH_REQUEST_HASH FROM OOS_PC_RPT_TMPL_VERSION " +
                "WHERE TMPL_GID = ? AND PUBLISH_REQUEST_ID = ? AND VERSION_STATE = 'PUBLISHED'",
                tmplGid, reqId);
        if (!existed.isEmpty()) {
            String prevHash = String.valueOf(existed.get(0).get("PUBLISH_REQUEST_HASH"));
            if (!reqHash.equals(prevHash)) {
                throw new BizException("DUPLICATE_KEY", "相同的发布请求ID携带了不同参数，已拒绝");
            }
            return getVersionDetail(((Number) existed.get(0).get("TMPL_VERSION_GID")).longValue());
        }

        if (!"DRAFT".equals(ver.get("VERSION_STATE"))) {
            throw new BizException("FORBIDDEN", "当前版本不是草稿，无法重复发布");
        }
        int curRev = ((Number) ver.get("DRAFT_REV")).intValue();
        if (expectedDraftRev != null && expectedDraftRev != curRev) {
            throw new BizException("REV_CONFLICT", "草稿修订已过期，请刷新后重新检查并发布", null, true);
        }

        List<ValidationIssue> issues = checkDraft(tmplVersionGid);
        List<ValidationIssue> blocking = issues.stream().filter(i -> "BLOCKING".equals(i.getSeverity())).toList();
        if (!blocking.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "模板发布检查未通过，请解决阻断项后再发布", blocking);
        }
        ensurePublishedVersionKeepsRoutedRules(tmplVersionGid, tmplGid);

        Map<String, Object> snapshot = getVersionDetail(tmplVersionGid);
        String defHash = JsonUtils.sha256(snapshot);
        Timestamp now = Timestamp.from(Instant.now());

        int pubUpdated = jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TMPL_VERSION SET VERSION_STATE = 'PUBLISHED', DEFINITION_HASH = ?, " +
                "PUBLISH_REQUEST_ID = ?, PUBLISH_REQUEST_HASH = ?, PUBLISHED_AT = ?, PUBLISHED_BY = ?, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE TMPL_VERSION_GID = ? AND VERSION_STATE = 'DRAFT' AND DRAFT_REV = ?",
                defHash, reqId, reqHash, now, user, now, user, tmplVersionGid, curRev
        );
        if (pubUpdated == 0) {
            // 并发同 reqId 发布：另一事务已按同一请求 ID 发布成功，重查后按幂等返回；否则才是修订冲突
            List<Map<String, Object>> concurrent = jdbcTemplate.queryForList(
                    "SELECT TMPL_VERSION_GID, PUBLISH_REQUEST_HASH FROM OOS_PC_RPT_TMPL_VERSION " +
                    "WHERE TMPL_GID = ? AND PUBLISH_REQUEST_ID = ? AND VERSION_STATE = 'PUBLISHED'",
                    tmplGid, reqId);
            if (!concurrent.isEmpty()) {
                String prevHash = String.valueOf(concurrent.get(0).get("PUBLISH_REQUEST_HASH"));
                if (!reqHash.equals(prevHash)) {
                    throw new BizException("DUPLICATE_KEY", "相同的发布请求ID携带了不同参数，已拒绝");
                }
                return getVersionDetail(((Number) concurrent.get(0).get("TMPL_VERSION_GID")).longValue());
            }
            throw new BizException("REV_CONFLICT", "模板草稿已被并发修改或已发布，请刷新重试", null, true);
        }
        jdbcTemplate.update(
                "UPDATE OOS_PC_RPT_TEMPLATE SET LATEST_VERSION_GID = ?, TEMPLATE_REV = TEMPLATE_REV + 1, " +
                "LAST_UP_TIME = ?, LS_MODIFIER = ? WHERE TMPL_GID = ?",
                tmplVersionGid, now, user, tmplGid
        );

        auditLogService.record(null, null, null, "TEMPLATE_PUBLISH", String.valueOf(tmplVersionGid),
                null, null, null, Map.of("tmplGid", tmplGid, "definitionHash", defHash), "发布模板不可变版本");
        return getVersionDetail(tmplVersionGid);
    }

    /**
     * 导入交接包中的 36 张 T1 成本调查表模板配置（含 37 个数据块，支持重复安全导入）。
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> importT1Templates(boolean autoPublish) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        Path path = Path.of(t1TemplatePath);
        if (!Files.exists(path)) {
            throw new BizException("NOT_FOUND", "未找到 T1 模板配置文件，请检查服务端配置");
        }
        try {
            Map<String, Object> root = JsonUtils.fromJson(Files.readString(path), new TypeReference<>() {});
            List<Map<String, Object>> templates = (List<Map<String, Object>>) root.get("templates");
            int imported = 0;
            int skipped = 0;
            for (Map<String, Object> t : templates) {
                String code = String.valueOf(t.get("id"));
                String name = String.valueOf(t.get("name"));
                Integer exists = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'COMMON'",
                        Integer.class, code);
                if (exists != null && exists > 0) {
                    skipped++;
                    continue;
                }
                List<Map<String, Object>> vers = (List<Map<String, Object>>) t.get("versions");
                Map<String, Object> v0 = (vers != null && !vers.isEmpty()) ? vers.get(0) : Map.of();

                List<Map<String, Object>> blocksPayload = buildBlocksFromT1(code, name, t, v0);
                Map<String, Object> createReq = new LinkedHashMap<>();
                createReq.put("tmplCode", code);
                createReq.put("tmplName", name);
                createReq.put("scopeType", "COMMON");
                createReq.put("reportTitle", v0.getOrDefault("reportTitle", name));
                createReq.put("unitInfo", v0.getOrDefault("unitInfo", "单位：万元"));
                createReq.put("instructions", v0.getOrDefault("instructions", ""));
                createReq.put("blocks", blocksPayload);

                Map<String, Object> created = createTemplate(createReq);
                Long verGid = ((Number) created.get("tmplVersionGid")).longValue();
                Map<String, Object> saveReq = new LinkedHashMap<>();
                saveReq.put("expectedDraftRev", created.get("draftRev"));
                saveReq.put("manifest", created.get("manifest"));
                saveReq.put("blocks", blocksPayload);
                Map<String, Object> saved = saveDraft(verGid, saveReq);

                if (autoPublish) {
                    publishDraft(verGid, ((Number) saved.get("draftRev")).intValue(), "T1_IMPORT_" + code);
                }
                imported++;
            }
            return Map.of("imported", imported, "skipped", skipped, "total", templates.size());
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("IMPORT_FAILED", "解析或导入 T1 模板失败: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> buildBlocksFromT1(String tmplCode, String tmplName, Map<String, Object> t, Map<String, Object> v0) {
        Object rawBlocksObj = v0.get("blocks");
        List<Map<String, Object>> result = new ArrayList<>();
        if (rawBlocksObj instanceof List<?> rawBlocks && !rawBlocks.isEmpty()) {
            int idx = 1;
            for (Object item : rawBlocks) {
                if (!(item instanceof Map<?, ?> m)) continue;
                Map<String, Object> r = (Map<String, Object>) m;
                String bk = r.get("blockCode") != null ? r.get("blockCode").toString()
                        : (r.get("blockId") != null ? r.get("blockId").toString() : ("BLK_" + idx));
                String bn = r.get("name") != null ? r.get("name").toString() : (tmplName + "-块" + idx);
                result.add(convertSingleT1Block(tmplCode, bk, bn, r));
                idx++;
            }
        }
        if (result.isEmpty()) {
            result.add(convertSingleT1Block(tmplCode,
                    v0.get("blockCode") != null ? v0.get("blockCode").toString() : "BLK_MAIN",
                    tmplName, v0));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> convertSingleT1Block(String tmplCode, String blockKey, String blockName, Map<String, Object> src) {
        String rawTableType = src.get("tableType") != null ? src.get("tableType").toString() : "DIMENSION";
        String rawReportType = src.get("reportType") != null ? src.get("reportType").toString() : rawTableType;
        String tableType = "DETAIL".equalsIgnoreCase(rawTableType) ? "DETAIL"
                : ("QUERY".equalsIgnoreCase(rawTableType) ? "QUERY" : "DIMENSION");
        String storageMode;
        Long resourceGid = null;
        if ("DIMENSION".equals(tableType)) {
            storageMode = "DIM_JSON";
        } else if ("QUERY".equals(tableType)) {
            storageMode = "QUERY_ONLY";
        } else if ("ACCOUNT_ENTITY".equalsIgnoreCase(rawReportType)) {
            storageMode = "ENTITY";
            resourceGid = 8001L;
        } else if ("SPECIAL_ASSET".equalsIgnoreCase(rawReportType)) {
            storageMode = "ENTITY";
            resourceGid = 8002L;
        } else if ("SPECIAL_VOUCHER".equalsIgnoreCase(rawReportType)) {
            storageMode = "ENTITY";
            resourceGid = 8003L;
        } else {
            storageMode = "DTL_JSON";
        }

        List<Map<String, Object>> rawFields = (List<Map<String, Object>>) src.getOrDefault("fields", List.of());
        List<Map<String, Object>> fields = new ArrayList<>();
        Set<String> usedCodes = new HashSet<>();
        int fIdx = 1;
        if ("DIMENSION".equals(tableType)) {
            fields.add(Map.of(
                    "fieldKey", "FK_ITEM_CODE",
                    "fieldCode", "itemCode",
                    "fieldName", "项目编码",
                    "dataType", "TEXT",
                    "role", "ITEM_CODE",
                    "visible", true,
                    "editable", false,
                    "exportable", true
            ));
            fields.add(Map.of(
                    "fieldKey", "FK_ITEM_NAME",
                    "fieldCode", "itemName",
                    "fieldName", "项目名称",
                    "dataType", "TEXT",
                    "role", "ITEM_NAME",
                    "visible", true,
                    "editable", false,
                    "exportable", true
            ));
            usedCodes.add("itemCode");
            usedCodes.add("itemName");
        }

        Map<String, String> fieldCodeByKey = new LinkedHashMap<>();
        // CR-012：实体明细块不再沿用 T1 的 COL_* 列编码，统一按实体目录物理列生成
        if ("ENTITY".equals(storageMode)) {
            fields.addAll(buildEntityFieldsFromT1(resourceGid, rawReportType, rawFields));
        }
        List<Map<String, Object>> loopFields = "ENTITY".equals(storageMode) ? List.of() : rawFields;
        for (Map<String, Object> rf : loopFields) {
            String fCode = rf.get("code") != null ? rf.get("code").toString().trim() : ("col_" + fIdx);
            if (fCode.isEmpty() || Set.of("REL_UNIT_GID", "TASK_GID", "DATA_VERSION_GID", "RECORD_KEY").contains(fCode.toUpperCase())) {
                fCode = "biz_" + fCode + "_" + fIdx;
            }
            if (!usedCodes.add(fCode)) {
                fCode = fCode + "_" + fIdx;
                usedCodes.add(fCode);
            }
            String fKey = rf.get("fieldKey") != null && !rf.get("fieldKey").toString().isBlank()
                    ? rf.get("fieldKey").toString().trim()
                    : (rf.get("fieldId") != null && !rf.get("fieldId").toString().isBlank()
                    ? rf.get("fieldId").toString().trim() : ("FK_" + fIdx));
            String fName = rf.get("name") != null ? rf.get("name").toString() : fCode;
            String dType = rf.get("type") != null ? rf.get("type").toString().toUpperCase() : "TEXT";
            if (!Set.of("TEXT", "NUMBER", "BOOLEAN", "DATE", "ENUM").contains(dType)) {
                dType = "TEXT";
            }
            boolean editable;
            if (rf.containsKey("editable") && rf.get("editable") != null) {
                editable = Boolean.TRUE.equals(rf.get("editable"));
            } else if (rf.containsKey("readonly") && rf.get("readonly") != null) {
                editable = !Boolean.TRUE.equals(rf.get("readonly"));
            } else {
                editable = true;
            }
            boolean exportable = rf.containsKey("exportable") && rf.get("exportable") != null
                    ? Boolean.TRUE.equals(rf.get("exportable"))
                    : (!rf.containsKey("exported") || Boolean.TRUE.equals(rf.get("exported")));

            String displayFormat = "PLAIN";
            int displayScale = 2;
            if (rf.get("display") instanceof Map<?, ?> dispMap) {
                Object fmt = dispMap.get("format");
                if (fmt != null) {
                    String fs = fmt.toString().toUpperCase();
                    if ("PERCENT".equals(fs) || "THOUSANDS".equals(fs) || "PLAIN".equals(fs)) {
                        displayFormat = fs;
                    }
                }
                if (dispMap.get("scale") instanceof Number n) {
                    displayScale = n.intValue();
                }
            } else {
                if (rf.get("displayFormat") != null) {
                    displayFormat = rf.get("displayFormat").toString();
                }
                if (rf.get("displayScale") instanceof Number n) {
                    displayScale = n.intValue();
                } else if (rf.get("precision") instanceof Number n) {
                    displayScale = n.intValue();
                }
            }

            Object rawHeaderPath = rf.get("headerPath");
            if (rawHeaderPath == null) rawHeaderPath = rf.get("upperHeader");
            String headerPathStr = "";
            if (rawHeaderPath instanceof List<?> hpList) {
                headerPathStr = hpList.stream()
                        .filter(Objects::nonNull)
                        .map(Object::toString)
                        .filter(s -> !s.isBlank())
                        .map(s -> s.replace("/", "\\/"))
                        .reduce((a, b) -> a + "/" + b)
                        .orElse("");
            } else if (rawHeaderPath != null) {
                headerPathStr = rawHeaderPath.toString();
            }

            Map<String, Object> f = new LinkedHashMap<>();
            f.put("fieldKey", fKey);
            f.put("fieldCode", fCode);
            f.put("fieldName", fName);
            f.put("dataType", dType);
            if (Boolean.TRUE.equals(rf.get("fixedItem"))) {
                f.put("role", "FIXED_ITEM");
            }
            f.put("headerPath", headerPathStr);
            f.put("visible", rf.getOrDefault("visible", true));
            f.put("editable", editable);
            f.put("readonly", !editable);
            f.put("required", rf.getOrDefault("required", false));
            f.put("exportable", exportable);
            f.put("displayFormat", displayFormat);
            f.put("displayScale", displayScale);
            f.put("saveScale", rf.getOrDefault("saveScale", 6));
            f.put("storagePath", rf.getOrDefault("storagePath", rf.getOrDefault("physicalColumn", fCode)));
            fields.add(f);
            fieldCodeByKey.put(fKey, fCode);
            fIdx++;
        }

        List<Map<String, Object>> rawItems = (List<Map<String, Object>>) src.getOrDefault("items", List.of());
        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> usedICodes = new HashSet<>();
        int iIdx = 1;
        for (Map<String, Object> ri : rawItems) {
            String iCode = ri.get("code") != null && !ri.get("code").toString().isBlank()
                    ? ri.get("code").toString().trim() : String.format("%03d", iIdx);
            if (!usedICodes.add(iCode)) {
                iCode = iCode + "_" + iIdx;
                usedICodes.add(iCode);
            }
            String iKey = ri.get("id") != null && !ri.get("id").toString().isBlank()
                    ? ri.get("id").toString().trim()
                    : (ri.get("itemId") != null && !ri.get("itemId").toString().isBlank()
                    ? ri.get("itemId").toString().trim() : ("IK_" + iIdx));

            Map<String, Object> attrs = new LinkedHashMap<>();
            if (ri.get("attributes") instanceof Map<?, ?> attrMap) {
                attrMap.forEach((k, v) -> attrs.put(String.valueOf(k), v));
            }
            if (ri.get("attrs") instanceof Map<?, ?> attrMap2) {
                attrMap2.forEach((k, v) -> attrs.put(String.valueOf(k), v));
            }

            Map<String, Object> cellConfig = new LinkedHashMap<>();
            if (ri.get("cellConfig") instanceof Map<?, ?> ccMap) {
                ccMap.forEach((k, v) -> cellConfig.put(String.valueOf(k), v));
            }
            if (ri.get("cellOverrides") instanceof Map<?, ?> coMap) {
                coMap.forEach((k, v) -> {
                    if (v instanceof Map<?, ?> ov) {
                        Map<String, Object> normOv = new LinkedHashMap<>();
                        if (ov.get("kind") != null) normOv.put("kind", ov.get("kind"));
                        if (ov.get("type") != null) normOv.put("dataType", ov.get("type").toString().toUpperCase());
                        if (ov.get("dataType") != null) normOv.put("dataType", ov.get("dataType").toString().toUpperCase());
                        if (ov.containsKey("readonly")) normOv.put("readonly", Boolean.TRUE.equals(ov.get("readonly")));
                        if (ov.containsKey("required")) normOv.put("required", Boolean.TRUE.equals(ov.get("required")));
                        if (ov.containsKey("defaultValue")) normOv.put("defaultValue", ov.get("defaultValue"));
                        if (ov.get("precision") instanceof Number n) normOv.put("displayScale", n.intValue());
                        if (ov.get("displayScale") instanceof Number n) normOv.put("displayScale", n.intValue());
                        if (ov.get("displayFormat") != null) normOv.put("displayFormat", ov.get("displayFormat"));
                        if (ov.get("enumCode") != null) normOv.put("enumCode", ov.get("enumCode"));
                        if (ov.containsKey("allowManualOverride")) normOv.put("allowManualOverride", Boolean.TRUE.equals(ov.get("allowManualOverride")));
                        cellConfig.put(String.valueOf(k), normOv);
                    }
                });
            }
            if (ri.get("defaults") instanceof Map<?, ?> defMap) {
                defMap.forEach((k, v) -> {
                    String keyStr = String.valueOf(k);
                    Map<String, Object> existing = cellConfig.get(keyStr) instanceof Map<?, ?> em
                            ? new LinkedHashMap<>((Map<String, Object>) em) : new LinkedHashMap<>();
                    existing.putIfAbsent("defaultValue", v);
                    cellConfig.put(keyStr, existing);
                });
            }

            Map<String, Object> it = new LinkedHashMap<>();
            it.put("itemKey", iKey);
            it.put("itemCode", iCode);
            it.put("itemName", ri.getOrDefault("name", "项目" + iIdx));
            it.put("attrs", attrs);
            it.put("cellConfig", cellConfig);
            items.add(it);
            iIdx++;
        }

        if ("DIMENSION".equals(tableType) && TABLE_4_9_CODES.contains(tmplCode)
                && items.stream().noneMatch(it -> "PLACE_NAME".equals(it.get("itemCode")))) {
            items.add(0, buildTable49PlaceNameItem(fields));
        }

        List<Map<String, Object>> convertedRules = convertT1ExpressionRules(src, fieldCodeByKey);

        boolean isPreset = DEFAULT_PRESET_TABLE_CODES.contains(tmplCode);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("blockKey", blockKey);
        b.put("blockName", blockName);
        b.put("tableType", tableType);
        b.put("storageMode", storageMode);
        b.put("businessType", rawReportType);
        b.put("resourceGid", resourceGid);
        b.put("matchFields", "DIMENSION".equals(tableType) && !items.isEmpty() ? List.of("itemCode") : List.of());
        b.put("unitAggregation", Map.of("enabled", false, "forbidden", isPreset, "fields", List.of()));
        Map<String, Object> reportInfo = new LinkedHashMap<>();
        reportInfo.put("title", src.getOrDefault("reportTitle", blockName));
        reportInfo.put("unitInfo", src.getOrDefault("unitInfo", "单位：万元"));
        reportInfo.put("instructions", src.getOrDefault("instructions", ""));
        reportInfo.put("presetTable", isPreset);
        reportInfo.put("allowColumnExpansion", isPreset);
        if ("DIMENSION".equals(tableType)) {
            if (TABLE_4_3_CODES.contains(tmplCode)) {
                reportInfo.put("dynamicHeaderExport", defaultTable43DynamicHeaderExport(items));
            } else if (TABLE_4_9_CODES.contains(tmplCode)) {
                reportInfo.put("dynamicHeaderExport", defaultTable49DynamicHeaderExport(items));
            }
        }
        b.put("reportInfo", reportInfo);
        b.put("fields", fields);
        b.put("items", items);
        b.put("rules", convertedRules);
        b.put("fetchPlans", List.of());
        return b;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> convertT1ExpressionRules(Map<String, Object> src, Map<String, String> fieldCodeByKey) {
        Object rawRulesObj = src.get("expressionRules");
        if (!(rawRulesObj instanceof List<?> rawList) || rawList.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> converted = new ArrayList<>();
        int rIdx = 1;
        for (Object item : rawList) {
            if (!(item instanceof Map<?, ?> rm)) continue;
            Map<String, Object> r = (Map<String, Object>) rm;
            String rawPurpose = String.valueOf(r.getOrDefault("purpose", "CALCULATE")).toUpperCase();
            String purpose = "VALIDATE".equals(rawPurpose) ? "VALIDATE" : "CALC";
            String ruleKey = r.get("ruleKey") != null ? r.get("ruleKey").toString().trim() : ("RK_T1_" + rIdx);
            String ruleName = r.get("name") != null ? r.get("name").toString().trim() : ruleKey;

            Map<String, Object> rawTarget = r.get("target") instanceof Map<?, ?> tm ? (Map<String, Object>) tm : Map.of();
            String targetItemKey = rawTarget.get("itemRef") != null ? rawTarget.get("itemRef").toString() : "*";
            String targetFieldKey = rawTarget.get("fieldRef") != null ? rawTarget.get("fieldRef").toString() : "";
            String targetFieldCode = fieldCodeByKey.getOrDefault(targetFieldKey, targetFieldKey);
            if (targetFieldKey.isBlank()) continue;

            String exprText = r.get("expression") != null ? r.get("expression").toString().trim() : "";
            String skipAlias = null;
            if ("VALIDATE".equals(purpose) && exprText.contains("=")) {
                String[] parts = exprText.split("=", 2);
                skipAlias = parts[0].trim();
                exprText = parts[1].trim();
            }

            List<Map<String, Object>> sources = new ArrayList<>();
            if (r.get("inputs") instanceof List<?> rawInputs) {
                for (Object inObj : rawInputs) {
                    if (!(inObj instanceof Map<?, ?> im)) continue;
                    String alias = im.get("alias") != null ? im.get("alias").toString().trim() : "";
                    if (alias.isBlank() || (skipAlias != null && skipAlias.equals(alias))) continue;
                    String kind = im.get("kind") != null ? im.get("kind").toString().trim() : "CURRENT_RECORD";
                    String fRef = im.get("fieldRef") != null ? im.get("fieldRef").toString().trim() : "";
                    String fCode = fieldCodeByKey.getOrDefault(fRef, fRef);
                    Map<String, Object> sMap = new LinkedHashMap<>();
                    sMap.put("alias", alias);
                    sMap.put("sourceKind", kind);
                    sMap.put("fieldKey", fRef);
                    sMap.put("fieldCode", fCode);
                    sMap.put("aggMode", "SUM");
                    if (im.get("itemRefs") instanceof List<?> irefs) {
                        sMap.put("itemKeys", irefs.stream().map(Object::toString).toList());
                    } else {
                        sMap.put("itemKeys", List.of());
                    }
                    sMap.put("fieldFilters", List.of());
                    sources.add(sMap);
                }
            }

            Map<String, Object> targetMap = new LinkedHashMap<>();
            targetMap.put("itemKey", targetItemKey);
            targetMap.put("fieldKey", targetFieldKey);
            targetMap.put("fieldCode", targetFieldCode);

            Map<String, Object> exprMap = new LinkedHashMap<>();
            exprMap.put("type", "EXPR_TEXT");
            exprMap.put("text", exprText);
            exprMap.put("sources", sources);

            Map<String, Object> cfg = new LinkedHashMap<>();
            String level = r.get("level") != null ? r.get("level").toString().toUpperCase() : "BLOCKING";
            cfg.put("severity", "ERROR".equals(level) ? "BLOCKING" : level);
            if (r.get("message") != null) cfg.put("message", r.get("message").toString());
            if (r.get("scale") instanceof Number n) cfg.put("scale", n.intValue());
            cfg.put("tolerance", "0.01");

            Map<String, Object> ruleObj = new LinkedHashMap<>();
            ruleObj.put("ruleKey", ruleKey);
            ruleObj.put("ruleName", ruleName);
            ruleObj.put("rulePurpose", purpose);
            ruleObj.put("target", targetMap);
            ruleObj.put("expression", exprMap);
            ruleObj.put("sourceFilters", List.of());
            ruleObj.put("aggPhase", "RECALCULATE");
            ruleObj.put("config", cfg);
            converted.add(ruleObj);
            rIdx++;
        }
        return converted;
    }

    // @feature template-designer @rule AT70
    private Map<String, Object> defaultQueryConfig(String tableType) {
        return Map.of("allowMultiOrgSelect", false, "pagination", !"DIMENSION".equals(tableType),
                "multiple", false, "exportAll", true, "pageSizes", List.of(20, 50, 200, 500, 1000),
                "defaultPageSize", 50, "fixedParams", List.of());
    }

    // @feature template-designer @rule AT72
    public static String resolveExcelImportPolicy(Map<?, ?> queryConfig) {
        if (queryConfig != null) {
            Object raw = queryConfig.get("excelImportPolicy");
            if (raw != null) {
                String val = raw.toString().trim().toUpperCase(Locale.ROOT);
                if ("FULL".equals(val) || "UPDATE_ONLY".equals(val) || "DISABLED".equals(val)) {
                    return val;
                }
            }
            if (Boolean.FALSE.equals(queryConfig.get("allowExcelImport"))) {
                return "DISABLED";
            }
        }
        return "FULL";
    }

    private static void normalizeDetailQueryConfig(Map<String, Object> config) {
        config.put("allowManualAdd", !Boolean.FALSE.equals(config.get("allowManualAdd")));
        String policy = resolveExcelImportPolicy(config);
        config.put("excelImportPolicy", policy);
        config.put("allowExcelImport", !"DISABLED".equals(policy));
    }

    private void initBlocks(Long verGid, List<Map<String, Object>> blocks, String user) {
        Timestamp now = Timestamp.from(Instant.now());
        int sortNo = 1;
        for (Map<String, Object> b : blocks) {
            String blockKey = b.get("blockKey") != null ? b.get("blockKey").toString() : ("BLK_" + sortNo);
            String blockName = b.get("blockName") != null ? b.get("blockName").toString() : blockKey;
            String tableType = b.get("tableType") != null ? b.get("tableType").toString() : "DIMENSION";
            String storageMode = b.get("storageMode") != null ? b.get("storageMode").toString()
                    : ("DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON"));
            String businessType = b.get("businessType") != null ? b.get("businessType").toString() : tableType;
            Long resourceGid = b.get("resourceGid") != null && !b.get("resourceGid").toString().isBlank()
                    ? Long.parseLong(b.get("resourceGid").toString()) : null;

            List<String> defaultMatch = "DIMENSION".equals(tableType) ? List.of("itemCode") : List.of();
            Map<String, Object> blkCfg = new LinkedHashMap<>();
            blkCfg.put("matchFields", defaultMatch);
            blkCfg.put("reportInfo", Map.of("title", blockName, "unitInfo", "单位：万元", "instructions", ""));
            if ("DETAIL".equals(tableType)) {
                Map<String, Object> config = new LinkedHashMap<>(defaultQueryConfig(tableType));
                if (b.get("queryConfig") instanceof Map<?, ?> supplied) {
                    supplied.forEach((key, value) -> config.put(key.toString(), value));
                }
                normalizeDetailQueryConfig(config);
                blkCfg.put("queryConfig", config);
            }
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_TMPL_BLOCK (TMPL_BLOCK_GID, TMPL_VERSION_GID, BLOCK_KEY, BLOCK_NAME, " +
                    "TABLE_TYPE, STORAGE_MODE, BUSINESS_TYPE, RESOURCE_GID, SORT_NO, BLOCK_CONFIG_JSON, " +
                    "AGG_CONFIG_JSON, LAYOUT_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, blockKey, blockName, tableType, storageMode, businessType,
                    resourceGid, sortNo++, JsonUtils.toJson(blkCfg),
                    JsonUtils.toJson(Map.of("enabled", false, "fields", List.of())),
                    JsonUtils.toJson(Map.of()), now, user, now, user
            );

            // 初始化默认字段（维度块默认初始化项目编码与名称；实体明细块从资源目录预置只读物理字段）
            if ("DIMENSION".equals(tableType)) {
                saveBlockFields(verGid, blockKey, tableType, storageMode, null, List.of(
                        Map.of("fieldKey", "FK_ITEM_CODE", "fieldCode", "itemCode", "fieldName", "项目编码", "dataType", "TEXT", "role", "ITEM_CODE", "visible", true, "editable", false, "exportable", true),
                        Map.of("fieldKey", "FK_ITEM_NAME", "fieldCode", "itemName", "fieldName", "项目名称", "dataType", "TEXT", "role", "ITEM_NAME", "visible", true, "editable", false, "exportable", true)
                ), user, now);
            } else if ("ENTITY".equals(storageMode) && resourceGid != null) {
                List<Map<String, Object>> entityFields = loadEntityCatalogFields(resourceGid);
                saveBlockFields(verGid, blockKey, tableType, storageMode, resourceGid, entityFields, user, now);
            }
        }
    }

    // @feature template-designer @rule AT89
    /**
     * CR-016：实体目录清单（按物理表去重），供保存/复制/探测/重建统一取表。
     * <p>默认遍历全部 ENTITY_CATALOG（忽略 IS_ENABLED），避免历史数据因目录禁用而漏检；
     * 需要“仅启用目录”的场景调用 {@link #findEntityCatalogByGid(Long)} 判断 IS_ENABLED。
     */
    public List<Map<String, Object>> listEntityDataCatalogs() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID, RESOURCE_CODE, IMPLEMENTATION_REF, CONTRACT_JSON, IS_ENABLED " +
                        "FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = 'ENTITY_CATALOG' ORDER BY RESOURCE_GID");
        Map<String, Map<String, Object>> byTable = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> catalog = toEntityCatalog(row);
            if (catalog == null || !ENTITY_TABLE_NAME.matcher(String.valueOf(catalog.get("table"))).matches()) continue;
            byTable.putIfAbsent(String.valueOf(catalog.get("table")), catalog);
        }
        return new ArrayList<>(byTable.values());
    }

    // @feature template-designer @rule AT89
    /** 按资源号取实体目录（含 IS_ENABLED），不存在返回 null。 */
    public Map<String, Object> findEntityCatalogByGid(Long resourceGid) {
        if (resourceGid == null) return null;
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID, RESOURCE_CODE, IMPLEMENTATION_REF, CONTRACT_JSON, IS_ENABLED " +
                        "FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_GID = ? AND RESOURCE_KIND = 'ENTITY_CATALOG'",
                resourceGid);
        return rows.isEmpty() ? null : toEntityCatalog(rows.get(0));
    }

    // @feature template-designer @rule AT89
    /** 按物理表名取实体目录（优先启用行），不存在返回 null。 */
    public Map<String, Object> findEntityCatalogByTable(String table) {
        if (table == null || table.isBlank()) return null;
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT RESOURCE_GID, RESOURCE_CODE, IMPLEMENTATION_REF, CONTRACT_JSON, IS_ENABLED " +
                        "FROM OOS_PC_RPT_RESOURCE WHERE RESOURCE_KIND = 'ENTITY_CATALOG' " +
                        "AND UPPER(IMPLEMENTATION_REF) = ? ORDER BY IS_ENABLED DESC, RESOURCE_GID ASC LIMIT 1",
                table.trim().toUpperCase(Locale.ROOT));
        return rows.isEmpty() ? null : toEntityCatalog(rows.get(0));
    }

    private Map<String, Object> toEntityCatalog(Map<String, Object> row) {
        String table = String.valueOf(row.get("IMPLEMENTATION_REF") == null ? "" : row.get("IMPLEMENTATION_REF"))
                .trim().toUpperCase(Locale.ROOT);
        Map<String, Object> contract = JsonUtils.parseMap(row.get("CONTRACT_JSON"));
        Object pk = contract.get("pk");
        Map<String, Object> catalog = new LinkedHashMap<>();
        catalog.put("resourceGid", ((Number) row.get("RESOURCE_GID")).longValue());
        catalog.put("resourceCode", String.valueOf(row.get("RESOURCE_CODE")));
        catalog.put("table", table);
        catalog.put("pk", pk == null ? null : String.valueOf(pk).trim().toUpperCase(Locale.ROOT));
        catalog.put("enabled", row.get("IS_ENABLED") != null && ((Number) row.get("IS_ENABLED")).intValue() == 1);
        Object columns = contract.get("columns");
        catalog.put("columns", columns instanceof List<?> l ? l : List.of());
        return catalog;
    }

    // @feature template-designer @rule AT85
    /**
     * 按实体目录（OOS_PC_RPT_RESOURCE.CONTRACT_JSON）展开物理业务列。
     * <p>CR-012：目录编码统一为大写物理列名，可见/可导出默认值由契约的
     * {@code defaultVisible}/{@code defaultExportable} 决定；目录缺失时按实体业务类型兜底到 8001/8002/8003。
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadEntityCatalogFields(Long resourceGid) {
        return loadEntityCatalogFields(resourceGid, null);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadEntityCatalogFields(Long resourceGid, String businessType) {
        Long catalogGid = resolveEntityCatalogGid(resourceGid, businessType);
        if (catalogGid == null) {
            throw new BizException("CONTEXT_MISMATCH", "实体数据块未绑定实体目录（resourceGid/businessType 均未识别）");
        }
        // CR-016：目录存在性与启用状态统一由 findEntityCatalogByGid 判定（唯一判定入口）
        Map<String, Object> catalog = findEntityCatalogByGid(catalogGid);
        if (catalog == null) {
            throw new BizException("CONTEXT_MISMATCH", "实体目录不存在: " + catalogGid);
        }
        if (!Boolean.TRUE.equals(catalog.get("enabled"))) {
            throw new BizException("ENTITY_CATALOG_DISABLED", "实体目录已禁用（IS_ENABLED=0），不可新建模板或保存: " + catalogGid);
        }
        List<Map<String, Object>> cols = (List<Map<String, Object>>) catalog.getOrDefault("columns", List.of());
        List<Map<String, Object>> fields = new ArrayList<>();
        for (Map<String, Object> c : cols) {
            String code = String.valueOf(c.get("code")).toUpperCase();
            boolean visible = c.get("defaultVisible") == null || Boolean.TRUE.equals(c.get("defaultVisible"));
            boolean exportable = c.get("defaultExportable") == null || Boolean.TRUE.equals(c.get("defaultExportable"));
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("fieldKey", "FK_ENT_" + code);
            f.put("fieldCode", code);
            f.put("fieldName", c.getOrDefault("name", code));
            f.put("dataType", c.getOrDefault("type", "TEXT"));
            f.put("storagePath", code);
            f.put("catalogCode", code);
            f.put("dictCode", c.get("dictCode"));
            f.put("maxLength", c.get("maxLength"));
            f.put("precision", c.get("precision"));
            f.put("scale", c.get("scale"));
            f.put("visible", visible);
            f.put("editable", true);
            f.put("exportable", exportable);
            f.put("physicalLocked", true);
            fields.add(f);
        }
        return fields;
    }

    /** 实体业务块 → 实体目录资源号（缺省按业务类型兜底）。 */
    private Long resolveEntityCatalogGid(Long resourceGid, String businessType) {
        if (resourceGid != null) return resourceGid;
        String bt = businessType == null ? "" : businessType.trim();
        if ("ACCOUNT_ENTITY".equalsIgnoreCase(bt)) return 8001L;
        if ("SPECIAL_ASSET".equalsIgnoreCase(bt)) return 8002L;
        if ("SPECIAL_VOUCHER".equalsIgnoreCase(bt)) return 8003L;
        return null;
    }

    /**
     * CR-012：T1 实体明细块按 T1 字段顺序生成，字段编码取目录物理列；
     * 目录中 T1 未出现的列追加到末尾并默认隐藏。
     */
    // @feature template-designer @rule AT85
    private List<Map<String, Object>> buildEntityFieldsFromT1(Long resourceGid, String businessType,
                                                              List<Map<String, Object>> rawFields) {
        List<Map<String, Object>> catalog = loadEntityCatalogFields(resourceGid, businessType);
        Map<String, Map<String, Object>> catalogByCode = entityCatalogByCode(catalog);
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Map<String, Object> rf : rawFields) {
            String rawCode = rf.get("catalogCode") != null && !rf.get("catalogCode").toString().isBlank()
                    ? rf.get("catalogCode").toString()
                    : (rf.get("code") != null ? rf.get("code").toString() : "");
            String code = rawCode.trim().toUpperCase();
            Map<String, Object> c = catalogByCode.get(code);
            if (c == null) {
                throw new BizException("ENTITY_FIELD_UNKNOWN",
                        "T1 实体字段编码 [" + rawCode + "] 不在实体目录物理列中，请先核对目录映射");
            }
            if (!used.add(code)) {
                throw new BizException("ENTITY_FIELD_DUPLICATE", "T1 实体字段编码重复: " + code);
            }
            String fKey = rf.get("fieldKey") != null && !rf.get("fieldKey").toString().isBlank()
                    ? rf.get("fieldKey").toString() : ("FK_ENT_" + code);
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("fieldKey", fKey);
            f.put("fieldCode", code);
            f.put("fieldName", rf.get("name") != null ? rf.get("name") : c.get("fieldName"));
            f.put("dataType", c.get("dataType"));
            f.put("storagePath", code);
            f.put("catalogCode", code);
            f.put("dictCode", c.get("dictCode"));
            f.put("maxLength", c.get("maxLength"));
            f.put("precision", c.get("precision"));
            f.put("scale", c.get("scale"));
            f.put("headerPath", rf.getOrDefault("headerPath", ""));
            f.put("visible", rf.getOrDefault("visible", Boolean.TRUE.equals(c.get("visible"))));
            f.put("editable", c.get("editable"));
            f.put("readonly", !Boolean.TRUE.equals(c.get("editable")));
            f.put("required", rf.getOrDefault("required", false));
            f.put("exportable", rf.getOrDefault("exportable", c.get("exportable")));
            f.put("queryable", rf.getOrDefault("queryable", false));
            f.put("queryMode", normalizeQueryMode(rf.get("queryMode")));
            f.put("displayFormat", rf.getOrDefault("displayFormat", "PLAIN"));
            f.put("displayScale", rf.get("displayScale") != null ? rf.get("displayScale")
                    : ("NUMBER".equals(c.get("dataType")) && c.get("scale") != null ? c.get("scale") : 2));
            f.put("saveScale", rf.getOrDefault("saveScale", 6));
            out.add(f);
        }
        appendMissingCatalogFields(catalog, used, out, false);
        return out;
    }

    /** 实体目录按物理列编码索引。 */
    private Map<String, Map<String, Object>> entityCatalogByCode(List<Map<String, Object>> catalog) {
        Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
        for (Map<String, Object> c : catalog) {
            byCode.put(String.valueOf(c.get("fieldCode")).toUpperCase(), c);
        }
        return byCode;
    }

    /** 目录中草稿未出现的列追加到末尾；T1 构建时默认隐藏（保持 T1 可见列口径）。 */
    private void appendMissingCatalogFields(List<Map<String, Object>> catalog, Set<String> used,
                                            List<Map<String, Object>> out) {
        appendMissingCatalogFields(catalog, used, out, false);
    }

    /**
     * CR-016：目录新增列在保存时套用目录默认可见性（{@code useCatalogVisibility=true}）；
     * T1 构建路径仍强制隐藏，避免改变已交付模板的可见列。
     */
    private void appendMissingCatalogFields(List<Map<String, Object>> catalog, Set<String> used,
                                            List<Map<String, Object>> out, boolean useCatalogVisibility) {
        for (Map<String, Object> c : catalog) {
            String code = String.valueOf(c.get("fieldCode")).toUpperCase();
            if (used.contains(code)) continue;
            Map<String, Object> f = new LinkedHashMap<>(c);
            if (!useCatalogVisibility) {
                f.put("visible", false);
            }
            f.put("headerPath", "");
            f.put("queryable", false);
            f.put("queryMode", "EQ");
            f.put("required", false);
            out.add(f);
        }
    }

    /**
     * CR-012：实体块字段保存时严格对齐目录——编码必须是目录物理列，类型/storagePath 以目录为准，
     * 只允许改显示名、显示/导出、顺序与查询条件；未知编码报错，缺列自动补到末尾并隐藏。
     */
    // @feature template-designer @rule AT85
    private List<Map<String, Object>> normalizeEntityFields(Long resourceGid, String businessType,
                                                            List<Map<String, Object>> fields) {
        List<Map<String, Object>> catalog = loadEntityCatalogFields(resourceGid, businessType);
        Map<String, Map<String, Object>> catalogByCode = entityCatalogByCode(catalog);
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        List<String> unknown = new ArrayList<>();
        for (Map<String, Object> f : fields) {
            String code = String.valueOf(f.get("fieldCode") == null ? "" : f.get("fieldCode")).trim().toUpperCase();
            Map<String, Object> c = catalogByCode.get(code);
            if (c == null) {
                unknown.add(code);
                continue;
            }
            if (!used.add(code)) {
                throw new BizException("ENTITY_FIELD_DUPLICATE", "实体字段编码重复: " + code);
            }
            Map<String, Object> merged = new LinkedHashMap<>();
            merged.put("fieldKey", f.get("fieldKey"));
            merged.put("fieldCode", code);
            merged.put("fieldName", f.get("fieldName") != null ? f.get("fieldName") : c.get("fieldName"));
            merged.put("dataType", c.get("dataType"));
            merged.put("storagePath", code);
            merged.put("catalogCode", code);
            merged.put("dictCode", c.get("dictCode"));
            merged.put("maxLength", c.get("maxLength"));
            merged.put("precision", c.get("precision"));
            merged.put("scale", c.get("scale"));
            for (String key : List.of("headerPath", "visible", "exportable", "queryable", "queryMode", "formulaOverridable")) {
                if (f.containsKey(key)) merged.put(key, f.get(key));
            }
            merged.put("editable", c.get("editable"));
            merged.put("readonly", !Boolean.TRUE.equals(c.get("editable")));
            // CR-016：已存在列只校正 dataType/storagePath/catalogCode，用户改过的展示与保存配置原样保留
            merged.put("required", f.get("required") != null ? f.get("required") : false);
            merged.put("displayFormat", f.get("displayFormat") != null ? f.get("displayFormat") : "PLAIN");
            merged.put("displayScale", f.get("displayScale") != null ? f.get("displayScale")
                    : ("NUMBER".equals(c.get("dataType")) && c.get("scale") != null ? c.get("scale") : 2));
            merged.put("saveScale", f.get("saveScale") != null ? f.get("saveScale") : 6);
            merged.put("unit", f.get("unit") != null ? f.get("unit") : "");
            merged.putIfAbsent("visible", true);
            merged.putIfAbsent("exportable", c.get("exportable"));
            merged.putIfAbsent("queryable", false);
            merged.put("queryMode", normalizeQueryMode(merged.get("queryMode")));
            out.add(merged);
        }
        if (!unknown.isEmpty()) {
            throw new BizException("ENTITY_FIELD_UNKNOWN", "实体字段编码不在目录物理列中: " + String.join(", ", unknown));
        }
        appendMissingCatalogFields(catalog, used, out, true);
        return out;
    }

    /**
     * CR-012：发布前实体块严格校验——必须包含目录全部列、编码为目录物理列、
     * 类型与 storagePath 与目录一致（只允许改显示名、显示/导出、顺序与查询条件）。
     */
    // @feature template-designer @rule AT85
    private void checkEntityBlockFields(String blockKey, Map<String, Object> block,
                                        List<Map<String, Object>> fields, List<ValidationIssue> issues) {
        Long resourceGid = block.get("resourceGid") instanceof Number n ? n.longValue() : null;
        String businessType = block.get("businessType") == null ? null : block.get("businessType").toString();
        List<Map<String, Object>> catalog;
        try {
            catalog = loadEntityCatalogFields(resourceGid, businessType);
        } catch (BizException e) {
            issues.add(ValidationIssue.builder().severity("BLOCKING").code("ENTITY_CATALOG_MISSING").blockKey(blockKey)
                    .message("实体块未绑定可用实体目录: " + e.getMessage()).build());
            return;
        }
        Map<String, Map<String, Object>> catalogByCode = new LinkedHashMap<>();
        for (Map<String, Object> c : catalog) {
            catalogByCode.put(String.valueOf(c.get("fieldCode")).toUpperCase(), c);
        }
        Set<String> fieldCodes = new LinkedHashSet<>();
        for (Map<String, Object> f : fields) {
            String code = String.valueOf(f.get("fieldCode") == null ? "" : f.get("fieldCode")).trim().toUpperCase();
            String fieldKey = String.valueOf(f.get("fieldKey"));
            Map<String, Object> c = catalogByCode.get(code);
            if (c == null) {
                issues.add(ValidationIssue.builder().severity("BLOCKING").code("ENTITY_FIELD_UNKNOWN").blockKey(blockKey)
                        .fieldKey(fieldKey).message("实体字段编码不是目录物理列: " + f.get("fieldCode")).build());
                continue;
            }
            fieldCodes.add(code);
            String expectType = String.valueOf(c.get("dataType"));
            String actualType = String.valueOf(f.get("dataType"));
            if (!expectType.equalsIgnoreCase(actualType)) {
                issues.add(ValidationIssue.builder().severity("BLOCKING").code("ENTITY_TYPE_MISMATCH").blockKey(blockKey)
                        .fieldKey(fieldKey).message("实体字段 [" + code + "] 类型必须以目录为准（应为 " + expectType
                                + "，当前 " + actualType + "）").build());
            }
            String storagePath = String.valueOf(f.get("storagePath") == null ? "" : f.get("storagePath")).toUpperCase();
            if (!code.equals(storagePath)) {
                issues.add(ValidationIssue.builder().severity("BLOCKING").code("ENTITY_STORAGE_MISMATCH").blockKey(blockKey)
                        .fieldKey(fieldKey).message("实体字段 [" + code + "] 存储路径必须是同名物理列，当前为 " + storagePath).build());
            }
        }
        for (String code : catalogByCode.keySet()) {
            if (!fieldCodes.contains(code)) {
                issues.add(ValidationIssue.builder().severity("BLOCKING").code("ENTITY_COLUMNS_MISSING").blockKey(blockKey)
                        .message("实体块缺少目录物理列: " + code).build());
            }
        }
    }

    // @feature template-designer @rule AT87
    /**
     * 查询匹配方式词表统一（CR-013）：兼容 T1/历史数据的 FUZZY、EXACT、PERIOD。
     * <p>FUZZY → LIKE（包含匹配），EXACT / PERIOD → EQ（精确），非法值回落 EQ。
     */
    private static String normalizeQueryMode(Object raw) {
        String mode = raw == null ? "" : raw.toString().trim().toUpperCase(Locale.ROOT);
        return switch (mode) {
            case "LIKE", "FUZZY" -> "LIKE";
            case "RANGE" -> "RANGE";
            case "IN" -> "IN";
            case "NONE" -> "NONE";
            default -> "EQ";
        };
    }

    private void saveBlockFields(Long verGid, String blockKey, String tableType, String storageMode, Long resourceGid,
                                 List<Map<String, Object>> fields, String user, Timestamp now) {
        saveBlockFields(verGid, blockKey, tableType, storageMode, resourceGid, null, fields, user, now);
    }

    private void saveBlockFields(Long verGid, String blockKey, String tableType, String storageMode, Long resourceGid,
                                 String businessType, List<Map<String, Object>> fields, String user, Timestamp now) {
        // CR-012：实体块字段落库前严格对齐实体目录（编码/类型/storagePath 以目录为准，缺列补末尾隐藏）
        if ("ENTITY".equals(storageMode)) {
            fields = normalizeEntityFields(resourceGid, businessType, fields);
        }
        int sortNo = 1;
        for (Map<String, Object> f : fields) {
            String fieldKey = f.get("fieldKey") != null && !f.get("fieldKey").toString().isBlank()
                    ? f.get("fieldKey").toString() : ("FK_" + UUID.randomUUID().toString().substring(0, 8));
            String fieldCode = reqString(f, "fieldCode", "字段编码不能为空");
            String fieldName = f.get("fieldName") != null ? f.get("fieldName").toString() : fieldCode;
            String dataType = f.get("dataType") != null ? f.get("dataType").toString() : "TEXT";

            Map<String, Object> constraint = new LinkedHashMap<>();
            if (f.get("maxLength") != null) constraint.put("maxLength", f.get("maxLength"));
            if (f.get("precision") != null) constraint.put("precision", f.get("precision"));
            if (f.get("scale") != null) constraint.put("scale", f.get("scale"));
            if (f.get("saveScale") != null) constraint.put("saveScale", f.get("saveScale"));
            if (f.get("dictCode") != null) constraint.put("dictCode", f.get("dictCode"));
            if (f.get("enumCode") != null) constraint.put("enumCode", f.get("enumCode"));
            if (f.get("required") != null) constraint.put("required", f.get("required"));
            if (f.get("defaultValue") != null) constraint.put("defaultValue", f.get("defaultValue"));
            if (f.get("role") != null) constraint.put("role", f.get("role"));
            if (f.get("minValue") != null) constraint.put("minValue", f.get("minValue"));
            if (f.get("maxValue") != null) constraint.put("maxValue", f.get("maxValue"));
            if (f.get("dateFormat") != null) constraint.put("dateFormat", f.get("dateFormat"));
            if (f.get("defaultPurpose") != null) constraint.put("defaultPurpose", f.get("defaultPurpose"));
            if (f.get("fixedItem") != null) constraint.put("fixedItem", f.get("fixedItem"));

            Map<String, Object> display = new LinkedHashMap<>();
            display.put("headerPath", f.getOrDefault("headerPath", ""));
            display.put("visible", f.getOrDefault("visible", true));
            display.put("editable", f.getOrDefault("editable", !Boolean.TRUE.equals(f.get("readonly"))));
            display.put("readonly", f.getOrDefault("readonly", Boolean.FALSE.equals(f.get("editable"))));
            display.put("exportable", f.getOrDefault("exportable", true));
            display.put("queryable", f.getOrDefault("queryable", false));
            display.put("queryMode", normalizeQueryMode(f.get("queryMode")));
            display.put("displayFormat", f.getOrDefault("displayFormat", "PLAIN"));
            display.put("displayScale", f.getOrDefault("displayScale", 2));
            display.put("unit", f.getOrDefault("unit", ""));
            display.put("formulaOverridable", f.getOrDefault("formulaOverridable", false));

            Map<String, Object> fieldConfig = new LinkedHashMap<>();
            fieldConfig.putAll(constraint);
            fieldConfig.putAll(display);

            if ("DIMENSION".equals(tableType)) {
                String fieldRole = f.get("role") != null ? f.get("role").toString() : "DATA";
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DIM_FIELD (DIM_FIELD_GID, TMPL_VERSION_GID, BLOCK_KEY, FIELD_KEY, " +
                        "FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, FIELD_CONFIG_JSON, FIELD_ROLE, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        idGenerator.nextId(), verGid, blockKey, fieldKey, fieldCode, fieldName, dataType, sortNo++,
                        JsonUtils.toJson(fieldConfig), fieldRole, now, user, now, user
                );
            } else if ("DTL_JSON".equals(storageMode)) {
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_DTL_FIELD (DTL_FIELD_GID, TMPL_VERSION_GID, BLOCK_KEY, FIELD_KEY, " +
                        "FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, FIELD_CONFIG_JSON, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        idGenerator.nextId(), verGid, blockKey, fieldKey, fieldCode, fieldName, dataType, sortNo++,
                        JsonUtils.toJson(fieldConfig), now, user, now, user
                );
            } else {
                String storagePath = f.get("storagePath") != null ? f.get("storagePath").toString() : fieldCode;
                jdbcTemplate.update(
                        "INSERT INTO OOS_PC_RPT_BOUND_FIELD (BOUND_FIELD_GID, TMPL_VERSION_GID, BLOCK_KEY, FIELD_KEY, " +
                        "FIELD_CODE, FIELD_NAME, DATA_TYPE, STORAGE_PATH, SORT_NO, PHYSICAL_SCHEMA_JSON, FIELD_CONFIG_JSON, " +
                        "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        idGenerator.nextId(), verGid, blockKey, fieldKey, fieldCode, fieldName, dataType, storagePath,
                        sortNo++, JsonUtils.toJson(constraint), JsonUtils.toJson(fieldConfig), now, user, now, user
                );
            }
        }
    }

    private void saveDimItems(Long verGid, String blockKey, List<Map<String, Object>> items, String user, Timestamp now) {
        int sortNo = 1;
        for (Map<String, Object> it : items) {
            String itemKey = it.get("itemKey") != null && !it.get("itemKey").toString().isBlank()
                    ? it.get("itemKey").toString() : ("IK_" + UUID.randomUUID().toString().substring(0, 8));
            String itemCode = reqString(it, "itemCode", "项目编码不能为空");
            Map<String, Object> attrs = new LinkedHashMap<>();
            if (it.get("attrs") instanceof Map<?, ?> m) {
                m.forEach((k, v) -> attrs.put(String.valueOf(k), v));
            }
            if (it.get("itemName") != null) {
                attrs.put("itemName", it.get("itemName"));
            }
            // R47 / M07: 不在 ITEM_ATTR_JSON 存 ITEM_CODE 同义副本
            attrs.remove("itemCode");
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_DIM_ITEM (DIM_ITEM_GID, TMPL_VERSION_GID, BLOCK_KEY, ITEM_KEY, ITEM_CODE, " +
                    "SORT_NO, ITEM_ATTR_JSON, CELL_CONFIG_JSON, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, blockKey, itemKey, itemCode, sortNo++,
                    JsonUtils.toJson(attrs), JsonUtils.toJson(it.getOrDefault("cellConfig", Map.of())),
                    now, user, now, user
            );
        }
    }

    private void saveRules(Long verGid, String blockKey, List<Map<String, Object>> rules, String user, Timestamp now) {
        int sortNo = 1;
        for (Map<String, Object> r : rules) {
            String ruleKey = r.get("ruleKey") != null && !r.get("ruleKey").toString().isBlank()
                    ? r.get("ruleKey").toString() : ("RK_" + UUID.randomUUID().toString().substring(0, 8));
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_RULE (RULE_GID, TMPL_VERSION_GID, BLOCK_KEY, RULE_KEY, RULE_NAME, RULE_PURPOSE, " +
                    "TARGET_JSON, EXPRESSION_JSON, INPUTS_JSON, RULE_CONFIG_JSON, AGGREGATION_MODE, SORT_NO, " +
                    "CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, blockKey, ruleKey,
                    r.getOrDefault("ruleName", ruleKey),
                    r.getOrDefault("rulePurpose", "CALC"),
                    JsonUtils.toJson(r.getOrDefault("target", Map.of())),
                    JsonUtils.toJson(r.getOrDefault("expression", Map.of())),
                    JsonUtils.toJson(r.getOrDefault("sourceFilters", List.of())),
                    JsonUtils.toJson(r.getOrDefault("config", Map.of())),
                    r.getOrDefault("aggPhase", "RECALCULATE"),
                    sortNo++, now, user, now, user
            );
        }
    }

    private void saveFetchPlans(Long verGid, String blockKey, List<Map<String, Object>> plans, String user, Timestamp now) {
        if (plans.isEmpty()) return;
        // CR-009：规则编码在块内唯一，同块有规则时必须恰好一条默认规则（未显式指定时取第一条）
        Set<String> seenKeys = new LinkedHashSet<>();
        Set<String> defaultKeys = new LinkedHashSet<>();
        for (Map<String, Object> p : plans) {
            String planKey = p.get("planKey") != null ? p.get("planKey").toString().trim() : "";
            if (planKey.isBlank()) {
                throw new BizException("VALIDATION_ERROR", "取数规则编码不能为空（数据块 " + blockKey + "）");
            }
            if (!seenKeys.add(planKey)) {
                throw new BizException("DUPLICATE_KEY", "同一数据块内取数规则编码重复: " + planKey);
            }
            Object flag = p.get("isDefault");
            boolean isDefault = flag instanceof Boolean b ? b
                    : flag != null && ("1".equals(flag.toString().trim()) || "true".equalsIgnoreCase(flag.toString().trim()));
            if (isDefault) defaultKeys.add(planKey);
        }
        if (defaultKeys.isEmpty()) {
            defaultKeys.add(plans.get(0).get("planKey").toString().trim());
        } else if (defaultKeys.size() > 1) {
            throw new BizException("VALIDATION_ERROR", "同一数据块只能设置一条默认取数规则（数据块 " + blockKey + "）");
        }

        for (Map<String, Object> p : plans) {
            String planKey = p.get("planKey").toString().trim();
            Long resourceGid = p.get("resourceGid") != null && !p.get("resourceGid").toString().isBlank()
                    ? Long.parseLong(p.get("resourceGid").toString()) : 8201L;
            Map<String, Object> planCfg = new LinkedHashMap<>();
            // CR-010 K23：periodMode 停用，期间由资料形态与传入期间决定
            planCfg.put("sourceType", p.getOrDefault("sourceType", "MID_API"));
            planCfg.put("pageSize", p.getOrDefault("pageSize", 500));
            planCfg.put("paramMappings", p.getOrDefault("paramMappings", List.of()));
            Map<String, Object> scopeObj = new LinkedHashMap<>();
            scopeObj.put("scopeMode", p.getOrDefault("scopeMode", "ALL"));
            scopeObj.put("scopeFilters", p.getOrDefault("scopeFilters", List.of()));
            jdbcTemplate.update(
                    "INSERT INTO OOS_PC_RPT_FETCH_PLAN (FETCH_PLAN_GID, TMPL_VERSION_GID, BLOCK_KEY, PLAN_KEY, PLAN_NAME, " +
                    "RESOURCE_GID, WRITE_STRATEGY, EMPTY_POLICY, PARAMS_JSON, MATCH_FIELDS_JSON, MAPPINGS_JSON, SCOPE_JSON, " +
                    "PLAN_CONFIG_JSON, IS_DEFAULT, CRE_TIME, FOUNDER, LAST_UP_TIME, LS_MODIFIER) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    idGenerator.nextId(), verGid, blockKey, planKey,
                    p.getOrDefault("planName", planKey),
                    resourceGid,
                    p.getOrDefault("writeStrategy", "FIELD_UPDATE"),
                    p.getOrDefault("emptyPolicy", "KEEP"),
                    JsonUtils.toJson(p.getOrDefault("params", Map.of())),
                    JsonUtils.toJson(p.getOrDefault("keyFields", List.of())),
                    JsonUtils.toJson(p.getOrDefault("mappings", List.of())),
                    JsonUtils.toJson(scopeObj),
                    JsonUtils.toJson(planCfg), defaultKeys.contains(planKey) ? 1 : 0, now, user, now, user
            );
        }
    }

    private List<Map<String, Object>> loadBlockFields(Long verGid, String blockKey, String tableType, String storageMode) {
        String sql;
        if ("DIMENSION".equals(tableType)) {
            sql = "SELECT FIELD_KEY, FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, FIELD_ROLE AS ROLE_OR_PATH, FIELD_CONFIG_JSON " +
                  "FROM OOS_PC_RPT_DIM_FIELD WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO";
        } else if ("DTL_JSON".equals(storageMode)) {
            sql = "SELECT FIELD_KEY, FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, NULL AS ROLE_OR_PATH, FIELD_CONFIG_JSON " +
                  "FROM OOS_PC_RPT_DTL_FIELD WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO";
        } else {
            sql = "SELECT FIELD_KEY, FIELD_CODE, FIELD_NAME, DATA_TYPE, SORT_NO, STORAGE_PATH AS ROLE_OR_PATH, FIELD_CONFIG_JSON " +
                  "FROM OOS_PC_RPT_BOUND_FIELD WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO";
        }
        return jdbcTemplate.query(sql, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("fieldKey", rs.getString("FIELD_KEY"));
            m.put("fieldCode", rs.getString("FIELD_CODE"));
            m.put("fieldName", rs.getString("FIELD_NAME"));
            m.put("dataType", rs.getString("DATA_TYPE"));
            m.put("sortNo", rs.getInt("SORT_NO"));
            if ("DIMENSION".equals(tableType)) {
                m.put("role", rs.getString("ROLE_OR_PATH"));
            } else if (!"DTL_JSON".equals(storageMode)) {
                m.put("storagePath", rs.getString("ROLE_OR_PATH"));
                m.put("physicalLocked", true);
            }
            m.putAll(JsonUtils.parseMap(rs.getString("FIELD_CONFIG_JSON")));
            return m;
        }, verGid, blockKey);
    }

    private List<Map<String, Object>> loadDimItems(Long verGid, String blockKey) {
        return jdbcTemplate.query(
                "SELECT ITEM_KEY, ITEM_CODE, SORT_NO, ITEM_ATTR_JSON, CELL_CONFIG_JSON " +
                "FROM OOS_PC_RPT_DIM_ITEM WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO",
                (rs, i) -> {
                    Map<String, Object> attrs = JsonUtils.parseMap(rs.getString("ITEM_ATTR_JSON"));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("itemKey", rs.getString("ITEM_KEY"));
                    m.put("itemCode", rs.getString("ITEM_CODE"));
                    m.put("itemName", attrs.getOrDefault("itemName", ""));
                    m.put("sortNo", rs.getInt("SORT_NO"));
                    m.put("attrs", attrs);
                    m.put("cellConfig", JsonUtils.parseMap(rs.getString("CELL_CONFIG_JSON")));
                    return m;
                },
                verGid, blockKey
        );
    }

    private List<Map<String, Object>> loadRules(Long verGid, String blockKey) {
        return jdbcTemplate.query(
                "SELECT RULE_GID, RULE_KEY, RULE_NAME, RULE_PURPOSE, TARGET_JSON, EXPRESSION_JSON, " +
                "INPUTS_JSON, AGGREGATION_MODE, RULE_CONFIG_JSON, SORT_NO " +
                "FROM OOS_PC_RPT_RULE WHERE TMPL_VERSION_GID = ? AND BLOCK_KEY = ? ORDER BY SORT_NO",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ruleGid", rs.getLong("RULE_GID"));
                    m.put("ruleKey", rs.getString("RULE_KEY"));
                    m.put("ruleName", rs.getString("RULE_NAME"));
                    m.put("rulePurpose", rs.getString("RULE_PURPOSE"));
                    m.put("target", JsonUtils.parseMap(rs.getString("TARGET_JSON")));
                    m.put("expression", JsonUtils.parseMap(rs.getString("EXPRESSION_JSON")));
                    m.put("sourceFilters", JsonUtils.fromJson(rs.getString("INPUTS_JSON"), new TypeReference<List<Map<String, Object>>>() {}));
                    m.put("aggPhase", rs.getString("AGGREGATION_MODE"));
                    m.put("config", JsonUtils.parseMap(rs.getString("RULE_CONFIG_JSON")));
                    m.put("sortNo", rs.getInt("SORT_NO"));
                    return m;
                },
                verGid, blockKey
        );
    }

    private List<Map<String, Object>> loadFetchPlans(Long verGid, String blockKey) {
        return jdbcTemplate.query(
                "SELECT p.FETCH_PLAN_GID, p.PLAN_KEY, p.PLAN_NAME, p.RESOURCE_GID, r.RESOURCE_CODE, r.RESOURCE_NAME, " +
                "p.WRITE_STRATEGY, p.EMPTY_POLICY, p.IS_DEFAULT, p.PARAMS_JSON, p.MATCH_FIELDS_JSON, p.MAPPINGS_JSON, p.SCOPE_JSON, p.PLAN_CONFIG_JSON " +
                "FROM OOS_PC_RPT_FETCH_PLAN p LEFT JOIN OOS_PC_RPT_RESOURCE r ON p.RESOURCE_GID = r.RESOURCE_GID " +
                "WHERE p.TMPL_VERSION_GID = ? AND p.BLOCK_KEY = ? ORDER BY p.IS_DEFAULT DESC, p.FETCH_PLAN_GID",
                (rs, i) -> {
                    Map<String, Object> planCfg = JsonUtils.parseMap(rs.getString("PLAN_CONFIG_JSON"));
                    Map<String, Object> scopeObj = JsonUtils.parseMap(rs.getString("SCOPE_JSON"));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("fetchPlanGid", rs.getLong("FETCH_PLAN_GID"));
                    m.put("planKey", rs.getString("PLAN_KEY"));
                    m.put("planName", rs.getString("PLAN_NAME"));
                    m.put("resourceGid", rs.getLong("RESOURCE_GID"));
                    m.put("resourceCode", rs.getString("RESOURCE_CODE"));
                    m.put("resourceName", rs.getString("RESOURCE_NAME"));
                    m.put("writeStrategy", rs.getString("WRITE_STRATEGY"));
                    m.put("emptyPolicy", rs.getString("EMPTY_POLICY"));
                    m.put("sourceType", planCfg.getOrDefault("sourceType", "MID_API"));
                    m.put("pageSize", planCfg.getOrDefault("pageSize", 500));
                    m.put("paramMappings", planCfg.getOrDefault("paramMappings", List.of()));
                    m.put("isDefault", rs.getInt("IS_DEFAULT") == 1);
                    m.put("scopeMode", scopeObj.getOrDefault("scopeMode", "ALL"));
                    m.put("scopeFilters", scopeObj.getOrDefault("scopeFilters", List.of()));
                    m.put("params", JsonUtils.parseMap(rs.getString("PARAMS_JSON")));
                    m.put("keyFields", JsonUtils.fromJson(rs.getString("MATCH_FIELDS_JSON"), new TypeReference<List<String>>() {}));
                    m.put("mappings", JsonUtils.fromJson(rs.getString("MAPPINGS_JSON"), new TypeReference<List<Map<String, Object>>>() {}));
                    return m;
                },
                verGid, blockKey
        );
    }

    // @feature template-publish @rule M02
    @SuppressWarnings("unchecked")
    private void copyVersionContent(Long fromVerGid, Long toVerGid, String user, Map<String, Object> overrideManifest) {
        Map<String, Object> src = getVersionDetail(fromVerGid);
        Timestamp now = Timestamp.from(Instant.now());
        if (overrideManifest != null) {
            Map<String, Object> mergedManifest = new LinkedHashMap<>();
            if (src.get("manifest") instanceof Map<?, ?> srcManifest) {
                srcManifest.forEach((k, v) -> mergedManifest.put(String.valueOf(k), v));
            }
            mergedManifest.putAll(overrideManifest);
            mergedManifest.putIfAbsent("unitInfo", "单位：万元");
            mergedManifest.putIfAbsent("instructions", "");
            jdbcTemplate.update(
                    "UPDATE OOS_PC_RPT_TMPL_VERSION SET MANIFEST_JSON = ?, LAST_UP_TIME = ?, LS_MODIFIER = ? " +
                    "WHERE TMPL_VERSION_GID = ?",
                    JsonUtils.toJson(mergedManifest), now, user, toVerGid
            );
        }
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) src.get("blocks");
        if (blocks != null && !blocks.isEmpty()) {
            writeVersionBlocks(toVerGid, blocks, user, now);
        }
    }

    private void checkTemplateCodeUnique(String code, String scopeType, Long ownerTaskGid, Long excludeGid) {
        Integer cnt;
        if ("COMMON".equals(scopeType)) {
            if (excludeGid == null) {
                cnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'COMMON'",
                        Integer.class, code);
            } else {
                cnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'COMMON' AND TMPL_GID <> ?",
                        Integer.class, code, excludeGid);
            }
        } else {
            if (excludeGid == null) {
                cnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'TASK' AND OWNER_TASK_GID = ?",
                        Integer.class, code, ownerTaskGid);
            } else {
                cnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM OOS_PC_RPT_TEMPLATE WHERE TMPL_CODE = ? AND SCOPE_TYPE = 'TASK' AND OWNER_TASK_GID = ? AND TMPL_GID <> ?",
                        Integer.class, code, ownerTaskGid, excludeGid);
            }
        }
        if (cnt != null && cnt > 0) {
            throw new BizException("DUPLICATE_KEY", "模板编码在当前适用范围内已存在: " + code);
        }
    }

    private void requireTemplateViewMenu() {
        CurrentUser u = UserContext.require();
        if (!u.hasMenu("TEMPLATE_DESIGN") && !u.hasMenu("TEMPLATE_PUBLISH")) {
            throw new BizException("FORBIDDEN", "当前账号缺少模板设计或模板发布查看权限");
        }
    }

    /**
     * 递归提取计算规则 AST 的三段式依赖键（格式：{@code blockKey:itemKey:fieldKey}），供发布前整表循环依赖检测使用。
     * <p>
     * 约定：
     * <ul>
     *   <li>{@code FIELD_REF} 中 {@code itemKey} 为 {@code "CURRENT"} 或空白时统一归一化为通配符 {@code "*"}，以与目标节点 {@code tNode} 对齐；</li>
     *   <li>跳过 {@code EXTERNAL_TEMPLATE} 引用（跨模板循环依赖由 {@link #hasExternalTemplateCycle} 独立校验）。</li>
     * </ul>
     */
    @SuppressWarnings("unchecked")
    private Set<String> extractRuleDeps(String defaultBlock, Map<String, Object> expr, Map<String, Map<String, Object>> blockByKey) {
        Set<String> deps = new HashSet<>();
        if (expr == null) return deps;
        String type = String.valueOf(expr.get("type"));
        if ("EXPR_TEXT".equals(type) && expr.get("sources") instanceof List<?> srcs) {
            for (Object sObj : srcs) {
                if (!(sObj instanceof Map<?, ?> sm)) continue;
                String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
                if ("EXTERNAL_TEMPLATE".equals(srcKind)) continue;
                String srcBk = "OTHER_BLOCK".equals(srcKind) && sm.get("sourceBlockKey") != null
                        ? sm.get("sourceBlockKey").toString() : defaultBlock;
                String fc = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
                String fk = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
                if (fk.isBlank() && blockByKey != null && blockByKey.containsKey(srcBk)) {
                    List<Map<String, Object>> fs = (List<Map<String, Object>>) blockByKey.get(srcBk).getOrDefault("fields", List.of());
                    for (Map<String, Object> f : fs) {
                        if (fc.equals(String.valueOf(f.get("fieldCode")))) {
                            fk = String.valueOf(f.get("fieldKey"));
                            break;
                        }
                    }
                }
                if (fk.isBlank()) fk = fc;
                if (sm.get("itemKeys") instanceof List<?> iks && !iks.isEmpty()) {
                    for (Object ik : iks) {
                        deps.add(srcBk + ":" + ik + ":" + fk);
                    }
                } else {
                    deps.add(srcBk + ":*:" + fk);
                }
            }
        } else if ("FIELD_REF".equals(type)) {
            String bk = expr.get("blockKey") != null ? expr.get("blockKey").toString() : defaultBlock;
            String ik = normalizeItemKey(expr.get("itemKey"));
            String fk = String.valueOf(expr.get("fieldKey"));
            deps.add(bk + ":" + ik + ":" + fk);
        } else if ("BIN_OP".equals(type)) {
            deps.addAll(extractRuleDeps(defaultBlock, (Map<String, Object>) expr.get("left"), blockByKey));
            deps.addAll(extractRuleDeps(defaultBlock, (Map<String, Object>) expr.get("right"), blockByKey));
        } else if ("FUNC".equals(type) && expr.get("args") instanceof List<?> args) {
            for (Object a : args) {
                if (a instanceof Map<?, ?> m) {
                    deps.addAll(extractRuleDeps(defaultBlock, (Map<String, Object>) m, blockByKey));
                }
            }
        }
        return deps;
    }

    private boolean hasCycle(Map<String, Set<String>> graph) {
        Map<String, Integer> color = new HashMap<>(); // 0 unvisited, 1 visiting, 2 done
        for (String node : graph.keySet()) {
            if (dfsCycle(node, graph, color)) return true;
        }
        return false;
    }

    private boolean dfsCycle(String node, Map<String, Set<String>> graph, Map<String, Integer> color) {
        int c = color.getOrDefault(node, 0);
        if (c == 1) return true;
        if (c == 2) return false;
        color.put(node, 1);
        for (String next : graph.getOrDefault(node, Set.of())) {
            if (graph.containsKey(next) && dfsCycle(next, graph, color)) return true;
        }
        color.put(node, 2);
        return false;
    }

    // =========================================================================
    // WP7: 跨环境模板配置一键导出 / 预检 / 一键导入应用至草稿（无变动不生成草稿）
    // =========================================================================

    public static final String CONFIG_BUNDLE_FORMAT = "PIPELINE_TMPL_BUNDLE_V1";
    public static final String CONFIG_BUNDLE_VERSION = "1.0";

    /**
     * 一键导出单个或多个模板配置包（完全去环境物理 ID 耦合，可直接导入其他环境草稿）。
     */
    public Map<String, Object> exportConfigBundle(List<Long> tmplGids, List<Long> tmplVersionGids, String sourceMode) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        String effMode = (sourceMode != null && !sourceMode.isBlank()) ? sourceMode.trim().toUpperCase() : "PREFER_PUBLISHED";
        List<Long> targetVersionGids = new ArrayList<>();

        if (tmplVersionGids != null && !tmplVersionGids.isEmpty()) {
            targetVersionGids.addAll(tmplVersionGids);
        } else {
            List<Long> ids = tmplGids;
            if (ids == null || ids.isEmpty()) {
                ids = jdbcTemplate.queryForList(
                        "SELECT TMPL_GID FROM OOS_PC_RPT_TEMPLATE ORDER BY TMPL_CODE, TMPL_GID", Long.class);
            }
            for (Long tmplGid : ids) {
                Long verGid = resolveExportVersionGid(tmplGid, effMode);
                if (verGid != null) {
                    targetVersionGids.add(verGid);
                }
            }
        }
        if (targetVersionGids.isEmpty()) {
            throw new BizException("NOT_FOUND", "未找到可导出的模板版本，请确认已选择至少一个模板");
        }

        Map<Long, String> resourceCodeByGid = loadResourceCodeMap();
        Map<Long, String> tmplCodeByGid = loadTemplateCodeMap();
        List<Map<String, Object>> portableList = new ArrayList<>();
        for (Long verGid : targetVersionGids) {
            Map<String, Object> detail = getVersionDetail(verGid);
            Map<String, Object> portable = toPortableTemplate(detail, resourceCodeByGid, tmplCodeByGid);
            portable.put("contentHash", computeCanonicalFingerprint(portable));
            portableList.add(portable);
        }

        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("schemaFormat", CONFIG_BUNDLE_FORMAT);
        bundle.put("schemaVersion", CONFIG_BUNDLE_VERSION);
        bundle.put("exportedAt", Instant.now().toString());
        bundle.put("exportedBy", UserContext.require().getUsername());
        bundle.put("sourceMode", effMode);
        bundle.put("templateCount", portableList.size());
        bundle.put("templates", portableList);
        return bundle;
    }

    /**
     * 提供标准模板配置包样例 JSON，便于实施人员对照补充后续其他报表模板。
     */
    public Map<String, Object> getSampleConfigBundle() {
        Map<String, Object> dimFieldCode = new LinkedHashMap<>();
        dimFieldCode.put("fieldKey", "FK_ITEM_CODE");
        dimFieldCode.put("fieldCode", "itemCode");
        dimFieldCode.put("fieldName", "项目编码");
        dimFieldCode.put("dataType", "TEXT");
        dimFieldCode.put("role", "ITEM_CODE");
        dimFieldCode.put("visible", true);
        dimFieldCode.put("editable", false);
        dimFieldCode.put("exportable", true);

        Map<String, Object> dimFieldName = new LinkedHashMap<>();
        dimFieldName.put("fieldKey", "FK_ITEM_NAME");
        dimFieldName.put("fieldCode", "itemName");
        dimFieldName.put("fieldName", "项目名称");
        dimFieldName.put("dataType", "TEXT");
        dimFieldName.put("role", "ITEM_NAME");
        dimFieldName.put("visible", true);
        dimFieldName.put("editable", false);
        dimFieldName.put("exportable", true);

        Map<String, Object> f2024 = new LinkedHashMap<>();
        f2024.put("fieldKey", "FK_VAL_2024");
        f2024.put("fieldCode", "val2024");
        f2024.put("fieldName", "2024年");
        f2024.put("dataType", "NUMBER");
        f2024.put("headerPath", "管输成本/年度金额");
        f2024.put("visible", true);
        f2024.put("editable", true);
        f2024.put("exportable", true);
        f2024.put("displayFormat", "THOUSANDS");
        f2024.put("displayScale", 2);
        f2024.put("saveScale", 6);

        Map<String, Object> f2025 = new LinkedHashMap<>();
        f2025.put("fieldKey", "FK_VAL_2025");
        f2025.put("fieldCode", "val2025");
        f2025.put("fieldName", "2025年");
        f2025.put("dataType", "NUMBER");
        f2025.put("headerPath", "管输成本/年度金额");
        f2025.put("visible", true);
        f2025.put("editable", true);
        f2025.put("exportable", true);
        f2025.put("displayFormat", "THOUSANDS");
        f2025.put("displayScale", 2);
        f2025.put("saveScale", 6);

        Map<String, Object> fTotal = new LinkedHashMap<>();
        fTotal.put("fieldKey", "FK_TOTAL");
        fTotal.put("fieldCode", "totalAmt");
        fTotal.put("fieldName", "两年合计");
        fTotal.put("dataType", "NUMBER");
        fTotal.put("visible", true);
        fTotal.put("editable", false);
        fTotal.put("exportable", true);
        fTotal.put("displayFormat", "THOUSANDS");
        fTotal.put("displayScale", 2);
        fTotal.put("saveScale", 6);

        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("itemKey", "IK_01");
        item1.put("itemCode", "01");
        item1.put("itemName", "一、材料费");
        item1.put("attrs", Map.of("itemName", "一、材料费"));
        item1.put("cellConfig", Map.of());

        Map<String, Object> item2 = new LinkedHashMap<>();
        item2.put("itemKey", "IK_02");
        item2.put("itemCode", "02");
        item2.put("itemName", "二、修理费");
        item2.put("attrs", Map.of("itemName", "二、修理费"));
        item2.put("cellConfig", Map.of());

        Map<String, Object> calcRule = new LinkedHashMap<>();
        calcRule.put("ruleKey", "RK_SAMPLE_TOTAL");
        calcRule.put("ruleName", "两年合计自动计算");
        calcRule.put("rulePurpose", "CALC");
        calcRule.put("target", Map.of("itemKey", "*", "fieldKey", "FK_TOTAL", "fieldCode", "totalAmt"));
        calcRule.put("expression", Map.of(
                "type", "EXPR_TEXT",
                "text", "v24 + v25",
                "sources", List.of(
                        Map.of("alias", "v24", "sourceKind", "CURRENT_RECORD", "fieldKey", "FK_VAL_2024", "fieldCode", "val2024", "aggMode", "SUM", "itemKeys", List.of(), "fieldFilters", List.of()),
                        Map.of("alias", "v25", "sourceKind", "CURRENT_RECORD", "fieldKey", "FK_VAL_2025", "fieldCode", "val2025", "aggMode", "SUM", "itemKeys", List.of(), "fieldFilters", List.of())
                )
        ));
        calcRule.put("sourceFilters", List.of());
        calcRule.put("aggPhase", "RECALCULATE");
        calcRule.put("config", Map.of("scale", 2));

        Map<String, Object> dimBlock = new LinkedHashMap<>();
        dimBlock.put("blockKey", "BLK_SUMMARY");
        dimBlock.put("blockName", "成本汇总维度块");
        dimBlock.put("tableType", "DIMENSION");
        dimBlock.put("storageMode", "DIM_JSON");
        dimBlock.put("businessType", "DIMENSION");
        dimBlock.put("resourceCode", null);
        dimBlock.put("matchFields", List.of("itemCode"));
        dimBlock.put("unitAggregation", Map.of("enabled", true, "forbidden", false, "fields", List.of("val2024", "val2025")));
        dimBlock.put("reportInfo", Map.of("title", "自定义成本汇总示范表", "unitInfo", "单位：万元", "instructions", "按年度填写，合计自动计算", "presetTable", false));
        dimBlock.put("fields", List.of(dimFieldCode, dimFieldName, f2024, f2025, fTotal));
        dimBlock.put("items", List.of(item1, item2));
        dimBlock.put("rules", List.of(calcRule));
        dimBlock.put("fetchPlans", List.of());

        Map<String, Object> dtlBlock = new LinkedHashMap<>();
        dtlBlock.put("blockKey", "BLK_DETAIL");
        dtlBlock.put("blockName", "合同明细块");
        dtlBlock.put("tableType", "DETAIL");
        dtlBlock.put("storageMode", "DTL_JSON");
        dtlBlock.put("businessType", "DETAIL_JSON");
        dtlBlock.put("resourceCode", null);
        dtlBlock.put("matchFields", List.of());
        dtlBlock.put("unitAggregation", Map.of("enabled", false, "forbidden", false, "fields", List.of()));
        dtlBlock.put("reportInfo", Map.of("title", "合同明细表", "unitInfo", "单位：万元", "instructions", "逐笔登记合同明细", "presetTable", false));
        Map<String, Object> dtlAmountField = new LinkedHashMap<>();
        dtlAmountField.put("fieldKey", "FK_AMOUNT");
        dtlAmountField.put("fieldCode", "amount");
        dtlAmountField.put("fieldName", "合同金额");
        dtlAmountField.put("dataType", "NUMBER");
        dtlAmountField.put("visible", true);
        dtlAmountField.put("editable", true);
        dtlAmountField.put("required", true);
        dtlAmountField.put("exportable", true);
        dtlAmountField.put("displayFormat", "THOUSANDS");
        dtlAmountField.put("displayScale", 2);
        dtlAmountField.put("saveScale", 6);
        dtlBlock.put("fields", List.of(
                Map.of("fieldKey", "FK_CONTRACT_NO", "fieldCode", "contractNo", "fieldName", "合同编号", "dataType", "TEXT", "visible", true, "editable", true, "required", true, "exportable", true),
                dtlAmountField,
                Map.of("fieldKey", "FK_REMARK", "fieldCode", "remark", "fieldName", "备注", "dataType", "TEXT", "visible", true, "editable", true, "required", false, "exportable", true)
        ));
        dtlBlock.put("items", List.of());
        dtlBlock.put("rules", List.of());
        dtlBlock.put("fetchPlans", List.of());

        Map<String, Object> sampleTmpl = new LinkedHashMap<>();
        sampleTmpl.put("tmplCode", "SAMPLE_COST_MULTI_01");
        sampleTmpl.put("tmplName", "标准模板配置示范表（多块）");
        sampleTmpl.put("scopeType", "COMMON");
        sampleTmpl.put("manifest", Map.of(
                "tmplCode", "SAMPLE_COST_MULTI_01",
                "tmplName", "标准模板配置示范表（多块）",
                "reportTitle", "标准模板配置示范表（多块）",
                "unitInfo", "单位：万元",
                "instructions", "此文件为标准模板配置导入契约样例，可直接通过模板中心导入草稿并发布"
        ));
        sampleTmpl.put("blocks", List.of(dimBlock, dtlBlock));
        sampleTmpl.put("contentHash", computeCanonicalFingerprint(sampleTmpl));

        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("schemaFormat", CONFIG_BUNDLE_FORMAT);
        bundle.put("schemaVersion", CONFIG_BUNDLE_VERSION);
        bundle.put("exportedAt", Instant.now().toString());
        bundle.put("exportedBy", "system");
        bundle.put("templateCount", 1);
        bundle.put("templates", List.of(sampleTmpl));
        return bundle;
    }

    /**
     * 跨环境模板配置导入预检（只读不写库，逐模板判断无变动跳过/新建草稿/派生草稿/更新草稿）。
     */
    public Map<String, Object> previewConfigBundleImport(Map<String, Object> bundle, Long ownerTaskGid) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        return evaluateOrApplyBundle(bundle, ownerTaskGid, false);
    }

    /**
     * 跨环境模板配置一键导入并应用到草稿（无变动不生成草稿；有变动生成或更新草稿；绝不自动发布）。
     */
    @Transactional
    public Map<String, Object> importConfigBundleToDraft(Map<String, Object> bundle, Long ownerTaskGid) {
        authAdapter.requireMenu("TEMPLATE_DESIGN");
        return evaluateOrApplyBundle(bundle, ownerTaskGid, true);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> evaluateOrApplyBundle(Map<String, Object> bundle, Long ownerTaskGid, boolean apply) {
        if (bundle == null || bundle.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "模板配置包不能为空");
        }
        List<Map<String, Object>> incomingTemplates = extractPortableTemplates(bundle);
        if (incomingTemplates.isEmpty()) {
            throw new BizException("VALIDATION_ERROR", "配置包中未包含任何有效模板定义");
        }
        // 包内模板可能互相引用（A 的规则引用 B），先按 sourceTmplCode 依赖排序，被引用者优先导入
        incomingTemplates = sortTemplatesByDependency(incomingTemplates);

        Map<String, Long> resourceGidByCode = loadResourceGidByCodeMap();
        Map<Long, String> resourceCodeByGid = loadResourceCodeMap();
        Map<Long, String> tmplCodeByGid = loadTemplateCodeMap();
        Map<String, Long> tmplGidByCode = new HashMap<>();
        tmplCodeByGid.forEach((k, v) -> tmplGidByCode.put(v, k));

        List<Map<String, Object>> itemResults = new ArrayList<>();
        int createdTemplateCount = 0;
        int createdDraftCount = 0;
        int updatedDraftCount = 0;
        int skippedNoChangeCount = 0;
        int dependencyBlockedCount = 0;
        int errorCount = 0;
        // 已确定在导入后存在的模板编码（目标环境已有或本包已成功处理），用于判断包内前向引用是否可达
        Set<String> satisfiedTmplCodes = new HashSet<>();

        for (Map<String, Object> rawTmpl : incomingTemplates) {
            String tmplCode = rawTmpl.get("tmplCode") != null ? rawTmpl.get("tmplCode").toString().trim() : "";
            String tmplName = rawTmpl.get("tmplName") != null ? rawTmpl.get("tmplName").toString().trim() : tmplCode;
            String scopeType = rawTmpl.get("scopeType") != null ? rawTmpl.get("scopeType").toString().trim().toUpperCase() : "COMMON";
            Long effOwnerTask = "TASK".equals(scopeType) ? ownerTaskGid : null;

            List<String> itemIssues = new ArrayList<>();
            List<String> dependencyIssues = new ArrayList<>();
            if ("TASK".equals(scopeType) && effOwnerTask == null) {
                itemIssues.add("该模板作用域为任务专用(TASK)，导入前请先在页面顶部选定所属监审任务，禁止静默降级为公共模板");
            }
            if (tmplCode.isBlank()) {
                itemIssues.add("缺少模板编码 tmplCode");
            }
            List<Map<String, Object>> rawBlocks = rawTmpl.get("blocks") instanceof List<?> bl
                    ? (List<Map<String, Object>>) bl : List.of();
            if (rawBlocks.isEmpty()) {
                itemIssues.add("模板至少需要包含一个数据块 blocks");
            }

            // 解析逻辑资源码 -> 本环境物理 resourceGid
            List<Map<String, Object>> resolvedBlocks = new ArrayList<>();
            for (Map<String, Object> rb : rawBlocks) {
                Map<String, Object> cb = deepCopyMap(rb);
                String resCode = cb.get("resourceCode") != null ? cb.get("resourceCode").toString().trim() : "";
                if (!resCode.isBlank()) {
                    Long rGid = resourceGidByCode.get(resCode);
                    if (rGid == null) {
                        itemIssues.add("数据块 [" + cb.get("blockKey") + "] 引用的资源编码不存在: " + resCode);
                    } else {
                        cb.put("resourceGid", rGid);
                    }
                } else if ("ENTITY".equals(cb.get("storageMode")) && cb.get("resourceGid") == null) {
                    itemIssues.add("实体数据块 [" + cb.get("blockKey") + "] 缺少 resourceCode");
                }

                if (cb.get("fetchPlans") instanceof List<?> fps) {
                    List<Map<String, Object>> newFps = new ArrayList<>();
                    for (Object fpObj : fps) {
                        if (!(fpObj instanceof Map<?, ?> fm)) continue;
                        Map<String, Object> fp = deepCopyMap((Map<String, Object>) fm);
                        String fpResCode = fp.get("resourceCode") != null ? fp.get("resourceCode").toString().trim() : "";
                        if (!fpResCode.isBlank()) {
                            Long rGid = resourceGidByCode.get(fpResCode);
                            if (rGid == null) {
                                itemIssues.add("取数方案 [" + fp.get("planKey") + "] 引用的接口资源编码不存在: " + fpResCode);
                            } else {
                                fp.put("resourceGid", rGid);
                            }
                        }
                        newFps.add(fp);
                    }
                    cb.put("fetchPlans", newFps);
                }

                if (cb.get("rules") instanceof List<?> rls) {
                    List<Map<String, Object>> newRls = new ArrayList<>();
                    for (Object rObj : rls) {
                        if (!(rObj instanceof Map<?, ?> rm)) continue;
                        Map<String, Object> r = deepCopyMap((Map<String, Object>) rm);
                        if (r.get("expression") instanceof Map<?, ?> em && em.get("sources") instanceof List<?> srcs) {
                            for (Object sObj : srcs) {
                                if (sObj instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) {
                                    Map<String, Object> sMap = (Map<String, Object>) sm;
                                    String srcTmplCode = sMap.get("sourceTmplCode") != null ? sMap.get("sourceTmplCode").toString().trim() : "";
                                    if (!srcTmplCode.isBlank() && tmplGidByCode.containsKey(srcTmplCode)) {
                                        sMap.put("sourceTmplGid", tmplGidByCode.get(srcTmplCode));
                                    } else if (!srcTmplCode.isBlank() && !satisfiedTmplCodes.contains(srcTmplCode)) {
                                        String ruleName = String.valueOf(r.getOrDefault("ruleName", r.getOrDefault("ruleKey", "")));
                                        dependencyIssues.add("MISSING_DEPENDENCY: 模板 [" + tmplCode + "] 的规则 [" + ruleName
                                                + "] 引用的模板 [" + srcTmplCode + "] 在目标环境与本配置包中均不存在");
                                    }
                                }
                            }
                        }
                        newRls.add(r);
                    }
                    cb.put("rules", newRls);
                }
                resolvedBlocks.add(cb);
            }

            if (!itemIssues.isEmpty() || !dependencyIssues.isEmpty()) {
                boolean onlyDependency = itemIssues.isEmpty();
                if (onlyDependency) {
                    dependencyBlockedCount++;
                } else {
                    errorCount++;
                }
                List<String> allIssues = new ArrayList<>(itemIssues);
                allIssues.addAll(dependencyIssues);
                Map<String, Object> errItem = new LinkedHashMap<>();
                errItem.put("tmplCode", tmplCode);
                errItem.put("tmplName", tmplName);
                errItem.put("action", onlyDependency ? "BLOCKED_MISSING_DEPENDENCY" : "ERROR");
                errItem.put("summary", String.join("；", allIssues));
                errItem.put("issues", allIssues);
                itemResults.add(errItem);
                continue;
            }

            Map<String, Object> normalizedIncoming = normalizePortableForFingerprint(tmplCode, tmplName, scopeType,
                    rawTmpl.get("manifest") instanceof Map<?, ?> mm ? (Map<String, Object>) mm : Map.of(),
                    resolvedBlocks, resourceCodeByGid, tmplCodeByGid);
            String incomingHash = computeCanonicalFingerprint(normalizedIncoming);

            // 查找本环境已有模板
            List<Map<String, Object>> existingList;
            if ("COMMON".equals(scopeType)) {
                existingList = jdbcTemplate.queryForList(
                        "SELECT TMPL_GID, TMPL_NAME, LATEST_VERSION_GID, " +
                        "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                        "FROM OOS_PC_RPT_TEMPLATE t WHERE t.TMPL_CODE = ? AND t.SCOPE_TYPE = 'COMMON'",
                        tmplCode);
            } else {
                existingList = jdbcTemplate.queryForList(
                        "SELECT TMPL_GID, TMPL_NAME, LATEST_VERSION_GID, " +
                        "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                        "FROM OOS_PC_RPT_TEMPLATE t WHERE t.TMPL_CODE = ? AND t.SCOPE_TYPE = 'TASK' AND t.OWNER_TASK_GID = ?",
                        tmplCode, effOwnerTask);
            }

            String action;
            String summary;
            Long resultingDraftVerGid = null;
            Long existingTmplGid = null;

            if (existingList.isEmpty()) {
                action = "CREATED_TEMPLATE";
                summary = "目标环境不存在该模板，将新建模板并生成 V1 草稿（不自动发布）";
                createdTemplateCount++;
                if (apply) {
                    Map<String, Object> manifest = buildImportManifest(tmplCode, tmplName, rawTmpl);
                    Map<String, Object> createReq = new LinkedHashMap<>();
                    createReq.put("tmplCode", tmplCode);
                    createReq.put("tmplName", tmplName);
                    createReq.put("scopeType", scopeType);
                    createReq.put("ownerTaskGid", effOwnerTask);
                    createReq.put("reportTitle", manifest.getOrDefault("reportTitle", tmplName));
                    createReq.put("unitInfo", manifest.getOrDefault("unitInfo", "单位：万元"));
                    createReq.put("instructions", manifest.getOrDefault("instructions", ""));
                    createReq.put("blocks", resolvedBlocks);
                    Map<String, Object> created = createTemplate(createReq);
                    resultingDraftVerGid = ((Number) created.get("tmplVersionGid")).longValue();
                    existingTmplGid = ((Number) created.get("tmplGid")).longValue();
                    Map<String, Object> saveReq = new LinkedHashMap<>();
                    saveReq.put("expectedDraftRev", created.get("draftRev"));
                    saveReq.put("manifest", manifest);
                    saveReq.put("blocks", resolvedBlocks);
                    saveDraft(resultingDraftVerGid, saveReq);
                    tmplGidByCode.put(tmplCode, existingTmplGid);
                    tmplCodeByGid.put(existingTmplGid, tmplCode);
                }
            } else {
                Map<String, Object> ex = existingList.get(0);
                existingTmplGid = ((Number) ex.get("TMPL_GID")).longValue();
                Long draftVerGid = ex.get("DRAFT_VER_GID") != null ? ((Number) ex.get("DRAFT_VER_GID")).longValue() : null;
                Long latestVerGid = ex.get("LATEST_VERSION_GID") != null ? ((Number) ex.get("LATEST_VERSION_GID")).longValue() : null;
                Long baselineVerGid = draftVerGid != null ? draftVerGid : latestVerGid;

                boolean sameAsBaseline = false;
                if (baselineVerGid != null) {
                    Map<String, Object> baseDetail = getVersionDetail(baselineVerGid);
                    Map<String, Object> basePortable = toPortableTemplate(baseDetail, resourceCodeByGid, tmplCodeByGid);
                    String baseHash = computeCanonicalFingerprint(basePortable);
                    sameAsBaseline = incomingHash.equals(baseHash);
                }

                if (sameAsBaseline) {
                    action = "SKIPPED_NO_CHANGE";
                    summary = draftVerGid != null
                            ? "与当前已有草稿配置完全一致，无变动已跳过"
                            : "与当前最新发布版配置完全一致，无变动，不生成草稿";
                    resultingDraftVerGid = draftVerGid;
                    skippedNoChangeCount++;
                } else if (draftVerGid != null) {
                    action = "UPDATED_DRAFT";
                    summary = "检测到配置变动，将覆盖更新现有未发布草稿（不影响历史发布版）";
                    resultingDraftVerGid = draftVerGid;
                    updatedDraftCount++;
                    if (apply) {
                        Map<String, Object> manifest = buildImportManifest(tmplCode, tmplName, rawTmpl);
                        Map<String, Object> curDraft = getVersionDetail(draftVerGid);
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", curDraft.get("draftRev"));
                        saveReq.put("manifest", manifest);
                        saveReq.put("blocks", resolvedBlocks);
                        saveDraft(draftVerGid, saveReq);
                    }
                } else {
                    action = "CREATED_DRAFT";
                    summary = "检测到配置变动，将基于最新发布版派生新草稿（待核验后手动发布）";
                    createdDraftCount++;
                    if (apply) {
                        Map<String, Object> newDraft = createDraftFromPublished(existingTmplGid, latestVerGid);
                        resultingDraftVerGid = ((Number) newDraft.get("tmplVersionGid")).longValue();
                        Map<String, Object> manifest = buildImportManifest(tmplCode, tmplName, rawTmpl);
                        Map<String, Object> saveReq = new LinkedHashMap<>();
                        saveReq.put("expectedDraftRev", newDraft.get("draftRev"));
                        saveReq.put("manifest", manifest);
                        saveReq.put("blocks", resolvedBlocks);
                        saveDraft(resultingDraftVerGid, saveReq);
                    }
                }
            }

            satisfiedTmplCodes.add(tmplCode);
            Map<String, Object> resItem = new LinkedHashMap<>();
            resItem.put("tmplGid", existingTmplGid);
            resItem.put("tmplCode", tmplCode);
            resItem.put("tmplName", tmplName);
            resItem.put("blockCount", resolvedBlocks.size());
            resItem.put("action", action);
            resItem.put("draftVersionGid", resultingDraftVerGid);
            resItem.put("summary", summary);
            resItem.put("issues", List.of());
            itemResults.add(resItem);
        }

        if (apply && errorCount > 0) {
            throw new BizException("VALIDATION_ERROR",
                    "配置包存在 " + errorCount + " 张模板校验失败，已回滚本次导入，请先修正后重试");
        }

        if (apply) {
            auditLogService.record(ownerTaskGid, null, null, "TEMPLATE_BUNDLE_IMPORT",
                    "BUNDLE_" + incomingTemplates.size(), null, null, null,
                    Map.of("total", incomingTemplates.size(),
                            "createdTemplateCount", createdTemplateCount,
                            "createdDraftCount", createdDraftCount,
                            "updatedDraftCount", updatedDraftCount,
                            "skippedNoChangeCount", skippedNoChangeCount,
                            "dependencyBlockedCount", dependencyBlockedCount),
                    "跨环境导入模板配置包并应用至草稿");
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("applied", apply);
        resp.put("total", incomingTemplates.size());
        resp.put("createdTemplateCount", createdTemplateCount);
        resp.put("createdDraftCount", createdDraftCount);
        resp.put("updatedDraftCount", updatedDraftCount);
        resp.put("skippedNoChangeCount", skippedNoChangeCount);
        resp.put("dependencyBlockedCount", dependencyBlockedCount);
        resp.put("errorCount", errorCount);
        resp.put("canImport", errorCount == 0);
        resp.put("items", itemResults);
        return resp;
    }

    /**
     * 按包内 {@code sourceTmplCode} 依赖关系对模板做拓扑排序，保证被引用模板先导入。
     * <p>仅包内编码参与排序；引用目标环境已有模板不构成包内依赖。存在环时抛 {@code CIRCULAR_DEPENDENCY}。
     */
    // @feature template-designer
    private List<Map<String, Object>> sortTemplatesByDependency(List<Map<String, Object>> templates) {
        Map<String, Integer> orderByCode = new LinkedHashMap<>();
        for (int i = 0; i < templates.size(); i++) {
            String code = Objects.toString(templates.get(i).get("tmplCode"), "").trim();
            if (!code.isBlank()) orderByCode.putIfAbsent(code, i);
        }
        if (orderByCode.size() <= 1) return templates;

        List<Map<String, Object>> remaining = new ArrayList<>(templates);
        List<Map<String, Object>> ordered = new ArrayList<>(templates.size());
        Set<String> emittedCodes = new HashSet<>();
        while (!remaining.isEmpty()) {
            boolean progressed = false;
            for (int i = 0; i < remaining.size(); i++) {
                Map<String, Object> tmpl = remaining.get(i);
                Set<String> deps = collectPackageDependencies(tmpl, orderByCode.keySet());
                deps.removeAll(emittedCodes);
                if (deps.isEmpty()) {
                    ordered.add(tmpl);
                    String code = Objects.toString(tmpl.get("tmplCode"), "").trim();
                    if (!code.isBlank()) emittedCodes.add(code);
                    remaining.remove(i);
                    progressed = true;
                    i--;
                }
            }
            if (!progressed) {
                List<String> cycleCodes = remaining.stream()
                        .map(t -> Objects.toString(t.get("tmplCode"), "")).toList();
                throw new BizException("CIRCULAR_DEPENDENCY",
                        "配置包模板存在循环依赖，无法确定导入顺序: " + String.join(" -> ", cycleCodes));
            }
        }
        return ordered;
    }

    /** 收集单个模板对包内其他模板编码的直接依赖（仅 EXTERNAL_TEMPLATE 来源且编码属于本包）。 */
    // @feature template-designer
    private Set<String> collectPackageDependencies(Map<String, Object> tmpl, Set<String> packageCodes) {
        Set<String> deps = new LinkedHashSet<>();
        if (!(tmpl.get("blocks") instanceof List<?> blocks)) return deps;
        for (Object bObj : blocks) {
            if (!(bObj instanceof Map<?, ?> block)) continue;
            if (!(block.get("rules") instanceof List<?> rules)) continue;
            for (Object rObj : rules) {
                if (!(rObj instanceof Map<?, ?> rule)) continue;
                if (!(rule.get("expression") instanceof Map<?, ?> expr)) continue;
                if (!(expr.get("sources") instanceof List<?> sources)) continue;
                for (Object sObj : sources) {
                    if (!(sObj instanceof Map<?, ?> source)) continue;
                    if (!"EXTERNAL_TEMPLATE".equals(source.get("sourceKind"))) continue;
                    String code = Objects.toString(source.get("sourceTmplCode"), "").trim();
                    if (!code.isBlank() && packageCodes.contains(code)) deps.add(code);
                }
            }
        }
        return deps;
    }

    private Long resolveExportVersionGid(Long tmplGid, String sourceMode) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT LATEST_VERSION_GID, " +
                "(SELECT MAX(v.TMPL_VERSION_GID) FROM OOS_PC_RPT_TMPL_VERSION v WHERE v.TMPL_GID = t.TMPL_GID AND v.VERSION_STATE = 'DRAFT') AS DRAFT_VER_GID " +
                "FROM OOS_PC_RPT_TEMPLATE t WHERE t.TMPL_GID = ?", tmplGid);
        if (rows.isEmpty()) return null;
        Long latest = rows.get(0).get("LATEST_VERSION_GID") != null ? ((Number) rows.get(0).get("LATEST_VERSION_GID")).longValue() : null;
        Long draft = rows.get(0).get("DRAFT_VER_GID") != null ? ((Number) rows.get(0).get("DRAFT_VER_GID")).longValue() : null;
        if ("PREFER_DRAFT".equals(sourceMode)) {
            return draft != null ? draft : latest;
        }
        if ("LATEST_PUBLISHED".equals(sourceMode)) {
            if (latest == null) {
                throw new BizException("VALIDATION_ERROR", "模板 " + tmplGid + " 尚无已发布版本，请切换为“优先导出当前草稿”或先发布");
            }
            return latest;
        }
        return latest != null ? latest : draft;
    }

    private Map<Long, String> loadResourceCodeMap() {
        Map<Long, String> map = new HashMap<>();
        jdbcTemplate.query("SELECT RESOURCE_GID, RESOURCE_CODE FROM OOS_PC_RPT_RESOURCE", rs -> {
            map.put(rs.getLong("RESOURCE_GID"), rs.getString("RESOURCE_CODE"));
        });
        return map;
    }

    private Map<String, Long> loadResourceGidByCodeMap() {
        Map<String, Long> map = new HashMap<>();
        jdbcTemplate.query("SELECT RESOURCE_GID, RESOURCE_CODE FROM OOS_PC_RPT_RESOURCE WHERE IS_ENABLED = 1", rs -> {
            map.put(rs.getString("RESOURCE_CODE"), rs.getLong("RESOURCE_GID"));
        });
        return map;
    }

    private Map<Long, String> loadTemplateCodeMap() {
        Map<Long, String> map = new HashMap<>();
        jdbcTemplate.query("SELECT TMPL_GID, TMPL_CODE FROM OOS_PC_RPT_TEMPLATE", rs -> {
            map.put(rs.getLong("TMPL_GID"), rs.getString("TMPL_CODE"));
        });
        return map;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toPortableTemplate(Map<String, Object> detail,
                                                   Map<Long, String> resourceCodeByGid,
                                                   Map<Long, String> tmplCodeByGid) {
        String tmplCode = String.valueOf(detail.get("tmplCode"));
        String tmplName = String.valueOf(detail.get("tmplName"));
        String scopeType = String.valueOf(detail.getOrDefault("scopeType", "COMMON"));
        Map<String, Object> manifest = detail.get("manifest") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        List<Map<String, Object>> blocks = detail.get("blocks") instanceof List<?> bl
                ? (List<Map<String, Object>>) bl : List.of();
        Map<String, Object> portable = normalizePortableForFingerprint(
                tmplCode, tmplName, scopeType, manifest, blocks, resourceCodeByGid, tmplCodeByGid);
        portable.put("sourceVersionNo", detail.get("versionNo"));
        portable.put("sourceVersionState", detail.get("versionState"));
        return portable;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> normalizePortableForFingerprint(String tmplCode, String tmplName, String scopeType,
                                                                Map<String, Object> rawManifest,
                                                                List<Map<String, Object>> rawBlocks,
                                                                Map<Long, String> resourceCodeByGid,
                                                                Map<Long, String> tmplCodeByGid) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("tmplCode", tmplCode);
        manifest.put("tmplName", tmplName);
        manifest.put("reportTitle", rawManifest.getOrDefault("reportTitle", tmplName));
        manifest.put("unitInfo", rawManifest.getOrDefault("unitInfo", "单位：万元"));
        manifest.put("instructions", rawManifest.getOrDefault("instructions", ""));

        List<Map<String, Object>> normBlocks = new ArrayList<>();
        for (Map<String, Object> b : rawBlocks) {
            Map<String, Object> nb = new LinkedHashMap<>();
            String tableType = String.valueOf(b.getOrDefault("tableType", "DIMENSION"));
            String storageMode = String.valueOf(b.getOrDefault("storageMode",
                    "DIMENSION".equals(tableType) ? "DIM_JSON" : ("QUERY".equals(tableType) ? "QUERY_ONLY" : "DTL_JSON")));
            nb.put("blockKey", String.valueOf(b.getOrDefault("blockKey", "BLK_MAIN")));
            nb.put("blockName", String.valueOf(b.getOrDefault("blockName", nb.get("blockKey"))));
            nb.put("tableType", tableType);
            nb.put("storageMode", storageMode);
            nb.put("businessType", String.valueOf(b.getOrDefault("businessType", tableType)));

            String resCode = b.get("resourceCode") != null && !b.get("resourceCode").toString().isBlank()
                    ? b.get("resourceCode").toString().trim()
                    : (b.get("resourceGid") != null ? resourceCodeByGid.get(Long.parseLong(b.get("resourceGid").toString())) : null);
            nb.put("resourceCode", resCode);
            nb.put("matchFields", b.get("matchFields") instanceof List<?> mf ? mf.stream().map(Object::toString).toList() : List.of());

            Map<String, Object> agg = b.get("unitAggregation") instanceof Map<?, ?> am
                    ? new LinkedHashMap<>((Map<String, Object>) am) : new LinkedHashMap<>(Map.of("enabled", false));
            nb.put("unitAggregation", agg);
            nb.put("reportInfo", b.get("reportInfo") instanceof Map<?, ?> rm ? new LinkedHashMap<>((Map<String, Object>) rm) : Map.of());
            if (b.get("queryConfig") instanceof Map<?, ?> qm) {
                nb.put("queryConfig", new LinkedHashMap<>((Map<String, Object>) qm));
            }
            if (b.get("queryInterface") instanceof Map<?, ?> qim) {
                nb.put("queryInterface", new LinkedHashMap<>((Map<String, Object>) qim));
            }
            if (b.get("layout") instanceof Map<?, ?> lm && !lm.isEmpty()) {
                nb.put("layout", new LinkedHashMap<>((Map<String, Object>) lm));
            }

            List<Map<String, Object>> normFields = new ArrayList<>();
            if (b.get("fields") instanceof List<?> fl) {
                for (Object fo : fl) {
                    if (!(fo instanceof Map<?, ?> fm)) continue;
                    Map<String, Object> nf = deepCopyMap((Map<String, Object>) fm);
                    nf.remove("sortNo");
                    nf.remove("physicalLocked");
                    normFields.add(nf);
                }
            }
            nb.put("fields", normFields);

            List<Map<String, Object>> normItems = new ArrayList<>();
            if ("DIMENSION".equals(tableType) && b.get("items") instanceof List<?> il) {
                for (Object io : il) {
                    if (!(io instanceof Map<?, ?> im)) continue;
                    Map<String, Object> ni = new LinkedHashMap<>();
                    ni.put("itemKey", im.get("itemKey"));
                    ni.put("itemCode", im.get("itemCode"));
                    ni.put("itemName", im.get("itemName"));
                    Map<String, Object> attrs = im.get("attrs") instanceof Map<?, ?> am ? new LinkedHashMap<>((Map<String, Object>) am) : new LinkedHashMap<>();
                    if (im.get("itemName") != null) attrs.put("itemName", im.get("itemName"));
                    attrs.remove("itemCode");
                    ni.put("attrs", attrs);
                    ni.put("cellConfig", im.get("cellConfig") instanceof Map<?, ?> cm ? deepCopyMap((Map<String, Object>) cm) : Map.of());
                    normItems.add(ni);
                }
            }
            nb.put("items", normItems);

            List<Map<String, Object>> normRules = new ArrayList<>();
            if (b.get("rules") instanceof List<?> rl) {
                for (Object ro : rl) {
                    if (!(ro instanceof Map<?, ?> rm)) continue;
                    Map<String, Object> nr = deepCopyMap((Map<String, Object>) rm);
                    nr.remove("ruleGid");
                    nr.remove("sortNo");
                    if (nr.get("expression") instanceof Map<?, ?> em && em.get("sources") instanceof List<?> srcs) {
                        for (Object so : srcs) {
                            if (so instanceof Map<?, ?> sm && "EXTERNAL_TEMPLATE".equals(sm.get("sourceKind"))) {
                                Map<String, Object> sMap = (Map<String, Object>) sm;
                                if (sMap.get("sourceTmplGid") != null && (sMap.get("sourceTmplCode") == null || sMap.get("sourceTmplCode").toString().isBlank())) {
                                    String sc = tmplCodeByGid.get(Long.parseLong(sMap.get("sourceTmplGid").toString()));
                                    if (sc != null) sMap.put("sourceTmplCode", sc);
                                }
                                sMap.remove("sourceTmplGid");
                            }
                        }
                    }
                    normRules.add(nr);
                }
            }
            nb.put("rules", normRules);

            List<Map<String, Object>> normPlans = new ArrayList<>();
            if (b.get("fetchPlans") instanceof List<?> pl) {
                for (Object po : pl) {
                    if (!(po instanceof Map<?, ?> pm)) continue;
                    Map<String, Object> np = deepCopyMap((Map<String, Object>) pm);
                    String fpResCode = np.get("resourceCode") != null && !np.get("resourceCode").toString().isBlank()
                            ? np.get("resourceCode").toString().trim()
                            : (np.get("resourceGid") != null ? resourceCodeByGid.get(Long.parseLong(np.get("resourceGid").toString())) : null);
                    np.put("resourceCode", fpResCode);
                    np.remove("fetchPlanGid");
                    np.remove("resourceGid");
                    np.remove("resourceName");
                    normPlans.add(np);
                }
            }
            nb.put("fetchPlans", normPlans);
            normBlocks.add(nb);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tmplCode", tmplCode);
        out.put("tmplName", tmplName);
        out.put("scopeType", scopeType);
        out.put("manifest", manifest);
        out.put("blocks", normBlocks);
        return out;
    }

    public String computeCanonicalFingerprint(Map<String, Object> portableTmpl) {
        Map<String, Object> core = new LinkedHashMap<>();
        core.put("tmplCode", portableTmpl.get("tmplCode"));
        core.put("tmplName", portableTmpl.get("tmplName"));
        core.put("scopeType", portableTmpl.getOrDefault("scopeType", "COMMON"));
        core.put("manifest", portableTmpl.getOrDefault("manifest", Map.of()));
        core.put("blocks", portableTmpl.getOrDefault("blocks", List.of()));
        return JsonUtils.sha256(canonicalizeForHash(core));
    }

    private Object canonicalizeForHash(Object val) {
        if (val == null) return null;
        if (val instanceof Map<?, ?> m) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() == null) continue;
                String k = String.valueOf(e.getKey());
                Object cv = canonicalizeForHash(e.getValue());
                if (cv != null) {
                    sorted.put(k, cv);
                }
            }
            return sorted;
        }
        if (val instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object item : list) {
                out.add(canonicalizeForHash(item));
            }
            return out;
        }
        if (val instanceof Number n) {
            // 统一数值比较（如 2 与 2L、2.0 与 2）：BigDecimal 规范化，彻底移除 double 浮点转换
            java.math.BigDecimal bd = (n instanceof java.math.BigDecimal b)
                    ? b
                    : new java.math.BigDecimal(n.toString());
            return bd.stripTrailingZeros();
        }
        return val;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extractPortableTemplates(Map<String, Object> bundle) {
        if (bundle.get("templates") instanceof List<?> list) {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) continue;
                Map<String, Object> tm = (Map<String, Object>) m;
                if (tm.get("versions") instanceof List<?> vers && !vers.isEmpty() && tm.get("blocks") == null) {
                    // 兼容 T1 交接包格式
                    Map<String, Object> v0 = (Map<String, Object>) vers.get(0);
                    String code = tm.get("id") != null ? tm.get("id").toString() : String.valueOf(tm.getOrDefault("code", ""));
                    String name = tm.get("name") != null ? tm.get("name").toString() : code;
                    List<Map<String, Object>> blks = buildBlocksFromT1(code, name, tm, v0);
                    Map<String, Object> converted = new LinkedHashMap<>();
                    converted.put("tmplCode", code);
                    converted.put("tmplName", name);
                    converted.put("scopeType", "COMMON");
                    converted.put("manifest", Map.of(
                            "tmplCode", code,
                            "tmplName", name,
                            "reportTitle", v0.getOrDefault("reportTitle", name),
                            "unitInfo", v0.getOrDefault("unitInfo", "单位：万元"),
                            "instructions", v0.getOrDefault("instructions", "")
                    ));
                    converted.put("blocks", blks);
                    out.add(converted);
                } else {
                    out.add(tm);
                }
            }
            return out;
        }
        if (bundle.get("tmplCode") != null && bundle.get("blocks") instanceof List<?>) {
            return List.of(bundle);
        }
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildImportManifest(String tmplCode, String tmplName, Map<String, Object> rawTmpl) {
        Map<String, Object> manifest = rawTmpl.get("manifest") instanceof Map<?, ?> mm
                ? new LinkedHashMap<>((Map<String, Object>) mm) : new LinkedHashMap<>();
        manifest.put("tmplCode", tmplCode);
        manifest.put("tmplName", tmplName);
        manifest.putIfAbsent("reportTitle", tmplName);
        manifest.putIfAbsent("unitInfo", "单位：万元");
        manifest.putIfAbsent("instructions", "");
        return manifest;
    }

    private Object copyDefinition(Object value) {
        if (value instanceof Map<?, ?> source) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            source.forEach((key, item) -> copy.put(key, copyDefinition(item)));
            return copy;
        }
        if (value instanceof List<?> source) {
            List<Object> copy = new ArrayList<>(source.size());
            source.forEach(item -> copy.add(copyDefinition(item)));
            return copy;
        }
        if (value instanceof HeaderAssembler.AssembledHeader header) {
            return JsonUtils.mapper().convertValue(header, HeaderAssembler.AssembledHeader.class);
        }
        return value;
    }

    private Map<String, Object> deepCopyMap(Map<String, Object> src) {
        return JsonUtils.parseMap(JsonUtils.toJson(src));
    }

    private String reqString(Map<String, Object> m, String k, String errMsg) {
        Object v = m.get(k);
        if (v == null || v.toString().isBlank()) {
            throw new BizException("VALIDATION_ERROR", errMsg);
        }
        return v.toString().trim();
    }
}
