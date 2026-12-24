package com.pipeline.report.module.calc.application;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.guard.WriteGuardService;

import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.guard.*;
import com.pipeline.report.kernel.period.*;
import com.pipeline.report.module.calc.infra.CalcSnapshotLoader.*;
import com.pipeline.report.module.calc.infra.CalcSnapshotLoader;
import com.pipeline.report.module.fill.facade.*;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.value.DecimalUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

import static com.pipeline.report.module.calc.domain.SourceValues.*;

@Service
@RequiredArgsConstructor
public class ValidationSourcePreviewUseCase {
    private final WriteGuardService writeGuard;
    private final TemplateFacade templateService;
    private final PeriodResolver periodResolver;
    private final CalcSnapshotLoader loader;
    private final FillDataFacade fillService;
    private static final int MAX_PREVIEW_ROWS = 2000;
    /**
     * 校验不通过规则来源数据联查分页预览（AT78）。
     * <p>
     * 安全与性能约束：
     * <ul>
     *   <li>通过 {@link WriteGuardService#requireReadable(Long)} 统一鉴权，并校验请求来源必须真实存在于当前模板的校验规则定义中，防止任意跨表探测。</li>
     *   <li>兼容前端嵌套 {@code req.source} 与顶层平铺传参、兼容 {@code pageNum}/{@code page}；每行返回扁平化业务字段值并附带单位与审核标记。</li>
     *   <li>设置 {@value #MAX_PREVIEW_ROWS} 行采集上限（超出置 {@code truncated=true}），避免下级大明细预览引发 JVM 堆内存溢出。</li>
     * </ul>
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> previewValidationSource(Long relUnitGid, Map<String, Object> req) {
        InstanceSnapshot ctx = writeGuard.requireReadable(relUnitGid);
        Map<String, Object> body = req != null ? req : Map.of();
        Map<String, Object> srcMap = body.get("source") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : body;

        String effPeriod = body.get("periodKey") != null && !body.get("periodKey").toString().isBlank()
                ? periodResolver.normalizeForRead(relUnitGid, body.get("periodKey").toString().trim())
                : periodResolver.normalizeForRead(relUnitGid, null);
        String sourceKind = srcMap.get("sourceKind") != null && !srcMap.get("sourceKind").toString().isBlank()
                ? srcMap.get("sourceKind").toString().trim() : "RECORD_SET";
        String orgScope = srcMap.get("orgScope") != null && !srcMap.get("orgScope").toString().isBlank()
                ? srcMap.get("orgScope").toString().trim().toUpperCase(Locale.ROOT) : "SELF";
        String sourceBlockKey = srcMap.get("sourceBlockKey") != null ? srcMap.get("sourceBlockKey").toString().trim() : "";
        if (sourceBlockKey.isBlank() && body.get("blockKey") != null) {
            sourceBlockKey = body.get("blockKey").toString().trim();
        }
        String fieldKey = srcMap.get("fieldKey") != null ? srcMap.get("fieldKey").toString().trim() : "";
        String fieldCode = srcMap.get("fieldCode") != null ? srcMap.get("fieldCode").toString().trim() : "";
        List<String> itemKeys = srcMap.get("itemKeys") instanceof List<?> l ? l.stream().map(Object::toString).toList() : List.of();
        List<Map<String, Object>> fieldFilters = srcMap.get("fieldFilters") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();

        int page = safeParseInt(body.get("pageNum") != null ? body.get("pageNum") : body.get("page"), 1, 1, 10000, "pageNum");
        int pageSize = safeParseInt(body.get("pageSize"), 50, 1, 200, "pageSize");

        Map<String, Object> curTmplDef = templateService.getVersionDefinition(ctx.tmplVersionGid()).toLegacyMap();
        // 安全校验：仅允许预览当前模板校验规则实际引用的来源表与范围，阻断任意跨表探测
        String reqTmplGidStr = srcMap.get("sourceTmplGid") != null ? srcMap.get("sourceTmplGid").toString().trim() : "";
        validateDeclaredValidationSource(curTmplDef, sourceKind, reqTmplGidStr, sourceBlockKey, orgScope);

        Snapshot cache = loader.open(ctx, effPeriod);
        Map<String, Object> targetBlock;
        String tmplName;
        List<ScopedInstance> instances;

        if ("EXTERNAL_TEMPLATE".equals(sourceKind)) {
            if (reqTmplGidStr.isBlank()) {
                throw new BizException("VALIDATION_ERROR", "缺少外部来源模板参数 sourceTmplGid");
            }
            long extTmplGid = safeParseLong(reqTmplGidStr, "sourceTmplGid");
            String extName = srcMap.get("sourceTmplName") != null ? srcMap.get("sourceTmplName").toString() : String.valueOf(extTmplGid);
            ExternalBinding binding = cache.loadExternalBinding(extTmplGid, extName);
            tmplName = binding.prjName();
            List<Map<String, Object>> extBlocks = (List<Map<String, Object>>) binding.definition().getOrDefault("blocks", List.of());
            String finalSourceBlockKey = sourceBlockKey;
            targetBlock = extBlocks.stream()
                    .filter(eb -> finalSourceBlockKey.isBlank() || finalSourceBlockKey.equals(eb.get("blockKey")))
                    .findFirst()
                    .orElseThrow(() -> new BizException("NOT_FOUND", "外部来源数据块不存在: " + finalSourceBlockKey));
            instances = cache.resolveScopedInstances(binding.sourceIndexGid(), orgScope);
        } else {
            tmplName = String.valueOf(curTmplDef.getOrDefault("tmplName", ""));
            List<Map<String, Object>> blocks = (List<Map<String, Object>>) curTmplDef.getOrDefault("blocks", List.of());
            String finalSourceBlockKey = sourceBlockKey;
            targetBlock = blocks.stream()
                    .filter(b -> finalSourceBlockKey.isBlank() || finalSourceBlockKey.equals(b.get("blockKey")))
                    .findFirst()
                    .orElseThrow(() -> new BizException("NOT_FOUND", "来源数据块不存在: " + finalSourceBlockKey));
            instances = cache.resolveScopedInstances(ctx.sourceIndexGid(), orgScope);
        }

        String effCode = resolveEffectiveFieldCode(targetBlock, fieldKey, fieldCode);
        List<Map<String, Object>> matchedRows = new ArrayList<>();
        BigDecimal summarySum = BigDecimal.ZERO;
        boolean hasAnyNum = false;
        boolean truncated = false;
        int perInstLimit = Math.min(MAX_PREVIEW_ROWS + 1, 5000);
        for (ScopedInstance inst : instances) {
            if (inst.noBusiness()) continue;
            if (matchedRows.size() >= MAX_PREVIEW_ROWS) {
                truncated = true;
                break;
            }
            Map<String, Object> loaded = fillService.loadBlockRows(inst.relGid(), targetBlock, effPeriod, 1, perInstLimit);
            for (Map<String, Object> row : (List<Map<String, Object>>) loaded.getOrDefault("rows", List.of())) {
                if (!itemKeys.isEmpty()) {
                    String ik = row.get("itemKey") != null ? row.get("itemKey").toString() : "";
                    if (!itemKeys.contains(ik)) continue;
                }
                Map<String, Object> vals = (Map<String, Object>) row.getOrDefault("values", Map.of());
                if (!fieldFilters.isEmpty() && !matchesFieldFilters(vals, fieldFilters)) continue;
                BigDecimal v = DecimalUtils.parse(vals.get(effCode));
                if (v != null) {
                    summarySum = summarySum.add(v);
                    hasAnyNum = true;
                }
                if (matchedRows.size() >= MAX_PREVIEW_ROWS) {
                    truncated = true;
                    break;
                }
                // 扁平化展开业务字段值，直接适配前端动态列渲染 row[col.fieldCode]，同时保留行键与单位元数据
                Map<String, Object> flatRow = new LinkedHashMap<>();
                flatRow.putAll(vals);
                if (row.get("itemCode") != null) flatRow.putIfAbsent("itemCode", row.get("itemCode"));
                if (row.get("itemName") != null) flatRow.putIfAbsent("itemName", row.get("itemName"));
                flatRow.put("itemKey", row.get("itemKey"));
                flatRow.put("recordKey", row.get("recordKey"));
                flatRow.put("_compId", inst.compId());
                flatRow.put("_compName", inst.compName());
                flatRow.put("_qualified", inst.qualified());
                matchedRows.add(flatRow);
            }
        }

        int total = matchedRows.size();
        int from = Math.min((page - 1) * pageSize, total);
        int to = Math.min(from + pageSize, total);
        List<Map<String, Object>> pageRows = matchedRows.subList(from, to);

        List<Map<String, Object>> cols = new ArrayList<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) targetBlock.getOrDefault("fields", List.of())) {
            cols.add(Map.of(
                    "fieldKey", String.valueOf(f.get("fieldKey")),
                    "fieldCode", String.valueOf(f.get("fieldCode")),
                    "fieldName", String.valueOf(f.getOrDefault("fieldName", f.get("fieldCode"))),
                    "dataType", String.valueOf(f.getOrDefault("dataType", "TEXT")),
                    "highlight", effCode.equals(String.valueOf(f.get("fieldCode")))
            ));
        }

        Map<String, Object> ret = new LinkedHashMap<>();
        ret.put("tmplName", tmplName);
        ret.put("blockKey", targetBlock.get("blockKey"));
        ret.put("blockName", targetBlock.get("blockName"));
        ret.put("tableType", targetBlock.get("tableType"));
        ret.put("fieldCode", effCode);
        ret.put("fieldName", resolveFieldName(targetBlock, fieldKey, effCode));
        ret.put("orgScope", orgScope);
        ret.put("total", total);
        ret.put("page", page);
        ret.put("pageSize", pageSize);
        ret.put("truncated", truncated);
        ret.put("summarySum", hasAnyNum ? summarySum.stripTrailingZeros().toPlainString() : null);
        ret.put("unverifiedChildCount", cache.unverifiedChildrenList().size());
        ret.put("unverifiedChildren", cache.unverifiedChildrenList());
        if (total == 0) {
            ret.put("emptyReason", "当前来源范围及筛选条件下无匹配数据行");
        }
        ret.put("columns", cols);
        ret.put("rows", pageRows);
        return ret;
    }

    @SuppressWarnings("unchecked")
    private void validateDeclaredValidationSource(Map<String, Object> tmplDef, String sourceKind,
                                                  String reqTmplGidStr, String sourceBlockKey, String orgScope) {
        if (!"EXTERNAL_TEMPLATE".equals(sourceKind) && "SELF".equals(orgScope)) {
            return;
        }
        for (Map<String, Object> b : (List<Map<String, Object>>) tmplDef.getOrDefault("blocks", List.of())) {
            for (Map<String, Object> r : (List<Map<String, Object>>) b.getOrDefault("rules", List.of())) {
                if (!"VALIDATE".equals(String.valueOf(r.getOrDefault("rulePurpose", "CALC")))) continue;
                Map<String, Object> expr = (Map<String, Object>) r.getOrDefault("expression", Map.of());
                for (Map<String, Object> s : (List<Map<String, Object>>) expr.getOrDefault("sources", List.of())) {
                    String sk = String.valueOf(s.getOrDefault("sourceKind", ""));
                    String sScope = s.get("orgScope") != null && !s.get("orgScope").toString().isBlank()
                            ? s.get("orgScope").toString().trim().toUpperCase(Locale.ROOT) : "SELF";
                    if (!sk.equals(sourceKind) || !sScope.equals(orgScope)) continue;
                    if ("EXTERNAL_TEMPLATE".equals(sourceKind)) {
                        String declTmpl = s.get("sourceTmplGid") != null ? s.get("sourceTmplGid").toString().trim() : "";
                        String declBlk = s.get("sourceBlockKey") != null ? s.get("sourceBlockKey").toString().trim() : "";
                        if (declTmpl.equals(reqTmplGidStr) && (declBlk.isBlank() || declBlk.equals(sourceBlockKey))) {
                            return;
                        }
                    } else {
                        String declBlk = s.get("sourceBlockKey") != null ? s.get("sourceBlockKey").toString().trim() : "";
                        if (declBlk.isBlank() || declBlk.equals(sourceBlockKey) || String.valueOf(b.get("blockKey")).equals(sourceBlockKey)) {
                            return;
                        }
                    }
                }
            }
        }
        throw new BizException("FORBIDDEN", "请求的来源范围未在当前模板的校验规则中声明，禁止越权预览");
    }

    private int safeParseInt(Object raw, int defaultVal, int min, int max, String paramName) {
        if (raw == null || raw.toString().isBlank()) return defaultVal;
        try {
            int v = Integer.parseInt(raw.toString().trim());
            return Math.min(max, Math.max(min, v));
        } catch (NumberFormatException ex) {
            throw new BizException("VALIDATION_ERROR", "分页参数 " + paramName + " 必须为有效整数");
        }
    }

    private long safeParseLong(String raw, String paramName) {
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            throw new BizException("VALIDATION_ERROR", "参数 " + paramName + " 必须为有效数字标识");
        }
    }
}
