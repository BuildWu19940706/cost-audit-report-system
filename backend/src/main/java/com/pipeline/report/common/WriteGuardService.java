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
        private boolean allowProxyFill;
        private boolean queryOnly;
    }

    /**
     * 加载资料实例的完整运行上下文快照（含当前审批轮次、整版本/单表冻结状态、绑定状态与查询类判定）。
     * <ul>
     *   <li>冻结优先级（AT66）：单表冻结 {@code instFrozen} 优先；整版本冻结 {@code verFrozen} 可被单表重开标记
     *       {@code freezeOverride} 豁免，即 {@code effectiveFrozen = instFrozen || (verFrozen && !freezeOverride)}。</li>
     *   <li>只读查询类判定：{@code queryOnly} 为 {@code true} 当且仅当模板存在数据块且全部为 {@code QUERY} 类型。</li>
     * </ul>
     *
     * @param relUnitGid 资料实例主键（OOS_PC_SOURCE_IND_REL_UNIT.REL_UNIT_GID）
     * @return 资料实例上下文快照
     * @throws BizException 当资料实例不存在时抛出 {@code NOT_FOUND}
     */
    public InstanceContext loadContext(Long relUnitGid) {
        List<InstanceContext> list = jdbcTemplate.query(
                "SELECT u.REL_UNIT_GID, u.TASK_GID, u.DATA_VERSION_GID, u.SOURCE_INDEX_GID, u.SOURCE_COMP_ID, " +
                "u.TMPL_VERSION_GID, u.BINDING_REV, u.DATA_REV, u.CURRENT_ROUND_GID, u.IS_FROZEN AS INST_FROZEN, " +
                "COALESCE(u.FREEZE_OVERRIDE, 0) AS FREEZE_OVERRIDE, COALESCE(u.BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE, " +
                "u.BLOCK_STATE_JSON, " +
                "r.PROCESS_NODE, r.ROUND_STATE, r.REPORT_BASIS, r.ROUND_REV, " +
                "COALESCE(ve.IS_FROZEN, 0) AS VER_FROZEN, COALESCE(ve.COPY_STATE, 'READY') AS COPY_STATE, " +
                "b.BINDING_GID, b.BINDING_STATE, b.TMPL_VERSION_GID AS B_TMPL_VER, b.BINDING_REV AS B_REV, b.REQUIRE_VALIDATION, b.ALLOW_PROXY_FILL " +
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
                            .allowProxyFill(rs.getObject("ALLOW_PROXY_FILL") == null || rs.getInt("ALLOW_PROXY_FILL") == 1)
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
        return requireWritable(relUnitGid, menuCode, expectedDataRev, expectedBindingRev, false);
    }

    // @feature fill-workspace @rule AT80
    /**
     * 检查写权限（支持上级单位代填下级单位数据），校验任务/范围/绑定/冻结/节点/乐观锁。
     * <p>
     * {@code guardProxyFill} 为 {@code true} 时追加“禁止上级代填下级”校验（AT80），
     * 仅数据填写类入口传入；提报、公式重算、汇总等办理/自动计算入口保持 {@code false} 不受影响。
     */
    public InstanceContext requireWritable(Long relUnitGid, String menuCode, Integer expectedDataRev, Integer expectedBindingRev, boolean guardProxyFill) {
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

        // 2~5. 校验任务有效未归档、任务范围下发未锁定、资料范围有效及绑定版本一致
        requireTaskAndBindingActive(ctx);

        // 5.1 上级代填下级数据开关校验（AT80）：仅在绑定有效后判定，避免无绑定实例被误报为禁代填；
        //     仅数据填写类入口开启，目标非本单位（即上级代填下级）且绑定已禁止代填时拦截。
        if (guardProxyFill && !ctx.isAllowProxyFill() && !user.getCompId().equals(ctx.getSourceCompId())) {
            throw new BizException("PROXY_FILL_FORBIDDEN", "该目录资料已禁止上级代填下级数据");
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

    /**
     * 校验资料所属监审任务未停用/未归档、单位已下发且未被锁定、处于有效资料编报范围，且绑定状态为 READY 且模板版本一致。
     * 供数据写入守卫及整表审批/撤回流转共用，防止已归档/已锁定或换版中的资料继续办理。
     *
     * @param ctx 已加载的资料实例上下文
     */
    public void requireTaskAndBindingActive(InstanceContext ctx) {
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
            throw new BizException("BINDING_CHANGED", "任务资料绑定正在换版准备中，暂不可操作");
        }
        if (ctx.getBindingTmplVersionGid() == null || !ctx.getBindingTmplVersionGid().equals(ctx.getTmplVersionGid())) {
            throw new BizException("BINDING_CHANGED", "实例模板版本与任务绑定不一致，请刷新重试");
        }
    }

    /**
     * 校验当前登录用户对目标资料实例具备只读权限（仅允许查看本单位及下属单位数据）。
     *
     * @param relUnitGid 资料实例主键
     * @return 资料实例上下文快照
     * @throws BizException 非管辖单位时抛出 {@code FORBIDDEN}
     */
    public InstanceContext requireReadable(Long relUnitGid) {
        InstanceContext ctx = loadContext(relUnitGid);
        CurrentUser user = UserContext.require();
        if (!orgAdapter.isSelfOrDescendant(user.getCompId(), ctx.getSourceCompId())) {
            throw new BizException("FORBIDDEN", "无权查看非本单位及下属单位的数据: " + ctx.getSourceCompId());
        }
        return ctx;
    }
}
