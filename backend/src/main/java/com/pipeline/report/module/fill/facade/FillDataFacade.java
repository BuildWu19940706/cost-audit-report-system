package com.pipeline.report.module.fill.facade;

import com.pipeline.report.kernel.guard.InstanceBusinessDataPort;
import com.pipeline.report.kernel.guard.ChangeOrigin;
import java.util.Map;

/** 整表有数检查包含所有期间、明细及历史实体。提报方必须先持有实例锁。 */
public interface FillDataFacade extends InstanceBusinessDataPort {
    @Override
    boolean hasAnyBusinessData(Long relUnitGid);

    Map<String, Object> loadBlockRows(Long id, Map<String, Object> block, String period, int page, int size);

    /** 未指定来源时执行包含代填检查的回导策略。 */
    default Map<String, Object> saveGeneratedBlockData(Long id, String blockKey, Map<String, Object> request) {
        return saveGeneratedBlockData(id, blockKey, request, ChangeOrigin.EXCEL_IMPORT);
    }

    Map<String, Object> saveGeneratedBlockData(Long id, String blockKey, Map<String, Object> request, ChangeOrigin origin);

    /** 复制同任务、同单位、同模板的一个块，包含全部期间。 */
    int copyBlockData(long sourceId, long targetId, String blockKey);

    /** 加入调用方的换版事务，调用方负责同事务切换绑定及实例模板指针。 */
    int migrateBlockData(long id, String blockKey, long fromVersion, long toVersion);

    boolean hasMaterialData(long task, long index, String excludedPeriod);

    int copyVersionRows(long source, long target);

    void migrateVersionRows(long id, long from, long to);
}
