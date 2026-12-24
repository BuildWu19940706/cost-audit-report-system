package com.pipeline.report.module.query.application;

import com.pipeline.report.adapter.OrgAdapter;
import com.pipeline.report.common.BizException;
import com.pipeline.report.common.CurrentUser;
import com.pipeline.report.common.DecimalUtils;
import com.pipeline.report.common.UserContext;
import com.pipeline.report.common.WriteGuardService;
import com.pipeline.report.kernel.period.MaterialPeriod;
import com.pipeline.report.kernel.period.PeriodResolver;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.approval.facade.ApprovalQualification;
import com.pipeline.report.module.approval.facade.QualificationSnapshot;
import com.pipeline.report.module.query.infra.WorkspaceQueryProjection;
import com.pipeline.report.module.query.infra.WorkspaceQueryProjection.CopyMeta;
import com.pipeline.report.module.query.infra.WorkspaceQueryProjection.ManageableScope;
import com.pipeline.report.module.query.infra.WorkspaceQueryProjection.MaterialBlocks;
import com.pipeline.report.module.query.infra.WorkspaceQueryProjection.MaterialRow;
import com.pipeline.report.module.template.facade.TemplateFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/**
 * 工作台只读查询服务（承接原 MaterialFillService 的列表/详情/全块预览/多单位合看，严守 Q4：仅依赖 template.facade、approval.facade 与受控只读投影）。
 */
// @feature query-material @rule AT68
@Service
@RequiredArgsConstructor
public class WorkspaceQueryService {

    private final WorkspaceQueryProjection projection;
    private final WriteGuardService writeGuard;
    private final TemplateFacade templateFacade;
    private final ApprovalFacade approvalFacade;
    private final OrgAdapter orgAdapter;
    private final PeriodResolver periodResolver;

    /**
     * 数据编制列表（F01 / Q14：支持选择本单位及下级单位，多单位筛选时返回 multiCompReadOnly=true）。
     */
    // @feature fill-workspace @rule AT75
    public Map<String, Object> listMaterials(Long taskGid, Long dataVersionGid, List<String> compIds) {
        return listMaterials(taskGid, dataVersionGid, compIds, false);
    }

    // @feature fill-workspace @rule AT75
    public Map<String, Object> listMaterials(Long taskGid, Long dataVersionGid, List<String> compIds, boolean excludeQuery) {
        CurrentUser user = UserContext.require();
        ManageableScope scope = projection.resolveManageableScope(user.getCompId());

        List<String> targetComps;
        if (compIds == null || compIds.isEmpty()) {
            targetComps = List.of(user.getCompId());
        } else {
            projection.verifyManageable(user.getCompId(), compIds, scope.allowedIds());
            targetComps = new ArrayList<>(compIds);
        }
        boolean multiCompReadOnly = targetComps.size() > 1;

        List<MaterialRow> materials = projection.findMaterialsForComps(
                taskGid, dataVersionGid, targetComps, scope.compNameMap(), user.getCompId());

        Map<Long, MaterialBlocks> byVersion = projection.loadMaterialBlocks(
                materials.stream().map(m -> m.snapshot().tmplVersionGid()).toList());
        Map<Long, ApprovalQualification> qualifications = approvalFacade.evaluateQualifications(
                materials.stream().map(MaterialRow::snapshot)
                        .filter(snap -> !byVersion.getOrDefault(snap.tmplVersionGid(), MaterialBlocks.EMPTY).queryOnly())
                        .toList());

        List<Map<String, Object>> rows = new ArrayList<>();
        for (MaterialRow material : materials) {
            QualificationSnapshot snap = material.snapshot();
            MaterialBlocks blocks = byVersion.getOrDefault(snap.tmplVersionGid(), MaterialBlocks.EMPTY);
            boolean queryOnly = blocks.queryOnly();
            if (queryOnly && excludeQuery) continue;
            Map<String, Object> m = material.item();
            if (m.get("labelName") == null || m.get("labelName").toString().isBlank()) {
                m.put("labelName", queryOnly ? "201 查询报表" : "101 调查表");
            }
            m.put("queryOnly", queryOnly);
            m.put("blockCount", blocks.blocks().size());
            m.put("blocks", blocks.blocks());
            m.put("hasFetchPlan", blocks.hasFetchPlan());
            if (!queryOnly) {
                MaterialPeriod mp = periodResolver.resolve(snap.relUnitGid());
                Map<String, Object> periodInfo = periodResolver.describe(mp);
                m.put("isComAnn", periodInfo.get("isComAnn"));
                m.put("periodType", periodInfo.get("periodType"));
                m.put("periods", periodInfo.get("periods"));
                m.put("defaultPeriodKey", periodInfo.get("defaultPeriodKey"));
                m.put("periodCompleteness", summarizePeriodCompleteness(periodInfo, snap.blockState()));
            }
            if (queryOnly) {
                m.put("processNode", "QUERY_ONLY");
                m.put("reportBasis", null);
                m.put("roundNo", 0);
                m.put("uploadNum", 0);
                m.put("repoTime", null);
                m.put("returnReason", null);
                m.put("effectiveFrozen", false);
                m.put("freezeOverride", false);
            }
            ApprovalQualification qual = qualifications.get(snap.relUnitGid());
            m.put("qualified", !queryOnly && qual != null && qual.qualified());
            m.put("qualificationReason", queryOnly ? "只读查询" : (qual != null ? qual.reason() : "未提报"));
            m.put("dependencyStale", !queryOnly && hasDependencyStale(snap.blockState(), aggregatableBlockKeys(blocks.blocks())));
            m.put("incomplete", !queryOnly && hasIncompleteBlock(snap.blockState()));
            m.put("virtualDrilldown", false);
            rows.add(m);
        }

        // CR-004 / AT75：仅在单选上级单位时生成虚拟穿透行，按表号并入普通实例行的排序位置
        if (targetComps.size() == 1) {
            String selectedComp = targetComps.get(0);
            List<String> strictDescendants = orgAdapter.listSelfAndDescendants(selectedComp).stream()
                    .map(OrgAdapter.OrgNode::getCompId)
                    .filter(cid -> !cid.equals(selectedComp) && scope.allowedIds().contains(cid))
                    .toList();
            if (!strictDescendants.isEmpty()) {
                Set<Long> ownSourceIndices = new HashSet<>();
                for (Map<String, Object> r : rows) {
                    if (r.get("sourceIndexGid") instanceof Number n) {
                        ownSourceIndices.add(n.longValue());
                    }
                }
                List<MaterialRow> childMaterials = projection.findChildMaterialsForComps(taskGid, dataVersionGid, strictDescendants);

                Map<Long, List<MaterialRow>> groupedByIndex = new LinkedHashMap<>();
                for (MaterialRow cr : childMaterials) {
                    long sIdx = ((Number) cr.item().get("sourceIndexGid")).longValue();
                    if (!ownSourceIndices.contains(sIdx)) {
                        groupedByIndex.computeIfAbsent(sIdx, k -> new ArrayList<>()).add(cr);
                    }
                }
                if (!groupedByIndex.isEmpty()) {
                    List<Long> childVerIds = groupedByIndex.values().stream()
                            .flatMap(Collection::stream)
                            .map(cr -> cr.snapshot().tmplVersionGid())
                            .distinct().toList();
                    Map<Long, MaterialBlocks> childByVersion = projection.loadMaterialBlocks(childVerIds);
                    Map<Long, ApprovalQualification> childQuals = approvalFacade.evaluateQualifications(
                            groupedByIndex.values().stream()
                                    .flatMap(Collection::stream)
                                    .map(MaterialRow::snapshot)
                                    .filter(snap -> !childByVersion.getOrDefault(snap.tmplVersionGid(), MaterialBlocks.EMPTY).queryOnly())
                                    .toList());

                    for (Map.Entry<Long, List<MaterialRow>> ge : groupedByIndex.entrySet()) {
                        List<MaterialRow> group = ge.getValue();
                        MaterialRow first = group.get(0);
                        MaterialBlocks mb = childByVersion.getOrDefault(first.snapshot().tmplVersionGid(), MaterialBlocks.EMPTY);
                        if (mb.queryOnly()) continue;
                        int childTotal = group.size();
                        int childQualified = 0;
                        List<String> childCompIds = new ArrayList<>();
                        for (MaterialRow cr : group) {
                            childCompIds.add(String.valueOf(cr.item().get("sourceCompId")));
                            ApprovalQualification qr = childQuals.get(cr.snapshot().relUnitGid());
                            if (qr != null && qr.qualified()) childQualified++;
                        }
                        Map<String, Object> vm = new LinkedHashMap<>();
                        vm.put("relUnitGid", first.snapshot().relUnitGid());
                        vm.put("taskGid", taskGid);
                        vm.put("dataVersionGid", dataVersionGid);
                        vm.put("sourceIndexGid", ge.getKey());
                        vm.put("costMonitorId", first.item().get("costMonitorId"));
                        vm.put("materialName", first.item().get("materialName"));
                        Object lbl = first.item().get("labelName");
                        vm.put("labelName", (lbl == null || lbl.toString().isBlank()) ? "101 调查表" : lbl);
                        vm.put("sourceCompId", selectedComp);
                        vm.put("sourceCompName", scope.compNameMap().getOrDefault(selectedComp, selectedComp));
                        vm.put("tmplVersionGid", first.snapshot().tmplVersionGid());
                        vm.put("tmplName", first.item().get("tmplName"));
                        vm.put("versionNo", first.item().get("versionNo"));
                        vm.put("dataRev", 0);
                        vm.put("bindingRev", first.snapshot().bindingRev());
                        vm.put("processNode", "VIRTUAL_DRILLDOWN");
                        vm.put("reportBasis", null);
                        vm.put("roundNo", 0);
                        vm.put("businessState", "HAS_DATA");
                        vm.put("uploadNum", 0);
                        vm.put("effectiveFrozen", false);
                        vm.put("freezeOverride", false);
                        vm.put("delegatedFill", false);
                        vm.put("queryOnly", false);
                        vm.put("virtualDrilldown", true);
                        vm.put("drilldownParentCompId", selectedComp);
                        vm.put("childTotalCount", childTotal);
                        vm.put("childQualifiedCount", childQualified);
                        vm.put("childCompIds", childCompIds);
                        vm.put("blockCount", mb.blocks().size());
                        vm.put("blocks", mb.blocks());
                        vm.put("hasFetchPlan", false);
                        vm.put("qualified", childTotal > 0 && childQualified == childTotal);
                        vm.put("qualificationReason", "下级填报（已审核 " + childQualified + "/" + childTotal + " 家）");
                        vm.put("dependencyStale", false);
                        vm.put("incomplete", false);
                        insertByCostMonitorId(rows, vm);
                    }
                }
            }
        }

        return Map.of(
                "multiCompReadOnly", multiCompReadOnly,
                "selectedCompIds", targetComps,
                "items", rows
        );
    }

    /**
     * 进入资料填报页（F02～F05 / AT67：按绑定级展示排序返回页签）。
     */
    // @feature fill-workspace @rule AT67
    @SuppressWarnings("unchecked")
    public Map<String, Object> getMaterialDetail(Long relUnitGid, String blockKey, String periodKey, int page, int pageSize) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        Map<String, Object> tmplDef = templateFacade.getVersionDefinition(ctx.getTmplVersionGid()).toLegacyMap();
        List<Map<String, Object>> blocks = new ArrayList<>((List<Map<String, Object>>) tmplDef.get("blocks"));

        // AT67：应用绑定级纯展示页签排序
        if (ctx.getBindingGid() != null) {
            Map<String, Object> policy = projection.findBindingSourcePolicy(ctx.getBindingGid());
            if (policy.get("displayBlockOrder") instanceof List<?> orderList && !orderList.isEmpty()) {
                Map<String, Integer> orderIdx = new HashMap<>();
                for (int i = 0; i < orderList.size(); i++) {
                    orderIdx.put(String.valueOf(orderList.get(i)), i);
                }
                blocks.sort(Comparator.comparingInt(b -> orderIdx.getOrDefault(String.valueOf(b.get("blockKey")), 999)));
                tmplDef.put("blocks", blocks);
            }
        }

        String activeBlockKey = (blockKey != null && !blockKey.isBlank())
                ? blockKey : (blocks.isEmpty() ? null : String.valueOf(blocks.get(0).get("blockKey")));
        Map<String, Object> activeBlock = blocks.stream()
                .filter(b -> Objects.equals(b.get("blockKey"), activeBlockKey))
                .findFirst().orElse(blocks.isEmpty() ? null : blocks.get(0));

        MaterialPeriod periodContext = periodResolver.resolve(relUnitGid);
        String effPeriod = periodResolver.normalize(periodContext, periodKey, false);
        boolean queryOnly = ctx.isQueryOnly();
        Map<String, Object> blockRows = (!queryOnly && activeBlock != null)
                ? projection.loadBlockRows(relUnitGid, activeBlock, effPeriod, page, pageSize)
                : Map.of("rows", List.of(), "total", 0);

        ApprovalQualification qual = queryOnly
                ? new ApprovalQualification(false, "只读查询", null, null)
                : approvalFacade.evaluateQualification(relUnitGid);
        String materialName = projection.findMaterialName(ctx.getSourceIndexGid());
        OrgAdapter.OrgNode org = orgAdapter.getOrg(ctx.getSourceCompId());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("relUnitGid", ctx.getRelUnitGid());
        res.put("taskGid", ctx.getTaskGid());
        res.put("dataVersionGid", ctx.getDataVersionGid());
        res.put("sourceIndexGid", ctx.getSourceIndexGid());
        res.put("materialName", materialName);
        res.put("sourceCompId", ctx.getSourceCompId());
        res.put("sourceCompName", org.getCompName());
        res.put("tmplVersionGid", ctx.getTmplVersionGid());
        res.put("queryOnly", queryOnly);
        res.put("bindingGid", ctx.getBindingGid());
        res.put("bindingRev", ctx.getBindingRev());
        res.put("dataRev", ctx.getDataRev());
        res.put("processNode", queryOnly ? "QUERY_ONLY" : ctx.getProcessNode());
        boolean fillNode = "MGMT_FILL".equals(ctx.getProcessNode()) || "LEGAL_FILL".equals(ctx.getProcessNode());
        res.put("latestReject", !queryOnly && fillNode ? projection.findLatestReject(relUnitGid, ctx.getProcessNode()) : null);
        res.put("reportBasis", queryOnly ? null : ctx.getReportBasis());
        res.put("roundRev", ctx.getRoundRev());
        res.put("effectiveFrozen", !queryOnly && ctx.isEffectiveFrozen());
        res.put("versionFrozen", ctx.isVersionFrozen());
        res.put("instanceFrozen", !queryOnly && ctx.isInstanceFrozen());
        res.put("freezeOverride", !queryOnly && ctx.isFreezeOverride());
        res.put("requireValidation", !queryOnly && ctx.isRequireValidation());
        res.put("allowProxyFill", ctx.isAllowProxyFill());
        res.put("delegatedFill", !UserContext.require().getCompId().equals(ctx.getSourceCompId()));
        res.put("businessState", ctx.getBusinessState());
        res.put("qualified", qual.qualified());
        res.put("qualificationReason", qual.reason());
        res.put("writable", !queryOnly && !ctx.isEffectiveFrozen() && WriteGuardService.WRITABLE_NODES.contains(ctx.getProcessNode()));

        // CR-004 / AT79：附带当前监审数据版本在各数据块上的强制锁定取数路由
        Long tmplGid = tmplDef.get("tmplGid") != null ? ((Number) tmplDef.get("tmplGid")).longValue() : null;
        Map<String, Map<String, Object>> lockedFetchRoutes = projection.findLockedFetchRoutes(ctx.getDataVersionGid(), tmplGid);
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            if (lockedFetchRoutes.containsKey(bk)) {
                b.put("lockedFetchRoute", lockedFetchRoutes.get(bk));
            }
        }
        res.put("lockedFetchRoutes", lockedFetchRoutes);
        res.put("blockStates", effectiveBlockStates(ctx.getBlockState(), blocks, effPeriod,
                periodResolver.defaultPeriod(periodContext)));
        res.put("periodBlockStates", ctx.getBlockState());
        res.put("template", tmplDef);
        res.put("activeBlockKey", activeBlockKey);
        res.put("periodKey", effPeriod);
        Map<String, Object> periodInfo = periodResolver.describe(periodContext);
        res.put("period", periodInfo);
        res.put("periodType", periodInfo.get("periodType"));
        res.put("isComAnn", periodInfo.get("isComAnn"));
        res.put("periods", periodInfo.get("periods"));
        res.put("defaultPeriodKey", periodInfo.get("defaultPeriodKey"));
        res.put("data", blockRows);

        // 页签行数统计（F-07，查询类由实时查询接口返回条数）
        res.put("blockRowCounts", queryOnly ? Map.of() : projection.countBlockRows(relUnitGid, blocks, effPeriod));

        // 可管辖单位同资料实例列表
        CurrentUser curUser = UserContext.require();
        ManageableScope scope = projection.resolveManageableScope(curUser.getCompId());
        res.put("siblingInstances", projection.findSiblingInstances(
                ctx.getTaskGid(), ctx.getDataVersionGid(), ctx.getSourceIndexGid(), scope.compNameMap(), curUser.getCompId()));

        // 最近取数时间（F-07）与复制汇总复核状态（F-09）
        if (!queryOnly) {
            res.put("lastFetchTime", projection.findLastFetchTime(relUnitGid));
            Optional<CopyMeta> copyMeta = projection.findCopyMeta(relUnitGid);
            if (copyMeta.isPresent()) {
                res.put("copiedFromRelUnitGid", copyMeta.get().copiedFromRelUnitGid());
                res.put("copiedFromVersionName", copyMeta.get().copiedFromVersionName());
                res.put("copiedAggregationReviewed", Boolean.TRUE.equals(ctx.getBlockState().get("_copiedAggregationReviewed")));
            }
        }
        return res;
    }

    /**
     * 一次返回整张资料全部数据块及业务数据（供审核中心弹窗直审 A-01 与调查表组合预览 F-02 使用）。
     */
    // @feature fill-workspace
    @SuppressWarnings("unchecked")
    public Map<String, Object> getAllBlocksPreview(Long relUnitGid, String periodKey) {
        Map<String, Object> detail = getMaterialDetail(relUnitGid, null, periodKey, 1, 200);
        Map<String, Object> tmplDef = (Map<String, Object>) detail.get("template");
        List<Map<String, Object>> blocks = (List<Map<String, Object>>) tmplDef.get("blocks");
        String effPeriod = String.valueOf(detail.get("periodKey"));
        Map<String, Object> blockDataMap = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            blockDataMap.put(bk, projection.loadBlockRows(relUnitGid, b, effPeriod, 1, 500));
        }
        detail.put("allBlocksData", blockDataMap);
        return detail;
    }

    /** 兼容别名：等价于 {@link #getAllBlocksPreview(Long, String)}。 */
    public Map<String, Object> getAllBlocks(Long relUnitGid, String periodKey) {
        return getAllBlocksPreview(relUnitGid, periodKey);
    }

    /**
     * 填报页内多单位只读查看数据（当模板配置允许填报页单位多选时调用）。
     */
    public Map<String, Object> getMultiOrgBlockData(Long relUnitGid, String blockKey, String periodKey, List<String> compIds) {
        return getMultiOrgBlockData(relUnitGid, blockKey, periodKey, compIds, Map.of(), 1, 5000);
    }

    // @feature fill-workspace @rule AT68
    public Map<String, Object> getMultiOrgBlockData(Long relUnitGid, String blockKey, String periodKey, List<String> compIds,
                                                    Map<String, Object> filters, Integer pageNum, Integer pageSize) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
        List<String> targets = selectedCompanies(ctx, compIds);
        List<Map<String, Object>> rows = loadMultiOrgFilteredRows(ctx, blockKey, periodKey, targets, filters);
        int page = pageNum == null ? 1 : Math.max(1, pageNum);
        int size = pageSize == null ? 50 : pageSize <= 0 ? 10000 : Math.min(10000, pageSize);
        int start = (int) Math.min(rows.size(), (long) (page - 1) * size);
        int end = start + Math.min(size, rows.size() - start);
        Map<String, Map<String, Object>> unitRevs = projection.findUnitRevs(
                ctx.getTaskGid(), ctx.getDataVersionGid(), ctx.getSourceIndexGid(), targets);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("multiOrgReadOnly", targets.size() > 1);
        out.put("selectedCompIds", targets);
        out.put("total", rows.size());
        out.put("pageNum", page);
        out.put("pageSize", size);
        out.put("rows", rows.subList(start, end));
        out.put("unitRevs", unitRevs);
        return out;
    }

    /** 兼容别名：等价于 {@link #getMultiOrgBlockData(Long, String, String, List, Map, Integer, Integer)}。 */
    public Map<String, Object> getMultiOrgData(Long relUnitGid, String blockKey, String periodKey, List<String> compIds,
                                               Map<String, Object> filters, Integer pageNum, Integer pageSize) {
        return getMultiOrgBlockData(relUnitGid, blockKey, periodKey, compIds, filters, pageNum, pageSize);
    }

    // @feature fill-workspace @rule AT68
    public List<Map<String, Object>> loadMultiOrgFilteredRows(Long relUnitGid, String blockKey, String periodKey,
                                                              List<String> compIds, Map<String, Object> filters) {
        WriteGuardService.InstanceContext ctx = writeGuard.requireReadable(relUnitGid);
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
        ManageableScope scope = projection.resolveManageableScope(curUser.getCompId());
        projection.verifyManageable(curUser.getCompId(), targetComps, scope.allowedIds());

        String effPeriod = periodResolver.normalize(periodResolver.resolve(ctx.getRelUnitGid()), periodKey, false);
        List<Map<String, Object>> mergedRows = new ArrayList<>();
        List<Map<String, Object>> fields = (List<Map<String, Object>>) block.getOrDefault("fields", List.of());
        for (String cid : targetComps) {
            Optional<Long> relOpt = projection.findRelUnitGidByComp(
                    ctx.getTaskGid(), ctx.getDataVersionGid(), ctx.getSourceIndexGid(), cid);
            if (relOpt.isEmpty()) continue;
            long targetRelGid = relOpt.get();
            Map<String, Object> loaded = projection.loadBlockRows(targetRelGid, block, effPeriod, 1, Integer.MAX_VALUE);
            List<Map<String, Object>> rows = (List<Map<String, Object>>) loaded.getOrDefault("rows", List.of());
            for (Map<String, Object> r : rows) {
                if (filters != null && !filters.isEmpty() && !matchesFilters((Map<?, ?>) r.get("values"), fields, filters)) continue;
                Map<String, Object> copy = new LinkedHashMap<>(r);
                copy.put("sourceCompId", cid);
                copy.put("sourceCompName", scope.compNameMap().get(cid));
                copy.put("relUnitGid", targetRelGid);
                mergedRows.add(copy);
            }
        }
        return mergedRows;
    }

    private boolean matchesFilters(Map<?, ?> values, List<Map<String, Object>> fields, Map<String, Object> filters) {
        for (Map<String, Object> field : fields) {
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

    private void insertByCostMonitorId(List<Map<String, Object>> rows, Map<String, Object> row) {
        Object rawCode = row.get("costMonitorId");
        if (rawCode == null || rawCode.toString().isBlank()) {
            rows.add(row);
            return;
        }
        String code = rawCode.toString();
        for (int i = 0; i < rows.size(); i++) {
            Object current = rows.get(i).get("costMonitorId");
            if (current == null || current.toString().isBlank()) continue;
            if (compareCostMonitorId(current.toString(), code) > 0) {
                rows.add(i, row);
                return;
            }
        }
        rows.add(row);
    }

    private static int compareCostMonitorId(String left, String right) {
        Long leftNo = leadingNumber(left);
        Long rightNo = leadingNumber(right);
        if (leftNo != null && rightNo != null && !leftNo.equals(rightNo)) {
            return Long.compare(leftNo, rightNo);
        }
        return left.compareToIgnoreCase(right);
    }

    private static Long leadingNumber(String code) {
        int end = 0;
        while (end < code.length() && Character.isDigit(code.charAt(end))) end++;
        if (end == 0) return null;
        try {
            return Long.parseLong(code.substring(0, end));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Map<String, Object> effectiveBlockStates(Map<String, Object> rawStates, List<Map<String, Object>> blocks,
                                                     String periodKey, String defaultPeriodKey) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map<String, Object> b : blocks) {
            String bk = String.valueOf(b.get("blockKey"));
            Map<String, Object> st = PeriodResolver.readBlockState(rawStates, bk, periodKey, defaultPeriodKey);
            if (st.isEmpty()) continue;
            if (Boolean.TRUE.equals(st.get("dependencyStale")) && !blockSupportsAggregation(b)) {
                st = new LinkedHashMap<>(st);
                st.put("dependencyStale", false);
            }
            out.put(bk, st);
        }
        return out;
    }

    private static boolean blockSupportsAggregation(Map<String, Object> block) {
        Object listFlag = block.get("unitAggregationEnabled");
        if (listFlag != null) return Boolean.TRUE.equals(listFlag);
        if (!"DIMENSION".equals(String.valueOf(block.get("tableType")))) return false;
        if (!(block.get("unitAggregation") instanceof Map<?, ?> agg)) return false;
        if (!Boolean.TRUE.equals(agg.get("enabled")) || Boolean.TRUE.equals(agg.get("forbidden"))) return false;
        return !(block.get("reportInfo") instanceof Map<?, ?> info && Boolean.TRUE.equals(info.get("presetTable")));
    }

    private static Set<String> aggregatableBlockKeys(List<Map<String, Object>> blocks) {
        Set<String> keys = new HashSet<>();
        for (Map<String, Object> b : blocks) {
            if (blockSupportsAggregation(b)) keys.add(String.valueOf(b.get("blockKey")));
        }
        return keys;
    }

    private Map<String, String> summarizePeriodCompleteness(Map<String, Object> periodInfo, Map<String, Object> rawStates) {
        Map<String, String> summary = new LinkedHashMap<>();
        for (Object item : (List<?>) periodInfo.get("periods")) {
            String period = String.valueOf(((Map<?, ?>) item).get("periodKey"));
            boolean incomplete = false;
            boolean anyState = false;
            for (Map.Entry<String, Object> entry : rawStates.entrySet()) {
                if (!entry.getKey().endsWith(PeriodResolver.scopedBlockKey("", period).substring(1))) continue;
                if (entry.getValue() instanceof Map<?, ?> m) {
                    anyState = true;
                    if ("INCOMPLETE".equals(String.valueOf(m.get("completeness")))) incomplete = true;
                }
            }
            summary.put(period, incomplete ? "INCOMPLETE" : (anyState ? "COMPLETE" : "EMPTY"));
        }
        return summary;
    }

    @SuppressWarnings("unchecked")
    private boolean hasDependencyStale(Map<String, Object> bState, Set<String> aggregatableBlockKeys) {
        for (Map.Entry<String, Object> entry : bState.entrySet()) {
            String stateKey = entry.getKey();
            int scopeAt = stateKey.indexOf(PeriodResolver.SCOPE_SEPARATOR);
            String blockKey = scopeAt > 0 ? stateKey.substring(0, scopeAt) : stateKey;
            if (!aggregatableBlockKeys.contains(blockKey)) continue;
            if (entry.getValue() instanceof Map<?, ?> m && Boolean.TRUE.equals(((Map<String, Object>) m).get("dependencyStale"))) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private boolean hasIncompleteBlock(Map<String, Object> bState) {
        for (Object v : bState.values()) {
            if (v instanceof Map<?, ?> m && "INCOMPLETE".equals(((Map<String, Object>) m).get("completeness"))) {
                return true;
            }
        }
        return false;
    }
}
