package com.pipeline.report.module.calc.infra;
import com.pipeline.report.module.approval.facade.QualificationSnapshot;
import com.pipeline.report.module.approval.facade.ApprovalQualification;
import com.pipeline.report.adapter.port.OrgNode;

import com.pipeline.report.adapter.port.OrgPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.kernel.guard.InstanceSnapshot;
import com.pipeline.report.kernel.period.*;
import com.pipeline.report.module.approval.facade.*;
import com.pipeline.report.module.calc.domain.FormulaInputs;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.template.facade.TemplateFacade;
import com.pipeline.report.shared.jdbc.JsonCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

import static com.pipeline.report.module.calc.domain.SourceValues.*;

/** 每次请求独享快照。只读投影及跨单位批量聚合在进入公式引擎之前完成。 */
@Service
@RequiredArgsConstructor
@SuppressWarnings("unchecked")
public class CalcSnapshotLoader {
    private final JdbcTemplate jdbcTemplate;
    private final ScopedDetailReader detailReader;
    private final TemplateFacade templateService;
    private final FillDataFacade fillService;
    private final OrgPort orgAdapter;
    private final ApprovalFacade approvalService;
    private final PeriodResolver periodResolver;

    public Snapshot open(InstanceSnapshot ctx, String periodKey) {
        return new Snapshot(ctx, periodKey);
    }

    private record BlockRowsKey(long relGid, String blockKey, String periodKey) {}
    private record ExternalSource(long relGid, Map<String, Object> definition, boolean noBusiness) {}
    public record ExternalBinding(long sourceIndexGid, long latestVerGid, String prjName, Map<String, Object> definition) {}
    public record ScopedInstance(long relGid, String compId, String compName, long tmplVersionGid, boolean noBusiness, boolean qualified) {}
    /** 每次计算或校验独享同一任务、单位、版本和期间的来源快照。 */
    @RequiredArgsConstructor
    public class Snapshot {
        private final InstanceSnapshot ctx;
        private final String periodKey;
        private final Map<BlockRowsKey, List<Map<String, Object>>> blockRows = new HashMap<>();
        private final Map<BlockRowsKey, List<Map<String, Object>>> savedRows = new HashMap<>();
        private final Map<Long, ExternalSource> externalSources = new HashMap<>();
        private final Map<Long, ExternalBinding> externalBindings = new HashMap<>();
        private final Map<Long, Long> sourceInstances = new HashMap<>();
        private final Map<String, String> unverifiedChildren = new LinkedHashMap<>();
        private final Map<String, Map<String, Object>> lineage = new LinkedHashMap<>();
        private List<OrgNode> subtreeCache;

        private final Map<Long, Integer> revisions = new HashMap<>();
        private final Map<Long, MaterialPeriod> periods = new HashMap<>();
        private final Map<String, List<ScopedInstance>> scopes = new HashMap<>();
        private final Map<Map<String, Object>, FormulaInputs> inputs = new IdentityHashMap<>();
        private final Map<String, List<Map<String, Object>>> lineageByBlock = new HashMap<>();

        public List<Map<String, Object>> lineage(String key) {
            return lineageByBlock.getOrDefault(key, List.of());
        }

        public List<Map<String, Object>> loadedRows(Map<String, Object> block) {
            var key = new BlockRowsKey(ctx.relUnitGid(), String.valueOf(block.get("blockKey")), periodKey);
            return Objects.requireNonNull(blockRows.get(key));
        }

        public FormulaInputs inputs(Map<String, Object> rule) {
            return Objects.requireNonNull(inputs.get(rule));
        }

        public Integer revision(long id) {
            return revisions.get(id);
        }

        public void loadRevisions(Collection<Long> ids) {
            var pending = ids.stream().distinct().filter(id -> !revisions.containsKey(id)).toList();
            for (int i = 0; i < pending.size(); i += 500) {
                var batch = pending.subList(i, Math.min(i + 500, pending.size()));
                String marks = String.join(",", Collections.nCopies(batch.size(), "?"));
                jdbcTemplate.query("SELECT REL_UNIT_GID, DATA_REV FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID IN (" + marks + ")",
                        rs -> { revisions.put(rs.getLong(1), rs.getInt(2)); }, batch.toArray());
            }
        }

        /** 记录来源期间修订，供 LINEAGE_JSON（块状态内）新鲜度比对（CR-010 K20）。 */
        void recordLineage(long sourceRelGid, String blockKey, String sourcePeriod) {
            if (!revisions.containsKey(sourceRelGid)) loadRevisions(List.of(sourceRelGid));
            Integer rev = revision(sourceRelGid);
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("sourceRelUnitGid", sourceRelGid);
            ref.put("blockKey", blockKey);
            ref.put("periodKey", sourcePeriod);
            ref.put("dataRev", rev == null ? 0 : rev);
            lineage.put(sourceRelGid + "|" + blockKey + "|" + sourcePeriod, ref);
        }

        public List<Map<String, Object>> unverifiedChildrenList() {
            List<Map<String, Object>> list = new ArrayList<>();
            unverifiedChildren.forEach((cid, cname) -> list.add(Map.of("compId", cid, "compName", cname)));
            return list;
        }

        List<OrgNode> subtree() {
            if (subtreeCache == null) {
                subtreeCache = orgAdapter.listSelfAndDescendants(ctx.sourceCompId());
            }
            return subtreeCache;
        }

        // @feature calc-validate @rule AT75
        List<String> resolveTargetCompIds(String orgScope) {
            String scope = orgScope == null || orgScope.isBlank() ? "SELF" : orgScope.trim().toUpperCase(Locale.ROOT);
            if ("SELF".equals(scope)) {
                return List.of(ctx.sourceCompId());
            }
            List<OrgNode> nodes = subtree();
            if ("SELF_AND_DESCENDANTS".equals(scope)) {
                return nodes.stream().map(OrgNode::getCompId).toList();
            }
            if ("DIRECT_CHILDREN".equals(scope)) {
                // 严格按组织树物理直属下一级，不跳级穿透
                return nodes.stream()
                        .filter(n -> ctx.sourceCompId().equals(n.getParentCompId()))
                        .map(OrgNode::getCompId)
                        .toList();
            }
            if ("LEAF_DESCENDANTS".equals(scope)) {
                Set<String> parentIds = new HashSet<>();
                for (OrgNode n : nodes) {
                    if (n.getParentCompId() != null) parentIds.add(n.getParentCompId());
                }
                List<String> leaves = nodes.stream()
                        .filter(n -> !parentIds.contains(n.getCompId()))
                        .map(OrgNode::getCompId)
                        .toList();
                return leaves.isEmpty() ? List.of(ctx.sourceCompId()) : leaves;
            }
            return List.of(ctx.sourceCompId());
        }

        public ExternalBinding loadExternalBinding(long extTmplGid, String extTmplName) {
            return externalBindings.computeIfAbsent(extTmplGid, gid -> {
                List<Map<String, Object>> boundRows = jdbcTemplate.queryForList(
                        "SELECT b.SOURCE_INDEX_GID, b.TMPL_VERSION_GID, idx.PRJ_NAME " +
                        "FROM OOS_PC_RPT_TASK_BINDING b " +
                        "JOIN OOS_PC_RPT_TMPL_VERSION v ON b.TMPL_VERSION_GID = v.TMPL_VERSION_GID " +
                        "LEFT JOIN OOS_PC_SOURCE_INDEX idx ON b.SOURCE_INDEX_GID = idx.SOURCE_INDEX_GID " +
                        "WHERE b.TASK_GID = ? AND v.TMPL_GID = ?",
                        ctx.taskGid(), gid);
                if (boundRows.isEmpty()) {
                    throw new BizException("CONFIG_REQUIRED", "来源外部表 [" + extTmplName + "] 尚未在当前监审任务中配置报送");
                }
                if (boundRows.size() > 1) {
                    throw new BizException("DUPLICATE_KEY", "来源外部表 [" + extTmplName + "] 在当前任务中被多张资料重复绑定，存在取数多义性");
                }
                long srcIdxGid = ((Number) boundRows.get(0).get("SOURCE_INDEX_GID")).longValue();
                long verGid = ((Number) boundRows.get(0).get("TMPL_VERSION_GID")).longValue();
                String prjName = boundRows.get(0).get("PRJ_NAME") != null ? boundRows.get(0).get("PRJ_NAME").toString() : extTmplName;
                return new ExternalBinding(srcIdxGid, verGid, prjName, templateService.getVersionDefinition(verGid).toLegacyMap());
            });
        }

        public List<ScopedInstance> resolveScopedInstances(long sourceIndexGid, String orgScope) {
            return scopes.computeIfAbsent(sourceIndexGid + "|" + orgScope,
                    ignored -> loadScopedInstances(sourceIndexGid, orgScope));
        }

        List<ScopedInstance> loadScopedInstances(long sourceIndexGid, String orgScope) {
            List<String> targetComps = resolveTargetCompIds(orgScope);
            if (targetComps.isEmpty()) return List.of();
            Map<String, String> nameMap = new HashMap<>();
            for (OrgNode n : subtree()) {
                nameMap.put(n.getCompId(), n.getCompName());
            }
            String inPh = String.join(",", Collections.nCopies(targetComps.size(), "?"));
            List<Object> args = new ArrayList<>();
            args.add(ctx.taskGid());
            args.add(ctx.dataVersionGid());
            args.add(sourceIndexGid);
            args.addAll(targetComps);
            record RawScoped(long relId, String compId, String compName, QualificationSnapshot qCtx) {}
            List<RawScoped> rawList = new ArrayList<>();
            jdbcTemplate.query(
                    "SELECT u.REL_UNIT_GID, u.SOURCE_COMP_ID, u.TMPL_VERSION_GID, u.BINDING_REV, u.DATA_REV, " +
                    "u.CURRENT_ROUND_GID, COALESCE(u.BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE, u.BLOCK_STATE_JSON, " +
                    "COALESCE(r.PROCESS_NODE, 'DRAFT') AS PROCESS_NODE, r.ROUND_STATE " +
                    "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                    "LEFT JOIN OOS_PC_RPT_APPROVAL_ROUND r ON u.CURRENT_ROUND_GID = r.ROUND_GID " +
                    "WHERE u.TASK_GID = ? AND u.DATA_VERSION_GID = ? AND u.SOURCE_INDEX_GID = ? " +
                    "AND u.SOURCE_COMP_ID IN (" + inPh + ") ORDER BY u.SOURCE_COMP_ID",
                    rs -> {
                        QualificationSnapshot qCtx = QualificationSnapshot.read(rs);
                        String cid = rs.getString("SOURCE_COMP_ID");
                        revisions.putIfAbsent(qCtx.relUnitGid(), qCtx.dataRev());
                        rawList.add(new RawScoped(qCtx.relUnitGid(), cid, nameMap.getOrDefault(cid, cid), qCtx));
                    }, args.toArray());
            // 统一复用 ApprovalService 派生真实取数资格，避免硬编码节点名导致已通过管理复核的 LEGAL_FILL 下级被误报未审核
            Map<Long, ApprovalQualification> qualMap = rawList.isEmpty()
                    ? Map.of()
                    : approvalService.evaluateQualifications(rawList.stream().map(RawScoped::qCtx).toList());
            List<ScopedInstance> result = new ArrayList<>(rawList.size());
            for (RawScoped raw : rawList) {
                boolean noBiz = "NO_BUSINESS".equals(raw.qCtx().businessState());
                ApprovalQualification qr = qualMap.get(raw.relId());
                boolean qualified = qr != null && qr.qualified();
                if (!raw.compId().equals(ctx.sourceCompId()) && !noBiz && !qualified) {
                    unverifiedChildren.put(raw.compId(), raw.compName());
                }
                result.add(new ScopedInstance(raw.relId(), raw.compId(), raw.compName(), raw.qCtx().tmplVersionGid(), noBiz, qualified));
            }
            return result;
        }

        @SuppressWarnings("unchecked")
        private List<Map<String, Object>> rows(long relGid, Map<String, Object> block) {
            return rows(relGid, block, periodKey);
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows(long relGid, Map<String, Object> block, String readPeriod) {
            BlockRowsKey key = new BlockRowsKey(relGid, String.valueOf(block.get("blockKey")), readPeriod);
            return blockRows.computeIfAbsent(key, k -> {
                List<Map<String, Object>> result = new ArrayList<>();
                for (int page = 1; ; page++) {
                    var batch = fillService.loadBlockRows(relGid, block, readPeriod, page, 5000);
                    var data = (List<Map<String, Object>>) batch.get("rows");
                    result.addAll(data);
                    if (result.size() >= ((Number) batch.get("total")).intValue()) return result;
                    if (data.isEmpty()) throw new BizException("SOURCE_INCOMPLETE", "计算来源分页不完整，请刷新重试");
                }
            });
        }

        /**
         * 按来源相对周期解析读取期间（CR-010 K18/K19）。
         * CURRENT 为当前期间；LAST/FIRST/OFFSET:n 相对当前期间在来源资料合法集合中的位置；
         * ALL 返回全部合法期间，仅允许 SUM/COUNT。来源为整期而当前非末年时返回当前期间以读取空值（K17）。
         */
        List<String> sourcePeriods(long sourceRelGid, String mode) {
            MaterialPeriod sourcePeriod = periods.computeIfAbsent(sourceRelGid, periodResolver::resolve);
            List<String> allowed = periodResolver.allowedPeriods(sourcePeriod);
            return PeriodResolver.resolveRelativePeriods(allowed, periodKey, mode);
        }

        /**
         * CR-010 K17/K18：相对周期与全周期仅允许“整期资料引用分份来源”；
         * 分份→分份、分份→整期严格同期间。
         */
        void requireRelativePeriodAllowed(long sourceRelGid, String mode) {
            if (mode == null || mode.isBlank() || "CURRENT".equalsIgnoreCase(mode.trim())) return;
            MaterialPeriod target = periods.computeIfAbsent(ctx.relUnitGid(), periodResolver::resolve);
            MaterialPeriod source = periods.computeIfAbsent(sourceRelGid, periodResolver::resolve);
            if (target.split() || !source.split()) {
                throw new BizException("VALIDATION_ERROR",
                        "来源期间 [" + mode + "] 仅允许整期资料引用分份来源；分份资料之间及分份引用整期必须同期间");
            }
        }

        List<Map<String, Object>> loadSavedRows(BlockRowsKey key) {
            // 读取来源表维度或明细已保存行
            List<Map<String, Object>> candidateRows = new ArrayList<>();
            jdbcTemplate.query(
                    "SELECT ITEM_KEY, DATA_JSON FROM OOS_PC_RPT_DIM_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                    rs -> {
                        Map<String, Object> r = JsonCodec.parseMapExact(rs.getString("DATA_JSON"));
                        r.put("__itemKey", rs.getString("ITEM_KEY"));
                        candidateRows.add(r);
                    }, key.relGid(), key.blockKey(), key.periodKey());
            jdbcTemplate.query(
                    "SELECT RECORD_KEY, DATA_JSON FROM OOS_PC_RPT_DTL_DATA WHERE REL_UNIT_GID = ? AND BLOCK_KEY = ? AND PERIOD_KEY = ?",
                    rs -> {
                        Map<String, Object> r = JsonCodec.parseMapExact(rs.getString("DATA_JSON"));
                        r.put("__recordKey", rs.getString("RECORD_KEY"));
                        candidateRows.add(r);
                    }, key.relGid(), key.blockKey(), key.periodKey());
            return candidateRows;
        }

        ExternalSource loadExternalSource(long extTmplGid, String extTmplName) {
            var binding = loadExternalBinding(extTmplGid, extTmplName);
            long extSourceIndexGid = binding.sourceIndexGid();

            // 按同任务 + 同数据版本 + 同编报单位定位唯一外部资料实例（选项A：未配置该单位直接明确报错）
            List<Map<String, Object>> instRows = jdbcTemplate.queryForList(
                    "SELECT REL_UNIT_GID, TMPL_VERSION_GID, DATA_REV, COALESCE(BUSINESS_STATE, 'HAS_DATA') AS BUSINESS_STATE " +
                    "FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                    "WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                    ctx.taskGid(), ctx.dataVersionGid(), extSourceIndexGid, ctx.sourceCompId());
            if (instRows.isEmpty()) {
                throw new BizException("NOT_FOUND", "来源外部表 [" + extTmplName + "] 未对当前编报单位配置报送实例");
            }
            Long extRelGid = ((Number) instRows.get(0).get("REL_UNIT_GID")).longValue();
            Long extVerGid = ((Number) instRows.get(0).get("TMPL_VERSION_GID")).longValue();
            String extBizState = String.valueOf(instRows.get(0).get("BUSINESS_STATE"));
            revisions.putIfAbsent(extRelGid, ((Number) instRows.get(0).get("DATA_REV")).intValue());
            var definition = binding.latestVerGid() == extVerGid ? binding.definition()
                    : templateService.getVersionDefinition(extVerGid).toLegacyMap();
            return new ExternalSource(extRelGid, definition, "NO_BUSINESS".equals(extBizState));
        }

        long loadSourceInstance(long sourceIndexGid) {
            List<Long> srcRels = jdbcTemplate.queryForList(
                    "SELECT REL_UNIT_GID FROM OOS_PC_SOURCE_IND_REL_UNIT " +
                    "WHERE TASK_GID = ? AND DATA_VERSION_GID = ? AND SOURCE_INDEX_GID = ? AND SOURCE_COMP_ID = ?",
                    Long.class, ctx.taskGid(), ctx.dataVersionGid(), sourceIndexGid, ctx.sourceCompId());
            if (srcRels.isEmpty()) {
                throw new BizException("NOT_FOUND", "跨表取数来源报表实例不存在: sourceIndexGid=" + sourceIndexGid);
            }
            return srcRels.get(0);
        }

        // @feature calc-validate @rule AT75
        public void prepare(List<Map<String, Object>> targets, Map<String, Map<String, Object>> blocks,
                            String purpose, String phase, boolean force) {
            revisions.put(ctx.relUnitGid(), ctx.dataRev());
            for (var block : targets) {
                if ("QUERY".equals(block.get("tableType"))) continue;
                String key = String.valueOf(block.get("blockKey"));
                lineage.clear();
                FormulaInputs.BlockIndex index = null;
                if ("VALIDATE".equals(purpose)) rows(ctx.relUnitGid(), block);
                for (var rule : (List<Map<String, Object>>) block.getOrDefault("rules", List.of())) {
                    if (!purpose.equals(rule.get("rulePurpose")) || phase != null && !phase.equals(rule.get("aggPhase"))) continue;
                    var rows = rows(ctx.relUnitGid(), block);
                    if (rows.isEmpty()) continue;
                    if (index == null) index = new FormulaInputs.BlockIndex(block, rows);
                    if ("CALC".equals(purpose) && !force && allManual(block, rule, rows)) continue;
                    var config = (Map<String, Object>) rule.getOrDefault("config", Map.of());
                    var strategy = config.get("nullStrategy") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.<String, Object>of();
                    var input = new FormulaInputs(ctx.sourceCompId(), index);
                    inputs.put(rule, input);
                    collect((Map<String, Object>) rule.get("expression"), block, blocks, strategy, input, 0);
                }
                lineageByBlock.put(key, List.copyOf(lineage.values()));
            }
        }

        /** 人工覆盖的整条规则不应触发外部来源校验或写入虚假血缘。 */
        private boolean allManual(Map<String, Object> block, Map<String, Object> rule, List<Map<String, Object>> rows) {
            if (!(rule.get("target") instanceof Map<?, ?> target)) return true;
            String item = Objects.toString(target.get("itemKey"), "*");
            String key = String.valueOf(target.get("fieldKey"));
            String code = resolveEffectiveFieldCode(block, key, Objects.toString(target.get("fieldCode"), key));
            return rows.stream()
                    .filter(row -> !"DIMENSION".equals(block.get("tableType")) || "*".equals(item) || item.equals(row.get("itemKey")))
                    .allMatch(row -> row.get("valueStates") instanceof Map<?, ?> states && "MANUAL_OVERRIDE".equals(states.get(code)));
        }

        private void collect(Map<String, Object> node, Map<String, Object> curBlock,
                             Map<String, Map<String, Object>> allBlocksMap, Map<String, Object> nullStrategy,
                             FormulaInputs input, int depth) {
            if (node == null) return;
            if (depth > 64) throw new BizException("VALIDATION_ERROR", "公式 AST 嵌套深度超过上限(64)");
            if ("SOURCE_AGG".equals(node.get("type"))) {
                long index = Long.parseLong(node.get("sourceIndexGid").toString());
                long id = sourceInstances.computeIfAbsent(index, this::loadSourceInstance);
                var key = new BlockRowsKey(id, String.valueOf(node.getOrDefault("sourceBlockKey", "BLK_MAIN")), periodKey);
                input.savedRows().put(node, savedRows.computeIfAbsent(key, this::loadSavedRows));
            }
            if ("EXPR_TEXT".equals(node.get("type")) && node.get("sources") instanceof List<?> sources) {
                for (Object ref : sources) {
                    if (ref instanceof Map<?, ?> sm) bind(sm, curBlock, allBlocksMap, nullStrategy, input);
                }
            }
            for (String side : List.of("left", "right")) {
                if (node.get(side) instanceof Map<?, ?> child) collect((Map<String, Object>) child, curBlock, allBlocksMap, nullStrategy, input, depth + 1);
            }
            if (node.get("args") instanceof List<?> args) {
                for (Object arg : args) collect((Map<String, Object>) arg, curBlock, allBlocksMap, nullStrategy, input, depth + 1);
            }
        }

        private void bind(Map<?, ?> sm, Map<String, Object> curBlock, Map<String, Map<String, Object>> allBlocksMap,
                          Map<String, Object> nullStrategy, FormulaInputs input) {
            String alias = sm.get("alias") != null ? sm.get("alias").toString().trim() : "";
            if (alias.isBlank()) return;
            String srcKind = sm.get("sourceKind") != null ? sm.get("sourceKind").toString() : "CURRENT_RECORD";
            String orgScope = sm.get("orgScope") != null && !sm.get("orgScope").toString().isBlank()
                    ? sm.get("orgScope").toString().trim().toUpperCase(Locale.ROOT) : "SELF";
            String fieldCode = sm.get("fieldCode") != null ? sm.get("fieldCode").toString() : "";
            String fieldKey = sm.get("fieldKey") != null ? sm.get("fieldKey").toString() : "";
            String aggMode = sm.get("aggMode") != null ? sm.get("aggMode").toString() : "SUM";
            List<String> itemKeys = sm.get("itemKeys") instanceof List<?> l ? l.stream().map(Object::toString).toList() : List.of();
            List<Map<String, Object>> fieldFilters = sm.get("fieldFilters") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();

            if ("CURRENT_RECORD".equals(srcKind) || "SELF".equals(orgScope) && "RECORD_SET".equals(srcKind)) {
                input.local(sm, curBlock, loadedRows(curBlock));
                return;
            }
            AggResult res;
            List<String> compIds;
            Map<String, Object> source = curBlock;
            Long extTmplGid = null;
            String extTmplName = null;
            switch (srcKind) {
                case "RECORD_SET" -> {
                    List<ScopedInstance> insts = resolveScopedInstances(ctx.sourceIndexGid(), orgScope);
                    res = aggregateAcrossInstances(insts, curBlock, this, fieldKey, fieldCode, itemKeys, fieldFilters, aggMode, nullStrategy, alias, periodKey);
                    compIds = insts.stream().map(ScopedInstance::compId).toList();
                }
                case "OTHER_BLOCK" -> {
                    String key = Objects.toString(sm.get("sourceBlockKey"), "");
                    source = allBlocksMap.get(key);
                    if (source == null) throw new BizException("NOT_FOUND", "计算来源本表其他数据块不存在: " + key);
                    String mode = resolveSourcePeriodMode(sm);
                    requireRelativePeriodAllowed(ctx.relUnitGid(), mode);
                    if ("SELF".equals(orgScope)) {
                        recordLineage(ctx.relUnitGid(), key, periodKey);
                        input.local(sm, source, rows(ctx.relUnitGid(), source));
                        return;
                    }
                    var insts = resolveScopedInstances(ctx.sourceIndexGid(), orgScope);
                    res = aggregateOverInstancesAndPeriods(insts, source, this, fieldKey, fieldCode, itemKeys, fieldFilters, aggMode, nullStrategy, alias, mode);
                    compIds = insts.stream().map(ScopedInstance::compId).toList();
                }
                case "EXTERNAL_TEMPLATE" -> {
                    Object extIdObj = sm.get("sourceTmplGid");
                    if (extIdObj == null || extIdObj.toString().isBlank()) {
                        throw new BizException("CONFIG_REQUIRED", "规则来源变量 [" + alias + "] 尚未配置外部模板");
                    }
                    extTmplGid = Long.parseLong(extIdObj.toString());
                    extTmplName = sm.get("sourceTmplName") != null ? sm.get("sourceTmplName").toString() : String.valueOf(extTmplGid);
                    String srcBk = sm.get("sourceBlockKey") != null ? sm.get("sourceBlockKey").toString() : "";

                    String name = extTmplName;
                    Map<String, Object> extBlk;
                    String sourcePeriodMode = resolveSourcePeriodMode(sm);
                    if ("ALL".equals(sourcePeriodMode) && !Set.of("SUM", "COUNT").contains(aggMode.toUpperCase(Locale.ROOT))) {
                        throw new BizException("VALIDATION_ERROR", "来源变量 [" + alias + "] 使用全周期 ALL 时仅支持 SUM/COUNT 汇总");
                    }
                    if ("SELF".equals(orgScope)) {
                        ExternalSource external = externalSources.computeIfAbsent(extTmplGid,
                                gid -> loadExternalSource(gid, name));
                        requireRelativePeriodAllowed(external.relGid(), sourcePeriodMode);
                        Map<String, Object> extDef = external.definition();
                        List<Map<String, Object>> extBlocks = (List<Map<String, Object>>) extDef.getOrDefault("blocks", List.of());
                        extBlk = extBlocks.stream()
                                .filter(eb -> srcBk.isBlank() || srcBk.equals(eb.get("blockKey")))
                                .findFirst()
                                .orElseThrow(() -> new BizException("NOT_FOUND", "外部表 [" + name + "] 缺少数据块: " + srcBk));
                        List<String> srcPeriods = external.noBusiness()
                                ? List.of() : sourcePeriods(external.relGid(), sourcePeriodMode);
                        res = aggregateOverPeriods(external.relGid(), srcPeriods, extBlk, this, fieldKey, fieldCode, itemKeys,
                                fieldFilters, aggMode, nullStrategy, alias);
                        compIds = List.of(ctx.sourceCompId());
                    } else {
                        // 跨单位穿透：本级无需拥有外部表实例，直接按任务绑定穿透下辖实例（AT75）
                        ExternalBinding binding = loadExternalBinding(extTmplGid, extTmplName);
                        List<Map<String, Object>> extBlocks = (List<Map<String, Object>>) binding.definition().getOrDefault("blocks", List.of());
                        extBlk = extBlocks.stream()
                                .filter(eb -> srcBk.isBlank() || srcBk.equals(eb.get("blockKey")))
                                .findFirst()
                                .orElseThrow(() -> new BizException("NOT_FOUND", "外部表 [" + name + "] 缺少数据块: " + srcBk));
                        List<ScopedInstance> insts = resolveScopedInstances(binding.sourceIndexGid(), orgScope);
                        res = aggregateOverInstancesAndPeriods(insts, extBlk, this, fieldKey, fieldCode, itemKeys,
                                fieldFilters, aggMode, nullStrategy, alias, sourcePeriodMode);
                        compIds = insts.stream().map(ScopedInstance::compId).toList();
                    }
                    source = extBlk;
                }
                default -> throw new BizException("VALIDATION_ERROR", "不支持的来源变量类型: " + srcKind);
            }
            input.fixed(sm, source, res, compIds, extTmplGid, extTmplName);
        }
    }

    /** 读取来源变量配置的期间模式：CURRENT/LAST/FIRST/OFFSET:n/ALL，缺省 CURRENT（CR-010 K18/K19）。 */
    private static String resolveSourcePeriodMode(Map<?, ?> sourceSpec) {
        Object raw = sourceSpec.get("sourcePeriod");
        if (raw == null || raw.toString().isBlank()) return "CURRENT";
        String mode = raw.toString().trim().toUpperCase(Locale.ROOT);
        if (mode.startsWith("OFFSET")) return "OFFSET:" + mode.substring("OFFSET".length()).replace(":", "").trim();
        return mode;
    }

    private AggResult aggregateOverPeriods(long sourceRelGid, List<String> periods, Map<String, Object> blockDef,
                                           Snapshot cache, String fieldKey, String fieldCode,
                                           List<String> itemKeys, List<Map<String, Object>> fieldFilters,
                                           String aggMode, Map<String, Object> nullStrategy, String alias) {
        if (periods.isEmpty()) return emptyAggregate(aggMode, nullStrategy);
        List<AggResult> parts = new ArrayList<>();
        for (String p : periods) {
            cache.recordLineage(sourceRelGid, String.valueOf(blockDef.get("blockKey")), p);
            parts.add(aggregateSourceRowsWithCount(cache.rows(sourceRelGid, blockDef, p),
                    blockDef, fieldKey, fieldCode, itemKeys, fieldFilters, aggMode, nullStrategy, alias));
        }
        return foldAggregates(parts, aggMode, nullStrategy);
    }

    private AggResult aggregateOverInstancesAndPeriods(List<ScopedInstance> instances, Map<String, Object> blockDef,
                                                       Snapshot cache, String fieldKey, String fieldCode,
                                                       List<String> itemKeys, List<Map<String, Object>> fieldFilters,
                                                       String aggMode, Map<String, Object> nullStrategy,
                                                       String alias, String sourcePeriodMode) {
        if (instances.isEmpty()) return emptyAggregate(aggMode, nullStrategy);
        cache.requireRelativePeriodAllowed(instances.get(0).relGid(), sourcePeriodMode);
        // 以来源资料首个实例解析合法期间集合；同模板同资料形态的实例集合一致
        List<String> periods = cache.sourcePeriods(instances.get(0).relGid(), sourcePeriodMode);
        if (periods.isEmpty()) return emptyAggregate(aggMode, nullStrategy);
        List<AggResult> parts = new ArrayList<>();
        for (String p : periods) {
            for (ScopedInstance inst : instances) {
                cache.recordLineage(inst.relGid(), String.valueOf(blockDef.get("blockKey")), p);
            }
            parts.add(aggregateAcrossInstances(instances, blockDef, cache, fieldKey, fieldCode, itemKeys,
                    fieldFilters, aggMode, nullStrategy, alias, p));
        }
        return foldAggregates(parts, aggMode, nullStrategy);
    }

    private AggResult emptyAggregate(String aggMode, Map<String, Object> nullStrategy) {
        String mode = aggMode != null ? aggMode.toUpperCase(Locale.ROOT) : "SUM";
        if ("COUNT".equals(mode)) return new AggResult(BigDecimal.ZERO, 0);
        BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                ? BigDecimal.ZERO : null;
        return new AggResult(emptyVal, 0);
    }

    private AggResult foldAggregates(List<AggResult> parts, String aggMode, Map<String, Object> nullStrategy) {
        String mode = aggMode != null ? aggMode.toUpperCase(Locale.ROOT) : "SUM";
        if ("COUNT".equals(mode)) {
            long count = parts.stream().mapToLong(AggResult::matchedRowCount).sum();
            return new AggResult(BigDecimal.valueOf(count), (int) Math.min(count, Integer.MAX_VALUE));
        }
        BigDecimal sum = null;
        int matched = 0;
        for (AggResult part : parts) {
            matched += part.matchedRowCount();
            if (part.value() != null) sum = sum == null ? part.value() : sum.add(part.value());
        }
        if (sum == null) return emptyAggregate(mode, nullStrategy);
        return new AggResult(sum, matched);
    }

    private AggResult aggregateAcrossInstances(List<ScopedInstance> instances, Map<String, Object> blockDef,
                                               Snapshot cache, String fieldKey, String fieldCode,
                                               List<String> itemKeys, List<Map<String, Object>> fieldFilters,
                                               String aggMode, Map<String, Object> nullStrategy, String alias,
                                               String readPeriod) {
        List<ScopedInstance> active = instances.stream().filter(i -> !i.noBusiness()).toList();
        String mode = aggMode != null ? aggMode.toUpperCase(Locale.ROOT) : "SUM";
        if (active.isEmpty()) {
            if ("COUNT".equals(mode)) return new AggResult(BigDecimal.ZERO, 0);
            BigDecimal emptyVal = "ZERO".equalsIgnoreCase(String.valueOf(nullStrategy.getOrDefault("sumEmpty", "NULL")))
                    ? BigDecimal.ZERO : null;
            return new AggResult(emptyVal, 0);
        }

        // 大明细跨单位 SUM / COUNT 下推数据库 SQL / 流式聚合（AT75）
        if ("DETAIL".equals(blockDef.get("tableType")) && ("SUM".equals(mode) || "COUNT".equals(mode))) {
            return detailReader.aggregate(cache, active, blockDef, readPeriod, fieldKey, fieldCode, fieldFilters, mode, nullStrategy);
        }

        List<Map<String, Object>> allRows = new ArrayList<>();
        for (ScopedInstance inst : active) {
            allRows.addAll(cache.rows(inst.relGid(), blockDef, readPeriod));
        }
        return aggregateSourceRowsWithCount(allRows, blockDef, fieldKey, fieldCode, itemKeys, fieldFilters, mode, nullStrategy, alias);
    }
}
