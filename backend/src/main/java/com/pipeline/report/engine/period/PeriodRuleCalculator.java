package com.pipeline.report.engine.period;

import com.pipeline.report.shared.error.BizException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 仅保存任务期间规则，期间元数据由调用方装载。 */
// @feature calc-validate @rule AT84
public record PeriodRuleCalculator(String periodType, Integer startYear, Integer endYear, boolean split) {
    private static final String PERIOD_KEY_PREFIX = "YEAR:";
    private static final String LEGACY_PERIOD_KEY = "TASK_PERIOD";

    public PeriodRuleCalculator {
        periodType = periodType == null ? "YEAR" : periodType.trim().toUpperCase(Locale.ROOT);
        if (!"YEAR".equals(periodType)) {
            throw new BizException("PERIOD_TYPE_UNSUPPORTED",
                    "监审任务周期类型 [" + periodType + "] 本期未开放，仅支持 YEAR；请修正任务配置后重试");
        }
        if (startYear == null || endYear == null || startYear > endYear) {
            throw new BizException("CONFIG_REQUIRED", "监审任务起止年配置不合法：" + startYear + "-" + endYear);
        }
    }

    /** 合法期间集合：分份为任务各年；整期为任务周期类型的末个周期。 */
    public List<String> allowedPeriods() {
        List<String> periods = new ArrayList<>();
        if (split()) {
            for (int y = startYear(); ; y++) {
                periods.add(periodKeyOf(y));
                if (y == endYear()) break;
            }
        } else {
            periods.add(periodKeyOf(endYear()));
        }
        return List.copyOf(periods);
    }

    /** 默认期间：末个周期（分份与整期一致）。 */
    public String defaultPeriod() {
        return periodKeyOf(endYear());
    }

    /**
     * 规范化入参期间。
     *
     * @param requireExplicit 分份资料是否必须显式传入期间（写操作、取数与回导传 true；只读首屏传 false 取默认末年）
     */
    // @feature calc-validate @rule AT84
    public String normalize(String requested, boolean requireExplicit) {
        String raw = requested == null ? "" : requested.trim();
        List<String> allowed = allowedPeriods();
        if (raw.isEmpty()) {
            if (split() && requireExplicit) {
                throw new BizException("PERIOD_REQUIRED", "按周期分份的资料必须明确期间，可选：" + String.join("、", allowed));
            }
            return defaultPeriod();
        }
        // 旧 TASK_PERIOD 仅作为末年别名兼容，解析结果不再写回哨兵
        if (LEGACY_PERIOD_KEY.equalsIgnoreCase(raw)) {
            return defaultPeriod();
        }
        int year = yearOf(raw);
        if (year < 0 || !allowed.contains(periodKeyOf(year))) {
            String mode = split() ? "分份资料仅接受任务起止年内的年度期间" : "整期资料仅接受末个周期";
            throw new BizException("PERIOD_NOT_ALLOWED",
                    "期间 [" + raw + "] 不合法，" + mode + "；合法期间：" + String.join("、", allowed));
        }
        return periodKeyOf(year);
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
    // @feature calc-validate @rule AT84
    public static List<String> resolveRelativePeriods(List<String> allowed, String current, String mode) {
        if (allowed == null || allowed.isEmpty()) return List.of();
        String m = mode == null || mode.isBlank() ? "CURRENT" : mode.trim().toUpperCase(Locale.ROOT);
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
        return List.of(current);
    }
}
