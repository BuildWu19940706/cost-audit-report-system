package com.pipeline.report.adapter.mock;

import com.pipeline.report.adapter.port.FetchPageResponse;

import com.pipeline.report.adapter.port.ExternalFetchPort;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

/**
 * 模拟数据中台与系统内部统计预置接口适配器（仅 {@code local}/{@code demo} Profile 加载，ARCH-06）。
 * 支持通过 params.mockScenario 注入测试场景（EMPTY_RESULT / MISSING_FIELD / PAGE_INCOMPLETE / API_ERROR / DUPLICATE_OTHER）。
 */
@Component
@Profile({"local", "demo"})
public class MockExternalFetchAdapter implements ExternalFetchPort {

    @Override
    public FetchPageResponse fetchPage(String resourceCode, Map<String, Object> params, int pageNo, int pageSize) {
        if ("IF_MID_TRUST_REVENUE_QUERY".equals(resourceCode)) {
            return fetchJointTrustRevenueQuery(params, pageNo, pageSize);
        }
        String scenario = params != null && params.get("mockScenario") != null
                ? params.get("mockScenario").toString() : "NORMAL";
        String compCode = params != null && params.get("compCode") != null
                ? params.get("compCode").toString() : "1001";
        String year = params != null && params.get("year") != null
                ? params.get("year").toString() : "2025";
        String batch = resourceCode + "_" + compCode + "_" + year + "_" + Instant.now().toEpochMilli();

        if ("API_ERROR".equals(scenario)) {
            return FetchPageResponse.builder()
                    .success(false)
                    .sourceBatch(batch)
                    .errorMessage("模拟接口调用超时/权限拒绝")
                    .build();
        }
        if ("EMPTY_RESULT".equals(scenario)) {
            return FetchPageResponse.builder()
                    .success(true)
                    .sourceBatch(batch)
                    .pageNo(1)
                    .totalPages(1)
                    .totalCount(0)
                    .hasMore(false)
                    .expectedFields(expectedFieldsFor(resourceCode))
                    .rows(List.of())
                    .build();
        }

        List<Map<String, Object>> allRows = buildMockRows(resourceCode, compCode, year, scenario);
        int total = allRows.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) total / Math.max(pageSize, 1)));
        int from = Math.min((pageNo - 1) * pageSize, total);
        int to = Math.min(from + pageSize, total);
        List<Map<String, Object>> pageRows = new ArrayList<>(allRows.subList(from, to));

        if ("PAGE_INCOMPLETE".equals(scenario) && pageNo >= 2) {
            return FetchPageResponse.builder()
                    .success(false)
                    .sourceBatch(batch)
                    .pageNo(pageNo)
                    .errorMessage("分页拉取中断：第 " + pageNo + " 页接口异常")
                    .build();
        }

        if ("MISSING_FIELD".equals(scenario) && !pageRows.isEmpty()) {
            Map<String, Object> broken = new LinkedHashMap<>(pageRows.get(0));
            String missingKey = expectedFieldsFor(resourceCode).get(expectedFieldsFor(resourceCode).size() - 1);
            broken.remove(missingKey);
            pageRows.set(0, broken);
        }

        return FetchPageResponse.builder()
                .success(true)
                .sourceBatch(batch)
                .pageNo(pageNo)
                .totalPages(totalPages)
                .totalCount(total)
                .hasMore(pageNo < totalPages)
                .expectedFields(expectedFieldsFor(resourceCode))
                .rows(pageRows)
                .build();
    }

    private List<String> expectedFieldsFor(String resourceCode) {
        return switch (resourceCode) {
            case "IF_MID_BASIC_INDICATORS", "IF_MID_BASIC_INDICATORS_AUDIT" -> List.of("itemCode", "itemName", "val2023", "val2024", "val2025", "remark");
            case "IF_MID_TRUST_REVENUE" -> List.of("contractNo", "customerName", "serviceType", "revenueAmt", "taxRate", "remark");
            case "IF_MID_TRUST_REVENUE_QUERY" -> List.of("compCode", "compName", "contractNo", "customerName", "serviceType", "revenueAmt", "taxRate", "remark");
            case "IF_MID_RENTAL_ASSETS" -> List.of("assetCode", "assetName", "assetType", "originalValue", "netValue", "depreciationYear");
            case "IF_INNER_COST_SUMMARY" -> List.of("itemCode", "totalAmount");
            default -> List.of("code", "value");
        };
    }

    /**
     * CR-026 中台多单位联合分页查询 Mock（IF_MID_TRUST_REVENUE_QUERY）：
     * 一次接收多单位编码集合 compCodes，下推执行 EQ/LIKE/RANGE/IN 筛选与稳定排序，返回真实 totalCount 与当前页行。
     * 注意：Mock 不伪造带时间戳的 sourceBatch 作为稳定快照标识。
     */
    @SuppressWarnings("unchecked")
    private FetchPageResponse fetchJointTrustRevenueQuery(Map<String, Object> params, int pageNo, int pageSize) {
        String scenario = params != null && params.get("mockScenario") != null
                ? params.get("mockScenario").toString() : "NORMAL";
        String year = params != null && params.get("year") != null
                ? params.get("year").toString() : "2025";
        List<String> expectedFields = expectedFieldsFor("IF_MID_TRUST_REVENUE_QUERY");

        if ("API_ERROR".equals(scenario)) {
            return FetchPageResponse.builder()
                    .success(false)
                    .errorMessage("模拟中台联合查询接口调用异常")
                    .build();
        }
        if ("EMPTY_RESULT".equals(scenario)) {
            return FetchPageResponse.builder()
                    .success(true)
                    .pageNo(Math.max(1, pageNo))
                    .totalPages(0)
                    .totalCount(0)
                    .hasMore(false)
                    .expectedFields(expectedFields)
                    .rows(List.of())
                    .build();
        }

        List<String> compCodes = new ArrayList<>();
        if (params != null && params.get("compCodes") instanceof Collection<?> col) {
            for (Object item : col) {
                if (item != null && !item.toString().isBlank()) {
                    compCodes.add(item.toString().trim());
                }
            }
        } else if (params != null && params.get("compCode") != null && !params.get("compCode").toString().isBlank()) {
            compCodes.add(params.get("compCode").toString().trim());
        }
        if (compCodes.isEmpty()) {
            return FetchPageResponse.builder()
                    .success(false)
                    .errorMessage("缺少必需的单位编码集合参数 compCodes")
                    .build();
        }

        List<Map<String, Object>> criteria = params != null && params.get("filters") instanceof List<?> fl
                ? (List<Map<String, Object>>) fl : List.of();
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.max(1, pageSize);

        // 构造确定性多单位数据集（含跨单位同合同号与有效零金额记录）
        List<Map<String, Object>> allRows = new ArrayList<>();
        for (String cc : compCodes) {
            String cname = resolveMockCompName(cc);
            BigDecimal factor = decimalFactor(cc);
            allRows.add(row(
                    "compCode", cc, "compName", cname,
                    "contractNo", "HT-" + year + "-001",
                    "customerName", "华东燃气集团",
                    "serviceType", "管线代维",
                    "revenueAmt", new BigDecimal("120.50").multiply(factor).setScale(2, RoundingMode.HALF_UP).toPlainString(),
                    "taxRate", "0.06",
                    "remark", "中台联合同步-" + cc
            ));
            allRows.add(row(
                    "compCode", cc, "compName", cname,
                    "contractNo", "HT-" + year + "-002",
                    "customerName", "江苏能源公司",
                    "serviceType", "站场巡检",
                    "revenueAmt", new BigDecimal("85.00").multiply(factor).setScale(2, RoundingMode.HALF_UP).toPlainString(),
                    "taxRate", "0.06",
                    "remark", null
            ));
            allRows.add(row(
                    "compCode", cc, "compName", cname,
                    "contractNo", "HT-" + year + "-003",
                    "customerName", "浙江管输公司",
                    "serviceType", "应急抢修",
                    "revenueAmt", "0",
                    "taxRate", "0.09",
                    "remark", "零金额有效值"
            ));
        }

        // 筛选条件下推（分页前执行）
        List<Map<String, Object>> filtered = allRows.stream()
                .filter(r -> matchesPushdownCriteria(r, criteria))
                .sorted(Comparator
                        .comparing((Map<String, Object> r) -> String.valueOf(r.getOrDefault("compCode", "")))
                        .thenComparing(r -> String.valueOf(r.getOrDefault("contractNo", ""))))
                .toList();

        int total = filtered.size();
        int totalPages = total == 0 ? 0 : (total + safePageSize - 1) / safePageSize;
        long fromLong = (long) (safePageNo - 1) * safePageSize;
        List<Map<String, Object>> pageRows;
        if (fromLong >= total) {
            pageRows = List.of();
        } else {
            int from = (int) fromLong;
            int to = Math.min(from + safePageSize, total);
            pageRows = new ArrayList<>(filtered.subList(from, to));
        }

        if ("OUT_OF_SCOPE_ROW".equals(scenario) && !pageRows.isEmpty()) {
            Map<String, Object> rogue = new LinkedHashMap<>(pageRows.get(0));
            rogue.put("compCode", "9999_UNAUTH");
            rogue.put("compName", "越权外部单位");
            pageRows.set(0, rogue);
        } else if ("MISSING_ORG_ID".equals(scenario) && !pageRows.isEmpty()) {
            Map<String, Object> broken = new LinkedHashMap<>(pageRows.get(0));
            broken.remove("compCode");
            pageRows.set(0, broken);
        }

        return FetchPageResponse.builder()
                .success(true)
                .sourceBatch(null)
                .pageNo(safePageNo)
                .totalPages(totalPages)
                .totalCount(total)
                .hasMore(totalPages > 0 && safePageNo < totalPages)
                .expectedFields(expectedFields)
                .rows(pageRows)
                .build();
    }

    private boolean matchesPushdownCriteria(Map<String, Object> row, List<Map<String, Object>> criteria) {
        if (criteria == null || criteria.isEmpty()) return true;
        for (Map<String, Object> c : criteria) {
            if (c == null) continue;
            String field = c.get("field") == null ? "" : c.get("field").toString().trim();
            String mode = c.get("mode") == null ? "EQ" : c.get("mode").toString().trim().toUpperCase(Locale.ROOT);
            if (field.isEmpty() || "NONE".equals(mode)) continue;
            Object rv = row.get(field);
            if ("RANGE".equals(mode)) {
                String minStr = c.get("min") == null ? "" : c.get("min").toString().trim();
                String maxStr = c.get("max") == null ? "" : c.get("max").toString().trim();
                if (minStr.isEmpty() && maxStr.isEmpty()) continue;
                if (rv == null || rv.toString().isBlank()) return false;
                try {
                    java.math.BigDecimal v = new java.math.BigDecimal(rv.toString().trim());
                    if (!minStr.isEmpty() && v.compareTo(new java.math.BigDecimal(minStr)) < 0) return false;
                    if (!maxStr.isEmpty() && v.compareTo(new java.math.BigDecimal(maxStr)) > 0) return false;
                } catch (Exception ignored) {
                    String sv = rv.toString().trim();
                    if (!minStr.isEmpty() && sv.compareTo(minStr) < 0) return false;
                    if (!maxStr.isEmpty() && sv.compareTo(maxStr) > 0) return false;
                }
            } else if ("IN".equals(mode)) {
                Set<String> allowed = new HashSet<>();
                if (c.get("values") instanceof Collection<?> col) {
                    for (Object v : col) {
                        if (v != null && !v.toString().isBlank()) allowed.add(v.toString().trim().toLowerCase(Locale.ROOT));
                    }
                } else if (c.get("value") != null && !c.get("value").toString().isBlank()) {
                    for (String part : c.get("value").toString().split("[,，]")) {
                        if (!part.isBlank()) allowed.add(part.trim().toLowerCase(Locale.ROOT));
                    }
                }
                if (allowed.isEmpty()) continue;
                if (rv == null || !allowed.contains(rv.toString().trim().toLowerCase(Locale.ROOT))) return false;
            } else {
                String fv = c.get("value") == null ? "" : c.get("value").toString().trim();
                if (fv.isEmpty()) continue;
                if (rv == null) return false;
                String sv = rv.toString().trim();
                if ("LIKE".equals(mode)) {
                    if (!sv.toLowerCase(Locale.ROOT).contains(fv.toLowerCase(Locale.ROOT))) return false;
                } else {
                    if (!sv.equalsIgnoreCase(fv)) return false;
                }
            }
        }
        return true;
    }

    private String resolveMockCompName(String compCode) {
        return switch (compCode) {
            case "1000" -> "国家管网集团总部";
            case "1001" -> "华东管道分公司";
            case "1002" -> "华北管道分公司";
            case "1003" -> "西部管道分公司";
            case "100101" -> "江苏输气管理处";
            case "100102" -> "浙江输气管理处";
            case "100201" -> "北京输气管理处";
            default -> "单位-" + compCode;
        };
    }

    private List<Map<String, Object>> buildMockRows(String resourceCode, String compCode, String year, String scenario) {
        double factor = resolveCompFactor(compCode);
        return switch (resourceCode) {
            case "IF_MID_BASIC_INDICATORS" -> {
                if ("DUPLICATE_OTHER".equals(scenario)) {
                    yield List.of(
                            row("itemCode", "OTHER_01", "itemName", "其他", "val2023", "10.00", "val2024", "20.00", "val2025", "30.00", "remark", "中台测试"),
                            row("itemCode", "OTHER_02", "itemName", "其他", "val2023", "40.00", "val2024", "50.00", "val2025", "60.00", "remark", "中台测试")
                    );
                }
                yield buildBasicInfoTableRows(factor, year);
            }
            case "IF_MID_BASIC_INDICATORS_AUDIT" -> buildBasicInfoTableRows(factor * 1.05, year + "-审定口径");
            case "IF_MID_TRUST_REVENUE" -> List.of(
                    row("contractNo", "HT-" + year + "-001", "customerName", "华东燃气集团", "serviceType", "管线代维", "revenueAmt", fmt(120.50 * factor), "taxRate", "0.06", "remark", "中台同步"),
                    row("contractNo", "HT-" + year + "-002", "customerName", "江苏能源公司", "serviceType", "站场巡检", "revenueAmt", fmt(85.00 * factor), "taxRate", "0.06", "remark", null),
                    row("contractNo", "HT-" + year + "-003", "customerName", "浙江管输公司", "serviceType", "应急抢修", "revenueAmt", "0", "taxRate", "0.09", "remark", "零金额有效值")
            );
            case "IF_MID_RENTAL_ASSETS" -> List.of(
                    row("assetCode", "AST-" + compCode + "-01", "assetName", "西气东输支线压气站A", "assetType", "STATION", "originalValue", fmt(5000 * factor), "netValue", fmt(3800 * factor), "depreciationYear", fmt(250 * factor)),
                    row("assetCode", "AST-" + compCode + "-02", "assetName", "高压输气管道段B", "assetType", "PIPELINE", "originalValue", fmt(8000 * factor), "netValue", fmt(6200 * factor), "depreciationYear", fmt(400 * factor))
            );
            case "IF_INNER_COST_SUMMARY" -> List.of(
                    row("itemCode", "PIPE_COST", "totalAmount", fmt(650.25 * factor)),
                    row("itemCode", "MAINT_COST", "totalAmount", fmt(180.75 * factor))
            );
            default -> List.of();
        };
    }

    private double resolveCompFactor(String compCode) {
        return decimalFactor(compCode).doubleValue();
    }

    private BigDecimal decimalFactor(String compCode) {
        if (compCode == null || compCode.isBlank()) return new BigDecimal("1.0");
        if (compCode.endsWith("0") || compCode.contains("HQ")) return new BigDecimal("2.8");
        if (compCode.endsWith("1") || compCode.contains("EAST")) return new BigDecimal("1.25");
        if (compCode.endsWith("2") || compCode.contains("NORTH")) return new BigDecimal("1.5");
        if (compCode.endsWith("3") || compCode.contains("WEST")) return new BigDecimal("0.85");
        return new BigDecimal("1.0");
    }

    /**
     * 模拟表1-1基本情况表全量数据中台返回（覆盖三大块 ROW_8 ~ ROW_74 真实业务数据行，金额单位：元，比率为小数）。
     */
    private List<Map<String, Object>> buildBasicInfoTableRows(double f, String year) {
        String finNote = "中台财务报表同步(" + year + ")";
        String hrNote = "中台人资系统同步(" + year + ")";
        String prodNote = "中台生产调度同步(" + year + ")";
        List<Map<String, Object>> list = new ArrayList<>();
        // 一、企业财务情况 - （一）资产负债情况
        double ca23 = 420000000d * f, ca24 = 455000000d * f, ca25 = 492000000d * f;
        double nca23 = 1680000000d * f, nca24 = 1795000000d * f, nca25 = 1928000000d * f;
        double a23 = ca23 + nca23, a24 = ca24 + nca24, a25 = ca25 + nca25;
        double cl23 = 265000000d * f, cl24 = 282000000d * f, cl25 = 298000000d * f;
        double ncl23 = 615000000d * f, ncl24 = 648000000d * f, ncl25 = 682000000d * f;
        double l23 = cl23 + ncl23, l24 = cl24 + ncl24, l25 = cl25 + ncl25;
        double eq23 = a23 - l23, eq24 = a24 - l24, eq25 = a25 - l25;

        list.add(basicRow("ROW_8", "1、资产", a23, a24, a25, finNote));
        list.add(basicRow("ROW_9", "（1）流动资产", ca23, ca24, ca25, finNote));
        list.add(basicRow("ROW_10", "（2）非流动资产", nca23, nca24, nca25, finNote));
        list.add(basicRow("ROW_11", "2、负债", l23, l24, l25, finNote));
        list.add(basicRow("ROW_12", "（1）流动负债", cl23, cl24, cl25, finNote));
        list.add(basicRow("ROW_13", "（2）非流动负债", ncl23, ncl24, ncl25, finNote));
        list.add(basicRow("ROW_14", "3、所有者权益（或股东权益）", eq23, eq24, eq25, finNote));

        // 一、企业财务情况 - （二）利润情况
        double mr23 = 610000000d * f, mr24 = 658000000d * f, mr25 = 712000000d * f;
        double or23 = 32000000d * f, or24 = 35500000d * f, or25 = 38800000d * f;
        double rev23 = mr23 + or23, rev24 = mr24 + or24, rev25 = mr25 + or25;
        double mc23 = 398000000d * f, mc24 = 426000000d * f, mc25 = 458000000d * f;
        double oc23 = 18500000d * f, oc24 = 20200000d * f, oc25 = 21900000d * f;
        double cost23 = mc23 + oc23, cost24 = mc24 + oc24, cost25 = mc25 + oc25;
        double tax23 = 11200000d * f, tax24 = 12100000d * f, tax25 = 13000000d * f;
        double sell23 = 9800000d * f, sell24 = 10400000d * f, sell25 = 11000000d * f;
        double mgmt23 = 41500000d * f, mgmt24 = 43800000d * f, mgmt25 = 46200000d * f;
        double rd23 = 8600000d * f, rd24 = 9500000d * f, rd25 = 10800000d * f;
        double fin23 = 26400000d * f, fin24 = 25200000d * f, fin25 = 24100000d * f;
        double oi23 = 4200000d * f, oi24 = 4600000d * f, oi25 = 5100000d * f;
        double inv23 = 3100000d * f, inv24 = 3400000d * f, inv25 = 3800000d * f;
        double fv23 = 0d, fv24 = 0d, fv25 = 0d;
        double ci23 = -1200000d * f, ci24 = -950000d * f, ci25 = -800000d * f;
        double ai23 = -1800000d * f, ai24 = -1500000d * f, ai25 = -1300000d * f;
        double ad23 = 900000d * f, ad24 = 1100000d * f, ad25 = 1250000d * f;
        double op23 = rev23 - cost23 - tax23 - sell23 - mgmt23 - rd23 - fin23 + oi23 + inv23 + fv23 + ci23 + ai23 + ad23;
        double op24 = rev24 - cost24 - tax24 - sell24 - mgmt24 - rd24 - fin24 + oi24 + inv24 + fv24 + ci24 + ai24 + ad24;
        double op25 = rev25 - cost25 - tax25 - sell25 - mgmt25 - rd25 - fin25 + oi25 + inv25 + fv25 + ci25 + ai25 + ad25;
        double noi23 = 2500000d * f, noi24 = 2200000d * f, noi25 = 2400000d * f;
        double noe23 = 1600000d * f, noe24 = 1400000d * f, noe25 = 1300000d * f;
        double tp23 = op23 + noi23 - noe23, tp24 = op24 + noi24 - noe24, tp25 = op25 + noi25 - noe25;
        double it23 = tp23 * 0.25, it24 = tp24 * 0.25, it25 = tp25 * 0.25;
        double np23 = tp23 - it23, np24 = tp24 - it24, np25 = tp25 - it25;

        list.add(basicRow("ROW_16", "1、营业总收入", rev23, rev24, rev25, finNote));
        list.add(basicRow("ROW_17", "（1）主营业务收入", mr23, mr24, mr25, finNote));
        list.add(basicRow("ROW_18", "（2）其他业务收入", or23, or24, or25, finNote));
        list.add(basicRow("ROW_19", "2、营业总成本", cost23, cost24, cost25, finNote));
        list.add(basicRow("ROW_20", "（1）主营业务成本", mc23, mc24, mc25, finNote));
        list.add(basicRow("ROW_21", "（2）其他业务成本", oc23, oc24, oc25, finNote));
        list.add(basicRow("ROW_22", "3、税金及附加", tax23, tax24, tax25, finNote));
        list.add(basicRow("ROW_23", "   其中：城建税及教育费附加", tax23 * 0.62, tax24 * 0.62, tax25 * 0.62, finNote));
        list.add(basicRow("ROW_24", "4、销售费用", sell23, sell24, sell25, finNote));
        list.add(basicRow("ROW_25", "5、管理费用", mgmt23, mgmt24, mgmt25, finNote));
        list.add(basicRow("ROW_26", "6、研发费用", rd23, rd24, rd25, finNote));
        list.add(basicRow("ROW_27", "7、财务费用", fin23, fin24, fin25, finNote));
        list.add(basicRow("ROW_28", "8、其他收益", oi23, oi24, oi25, finNote));
        list.add(basicRow("ROW_29", "9、投资收益", inv23, inv24, inv25, finNote));
        list.add(basicRow("ROW_30", "10、公允价值变动收益", fv23, fv24, fv25, finNote));
        list.add(basicRow("ROW_31", "11、信用减值损失", ci23, ci24, ci25, finNote));
        list.add(basicRow("ROW_32", "12、资产减值损失", ai23, ai24, ai25, finNote));
        list.add(basicRow("ROW_33", "13、资产处置收益", ad23, ad24, ad25, finNote));
        list.add(basicRow("ROW_34", "14、营业利润", op23, op24, op25, finNote));
        list.add(basicRow("ROW_35", "15、营业外收入", noi23, noi24, noi25, finNote));
        list.add(basicRow("ROW_36", "16、营业外支出", noe23, noe24, noe25, finNote));
        list.add(basicRow("ROW_37", "17、利润总额", tp23, tp24, tp25, finNote));
        list.add(basicRow("ROW_38", "18、所得税", it23, it24, it25, finNote));
        list.add(basicRow("ROW_39", "19、净利润", np23, np24, np25, finNote));

        // 一、企业财务情况 - （三）其他财务指标
        double faOrig23 = 1850000000d * f, faOrig24 = 1980000000d * f, faOrig25 = 2120000000d * f;
        double faNet23 = 1320000000d * f, faNet24 = 1410000000d * f, faNet25 = 1505000000d * f;
        double faDep23 = 68450000d * f, faDep24 = 73260000d * f, faDep25 = 78440000d * f;
        list.add(basicRow("ROW_42", " （1）固定资产原值", faOrig23, faOrig24, faOrig25, finNote));
        list.add(basicRow("ROW_43", " （2）固定资产净值", faNet23, faNet24, faNet25, finNote));
        list.add(basicRow("ROW_44", " （3）固定资产当年计提折旧", faDep23, faDep24, faDep25, finNote));
        list.add(basicRatioRow("ROW_45", " （4）固定资产年综合折旧率", faDep23 / faOrig23, faDep24 / faOrig24, faDep25 / faOrig25, finNote));

        list.add(basicRow("ROW_47", " （1）使用权资产原值", 62000000d * f, 65000000d * f, 68000000d * f, finNote));
        list.add(basicRow("ROW_48", " （2）使用权资产净值", 46000000d * f, 44500000d * f, 43000000d * f, finNote));
        list.add(basicRow("ROW_49", " （3）使用权资产当年计提折旧", 6200000d * f, 6500000d * f, 6800000d * f, finNote));

        list.add(basicRow("ROW_51", " （1）无形资产原值", 145000000d * f, 152000000d * f, 160000000d * f, finNote));
        list.add(basicRow("ROW_52", " （2）无形资产净值", 112000000d * f, 114500000d * f, 118000000d * f, finNote));
        list.add(basicRow("ROW_53", " （3）无形资产当年计提摊销", 4350000d * f, 4560000d * f, 4800000d * f, finNote));

        list.add(basicRow("ROW_54", "4、在建工程", 182000000d * f, 206000000d * f, 235000000d * f, finNote));
        list.add(basicRatioRow("ROW_55", "5、资产负债率", l23 / a23, l24 / a24, l25 / a25, finNote));
        list.add(basicRatioRow("ROW_56", "6、净资产收益率", np23 / eq23, np24 / eq24, np25 / eq25, finNote));
        list.add(basicRatioRow("ROW_57", "7、税后净利润率", np23 / rev23, np24 / rev24, np25 / rev25, finNote));

        // 二、人员及工资情况
        int s1_23 = (int) Math.round(420 * f), s1_24 = (int) Math.round(432 * f), s1_25 = (int) Math.round(445 * f);
        int s2_23 = (int) Math.round(45 * f), s2_24 = (int) Math.round(42 * f), s2_25 = (int) Math.round(38 * f);
        int s3_23 = (int) Math.round(12 * f), s3_24 = (int) Math.round(10 * f), s3_25 = (int) Math.round(8 * f);
        int s4_23 = (int) Math.round(6 * f), s4_24 = (int) Math.round(6 * f), s4_25 = (int) Math.round(5 * f);
        int st23 = s1_23 + s2_23 + s3_23 + s4_23;
        int st24 = s1_24 + s2_24 + s3_24 + s4_24;
        int st25 = s1_25 + s2_25 + s3_25 + s4_25;

        list.add(basicIntRow("ROW_59", "（一）职工定员编制", (int) Math.round(460 * f), (int) Math.round(470 * f), (int) Math.round(480 * f), hrNote));
        list.add(basicIntRow("ROW_60", "（二）年末从业人员总人数", st23, st24, st25, hrNote));
        list.add(basicIntRow("ROW_61", "    1.正式员工", s1_23, s1_24, s1_25, hrNote));
        list.add(basicIntRow("ROW_62", "    2.劳务派遣人员", s2_23, s2_24, s2_25, hrNote));
        list.add(basicIntRow("ROW_63", "    3.临时用工人员", s3_23, s3_24, s3_25, hrNote));
        list.add(basicIntRow("ROW_64", "    4.其他人员", s4_23, s4_24, s4_25, hrNote));

        double p1_23 = s1_23 * 185000d, p1_24 = s1_24 * 192000d, p1_25 = s1_25 * 198000d;
        double p2_23 = s2_23 * 98000d, p2_24 = s2_24 * 102000d, p2_25 = s2_25 * 105000d;
        double p3_23 = s3_23 * 72000d, p3_24 = s3_24 * 75000d, p3_25 = s3_25 * 78000d;
        double p4_23 = s4_23 * 65000d, p4_24 = s4_24 * 68000d, p4_25 = s4_25 * 70000d;
        list.add(basicRow("ROW_65", "（三）从业人员薪酬", p1_23 + p2_23 + p3_23 + p4_23, p1_24 + p2_24 + p3_24 + p4_24, p1_25 + p2_25 + p3_25 + p4_25, hrNote));
        list.add(basicRow("ROW_66", "    1.正式员工", p1_23, p1_24, p1_25, hrNote));
        list.add(basicRow("ROW_67", "    2.劳务派遣人员", p2_23, p2_24, p2_25, hrNote));
        list.add(basicRow("ROW_68", "    3.临时用工人员", p3_23, p3_24, p3_25, hrNote));
        list.add(basicRow("ROW_69", "    4.其他人员", p4_23, p4_24, p4_25, hrNote));
        list.add(basicRow("ROW_70", "（四）集团公司下达工资总额计划", (p1_23 + p2_23) * 1.03, (p1_24 + p2_24) * 1.03, (p1_25 + p2_25) * 1.03, hrNote));

        // 三、跨省天然气生产与销售
        list.add(basicRow("ROW_72", "  （一）运营管道里程", 1280.50 * f, 1345.20 * f, 1420.80 * f, prodNote));
        list.add(basicRow("ROW_73", " （二）管道运输周转量", 2860000000d * f, 3120000000d * f, 3390000000d * f, prodNote));
        list.add(basicRatioRow("ROW_74", " （三）输气损耗率", 0.0024, 0.0022, 0.0019, prodNote));
        return list;
    }

    private Map<String, Object> basicRow(String code, String name, double v23, double v24, double v25, String remark) {
        return row("itemCode", code, "itemName", name, "val2023", fmt(v23), "val2024", fmt(v24), "val2025", fmt(v25), "remark", remark);
    }

    private Map<String, Object> basicIntRow(String code, String name, int v23, int v24, int v25, String remark) {
        return row("itemCode", code, "itemName", name, "val2023", String.valueOf(v23), "val2024", String.valueOf(v24), "val2025", String.valueOf(v25), "remark", remark);
    }

    private Map<String, Object> basicRatioRow(String code, String name, double v23, double v24, double v25, String remark) {
        return row("itemCode", code, "itemName", name,
                "val2023", String.format(Locale.ROOT, "%.4f", v23),
                "val2024", String.format(Locale.ROOT, "%.4f", v24),
                "val2025", String.format(Locale.ROOT, "%.4f", v25),
                "remark", remark);
    }

    private String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private Map<String, Object> row(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }
}
