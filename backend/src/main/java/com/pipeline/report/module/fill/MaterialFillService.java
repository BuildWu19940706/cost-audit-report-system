package com.pipeline.report.module.fill;

import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.*;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.fill.application.*;
import com.pipeline.report.module.fill.domain.CellConstraintValidator;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.fill.infra.EntityDataRepository;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/**
 * 填报域兼容门面服务（只读列表/详情/全块/多单位视图已迁入 {@code module.query.application.WorkspaceQueryService}，
 * 本类仅保留写用例与行加载委托，彻底解除对 {@code module.approval} / {@code module.task} / {@code module.fetch} 的依赖）。
 */
@Service
@RequiredArgsConstructor
public class MaterialFillService {

    private final JdbcTemplate jdbcTemplate;
    private final WriteGuardService writeGuard;
    private final TemplateFacade templateFacade;
    private final OrgAdapter orgAdapter;
    private final PeriodResolver periodResolver;

    @Autowired private SaveBlockUseCase single;
    @Autowired private SaveMultiOrgUseCase multi;
    @Autowired private InstanceStateUseCase state;
    @Autowired private FillDataFacade data;
    @Autowired private EntityDataRepository entities;

    /**
     * 多单位协同编辑保存（支持修改与删除已有数据，严禁新增行；任一涉改单位不可写或版本冲突则整次原子回滚）。
     */
    // @feature fill-workspace @rule AT73
    public Map<String, Object> saveMultiOrgBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        return multi.saveMultiOrgBlockData(relUnitGid, blockKey, req);
    }

    /** 供 Wave 3 T15 切换前的 ExcelService 过渡调用：按管辖单位与筛选条件加载多单位明细行。 */
    // @feature fill-workspace @rule AT68
    public List<Map<String, Object>> loadMultiOrgFilteredRows(Long relUnitGid, String blockKey, String periodKey,
                                                              List<String> compIds, Map<String, Object> filters) {
        var ctx = writeGuard.requireReadable(relUnitGid);
        return loadMultiOrgFilteredRows(ctx, blockKey, periodKey, selectedCompanies(ctx, compIds), filters);
    }

    private List<String> selectedCompanies(WriteGuardService.InstanceContext ctx, List<String> compIds) {
        if (compIds == null || compIds.isEmpty()) return List.of(ctx.getSourceCompId());
        return compIds.stream().distinct().toList();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadMultiOrgFilteredRows(WriteGuardService.InstanceContext ctx, String blockKey,
                                                               String periodKey, List<String> targetComps, Map<String, Object> filters) {
        Map<String, Object> tmplDef = templateFacade.getVersionDefinition(ctx.getTmplVersionGid()).toLegacyMap();
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        Map<String, Object> block = blocks.stream()
                .filter(b -> blockKey.equals(b.get("blockKey")))
                .findFirst().orElseThrow(() -> new BizException("NOT_FOUND", "数据块不存在: " + blockKey));

        CurrentUser curUser = UserContext.require();
        Map<String, String> allowedNames = new LinkedHashMap<>();
        for (OrgAdapter.OrgNode o : orgAdapter.listSelfAndDescendants(curUser.getCompId())) {
            allowedNames.put(o.getCompId(), o.getCompName());
        }
        for (String c : targetComps) {
            if (!allowedNames.containsKey(c)) {
                throw new BizException("FORBIDDEN", "无权查看非管辖单位数据: " + c);
            }
        }
        String effPeriod = periodResolver.normalize(periodResolver.resolve(ctx.getRelUnitGid()), periodKey, false);
        List<Map<String, Object>> mergedRows = new ArrayList<>();
        var fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());
        for (String cid : targetComps) {
            List<Long> rels = jdbcTemplate.queryForList(
                    "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                    Long.class, ctx.getTaskGid(), ctx.getDataVersionGid(), ctx.getSourceIndexGid(), cid);
            if (rels.isEmpty()) continue;
            Map<String, Object> loaded = loadBlockRows(rels.get(0), block, effPeriod, 1, Integer.MAX_VALUE);
            List<Map<String, Object>> rows = (List<Map<String, Object>>) loaded.getOrDefault("rows", List.of());
            for (Map<String, Object> r : rows) {
                if (filters != null && !filters.isEmpty() && !matchesFilters((Map<?, ?>) r.get("values"), fields, filters)) continue;
                Map<String, Object> copy = new LinkedHashMap<>(r);
                copy.put("sourceCompId", cid);
                copy.put("sourceCompName", allowedNames.get(cid));
                copy.put("relUnitGid", rels.get(0));
                mergedRows.add(copy);
            }
        }
        return mergedRows;
    }

    private boolean matchesFilters(Map<?, ?> values, List<Map<String, Object>> fields, Map<String, Object> filters) {
        for (var field : fields) {
            String code = String.valueOf(field.get("fieldCode"));
            Object value = values.get(code);
            if ("RANGE".equals(field.get("queryMode"))) {
                String min = Objects.toString(filters.get(code + "_min"), "").trim();
                String max = Objects.toString(filters.get(code + "_max"), "").trim();
                if (min.isEmpty() && max.isEmpty()) continue;
                try {
                    BigDecimal number = DecimalUtils.parse(value);
                    if (number == null) return false;
                    if (!min.isEmpty() && number.compareTo(new BigDecimal(min)) < 0) return false;
                    if (!max.isEmpty() && number.compareTo(new BigDecimal(max)) > 0) return false;
                } catch (NumberFormatException invalidNumber) {
                    return false;
                }
            } else {
                String filter = Objects.toString(filters.get(code), "");
                if (filter.isEmpty()) continue;
                String actual = Objects.toString(value, "");
                if ("LIKE".equals(field.get("queryMode"))) {
                    if (!actual.toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT))) return false;
                } else if (!actual.equals(filter)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 复核并沿用复制版本的当前汇总值与人工调整（F-09）。
     */
    public Map<String, Object> reviewCopiedAggregation(Long relUnitGid) {
        return state.reviewCopiedAggregation(relUnitGid);
    }

    /**
     * 分块保存业务数据（F03～F06 / F09 / AT09 / AT22 / AT37 / AT64 / AT67）。
     * 规范值实际变化才递增 DATA_REV；任一受审块实际改数使整表原资格失效并通知上级待更新。
     */
    // @feature fill-workspace @rule AT70
    public Map<String, Object> saveBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        return single.saveBlockData(relUnitGid, blockKey, req);
    }

    /** 取数、汇总、计算及已校验的 Excel 回导共用正常的写入守卫和修订流程。 */
    // @feature fill-workspace @rule AT70
    public Map<String, Object> saveGeneratedBlockData(Long relUnitGid, String blockKey, Map<String, Object> req) {
        // 旧取数与回导入口已按真实来源完成锁后复核。计算与汇总沿用原代填豁免。
        return data.saveGeneratedBlockData(relUnitGid, blockKey, req, ChangeOrigin.FORMULA_CALC);
    }

    public Map<String, Object> setBusinessState(Long relUnitGid, String businessState, Integer expectedDataRev) {
        return state.setBusinessState(relUnitGid, businessState, expectedDataRev);
    }

    public Map<String, Object> setSingleFreeze(Long relUnitGid, boolean freeze) {
        return state.setSingleFreeze(relUnitGid, freeze);
    }

    // @feature fill-workspace @rule AT89
    public boolean hasAnyBusinessData(Long relUnitGid) {
        return data.hasAnyBusinessData(relUnitGid);
    }

    public Map<String, Object> loadBlockRows(Long relUnitGid, Map<String, Object> block, String periodKey, int page, int pageSize) {
        return data.loadBlockRows(relUnitGid, block, periodKey, page, pageSize);
    }

    public String resolveEntityTable(Map<String, Object> block) {
        return entities.resolveEntityTable(block);
    }

    public String resolveEntityPk(String table) {
        return entities.resolveEntityPk(table);
    }

    public static Map<String, Map<String, Object>> itemsByKey(Map<String, Object> block) {
        return CellConstraintValidator.itemsByKey(block);
    }

    public static Map<String, Object> cellConfigOf(Map<String, Object> field, Map<String, Object> item) {
        return CellConstraintValidator.cellConfigOf(field, item);
    }

    public static String cellDataType(Map<String, Object> field, Map<String, Object> item) {
        return CellConstraintValidator.cellDataType(field, item);
    }
}
