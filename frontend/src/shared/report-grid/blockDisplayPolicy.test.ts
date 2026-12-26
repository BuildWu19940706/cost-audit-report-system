import test from 'node:test';
import assert from 'node:assert/strict';
import {
  allowedNormalExportScopes,
  queryPageSize,
  queryPageSizes,
  computeRowNo,
  computeRowNoStart,
  getExportableFields,
  getVisibleFields,
  isMultiOrgAllowed,
  resolveShowReportingOrgColumn,
  shouldShowReportingOrgColumn,
  shouldShowRowNo,
} from './blockDisplayPolicy.ts';

test('AT96: 维度块始终单选且不显示系统填报单位列与序号列', () => {
  const dim = {
    tableType: 'DIMENSION',
    storageMode: 'DIM_JSON',
    queryConfig: { allowMultiOrgSelect: true, showReportingOrgColumn: true },
    reportInfo: { exportOptions: { showRowNo: true } },
  };
  assert.equal(isMultiOrgAllowed(dim), false);
  assert.equal(resolveShowReportingOrgColumn(dim), false);
  assert.equal(shouldShowReportingOrgColumn(dim, 3), false);
  assert.equal(shouldShowRowNo(dim), false);
  assert.deepEqual(allowedNormalExportScopes(dim), ['ALL']);
});

test('AT97: ENTITY 与 DTL_JSON 缺省值不同，显式值优先，单选永不显示', () => {
  const entityDefault = {
    tableType: 'DETAIL',
    storageMode: 'ENTITY',
    queryConfig: { allowMultiOrgSelect: true },
  };
  assert.equal(resolveShowReportingOrgColumn(entityDefault), false);
  assert.equal(shouldShowReportingOrgColumn(entityDefault, 2), false);

  const entityExplicitTrue = {
    tableType: 'DETAIL',
    storageMode: 'ENTITY',
    queryConfig: { allowMultiOrgSelect: true, showReportingOrgColumn: true },
  };
  assert.equal(resolveShowReportingOrgColumn(entityExplicitTrue), true);
  assert.equal(shouldShowReportingOrgColumn(entityExplicitTrue, 2), true);
  assert.equal(shouldShowReportingOrgColumn(entityExplicitTrue, 1), false);

  const jsonDefault = {
    tableType: 'DETAIL',
    storageMode: 'DTL_JSON',
    queryConfig: { allowMultiOrgSelect: true },
  };
  assert.equal(resolveShowReportingOrgColumn(jsonDefault), true);
  assert.equal(shouldShowReportingOrgColumn(jsonDefault, 2), true);
  assert.equal(shouldShowReportingOrgColumn(jsonDefault, 1), false);

  const jsonExplicitFalse = {
    tableType: 'DETAIL',
    storageMode: 'DTL_JSON',
    queryConfig: { allowMultiOrgSelect: true, showReportingOrgColumn: false },
  };
  assert.equal(resolveShowReportingOrgColumn(jsonExplicitFalse), false);
  assert.equal(shouldShowReportingOrgColumn(jsonExplicitFalse, 3), false);
});

test('AT98/AT99: 查询块按 multiple 判定多选、永不附加填报单位、支持跨页连续序号', () => {
  const queryBlock = {
    tableType: 'QUERY',
    storageMode: 'QUERY_ONLY',
    queryConfig: { multiple: true, allowMultiOrgSelect: false, showReportingOrgColumn: true },
    reportInfo: { exportOptions: { showRowNo: true } },
  };
  assert.equal(isMultiOrgAllowed(queryBlock), true);
  assert.equal(shouldShowReportingOrgColumn(queryBlock, 4), false);
  assert.equal(shouldShowRowNo(queryBlock), true);
  assert.equal(computeRowNoStart(3, 20), 41);
  assert.equal(computeRowNo(3, 20, 0), 41);
  assert.equal(computeRowNo(3, 20, 19), 60);
  assert.deepEqual(allowedNormalExportScopes(queryBlock), ['ALL', 'FILTERED', 'CURRENT_PAGE']);
});

test('AT104: visible 与 exportable 四种组合严格分离', () => {
  const block = {
    tableType: 'DETAIL',
    fields: [
      { fieldCode: 'A', fieldName: 'A', visible: true, exportable: true },
      { fieldCode: 'B', fieldName: 'B', visible: true, exportable: false },
      { fieldCode: 'C', fieldName: 'C', visible: false, exportable: true },
      { fieldCode: 'D', fieldName: 'D', visible: false, exportable: false },
    ],
  };
  assert.deepEqual(getVisibleFields(block).map((f) => f.fieldCode), ['A', 'B']);
  assert.deepEqual(getExportableFields(block).map((f) => f.fieldCode), ['A', 'C']);
});

test('AT99 AT100 历史查询档位按后端上限分页，1250 行的末页从 1001 开始', () => {
  const size = queryPageSize(1000)
  assert.equal(Math.ceil(1250 / size), 3)
  assert.equal(computeRowNoStart(2, size), 501)
  assert.equal(computeRowNoStart(3, size), 1001)
  assert.deepEqual(queryPageSizes([20, 500, 1000]), [20, 500])
})
