package com.pipeline.report.common;

import com.pipeline.report.adapter.MenuAuthAdapter;
import com.pipeline.report.adapter.OrgAdapter;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 统一写入与办理前置守卫：所有手填、导入、取数、计算、汇总、无业务声明入口强制共用。
 */
@Service
@RequiredArgsConstructor
public class WriteGuardService {

    public static final Set<String> WRITABLE_NODES = Set.of("DRAFT", "MGMT_FILL", "LEGAL_FILL");

    private final JdbcTemplate jdbcTemplate;
    private final MenuAuthAdapter authAdapter;
    private final OrgAdapter orgAdapter;

    @Data
    @Builder
    @AllArgsConstructor
    public static class InstanceContext {
        private Long relUnitGid;
        private Long taskGid;
        private Long dataVersionGid;
        private Long sourceIndexGid;
        private String sourceCompId;
        private Long tmplVersionGid;
        private Integer bindingRev;
        private Integer dataRev;
        private Long currentRoundGid;
        private String processNode;
        private String roundState;
        private String reportBasis;
        private Integer roundRev;
        private boolean instanceFrozen;
        private boolean versionFrozen;
        private boolean freezeOverride;
        private boolean effectiveFrozen;
        private String businessState;
        private Map<String, Object> blockState;
        private Long bindingGid;
        private String bindingState;
        private Long bindingTmplVersionGid;
        private Integer latestBindingRev;
        private boolean requireValidation;
        private boolean queryOnly;
    }

    public InstanceContext loadContext(Long relUnitGid) {
        List<InstanceContext> list = jdbcTemplate.query(
                "SELECT u.REL_UNIT_GID, u.TASK_GID, u.DATA_VERSION_GID, u.SOURCE_INDEX_GID, u.SOURCE_COMP_ID, " +
                "u.TMPL_VERSION_GID, u.BINDING_REV, u.DATA_REV, u.CURRENT_ROUND_GID, u.IS_FROZEN AS INST_FROZEN, " +
                "COALESCE(u.FREEZE_OVERRIDE, 0) AS FREEZE_OVERRIDE, COALESCE(u.BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE, " +
                "u.BLOCK_STATE_JSON, " +
                "r.PROCESS_NODE, r.ROUND_STATE, r.REPORT_BASIS, r.ROUND_REV, " +
                "COALESCE(ve.IS_FROZEN, 0) AS VER_FROZEN, COALESCE(ve.COPY_STATE, 'READY') AS COPY_STATE, " +
                "b.BINDING_GID, b.BINDING_STATE, b.TMPL_VERSION_GID AS B_TMPL_VER, b.BINDING_REV AS B_REV, b.REQUIRE_VALIDATION " +
                "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID " +
                "LEFT JOIN OOS_PC_RPT_VERSION_EXT ve ON u.DATA_VERSION_GID = ve.DATA_VERSION_GID " +
                "LEFT JOIN OOS_PC_RPT_TASK_BINDING b ON u.TASK_GID = b.TASK_GID AND u.SOURCE_INDEX_GID = b.SOURCE_INDEX_GID " +
                "WHERE u.REL_UNIT_GID = ?",
                (rs, i) -> {
                    boolean instFrozen = rs.getInt("INST_FROZEN") == 1;
                    boolean verFrozen = rs.getInt("VER_FROZEN") == 1;
                    boolean override = rs.getInt("FREEZE_OVERRIDE") == 1;
                    boolean effFrozen = instFrozen || (verFrozen && !override);
                    long tmplVerGid = rs.getLong("TMPL_VERSION_GID");
                    List<String> blockTypes = jdbcTemplate.queryForList(
                            "SELECT TABLE_TYPE FROM OOS_PC_RPT_TMPL_BLOCK WHERE TMPL_VERSION_GID = ?",
                            String.class, tmplVerGid);
                    boolean queryOnly = !blockTypes.isEmpty() && blockTypes.stream().allMatch("QUERY"::equals);
                    return InstanceContext.builder()
                            .relUnitGid(rs.getLong("REL_UNIT_GID"))
                            .taskGid(rs.getLong("TASK_GID"))
                            .dataVersionGid(rs.getLong("DATA_VERSION_GID"))
                            .sourceIndexGid(rs.getLong("SOURCE_INDEX_GID"))
                            .sourceCompId(rs.getString("SOURCE_COMP_ID"))
                            .tmplVersionGid(tmplVerGid)
                            .bindingRev(rs.getInt("BINDING_REV"))
                            .dataRev(rs.getInt("DATA_REV"))
                            .currentRoundGid(rs.getObject("CURRENT_ROUND_GID") != null ? rs.getLong("CURRENT_ROUND_GID") : null)
                            .processNode(rs.getString("PROCESS_NODE") != null ? rs.getString("PROCESS_NODE") : "DRAFT")
                            .roundState(rs.getString("ROUND_STATE") != null ? rs.getString("ROUND_STATE") : "OPEN")
                            .reportBasis(rs.getString("REPORT_BASIS"))
                            .roundRev(rs.getObject("ROUND_REV") != null ? rs.getInt("ROUND_REV") : 1)
                            .instanceFrozen(instFrozen)
                            .versionFrozen(verFrozen)
                            .freezeOverride(override)
                            .effectiveFrozen(effFrozen)
                            .businessState(rs.getString("BUSINESS_STATE"))
                            .blockState(JsonUtils.parseMap(rs.getString("BLOCK_STATE_JSON")))
                            .bindingGid(rs.getObject("BINDING_GID") != null ? rs.getLong("BINDING_GID") : null)
                            .bindingState(rs.getString("BINDING_STATE"))
                            .bindingTmplVersionGid(rs.getObject("B_TMPL_VER") != null ? rs.getLong("B_TMPL_VER") : null)
                            .latestBindingRev(rs.getObject("B_REV") != null ? rs.getInt("B_REV") : null)
                            .requireValidation(!queryOnly && rs.getInt("REQUIRE_VALIDATION") == 1)
                            .queryOnly(queryOnly)
                            .build();
                },
                relUnitGid
        );
        if (list.isEmpty()) {
            throw new BizException("NOT_FOUND", "报表资料实例不存在: " + relUnitGid);
        }
        return list.get(0);
    }

    /**
     * 检查写权限（支持上级单位代填下级单位数据），校验任务/范围/绑定/冻结/节点/乐观锁。
     */
    public InstanceContext requireWritable(Long relUnitGid, String menuCode, Integer expectedDataRev, Integer expectedBindingRev) {
        authAdapter.requireMenu(menuCode);
        InstanceContext ctx = loadContext(relUnitGid);
        CurrentUser user = UserContext.require();

        // 0. 查询类资料禁止任何写入、取数、汇总或提报操作
        if (ctx.isQueryOnly()) {
            throw new BizException("FORBIDDEN", "查询类资料仅支持只读查询与导出，不支持写入、取数、汇总或提报操作");
        }

        // 1. 管辖单位校验（允许本单位及下级单位代填）
        if (!orgAdapter.isSelfOrDescendant(user.getCompId(), ctx.getSourceCompId())) {
            throw new BizException("FORBIDDEN", "无权操作非本单位及下属单位的数据: " + ctx.getSourceCompId());
        }

        // 2. 任务有效且未归档
        Integer validTask = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_AUDIT_TASKS WHERE TASK_GID = ? AND IS_ENABLED = 1 AND IS_DELETE = 0 AND ARCHIVAL_STATUS = 0",
                Integer.class, ctx.getTaskGid());
        if (validTask == null || validTask == 0) {
            throw new BizException("CONTEXT_MISMATCH", "监审任务不存在、已停用或已归档");
        }

        // 3. 任务下发与未锁定校验
        Integer taskScopeOk = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM OOS_PC_AUDIT_TASK_SCOPE WHERE TASK_GID = ? AND SOURCE_COMP_ID = ? AND IS_PUBLISH = 1 AND IS_DELETE = 0 AND IS_LOCKED = 0",
                Integer.class, ctx.getTaskGid(), ctx.getSourceCompId());
        if (taskScopeOk == null || taskScopeOk == 0) {
            throw new BizException("FORBIDDEN", "该编报单位未下发或已被任务锁定: " + ctx.getSourceCompId());
        }

        // 4. 资料编报单位范围校验
        if (ctx.getBindingGid() != null) {
            Integer matScopeOk = jdbcTemplate.queryForObject(
                    "SELECT COUNT(1) FROM OOS_PC_RPT_MATERIAL_SCOPE WHERE BINDING_GID = ? AND SOURCE_COMP_ID = ? AND IS_ACTIVE = 1",
                    Integer.class, ctx.getBindingGid(), ctx.getSourceCompId());
            if (matScopeOk == null || matScopeOk == 0) {
                throw new BizException("FORBIDDEN", "该单位不在本资料有效编报范围内: " + ctx.getSourceCompId());
            }
        }

        // 5. 绑定与模板版本一致性
        if (!"READY".equals(ctx.getBindingState())) {
            throw new BizException("BINDING_CHANGED", "任务资料绑定正在换版准备中，暂不可写入");
        }
        if (ctx.getBindingTmplVersionGid() == null || !ctx.getBindingTmplVersionGid().equals(ctx.getTmplVersionGid())) {
            throw new BizException("BINDING_CHANGED", "实例模板版本与任务绑定不一致，请刷新重试");
        }

        // 6. 冻结校验（支持 AT66 冻结版本下单表重开）
        if (ctx.isEffectiveFrozen()) {
            throw new BizException("FROZEN", "当前资料或所属数据版本已冻结，禁止写入（如需修改请先单独重开本表）");
        }

        // 7. 流程节点可写校验（AT18: 审核/复核/办结阶段全块只读）
        if (!WRITABLE_NODES.contains(ctx.getProcessNode())) {
            throw new BizException("NODE_READONLY", "当前整表审批节点 [" + ctx.getProcessNode() + "] 只读，禁止修改任何数据块");
        }

        // 8. 并发乐观锁校验
        if (expectedBindingRev != null && !expectedBindingRev.equals(ctx.getBindingRev())) {
            throw new BizException("BINDING_CHANGED", "模板绑定版本已变更，请刷新页面", null, true);
        }
        if (expectedDataRev != null && !expectedDataRev.equals(ctx.getDataRev())) {
            throw new BizException("REV_CONFLICT", "数据已被其他用户更新（当前修订 " + ctx.getDataRev() + "），请刷新后重试", null, true);
        }

        return ctx;
    }

    public InstanceContext requireReadable(Long relUnitGid) {
        InstanceContext ctx = loadContext(relUnitGid);
        CurrentUser user = UserContext.require();
        if (!orgAdapter.isSelfOrDescendant(user.getCompId(), ctx.getSourceCompId())) {
            throw new BizException("FORBIDDEN", "无权查看非本单位及下属单位的数据: " + ctx.getSourceCompId());
        }
        return ctx;
    }
}
