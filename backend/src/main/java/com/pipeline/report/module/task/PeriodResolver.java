package com.pipeline.report.module.task;

import com.pipeline.report.common.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 监审任务周期类型与资料期间解析（CR-010 / S09 / AT84）。
 * 口径：
 * <ul>
 *   <li>周期类型取任务 {@code PERIOD_TYPE}，本期仅接受 {@code YEAR}，其余枚举一律报错不回退。</li>
 *   <li>资料是否分份取 {@code OOS_PC_SOURCE_INDEX.IS_COM_ANN}：1 分份，0/NULL 整期一份。</li>
 *   <li>分份资料按任务起止年展开；整期资料只保留任务周期类型末个周期（本期即末年 {@code YEAR:<END_YEAR>}）。</li>
 *   <li>旧 {@code TASK_PERIOD} 仅作为末年入参别名兼容读取，解析结果始终是具体年份期间，不再写回哨兵。</li>
 * </ul>
 */
// @feature fill-workspace @rule AT84
@Service
@RequiredArgsConstructor
public class PeriodResolver {

    public static final String PERIOD_TYPE_YEAR = "YEAR";
    public static final String LEGACY_PERIOD_KEY = "TASK_PERIOD";
    private static final String PERIOD_KEY_PREFIX = "YEAR:";
    public static final String SCOPE_SEPARATOR = "@";

    private final JdbcTemplate jdbcTemplate;

    /** 资料实例的期间上下文。 */
    public record MaterialPeriod(long relUnitGid, long taskGid, long sourceIndexGid,
                                 String periodType, int startYear, int endYear, boolean split) {
    }

    public MaterialPeriod resolve(long relUnitGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT u.TASK_GID, u.SOURCE_INDEX_GID, " +
                        "COALESCE(t.PERIOD_TYPE, 'YEAR') AS PERIOD_TYPE, t.START_YEAR, t.END_YEAR, " +
                        "COALESCE(idx.IS_COM_ANN, 0) AS IS_COM_ANN " +
                        "FROM OOS_PC_SOURCE_IND_REL_UNIT u " +
                        "JOIN OOS_PC_AUDIT_TASKS t ON t.TASK_GID = u.TASK_GID " +
                        "LEFT JOIN OOS_PC_SOURCE_INDEX idx ON idx.SOURCE_INDEX_GID = u.SOURCE_INDEX_GID " +
                        "WHERE u.REL_UNIT_GID = ?",
                relUnitGid);
        if (rows.isEmpty()) {
            throw new BizException("NOT_FOUND", "资料实例不存在: " + relUnitGid);
        }
        Map<String, Object> r = rows.get(0);
        return build(relUnitGid, r);
    }

    public MaterialPeriod resolveByTaskAndIndex(long taskGid, long sourceIndexGid) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT t.TASK_GID, t.START_YEAR, t.END_YEAR, COALESCE(t.PERIOD_TYPE, 'YEAR') AS PERIOD_TYPE, " +
                        "COALESCE(idx.IS_COM_ANN, 0) AS IS_COM_ANN " +
                        "FROM OOS_PC_AUDIT_TASKS t LEFT JOIN OOS_PC_SOURCE_INDEX idx ON idx.SOURCE_INDEX_GID = ? " +
                        "WHERE t.TASK_GID = ?",
                sourceIndexGid, taskGid);
        if (rows.isEmpty()) {
            throw new BizException("NOT_FOUND", "监审任务不存在: " + taskGid);
        }
        return build(-1L, rows.get(0));
    }

    private MaterialPeriod build(long relUnitGid, Map<String, Object> r) {
        String periodType = r.get("PERIOD_TYPE") != null ? r.get("PERIOD_TYPE").toString().trim().toUpperCase() : PERIOD_TYPE_YEAR;
        if (!PERIOD_TYPE_YEAR.equals(periodType)) {
            throw new BizException("PERIOD_TYPE_UNSUPPORTED",
                    "监审任务周期类型 [" + periodType + "] 本期未开放，仅支持 YEAR；请修正任务配置后重试");
        }
        Integer startYear = r.get("START_YEAR") != null ? ((Number) r.get("START_YEAR")).intValue() : null;
        Integer endYear = r.get("END_YEAR") != null ? ((Number) r.get("END_YEAR")).intValue() : null;
        if (startYear == null || endYear == null || startYear > endYear) {
            throw new BizException("CONFIG_REQUIRED", "监审任务起止年配置不合法：" + startYear + "-" + endYear);
        }
        boolean split = r.get("IS_COM_ANN") != null && ((Number) r.get("IS_COM_ANN")).intValue() == 1;
        long taskGid = r.get("TASK_GID") != null ? ((Number) r.get("TASK_GID")).longValue() : 0L;
        long sourceIndexGid = r.get("SOURCE_INDEX_GID") != null ? ((Number) r.get("SOURCE_INDEX_GID")).longValue() : 0L;
        return new MaterialPeriod(relUnitGid, taskGid, sourceIndexGid, periodType, startYear, endYear, split);
    }

    /** 合法期间集合：分份为任务各年；整期为任务周期类型的末个周期。 */
    public List<String> allowedPeriods(MaterialPeriod mp) {
        List<String> periods = new ArrayList<>();
        if (mp.split()) {
            for (int y = mp.startYear(); y <= mp.endYear(); y++) {
                periods.add(periodKeyOf(y));
            }
        } else {
            periods.add(periodKeyOf(mp.endYear()));
        }
        return List.copyOf(periods);
    }

    /** 默认期间：末个周期（分份与整期一致）。 */
    public String defaultPeriod(MaterialPeriod mp) {
        return periodKeyOf(mp.endYear());
    }

    /**
     * 规范化入参期间。
     *
     * @param requireExplicit 分份资料是否必须显式传入期间（写操作、取数与回导传 true；只读首屏传 false 取默认末年）
     */
    public String normalize(MaterialPeriod mp, String requested, boolean requireExplicit) {
        String raw = requested == null ? "" : requested.trim();
        List<String> allowed = allowedPeriods(mp);
        if (raw.isEmpty()) {
            if (mp.split() && requireExplicit) {
                throw new BizException("PERIOD_REQUIRED", "按周期分份的资料必须明确期间，可选：" + String.join("、", allowed));
            }
            return defaultPeriod(mp);
        }
        // 旧 TASK_PERIOD 仅作为末年别名兼容，解析结果不再写回哨兵
        if (LEGACY_PERIOD_KEY.equalsIgnoreCase(raw)) {
            return defaultPeriod(mp);
        }
        int year = yearOf(raw);
        if (year < 0 || !allowed.contains(periodKeyOf(year))) {
            String mode = mp.split() ? "分份资料仅接受任务起止年内的年度期间" : "整期资料仅接受末个周期";
            throw new BizException("PERIOD_NOT_ALLOWED",
                    "期间 [" + raw + "] 不合法，" + mode + "；合法期间：" + String.join("、", allowed));
        }
        return periodKeyOf(year);
    }

    public String normalizeForWrite(long relUnitGid, String requested) {
        return normalize(resolve(relUnitGid), requested, true);
    }

    public String normalizeForRead(long relUnitGid, String requested) {
        return normalize(resolve(relUnitGid), requested, false);
    }

    /** 前端期间下拉与上下文展示。 */
    public Map<String, Object> describe(MaterialPeriod mp) {
        String defaultPeriod = defaultPeriod(mp);
        List<Map<String, Object>> periods = new ArrayList<>();
        for (String key : allowedPeriods(mp)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("periodKey", key);
            item.put("periodYear", yearOf(key));
            item.put("label", mp.split() ? yearOf(key) + "年" : "整期（" + yearOf(key) + "）");
            item.put("default", key.equals(defaultPeriod));
            periods.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("periodType", mp.periodType());
        out.put("split", mp.split());
        out.put("isComAnn", mp.split());
        out.put("startYear", mp.startYear());
        out.put("endYear", mp.endYear());
        out.put("defaultPeriodKey", defaultPeriod);
        out.put("periods", periods);
        return out;
    }

    public static String periodKeyOf(int year) {
        return PERIOD_KEY_PREFIX + year;
    }

    public static int yearOf(String periodKey) {
        if (periodKey == null) return -1;
        String s = periodKey.trim();
        if (!s.startsWith(PERIOD_KEY_PREFIX)) return -1;
        String digits = s.substring(PERIOD_KEY_PREFIX.length());
        if (digits.length() != 4) return -1;
        for (int i = 0; i < digits.length(); i++) {
            if (!Character.isDigit(digits.charAt(i))) return -1;
        }
        return Integer.parseInt(digits);
    }

    /**
     * 跨期来源相对期间解析：CURRENT/LAST/FIRST/OFFSET:n/ALL，返回来源资料应读取的期间集合（CR-010 K18/K19）。
     * OFFSET 相对当前期间在来源合法期间集合中的位置；越界返回空集合，由调用方读空。
     */
    public static List<String> resolveRelativePeriods(List<String> allowed, String current, String mode) {
        if (allowed == null || allowed.isEmpty()) return List.of();
        String m = mode == null || mode.isBlank() ? "CURRENT" : mode.trim().toUpperCase();
        if (m.startsWith("OFFSET")) {
            String rest = m.substring("OFFSET".length()).replace(":", "").trim();
            m = "OFFSET:" + rest;
        }
        if ("ALL".equals(m)) return allowed;
        if ("LAST".equals(m)) return List.of(allowed.get(allowed.size() - 1));
        if ("FIRST".equals(m)) return List.of(allowed.get(0));
        if (m.startsWith("OFFSET:")) {
            int currentIdx = allowed.indexOf(current);
            if (currentIdx < 0) return List.of();
            try {
                int targetIdx = currentIdx + Integer.parseInt(m.substring("OFFSET:".length()).trim());
                return targetIdx >= 0 && targetIdx < allowed.size() ? List.of(allowed.get(targetIdx)) : List.of();
            } catch (NumberFormatException e) {
                throw new BizException("VALIDATION_ERROR", "来源期间相对偏移格式非法，应为 OFFSET:n: " + mode);
            }
        }
        if (!"CURRENT".equals(m)) {
            throw new BizException("VALIDATION_ERROR",
                    "不支持的来源期间模式: " + mode + "（可选 CURRENT/LAST/FIRST/OFFSET:n/ALL）");
        }
        return allowed.contains(current) ? List.of(current) : List.of(current);
    }

    /** 按块 × 期间存状态；旧扁平键继续作为末年状态兼容读取。 */
    public static String scopedBlockKey(String blockKey, String periodKey) {
        return blockKey + SCOPE_SEPARATOR + periodKey;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> readBlockState(Map<String, Object> allStates, String blockKey,
                                                     String periodKey, String defaultPeriodKey) {
        if (allStates == null) return Map.of();
        Object scoped = allStates.get(scopedBlockKey(blockKey, periodKey));
        if (scoped instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        if (periodKey != null && periodKey.equals(defaultPeriodKey) && allStates.get(blockKey) instanceof Map<?, ?> flat) {
            return (Map<String, Object>) flat;
        }
        return Map.of();
    }

    /** 写入块状态：始终写块×期间键；末年同时镜像旧扁平键，保证旧读取方兼容。 */
    @SuppressWarnings("unchecked")
    public static void writeBlockState(Map<String, Object> allStates, String blockKey, String periodKey,
                                       Map<String, Object> state, String defaultPeriodKey) {
        allStates.put(scopedBlockKey(blockKey, periodKey), state);
        if (periodKey != null && periodKey.equals(defaultPeriodKey)) {
            allStates.put(blockKey, state);
        }
    }
}
