package com.pipeline.report.engine.grid;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BlockDisplayPolicyTest {

    @Test
    void dimensionAlwaysSingleSelectAndNeverShowsReportingOrgOrRowNo() {
        Map<String, Object> legacyDim = Map.of(
                "tableType", "DIMENSION",
                "storageMode", "DIM_JSON",
                "queryConfig", Map.of("allowMultiOrgSelect", true, "showReportingOrgColumn", true),
                "reportInfo", Map.of("exportOptions", Map.of("showRowNo", true))
        );
        assertFalse(BlockDisplayPolicy.isMultiOrgAllowed(legacyDim));
        assertFalse(BlockDisplayPolicy.resolveShowReportingOrgColumn(legacyDim));
        assertFalse(BlockDisplayPolicy.shouldDisplayReportingOrgColumn(legacyDim, 3));
        assertFalse(BlockDisplayPolicy.shouldShowRowNo(legacyDim));
    }

    @Test
    void detailEntityVsDtlJsonReportingOrgDefaultsAndExplicitOverrides() {
        Map<String, Object> entityDefault = Map.of(
                "tableType", "DETAIL",
                "storageMode", "ENTITY",
                "queryConfig", Map.of("allowMultiOrgSelect", true)
        );
        assertFalse(BlockDisplayPolicy.resolveShowReportingOrgColumn(entityDefault));
        assertFalse(BlockDisplayPolicy.shouldDisplayReportingOrgColumn(entityDefault, 2));

        Map<String, Object> entityExplicitTrue = Map.of(
                "tableType", "DETAIL",
                "storageMode", "ENTITY",
                "queryConfig", Map.of("allowMultiOrgSelect", true, "showReportingOrgColumn", true)
        );
        assertTrue(BlockDisplayPolicy.resolveShowReportingOrgColumn(entityExplicitTrue));
        assertTrue(BlockDisplayPolicy.shouldDisplayReportingOrgColumn(entityExplicitTrue, 2));
        assertFalse(BlockDisplayPolicy.shouldDisplayReportingOrgColumn(entityExplicitTrue, 1));

        Map<String, Object> jsonDefault = Map.of(
                "tableType", "DETAIL",
                "storageMode", "DTL_JSON",
                "queryConfig", Map.of("allowMultiOrgSelect", true)
        );
        assertTrue(BlockDisplayPolicy.resolveShowReportingOrgColumn(jsonDefault));
        assertTrue(BlockDisplayPolicy.shouldDisplayReportingOrgColumn(jsonDefault, 2));
        assertFalse(BlockDisplayPolicy.shouldDisplayReportingOrgColumn(jsonDefault, 1));

        Map<String, Object> jsonExplicitFalse = Map.of(
                "tableType", "DETAIL",
                "storageMode", "DTL_JSON",
                "queryConfig", Map.of("allowMultiOrgSelect", true, "showReportingOrgColumn", false)
        );
        assertFalse(BlockDisplayPolicy.resolveShowReportingOrgColumn(jsonExplicitFalse));
        assertFalse(BlockDisplayPolicy.shouldDisplayReportingOrgColumn(jsonExplicitFalse, 3));
    }

    @Test
    void queryUsesMultipleNeverShowsReportingOrgAndSupportsRowNo() {
        Map<String, Object> queryBlock = new LinkedHashMap<>();
        queryBlock.put("tableType", "QUERY");
        queryBlock.put("storageMode", "QUERY_ONLY");
        queryBlock.put("queryConfig", Map.of("multiple", true, "allowMultiOrgSelect", false, "showReportingOrgColumn", true));
        queryBlock.put("reportInfo", Map.of("exportOptions", Map.of("showRowNo", true)));

        assertTrue(BlockDisplayPolicy.isMultiOrgAllowed(queryBlock));
        assertFalse(BlockDisplayPolicy.resolveShowReportingOrgColumn(queryBlock));
        assertFalse(BlockDisplayPolicy.shouldDisplayReportingOrgColumn(queryBlock, 5));
        assertTrue(BlockDisplayPolicy.shouldShowRowNo(queryBlock));
        assertEquals(41, BlockDisplayPolicy.computeRowNoStart(3, 20));
    }

    @Test
    void visibleVsExportableFourCombinationsAreStrictlySeparated() {
        List<Map<String, Object>> fields = List.of(
                Map.of("fieldCode", "A", "visible", true, "exportable", true),
                Map.of("fieldCode", "B", "visible", true, "exportable", false),
                Map.of("fieldCode", "C", "visible", false, "exportable", true),
                Map.of("fieldCode", "D", "visible", false, "exportable", false)
        );
        Map<String, Object> block = Map.of("tableType", "DETAIL", "fields", fields);
        assertEquals(List.of("A", "B"),
                BlockDisplayPolicy.visibleFields(block).stream().map(f -> f.get("fieldCode")).toList());
        assertEquals(List.of("A", "C"),
                BlockDisplayPolicy.exportableFields(block).stream().map(f -> f.get("fieldCode")).toList());
    }
}
