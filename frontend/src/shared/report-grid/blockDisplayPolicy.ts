import type { GridBlockSchema, GridColumn } from './types';

export const UNSAVED_EXPORT_BLOCK_MESSAGE = '当前存在未保存的数据，请先保存后再操作。';

export type BlockExportScope = 'ALL' | 'FILTERED' | 'CURRENT_PAGE';
export type BlockExportFormat = 'EXCEL' | 'CSV';

export interface BlockLike {
  tableType?: string;
  storageMode?: string;
  queryConfig?: {
    allowMultiOrgSelect?: boolean;
    multiple?: boolean;
    showReportingOrgColumn?: boolean;
    pagination?: boolean;
    exportAll?: boolean;
    [key: string]: unknown;
  };
  reportInfo?: {
    exportOptions?: {
      showRowNo?: boolean;
    };
    [key: string]: unknown;
  };
  fields?: readonly GridColumn[];
}

export function blockTableType(block?: BlockLike | GridBlockSchema | null): string {
  return String(block?.tableType || 'DIMENSION').trim().toUpperCase();
}

export function blockStorageMode(block?: BlockLike | GridBlockSchema | null): string {
  return String((block as BlockLike | null | undefined)?.storageMode || '').trim().toUpperCase();
}

export function isDimensionBlock(block?: BlockLike | GridBlockSchema | null): boolean {
  return blockTableType(block) === 'DIMENSION';
}

export function isDetailBlock(block?: BlockLike | GridBlockSchema | null): boolean {
  return blockTableType(block) === 'DETAIL';
}

export function isQueryBlock(block?: BlockLike | GridBlockSchema | null): boolean {
  return blockTableType(block) === 'QUERY';
}

export function isEntityDetailBlock(block?: BlockLike | GridBlockSchema | null): boolean {
  return isDetailBlock(block) && blockStorageMode(block) === 'ENTITY';
}

export function isPublicDetailBlock(block?: BlockLike | GridBlockSchema | null): boolean {
  return isDetailBlock(block) && !isEntityDetailBlock(block);
}

/**
 * 块级多单位选择判定（AT96）：
 * - DIMENSION 永远 false（兼容旧版本配置）
 * - DETAIL 看 queryConfig.allowMultiOrgSelect
 * - QUERY 看 queryConfig.multiple（旧模板未配置 multiple 时回退 allowMultiOrgSelect）
 */
export function isMultiOrgAllowed(block?: BlockLike | GridBlockSchema | null): boolean {
  if (!block || isDimensionBlock(block)) return false;
  const qc = (block as BlockLike).queryConfig;
  if (isQueryBlock(block)) {
    if (typeof qc?.multiple === 'boolean') return qc.multiple;
    return Boolean(qc?.allowMultiOrgSelect);
  }
  return Boolean(qc?.allowMultiOrgSelect);
}

/**
 * 明细块“多单位显示填报单位列”开关的有效值（AT97）：
 * - 非 DETAIL 永远 false
 * - 显式 boolean 优先
 * - 未配置时：ENTITY 缺省 false，DTL_JSON 缺省 true
 */
export function resolveShowReportingOrgColumn(block?: BlockLike | GridBlockSchema | null): boolean {
  if (!isDetailBlock(block)) return false;
  const explicit = (block as BlockLike).queryConfig?.showReportingOrgColumn;
  if (typeof explicit === 'boolean') return explicit;
  return !isEntityDetailBlock(block);
}

/**
 * 网格与普通导出是否显示系统“填报单位”列（AT97 / AT98）。
 * 仅按所选单位数 > 1 判定，不因当前页只命中一家而换列。
 */
export function shouldShowReportingOrgColumn(
  block?: BlockLike | GridBlockSchema | null,
  selectedOrgCount = 1,
): boolean {
  return (
    isDetailBlock(block)
    && isMultiOrgAllowed(block)
    && selectedOrgCount > 1
    && resolveShowReportingOrgColumn(block)
  );
}

/**
 * 网格与普通导出是否显示系统“序号”列（AT86 / AT99）：
 * - DIMENSION 永远 false
 * - DETAIL / QUERY 看 reportInfo.exportOptions.showRowNo（缺省 false）
 */
export function shouldShowRowNo(block?: BlockLike | GridBlockSchema | null): boolean {
  if (!block || isDimensionBlock(block)) return false;
  return Boolean((block as BlockLike).reportInfo?.exportOptions?.showRowNo);
}

export function computeRowNoStart(pageNum = 1, pageSize = 50): number {
  const safePage = Math.max(1, Math.floor(Number(pageNum) || 1));
  const safeSize = Math.max(1, Math.floor(Number(pageSize) || 1));
  return (safePage - 1) * safeSize + 1;
}

export function computeRowNo(pageNum: number, pageSize: number, indexInPage: number): number {
  return computeRowNoStart(pageNum, pageSize) + Math.max(0, indexInPage);
}

export function getVisibleFields(block?: BlockLike | GridBlockSchema | null): GridColumn[] {
  return (block?.fields ?? []).filter((f: GridColumn) => f.visible !== false);
}

export function getExportableFields(block?: BlockLike | GridBlockSchema | null): GridColumn[] {
  return (block?.fields ?? []).filter((f: GridColumn) => f.exportable !== false);
}

/**
 * 普通数据块导出可用范围（AT103）：
 * - 维度块仅提供 ALL（全量导出）
 * - 明细块与查询块提供 ALL / FILTERED / CURRENT_PAGE
 */
export function allowedNormalExportScopes(block?: BlockLike | GridBlockSchema | null): BlockExportScope[] {
  if (isDimensionBlock(block)) return ['ALL'];
  return ['ALL', 'FILTERED', 'CURRENT_PAGE'];
}

// @feature query-material @rule AT99 @rule AT100
export function queryPageSize(size?: number): number {
  return Number.isInteger(size) && size && size > 0 ? Math.min(size, 500) : 20
}

export function queryPageSizes(sizes?: readonly number[]): number[] {
  return [...new Set((sizes?.length ? sizes : [20, 50, 200, 500]).map(queryPageSize))].sort((a, b) => a - b)
}
