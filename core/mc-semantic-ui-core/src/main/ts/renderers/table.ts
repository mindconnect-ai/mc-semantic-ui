import type { UiAction, UiNode, UiTable, UiTableRow, UiTrigger } from "../model.js";
import type { OutlineHandler, OutlineItemSpec, SnapshotColumn } from "../snapshot.js";
import { escapeHtml, encodeTrigger, type SuiRenderer } from "../renderer.js";
import { cls, evt } from "./util.js";
import { renderActions, renderPagination, overflowAttr } from "./shared.js";
import { renderIcon } from "./icon.js";

export function renderTable(node: UiTable, r: SuiRenderer): string {
    const cols = node.columns || [];
    const rows = node.rows || [];
    const rowActions = node.rowActions || [];
    const selectMode = node.selectMode ?? "NONE";

    // <th> for the selection column gets no header label by convention.
    const selectionTh = selectMode !== "NONE" ? `<th class="sui-table-selection"></th>` : "";
    // Each <th> carries the column's UiNode id so the editor's
    // selection-by-id lookup (highlight + click → tree) finds it without
    // needing to know about column-specific DOM shape.
    const thead = selectionTh + cols.map(c => {
        const idAttr = c.id ? ` id="${escapeHtml(c.id)}"` : "";
        if (!c.sortable) return `<th${idAttr}>${escapeHtml(c.label ?? "")}</th>`;
        return `<th${idAttr}${sortAttrs(node, c)}>${sortControl(node, c)}</th>`;
    }).join("") + (rowActions.length ? "<th></th>" : "");

    const tbody = rows.length === 0 ? renderEmptyTableRow(node) : rows.map(row => renderTableRow(node, row, r)).join("");

    // The table carries its own serialised model so the patch pipeline can
    // treat row/column patches as model updates: a row patch edits this JSON
    // and redraws that row (see renderTableRow), a column patch redraws the
    // table — the only way a column swap can update every cell consistently.
    // Same data-node convention as renderForm.
    const nodeJson = escapeHtml(JSON.stringify(node));
    const stackCls = node.stackOnMobile ? "sui-table sui-table--stack" : "sui-table";
    // The header bar carries the title, the headerExtra slot AND the
    // header-level actions. Gating it on the title alone would silently
    // swallow the actions of a title-less table, so any one is enough to
    // render the bar.
    const actions = renderActions(node.actions || [], r);
    const actionsHtml = actions ? `<div class="sui-actions"${overflowAttr(node)}>${actions}</div>` : "";
    const headerExtraHtml = node.headerExtra
        ? `<div class="sui-header-extra">${r.render(node.headerExtra)}</div>`
        : "";
    const header = (node.title || headerExtraHtml || actionsHtml)
        ? `<div class="sui-table-header">${node.title ? `<h2>${node.icon ? renderIcon(node.icon) : ""}${escapeHtml(node.title)}</h2>` : ""}${headerExtraHtml}${actionsHtml}</div>`
        : "";
    // maxHeight turns the table body into its own scroll container; the CSS
    // pins <thead> with position:sticky so the header stays visible.
    const scrollStyle = node.maxHeight ? ` style="max-height:${escapeHtml(node.maxHeight)}"` : "";
    const scrollCls = node.maxHeight ? "sui-table-scroll sui-table-scroll--capped" : "sui-table-scroll";
    return `<div class="${cls(stackCls, node)}"${evt(node)} id="${escapeHtml(node.id)}" data-sui="table" data-node='${nodeJson}'>
        ${header}
        <div class="${scrollCls}"${scrollStyle}>
        <table>
            <thead><tr>${thead}</tr></thead>
            <tbody>${tbody}</tbody>
        </table>
        </div>
        ${node.pagination ? renderPagination(node.pagination) : ""}
    </div>`;
}

/**
 * One row of {@code table} as its {@code <tr>}: the open tag and each cell
 * ({@code <td>…</td>}, the selection and row-action cells included), in
 * order. The table draws its rows with it, and a row patch draws one row with
 * it and replaces only the cells that came out different.
 */
export function tableRowParts(table: UiTable, row: UiTableRow, r: SuiRenderer): { open: string; cells: string[] } {
    const cols = table.columns || [];
    const rowActions = table.rowActions || [];
    const selectMode = table.selectMode ?? "NONE";
    const data = row.data ?? {};
    const isSelected = table.selectedRowId != null && row.id === table.selectedRowId;
    // Substitution context for cellTemplate and row actions: row data plus
    // row.id as {id}, whether the id was promoted to the UiRow or lives in data.
    const ctx: Record<string, unknown> = { ...data, id: row.id ?? data["id"] };
    const rowKey = String(row.id ?? data["id"] ?? "");
    const cells: string[] = [];
    // Optional leading selection cell (radio/checkbox). All selection inputs
    // in a table share one name so the surrounding form submits
    // "<table.id>__selection=<row.id>" for SINGLE, or repeated entries for MULTI.
    if (selectMode !== "NONE") {
        const selectionName = `${table.id}__selection`;
        const checked = (table.selectedRowIds ?? []).includes(rowKey) ? " checked" : "";
        const inputType = selectMode === "SINGLE" ? "radio" : "checkbox";
        cells.push(`<td class="sui-table-selection"><input type="${inputType}" name="${escapeHtml(selectionName)}" value="${escapeHtml(rowKey)}"${checked}></td>`);
    }
    for (const c of cols) {
        const key = c.dataKey ?? c.id;
        // data-label lets the stacked-card mobile layout show "Column: value".
        const label = c.label ? ` data-label="${escapeHtml(c.label)}"` : "";
        // A node the row put into this cell wins over value and template.
        const cellNode = row.cells?.[key];
        if (cellNode) {
            cells.push(`<td${label}>${r.render(cellNode)}</td>`);
        } else if (c.cellTemplate) {
            // Clone, substitute, suffix ids, then dispatch through the
            // renderer so handlers (link, action, text, …) take over.
            cells.push(`<td${label}>${r.render(substituteCellTemplate(c.cellTemplate, ctx, rowKey))}</td>`);
        } else {
            const v = data[key];
            cells.push(`<td${label}>${v != null ? escapeHtml(v) : ""}</td>`);
        }
    }
    if (rowActions.length) cells.push(`<td class="sui-table-row-actions">${renderRowActions(rowActions, ctx, r)}</td>`);
    // <tr id="..."> so a patch and the editor's selection-by-id mechanism can
    // address the row directly — same reason <th> got an id above.
    const idAttr = row.id ? ` id="${escapeHtml(row.id)}"` : "";
    const rowCls = isSelected ? ' class="sui-row--selected" data-selected="true"' : "";
    return { open: `<tr${idAttr}${rowCls}>`, cells };
}

/** One row of {@code table} as its {@code <tr>}. */
export function renderTableRow(table: UiTable, row: UiTableRow, r: SuiRenderer): string {
    const { open, cells } = tableRowParts(table, row, r);
    return `${open}${cells.join("")}</tr>`;
}

/** The placeholder row a table without rows shows. */
export function renderEmptyTableRow(table: UiTable): string {
    const colCount = (table.columns || []).length + ((table.rowActions || []).length ? 1 : 0)
        + ((table.selectMode ?? "NONE") !== "NONE" ? 1 : 0);
    return `<tr><td colspan="${colCount}" class="sui-table-empty">No rows.</td></tr>`;
}

/** `aria-sort` + a marker class for the currently sorted column. */
function sortAttrs(node: UiTable, c: { dataKey?: string; id?: string }): string {
    const key = c.dataKey ?? c.id ?? "";
    const active = node.sortColumn != null && node.sortColumn === key;
    const dir = (node.sortDirection ?? "ASC") === "DESC" ? "descending" : "ascending";
    return ` class="sui-th-sortable${active ? " is-sorted" : ""}" aria-sort="${active ? dir : "none"}"`;
}

/**
 * The clickable header. With a {@code sortTrigger} the button carries a
 * per-column `data-trigger` (server sorts, exactly like pagination); without
 * one it carries only `data-sui-sort`, which the event bus picks up for a
 * client-side reorder of the rows already on screen.
 */
function sortControl(node: UiTable, c: { dataKey?: string; id?: string; label?: string }): string {
    const key = c.dataKey ?? c.id ?? "";
    const active = node.sortColumn != null && node.sortColumn === key;
    const currentDir = (node.sortDirection ?? "ASC") === "DESC" ? "DESC" : "ASC";
    // Clicking the active column flips it; a fresh column starts ascending.
    const nextDir = active && currentDir === "ASC" ? "DESC" : "ASC";
    const indicator = active ? (currentDir === "ASC" ? "↑" : "↓") : "↕";
    const trigger = node.sortTrigger
        ? ` data-trigger='${encodeTrigger({
            ...node.sortTrigger,
            url: (node.sortTrigger.url ?? "")
                .replace(/\{column\}/g, encodeURIComponent(key))
                .replace(/\{direction\}/g, nextDir.toLowerCase()),
        })}'`
        : "";
    return `<button type="button" class="sui-sort-btn" data-sui-sort="${escapeHtml(key)}"`
        + ` data-sui-sort-dir="${nextDir}"${trigger}>`
        + `${escapeHtml(c.label ?? "")}<span class="sui-sort-indicator" aria-hidden="true">${indicator}</span>`
        + `</button>`;
}

function renderRowActions(actions: UiAction[], row: Record<string, unknown>, r: SuiRenderer): string {
    const rowId = String(row["id"] ?? "");
    return actions.map(a => {
        // Row actions share a trigger template across all rows. We substitute
        // {id} (and any future row-scoped placeholders) per render so each
        // rendered button carries the row's own target. We also suffix the
        // action's DOM id with the row id so the rendered <button id=...>
        // stays unique across rows (browsers complain about duplicate ids,
        // and the editor's id-based selection would otherwise pick the
        // wrong row's button).
        const perRowId = rowId ? `${a.id}__${rowId}` : a.id;
        const personal: UiTrigger | undefined = a.onClick
            ? { ...a.onClick, url: a.onClick.url?.replace("{id}", rowId) }
            : undefined;
        return r.render({ ...a, id: perRowId, onClick: personal } as UiAction);
    }).join("");
}

/**
 * Clones {@code template} deeply, runs every string field of every nested
 * node through {@code {dataKey}}-substitution against {@code ctx}, and
 * suffixes every {@code id} with {@code __<rowSuffix>} so the rendered
 * cell-subtree's DOM ids stay unique across rows. Unknown substitution
 * keys are left intact ({@code {xyz}}) so the author sees the broken
 * placeholder rather than silent failure.
 */
function substituteCellTemplate(template: UiNode, ctx: Record<string, unknown>, rowSuffix: string): UiNode {
    const subst = (s: string): string => s.replace(/\{([^{}]+)\}/g, (m, key) => {
        if (!(key in ctx)) return m;
        const v = ctx[key];
        return v == null ? "" : String(v);
    });
    const walk = (node: any): any => {
        if (node == null) return node;
        if (Array.isArray(node)) return node.map(walk);
        if (typeof node === "string") return subst(node);
        if (typeof node !== "object") return node;
        const out: any = {};
        for (const key of Object.keys(node)) {
            const v = (node as any)[key];
            if (key === "id" && typeof v === "string" && rowSuffix) {
                out[key] = `${v}__${rowSuffix}`;
            } else {
                out[key] = walk(v);
            }
        }
        return out;
    };
    return walk(template) as UiNode;
}

/**
 * What a table says about itself: the column headings, a row per line with
 * its cells keyed by column, and which page of a longer table this is.
 *
 * <p>A cell's value sits in the row's data map under the column's
 * {@code dataKey} where it has one, otherwise under its id — the same lookup
 * the painter above does, so the snapshot reports what the cell shows. The
 * tick comes from the row's own checkbox, because picking rows happens in the
 * browser and the model would only know what the server last sent.
 */
export const outlineTable: OutlineHandler<UiTable> = (node, ctx) => {
    const cols = (node.columns ?? []).map(c => ({
        id: c.id, key: c.dataKey ?? c.id,
        label: typeof c.label === "string" ? c.label : undefined,
    }));
    const columns: SnapshotColumn[] = cols.map(c => c.label == null ? { id: c.id } : { id: c.id, label: c.label });
    const picked = pickedRows(node);
    const items: OutlineItemSpec[] = (node.rows ?? []).map(row => {
        const id = String(row.id ?? "");
        const data = (row.data ?? {}) as Record<string, unknown>;
        const cells: Record<string, unknown> = {};
        if (cols.length > 0) {
            for (const c of cols) if (c.key in data) cells[c.id] = data[c.key];
        } else {
            // No columns declared: the row's own data is the best we can say.
            Object.assign(cells, data);
        }
        const ticked = rowTicked(id, ctx);
        return {
            id, cells,
            clickable: !!row.onClick,
            selected: ticked !== undefined ? ticked : picked?.has(id),
        };
    });
    return {
        title: node.title,
        columns: columns.length > 0 ? columns : undefined,
        items,
        pagination: node.pagination
            ? { page: node.pagination.page, size: node.pagination.size, total: node.pagination.total }
            : undefined,
        children: [...(node.actions ?? []), ...(node.headerExtra ? [node.headerExtra] : [])],
    };
};

/** The rows the model says are picked, or undefined when the table has no selection. */
function pickedRows(node: UiTable): Set<string> | undefined {
    const many = node.selectedRowIds ?? [];
    const one = node.selectedRowId ? [node.selectedRowId] : [];
    if (many.length === 0 && one.length === 0 && !node.selectMode) return undefined;
    return new Set([...many, ...one]);
}

/** Whether the row's selection box is ticked on screen; undefined when it has none. */
function rowTicked(id: string, ctx: { element(id: string): HTMLElement | null }): boolean | undefined {
    const box = ctx.element(id)?.querySelector?.<HTMLInputElement>(".sui-table-selection input");
    return box ? !!box.checked : undefined;
}
