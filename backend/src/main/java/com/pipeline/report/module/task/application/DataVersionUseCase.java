package com.pipeline.report.module.task.application;

import com.pipeline.report.adapter.port.MenuAuthPort;
import com.pipeline.report.shared.error.BizException;
import com.pipeline.report.shared.jdbc.JsonCodec;
import com.pipeline.report.shared.identity.UserContext;
import com.pipeline.report.shared.value.SnowflakeIdGenerator;
import com.pipeline.report.kernel.audit.AuditTrailService;
import com.pipeline.report.kernel.execution.ExecutionLedgerService;
import com.pipeline.report.module.approval.facade.ApprovalFacade;
import com.pipeline.report.module.fetch.facade.FetchProfileFacade;
import com.pipeline.report.module.fill.facade.FillInstanceFacade;
import com.pipeline.report.module.fill.facade.FillDataFacade;
import com.pipeline.report.module.task.infra.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class DataVersionUseCase {
    private final TaskRepository tasks;
    private final DataVersionRepository versions;
    private final TaskBindingRepository links;
    private final MenuAuthPort authAdapter;
    private final SnowflakeIdGenerator idGenerator;
    private final AuditTrailService auditLogService;
    private final FetchProfileFacade fetchProfileService;
    private final ExecutionLedgerService ledger;
    private final FillInstanceFacade instancesFacade;
    private final FillDataFacade data;
    private final ApprovalFacade approval;

    public List<Map<String, Object>> listDataVersions(Long taskGid) {
        return versions.listDataVersions(taskGid);
    }

    /**
     * 冻结或解冻整套监审数据版本（A12 / AT18 / AT66）。
     * 解冻不自动退回或恢复资格；冻结不取消已有有效资格。
     */
    // @feature data-version @rule AT18
    @Transactional
    public Map<String, Object> setVersionFreeze(Long dataVersionGid, boolean freeze) {
        authAdapter.requireMenu("VERSION_MANAGE");
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        List<Long> taskGids = versions.owners(dataVersionGid);
        if (taskGids.isEmpty()) {
            throw new BizException("NOT_FOUND", "监审数据版本不存在: " + dataVersionGid);
        }
        Long taskGid = taskGids.get(0);
        tasks.lock(taskGid);
        instancesFacade.lockVersion(taskGid, dataVersionGid, freeze);
        versions.freeze(dataVersionGid, freeze, now, user);
        auditLogService.record(taskGid, null, null, "DATA_VERSION_FREEZE", String.valueOf(dataVersionGid),
                null, null, null, Map.of("frozen", freeze), freeze ? "冻结监审数据版本" : "解冻监审数据版本");
        return Map.of("dataVersionGid", dataVersionGid, "frozen", freeze);
    }

    /**
     * 绑定或解除监审数据版本的取数方案（CR-004 / AT79）。
     */
    // @feature data-version @rule AT79
    @Transactional
    public Map<String, Object> bindFetchProfile(Long dataVersionGid, Long fetchProfileGid) {
        authAdapter.requireMenu("VERSION_MANAGE");
        List<Long> taskGids = versions.owners(dataVersionGid);
        if (taskGids.isEmpty()) {
            throw new BizException("NOT_FOUND", "监审数据版本不存在: " + dataVersionGid);
        }
        Long taskGid = taskGids.get(0);
        tasks.lock(taskGid);
        List<Map<String, Object>> extRows = versions.extension(dataVersionGid);
        if (!extRows.isEmpty()) {
            Map<String, Object> ext = extRows.get(0);
            if (ext.get("IS_FROZEN") != null && ((Number) ext.get("IS_FROZEN")).intValue() == 1) {
                throw new BizException("FROZEN", "当前监审数据版本已整版本冻结，禁止变更取数方案");
            }
            if ("PREPARING".equals(String.valueOf(ext.get("COPY_STATE")))) {
                throw new BizException("CONFLICT", "当前监审数据版本正在复制准备中，请稍后再变更取数方案");
            }
        }

        String profileName = null;
        if (fetchProfileGid != null) {
            profileName = fetchProfileService.requireEnabledName(fetchProfileGid, false);
            // CR-009：绑定前校验方案路由的规则在本数据版本各资料采用中的模板版本里都存在
            fetchProfileService.assertProfileCompatibleWithDataVersion(fetchProfileGid, dataVersionGid);
        }
        String user = UserContext.require().getUsername();
        Timestamp now = Timestamp.from(Instant.now());
        versions.bindProfile(dataVersionGid, fetchProfileGid, extRows.isEmpty(), now, user);
        auditLogService.record(taskGid, null, null, "DATA_VERSION_FETCH_PROFILE", String.valueOf(dataVersionGid),
                null, null, null, Map.of("fetchProfileGid", fetchProfileGid != null ? fetchProfileGid : ""),
                fetchProfileGid != null ? ("绑定取数方案：" + profileName) : "解除取数方案绑定（恢复模板默认）");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dataVersionGid", dataVersionGid);
        out.put("fetchProfileGid", fetchProfileGid);
        out.put("fetchProfileName", profileName);
        return out;
    }

    @Transactional
    public Map<String, Object> copyDataVersion(Long taskGid, Long fromVersionGid, String newCode, String newName, String desc, String requestId) {
        return copyDataVersion(taskGid, fromVersionGid, newCode, newName, desc, requestId, null);
    }

    /**
     * 复制监审数据版本（V01～V03 / AT16 / Q03）。
     * 复制当前已保存值（含维度、明细、三类实体及汇总值/人工调整），不隐式重算；
     * 新版本内所有实例恢复草稿、解除冻结、新建轮次且不继承原审批凭据与取数资格。
     */
    // @feature data-version @rule AT16
    @Transactional
    public Map<String, Object> copyDataVersion(Long taskGid, Long fromVersionGid, String newCode, String newName, String desc, String requestId, Long fetchProfileGid) {
        authAdapter.requireMenu("VERSION_MANAGE");
        String user = UserContext.require().getUsername();
        String reqId = (requestId != null && !requestId.isBlank()) ? requestId : ("COPY_VER-" + UUID.randomUUID());

        // 获取任务级排他行锁，与 RebindMigrationUseCase.adoptMigration 跨事务互斥
        tasks.lock(taskGid);

        // 互斥检查：如果该任务下存在 PREPARING 中的换版绑定，阻止复制
        Integer preparing = links.preparing(taskGid);
        if (preparing != null && preparing > 0) {
            throw new BizException("BINDING_CHANGED", "当前任务正在执行模板换版迁移，请稍后再复制数据版本", null, true);
        }

        // V01/V02：来源版本必须存在且属于当前任务，否则会静默创建一条无实例、父版本指向外部任务的空版本
        var srcTaskGid = versions.owners(fromVersionGid);
        if (srcTaskGid.isEmpty() || !taskGid.equals(srcTaskGid.get(0))) {
            throw new BizException("NOT_FOUND", "来源数据版本不存在或不属于当前任务: " + fromVersionGid);
        }

        String reqHash = JsonCodec.sha256(Map.of(
                "taskGid", taskGid,
                "fromVersionGid", fromVersionGid,
                "newCode", newCode != null ? newCode : "",
                "newName", newName != null ? newName : ""
        ));
        // 幂等检查（同 ID 同参重放，同 ID 变参拒绝）
        var previous = ledger.findRequest(taskGid, reqId);
        if (previous.isPresent()) {
            var replay = previous.get();
            if (!reqHash.equals(replay.hash())) {
                throw new BizException("IDEMPOTENT_CONFLICT", "版本复制幂等请求ID [" + reqId + "] 参数不一致，拒绝重放");
            }
            return JsonCodec.parseMap(replay.resultJson());
        }
        if (fetchProfileGid != null) {
            fetchProfileService.requireEnabledName(fetchProfileGid, true);
            fetchProfileService.assertProfileCompatibleWithDataVersion(fetchProfileGid, fromVersionGid);
        }
        var sources = instancesFacade.lockVersion(taskGid, fromVersionGid, false);
        long execGid = ledger.createExecution(ExecutionLedgerService.NewExecution.builder()
                .taskGid(taskGid).kind("VERSION_COPY").requestId(reqId).requestHash(reqHash)
                .state("PREPARING").expectedContext(Map.of()).runConfig(Map.of()).build());
        long newVerGid = idGenerator.nextId();
        Timestamp now = Timestamp.from(Instant.now());

        versions.insert(newVerGid, fromVersionGid, taskGid, desc, newCode, newName, now, user);
        versions.beginCopy(newVerGid, fromVersionGid, execGid, fetchProfileGid, now, user);

        int copiedInstances = 0;
        int copiedRows = 0;
        for (long source : sources) {
            var target = instancesFacade.copyInstance(source, newVerGid);
            long round = approval.initializeRound(target.id(), user);
            instancesFacade.attachInitialRound(target.id(), round);
            if (!target.queryOnly()) copiedRows += data.copyVersionRows(source, target.id());
            copiedInstances++;
        }

        versions.finishCopy(now, user, newVerGid);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("dataVersionGid", newVerGid);
        summary.put("calVersion", newCode);
        summary.put("versionName", newName);
        summary.put("copiedFromVersionGid", fromVersionGid);
        summary.put("copiedInstances", copiedInstances);
        summary.put("copiedRows", copiedRows);
        summary.put("copyState", "READY");

        if (!ledger.updateExecution(execGid, "PREPARING", "COMMITTED", summary)) {
            throw new BizException("REV_CONFLICT", "版本复制台账已变更");
        }
        auditLogService.record(taskGid, null, execGid, "VERSION_COPY", String.valueOf(newVerGid),
                null, null, Map.of("fromVersionGid", fromVersionGid), summary, "复制监审数据版本");
        return summary;
    }
}
