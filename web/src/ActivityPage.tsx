import React, { useMemo, useState } from 'react';
import {
  ArrowDownUp,
  Download,
  Plus,
  Search,
  SlidersHorizontal,
  X,
} from 'lucide-react';
import {
  deriveWorkspace,
  formatMoney,
  Txn,
  TxnType,
  WorkspaceState,
} from './types';
import { parseWarranty, warrantyShortBadge } from './warranty';

export type SourceFilter = 'ALL' | 'AUTO' | 'MANUAL' | 'UNREVIEWED' | 'WARRANTY';
export type SortMode = 'newest' | 'oldest' | 'amount_desc' | 'amount_asc';

export interface ActivityFilter {
  categories: string[];
  accounts: number[]; // -1 represents "No account"
  tags: string[];
  fromDate: string; // yyyy-MM-dd or ''
  toDate: string; // yyyy-MM-dd or ''
  minAmount: string;
  maxAmount: string;
  source: SourceFilter;
  sort: SortMode;
}

export const EMPTY_ACTIVITY_FILTER: ActivityFilter = {
  categories: [],
  accounts: [],
  tags: [],
  fromDate: '',
  toDate: '',
  minAmount: '',
  maxAmount: '',
  source: 'ALL',
  sort: 'newest',
};

export function countActiveFilters(f: ActivityFilter): number {
  let n = 0;
  n += f.categories.length;
  n += f.accounts.length;
  n += f.tags.length;
  if (f.fromDate || f.toDate) n += 1;
  if (f.minAmount.trim() || f.maxAmount.trim()) n += 1;
  if (f.source !== 'ALL') n += 1;
  return n;
}

function parseTags(raw?: string | null): string[] {
  if (!raw) return [];
  return raw
    .split(/[,\s]+/)
    .map((s) => s.replace(/^#/, '').trim().toLowerCase())
    .filter(Boolean);
}

function toIsoDate(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

function formatShortIsoDate(iso: string): string {
  const [y, m, d] = iso.split('-').map(Number);
  if (!y || !m || !d) return iso;
  return new Date(y, m - 1, d).toLocaleDateString('en-US', {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
  });
}

function toggleItem<T>(list: T[], item: T): T[] {
  return list.includes(item) ? list.filter((x) => x !== item) : [...list, item];
}

export function ActivityPage({
  ws,
  derived,
  month,
  query,
  onQuery,
  typeFilter,
  onTypeFilter,
  filter,
  onFilter,
  hidden,
  renderHeader,
  onEditTxn,
  onAddTxn,
}: {
  ws: WorkspaceState;
  derived: ReturnType<typeof deriveWorkspace>;
  month: string;
  query: string;
  onQuery: (q: string) => void;
  typeFilter: 'ALL' | TxnType;
  onTypeFilter: (t: 'ALL' | TxnType) => void;
  filter: ActivityFilter;
  onFilter: (f: ActivityFilter) => void;
  hidden: boolean;
  renderHeader: (showMonth: boolean) => React.ReactNode;
  onEditTxn: (t: Txn) => void;
  onAddTxn: (defaultDate?: string) => void;
}) {
  const cur = ws.currency;
  const [filtersOpen, setFiltersOpen] = useState(false);

  const activeFilterCount = countActiveFilters(filter);
  const isCrossMonth = Boolean(query.trim()) || activeFilterCount > 0;
  const monthTxns = ws.txnsByMonth[month] || [];

  // All categories (defined + any used by existing transactions like Transfer / Lending)
  const allCategories = useMemo(() => {
    const seen = new Set<string>();
    const list: string[] = [];
    for (const c of ws.meta.categories) {
      if (!seen.has(c.name)) {
        seen.add(c.name);
        list.push(c.name);
      }
    }
    for (const t of derived.allTxns) {
      if (t.category && !seen.has(t.category)) {
        seen.add(t.category);
        list.push(t.category);
      }
    }
    return list;
  }, [ws.meta.categories, derived.allTxns]);

  const allTags = useMemo(() => {
    const set = new Set<string>();
    for (const t of derived.allTxns) {
      for (const tag of parseTags(t.tags)) set.add(tag);
    }
    return [...set].sort();
  }, [derived.allTxns]);

  const hasUnassignedAccount = useMemo(
    () => derived.allTxns.some((t) => t.accountId == null && t.toAccountId == null),
    [derived.allTxns],
  );

  // Date presets
  const datePresets = useMemo(() => {
    const today = new Date();
    const y = today.getFullYear();
    const m = today.getMonth();
    const last30 = new Date(y, m, today.getDate() - 29);
    const thisMonthStart = new Date(y, m, 1);
    const thisMonthEnd = new Date(y, m + 1, 0);
    const lastMonthStart = new Date(y, m - 1, 1);
    const lastMonthEnd = new Date(y, m, 0);
    const last3Start = new Date(y, m - 2, 1);
    const yearStart = new Date(y, 0, 1);
    const yearEnd = new Date(y, 11, 31);
    return [
      { label: 'Any time', from: '', to: '' },
      { label: 'Last 30 days', from: toIsoDate(last30), to: toIsoDate(today) },
      { label: 'This month', from: toIsoDate(thisMonthStart), to: toIsoDate(thisMonthEnd) },
      { label: 'Last month', from: toIsoDate(lastMonthStart), to: toIsoDate(lastMonthEnd) },
      { label: 'Last 3 months', from: toIsoDate(last3Start), to: toIsoDate(thisMonthEnd) },
      { label: 'This year', from: toIsoDate(yearStart), to: toIsoDate(yearEnd) },
    ];
  }, []);

  const filteredTxns = useMemo(() => {
    const q = query.trim().toLowerCase();
    const qTag = q.startsWith('#') ? q.slice(1) : q;
    const qNum = q.replace(/,/g, '').replace(cur.symbol.toLowerCase(), '').trim();
    const base = isCrossMonth ? derived.allTxns : monthTxns;

    const minVal = filter.minAmount.trim() !== '' ? parseFloat(filter.minAmount) : null;
    const maxVal = filter.maxAmount.trim() !== '' ? parseFloat(filter.maxAmount) : null;
    const hasMin = minVal !== null && !Number.isNaN(minVal);
    const hasMax = maxVal !== null && !Number.isNaN(maxVal);

    const matched = base.filter((t) => {
      if (typeFilter !== 'ALL' && t.type !== typeFilter) return false;
      if (filter.categories.length > 0 && !filter.categories.includes(t.category)) return false;

      if (filter.accounts.length > 0) {
        const noAcc = t.accountId == null && t.toAccountId == null;
        const matchAcc =
          (t.accountId != null && filter.accounts.includes(t.accountId)) ||
          (t.toAccountId != null && filter.accounts.includes(t.toAccountId)) ||
          (noAcc && filter.accounts.includes(-1));
        if (!matchAcc) return false;
      }

      if (filter.tags.length > 0) {
        const tTags = parseTags(t.tags);
        if (!filter.tags.some((ft) => tTags.includes(ft))) return false;
      }

      if (filter.fromDate || filter.toDate) {
        const dIso = toIsoDate(new Date(t.timestamp));
        if (filter.fromDate && dIso < filter.fromDate) return false;
        if (filter.toDate && dIso > filter.toDate) return false;
      }

      if (hasMin && t.amount < minVal!) return false;
      if (hasMax && t.amount > maxVal!) return false;

      if (filter.source === 'AUTO' && t.source !== 'SMS' && t.source !== 'NOTIFICATION') return false;
      if (filter.source === 'MANUAL' && t.source !== 'MANUAL') return false;
      if (filter.source === 'UNREVIEWED' && t.reviewed) return false;
      if (filter.source === 'WARRANTY' && !parseWarranty(t.warranty)) return false;

      if (q) {
        const acc1 = t.accountId != null ? derived.accountMap.get(t.accountId)?.name.toLowerCase() || '' : '';
        const acc2 = t.toAccountId != null ? derived.accountMap.get(t.toAccountId)?.name.toLowerCase() || '' : '';
        const noteMatch = t.note.toLowerCase().includes(q);
        const catMatch = t.category.toLowerCase().includes(q);
        const accMatch = acc1.includes(q) || acc2.includes(q);
        const tagMatch = parseTags(t.tags).some((tg) => tg.includes(qTag));
        const amtMatch = qNum.length > 0 && String(t.amount).includes(qNum);
        if (!noteMatch && !catMatch && !accMatch && !tagMatch && !amtMatch) return false;
      }
      return true;
    });

    const sorted = [...matched];
    switch (filter.sort) {
      case 'oldest':
        sorted.sort((a, b) => a.timestamp - b.timestamp || a.id - b.id);
        break;
      case 'amount_desc':
        sorted.sort((a, b) => b.amount - a.amount || b.timestamp - a.timestamp);
        break;
      case 'amount_asc':
        sorted.sort((a, b) => a.amount - b.amount || b.timestamp - a.timestamp);
        break;
      case 'newest':
      default:
        sorted.sort((a, b) => b.timestamp - a.timestamp || b.id - a.id);
        break;
    }
    return sorted;
  }, [
    query,
    cur.symbol,
    isCrossMonth,
    derived.allTxns,
    derived.accountMap,
    monthTxns,
    typeFilter,
    filter,
  ]);

  const { totalSpent, totalEarned } = useMemo(() => {
    let out = 0;
    let inc = 0;
    for (const t of filteredTxns) {
      if (t.type === 'EXPENSE') out += t.amount;
      else if (t.type === 'INCOME') inc += t.amount;
    }
    return { totalSpent: out, totalEarned: inc };
  }, [filteredTxns]);

  const groupedByDay = useMemo(() => {
    const map = new Map<string, Txn[]>();
    for (const t of filteredTxns) {
      const label = new Date(t.timestamp).toLocaleDateString('en-US', {
        weekday: 'short',
        day: 'numeric',
        month: 'short',
        year: 'numeric',
      });
      const prev = map.get(label);
      if (prev) prev.push(t);
      else map.set(label, [t]);
    }
    return map;
  }, [filteredTxns]);

  const isAmountSort = filter.sort === 'amount_desc' || filter.sort === 'amount_asc';

  const exportCsv = () => {
    const header = ['Date', 'Type', 'Category', 'Merchant / Note', 'Account', 'To Account', 'Amount', 'Tags', 'Source'];
    const esc = (v: unknown) => {
      const s = String(v ?? '');
      const safe = /^[=+\-@\t\r]/.test(s) ? `'${s}` : s;
      return `"${safe.replace(/"/g, '""')}"`;
    };
    const rows = filteredTxns.map((t) => [
      toIsoDate(new Date(t.timestamp)),
      t.type,
      t.category,
      t.note,
      t.accountId != null ? derived.accountMap.get(t.accountId)?.name || '' : '',
      t.toAccountId != null ? derived.accountMap.get(t.toAccountId)?.name || '' : '',
      t.amount,
      t.tags || '',
      t.source,
    ].map(esc).join(','));
    const blob = new Blob(['\uFEFF' + [header.join(','), ...rows].join('\n')], {
      type: 'text/csv;charset=utf-8;',
    });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `kosh-${cur.code.toLowerCase()}-activity.csv`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const resetAllFilters = () => {
    onFilter({ ...EMPTY_ACTIVITY_FILTER, sort: filter.sort });
  };

  const renderTxnRow = (t: Txn, showDate = false) => {
    const accName =
      t.type === 'TRANSFER'
        ? [
            t.accountId != null ? derived.accountMap.get(t.accountId)?.name : null,
            t.toAccountId != null ? derived.accountMap.get(t.toAccountId)?.name : null,
          ]
            .filter(Boolean)
            .join(' → ')
        : t.accountId != null
        ? derived.accountMap.get(t.accountId)?.name
        : '';
    const dateSub = showDate
      ? new Date(t.timestamp).toLocaleDateString('en-US', { day: 'numeric', month: 'short', year: 'numeric' })
      : null;
    const sign = t.type === 'EXPENSE' ? '−' : t.type === 'INCOME' ? '+' : '';
    return (
      <div className="row-item" onClick={() => onEditTxn(t)}>
        <span style={{ fontSize: 20 }}>{derived.emojiOf(t.category)}</span>
        <div style={{ flex: 1, minWidth: 0 }}>
          <div style={{ fontWeight: 600, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
            {t.note || t.category}
          </div>
          <div className="dim" style={{ fontSize: 12 }}>
            {[dateSub, t.note ? t.category : null, accName, warrantyShortBadge(parseWarranty(t.warranty)), t.tags ? t.tags : null]
              .filter(Boolean)
              .join(' · ')}
          </div>
        </div>
        <div
          className={`tnum ${t.type === 'INCOME' ? 'pos' : t.type === 'TRANSFER' ? 'dim' : ''}`}
          style={{ fontWeight: 600 }}
        >
          {sign}
          {formatMoney(t.amount, cur, hidden)}
        </div>
      </div>
    );
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      {renderHeader(!isCrossMonth)}

      {/* Top search & quick controls */}
      <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', alignItems: 'center' }}>
        <div style={{ position: 'relative', flex: '1 1 260px' }}>
          <Search size={16} style={{ position: 'absolute', left: 14, top: 13, color: 'var(--dim)' }} />
          <input
            className="input"
            style={{ paddingLeft: 40, paddingRight: query ? 36 : 14 }}
            placeholder="Search merchant, category, account, tag or amount…"
            value={query}
            onChange={(e) => onQuery(e.target.value)}
          />
          {query && (
            <button
              type="button"
              onClick={() => onQuery('')}
              title="Clear search"
              style={{
                position: 'absolute',
                right: 8,
                top: 8,
                width: 26,
                height: 26,
                borderRadius: 999,
                border: 'none',
                background: 'transparent',
                color: 'var(--dim)',
                cursor: 'pointer',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <X size={15} />
            </button>
          )}
        </div>

        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
          {(['ALL', 'EXPENSE', 'INCOME', 'TRANSFER'] as const).map((tf) => (
            <button
              key={tf}
              className={`chip ${typeFilter === tf ? 'active' : ''}`}
              onClick={() => onTypeFilter(tf)}
            >
              {tf === 'ALL' ? 'All' : tf === 'EXPENSE' ? 'Spending' : tf === 'INCOME' ? 'Income' : 'Transfers'}
            </button>
          ))}
          <button
            type="button"
            className={`chip ${filter.source === 'WARRANTY' ? 'active' : ''}`}
            onClick={() =>
              onFilter({ ...filter, source: filter.source === 'WARRANTY' ? 'ALL' : 'WARRANTY' })
            }
          >
            🛡️ Warranties
          </button>
        </div>

        <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
          <button
            type="button"
            className={`btn ${filtersOpen || activeFilterCount > 0 ? 'btn-primary' : 'btn-ghost'}`}
            style={{ padding: '9px 13px' }}
            onClick={() => setFiltersOpen((o) => !o)}
          >
            <SlidersHorizontal size={15} />
            Filters
            {activeFilterCount > 0 && (
              <span className="filter-count-badge tnum">{activeFilterCount}</span>
            )}
          </button>

          <div style={{ position: 'relative', display: 'inline-flex', alignItems: 'center' }}>
            <ArrowDownUp
              size={14}
              style={{ position: 'absolute', left: 11, color: 'var(--dim)', pointerEvents: 'none' }}
            />
            <select
              className="input"
              aria-label="Sort transactions"
              value={filter.sort}
              onChange={(e) => onFilter({ ...filter, sort: e.target.value as SortMode })}
              style={{ padding: '9px 12px 9px 30px', width: 'auto', fontSize: 13 }}
            >
              <option value="newest">Newest first</option>
              <option value="oldest">Oldest first</option>
              <option value="amount_desc">Highest amount</option>
              <option value="amount_asc">Lowest amount</option>
            </select>
          </div>

          {filteredTxns.length > 0 && (
            <button
              type="button"
              className="btn btn-ghost"
              style={{ padding: '9px 12px' }}
              onClick={exportCsv}
              title="Export filtered transactions as CSV"
            >
              <Download size={15} /> CSV
            </button>
          )}

          <button className="btn btn-primary" style={{ padding: '9px 14px' }} onClick={() => onAddTxn()}>
            <Plus size={16} /> Add
          </button>
        </div>
      </div>

      {/* Expandable Filter Panel */}
      {filtersOpen && (
        <div className="panel filter-panel">
          {/* Date Range */}
          <div className="filter-section">
            <div className="label">Date range</div>
            <div className="filter-chip-row">
              {datePresets.map((p) => {
                const active = filter.fromDate === p.from && filter.toDate === p.to;
                return (
                  <button
                    key={p.label}
                    type="button"
                    className={`chip ${active ? 'active' : ''}`}
                    onClick={() => onFilter({ ...filter, fromDate: p.from, toDate: p.to })}
                  >
                    {p.label}
                  </button>
                );
              })}
            </div>
            <div className="filter-range-inputs">
              <label className="filter-field">
                <span className="dim" style={{ fontSize: 12 }}>From</span>
                <input
                  className="input"
                  type="date"
                  value={filter.fromDate}
                  onChange={(e) => onFilter({ ...filter, fromDate: e.target.value })}
                />
              </label>
              <label className="filter-field">
                <span className="dim" style={{ fontSize: 12 }}>To</span>
                <input
                  className="input"
                  type="date"
                  value={filter.toDate}
                  onChange={(e) => onFilter({ ...filter, toDate: e.target.value })}
                />
              </label>
              <label className="filter-field">
                <span className="dim" style={{ fontSize: 12 }}>Min amount ({cur.symbol})</span>
                <input
                  className="input tnum"
                  type="number"
                  min="0"
                  step="any"
                  placeholder="Any"
                  value={filter.minAmount}
                  onChange={(e) => onFilter({ ...filter, minAmount: e.target.value })}
                />
              </label>
              <label className="filter-field">
                <span className="dim" style={{ fontSize: 12 }}>Max amount ({cur.symbol})</span>
                <input
                  className="input tnum"
                  type="number"
                  min="0"
                  step="any"
                  placeholder="Any"
                  value={filter.maxAmount}
                  onChange={(e) => onFilter({ ...filter, maxAmount: e.target.value })}
                />
              </label>
            </div>
          </div>

          <div className="divider" />

          {/* Categories */}
          <div className="filter-section">
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
              <div className="label">
                Categories {filter.categories.length > 0 ? `(${filter.categories.length} selected)` : ''}
              </div>
              {filter.categories.length > 0 && (
                <button
                  type="button"
                  className="filter-link"
                  onClick={() => onFilter({ ...filter, categories: [] })}
                >
                  Clear
                </button>
              )}
            </div>
            <div className="filter-chip-row">
              {allCategories.map((cat) => {
                const active = filter.categories.includes(cat);
                return (
                  <button
                    key={cat}
                    type="button"
                    className={`chip ${active ? 'active' : ''}`}
                    onClick={() =>
                      onFilter({ ...filter, categories: toggleItem(filter.categories, cat) })
                    }
                  >
                    {derived.emojiOf(cat)} {cat}
                  </button>
                );
              })}
            </div>
          </div>

          <div className="divider" />

          {/* Accounts */}
          {(ws.meta.accounts.length > 0 || hasUnassignedAccount) && (
            <>
              <div className="filter-section">
                <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
                  <div className="label">
                    Accounts {filter.accounts.length > 0 ? `(${filter.accounts.length} selected)` : ''}
                  </div>
                  {filter.accounts.length > 0 && (
                    <button
                      type="button"
                      className="filter-link"
                      onClick={() => onFilter({ ...filter, accounts: [] })}
                    >
                      Clear
                    </button>
                  )}
                </div>
                <div className="filter-chip-row">
                  {ws.meta.accounts.map((a) => {
                    const active = filter.accounts.includes(a.id);
                    const icon = a.type === 'CREDIT_CARD' ? '💳' : a.type === 'CASH' ? '💵' : '🏦';
                    return (
                      <button
                        key={a.id}
                        type="button"
                        className={`chip ${active ? 'active' : ''}`}
                        onClick={() =>
                          onFilter({ ...filter, accounts: toggleItem(filter.accounts, a.id) })
                        }
                      >
                        {icon} {a.name}
                      </button>
                    );
                  })}
                  {hasUnassignedAccount && (
                    <button
                      type="button"
                      className={`chip ${filter.accounts.includes(-1) ? 'active' : ''}`}
                      onClick={() =>
                        onFilter({ ...filter, accounts: toggleItem(filter.accounts, -1) })
                      }
                    >
                      ❔ No account
                    </button>
                  )}
                </div>
              </div>
              <div className="divider" />
            </>
          )}

          {/* Source / Review status & Tags */}
          <div className="grid-2">
            <div className="filter-section">
              <div className="label">Source & review status</div>
              <div className="filter-chip-row">
                {(
                  [
                    ['ALL', 'All sources'],
                    ['AUTO', 'Auto-captured'],
                    ['MANUAL', 'Manual'],
                    ['UNREVIEWED', 'Needs review'],
                    ['WARRANTY', '🛡️ Warranties'],
                  ] as const
                ).map(([key, label]) => (
                  <button
                    key={key}
                    type="button"
                    className={`chip ${filter.source === key ? 'active' : ''}`}
                    onClick={() => onFilter({ ...filter, source: key })}
                  >
                    {label}
                  </button>
                ))}
              </div>
            </div>

            {allTags.length > 0 && (
              <div className="filter-section">
                <div className="label">Tags</div>
                <div className="filter-chip-row">
                  {allTags.map((tag) => {
                    const active = filter.tags.includes(tag);
                    return (
                      <button
                        key={tag}
                        type="button"
                        className={`chip ${active ? 'active' : ''}`}
                        onClick={() => onFilter({ ...filter, tags: toggleItem(filter.tags, tag) })}
                      >
                        #{tag}
                      </button>
                    );
                  })}
                </div>
              </div>
            )}
          </div>

          <div className="divider" />

          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap', gap: 10 }}>
            <div className="dim tnum" style={{ fontSize: 13 }}>
              Showing <strong>{filteredTxns.length}</strong>{' '}
              {filteredTxns.length === 1 ? 'transaction' : 'transactions'}
              {isCrossMonth ? ' across all months' : ''}
            </div>
            <div style={{ display: 'flex', gap: 8 }}>
              {activeFilterCount > 0 && (
                <button
                  type="button"
                  className="btn btn-ghost"
                  style={{ padding: '7px 12px', fontSize: 13 }}
                  onClick={resetAllFilters}
                >
                  Clear all filters
                </button>
              )}
              <button
                type="button"
                className="btn btn-primary"
                style={{ padding: '7px 14px', fontSize: 13 }}
                onClick={() => setFiltersOpen(false)}
              >
                Done
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Active filter chips (visible even when panel is closed) */}
      {activeFilterCount > 0 && (
        <div className="filter-chip-row">
          {(filter.fromDate || filter.toDate) && (
            <button
              type="button"
              className="active-filter-pill"
              onClick={() => onFilter({ ...filter, fromDate: '', toDate: '' })}
            >
              📅{' '}
              {filter.fromDate && filter.toDate
                ? `${formatShortIsoDate(filter.fromDate)} – ${formatShortIsoDate(filter.toDate)}`
                : filter.fromDate
                ? `From ${formatShortIsoDate(filter.fromDate)}`
                : `Until ${formatShortIsoDate(filter.toDate)}`}
              <X size={13} />
            </button>
          )}
          {(filter.minAmount.trim() || filter.maxAmount.trim()) && (
            <button
              type="button"
              className="active-filter-pill"
              onClick={() => onFilter({ ...filter, minAmount: '', maxAmount: '' })}
            >
              {filter.minAmount && filter.maxAmount
                ? `${cur.symbol}${filter.minAmount} – ${cur.symbol}${filter.maxAmount}`
                : filter.minAmount
                ? `≥ ${cur.symbol}${filter.minAmount}`
                : `≤ ${cur.symbol}${filter.maxAmount}`}
              <X size={13} />
            </button>
          )}
          {filter.categories.map((cat) => (
            <button
              key={`c-${cat}`}
              type="button"
              className="active-filter-pill"
              onClick={() =>
                onFilter({ ...filter, categories: filter.categories.filter((c) => c !== cat) })
              }
            >
              {derived.emojiOf(cat)} {cat}
              <X size={13} />
            </button>
          ))}
          {filter.accounts.map((accId) => {
            const label = accId === -1 ? 'No account' : derived.accountMap.get(accId)?.name || 'Account';
            return (
              <button
                key={`a-${accId}`}
                type="button"
                className="active-filter-pill"
                onClick={() =>
                  onFilter({ ...filter, accounts: filter.accounts.filter((id) => id !== accId) })
                }
              >
                🏦 {label}
                <X size={13} />
              </button>
            );
          })}
          {filter.source !== 'ALL' && (
            <button
              type="button"
              className="active-filter-pill"
              onClick={() => onFilter({ ...filter, source: 'ALL' })}
            >
              {filter.source === 'AUTO'
                ? 'Auto-captured'
                : filter.source === 'MANUAL'
                ? 'Manual'
                : filter.source === 'WARRANTY'
                ? '🛡️ Warranties'
                : 'Needs review'}
              <X size={13} />
            </button>
          )}
          {filter.tags.map((tag) => (
            <button
              key={`t-${tag}`}
              type="button"
              className="active-filter-pill"
              onClick={() => onFilter({ ...filter, tags: filter.tags.filter((t) => t !== tag) })}
            >
              #{tag}
              <X size={13} />
            </button>
          ))}
          <button
            type="button"
            className="chip"
            style={{ padding: '5px 11px', fontSize: 12 }}
            onClick={resetAllFilters}
          >
            Clear all
          </button>
        </div>
      )}

      {/* Live summary bar */}
      <div className="activity-summary-bar tnum">
        <span>
          <strong>{filteredTxns.length}</strong>{' '}
          {filteredTxns.length === 1 ? 'transaction' : 'transactions'}
          {isCrossMonth && !filter.fromDate && !filter.toDate ? ' across all months' : ''}
        </span>
        {totalSpent > 0 && (
          <span>
            Spent: <strong>{formatMoney(totalSpent, cur, hidden)}</strong>
          </span>
        )}
        {totalEarned > 0 && (
          <span className="pos">
            Received: <strong>+{formatMoney(totalEarned, cur, hidden)}</strong>
          </span>
        )}
        {totalSpent > 0 && totalEarned > 0 && (
          <span className={totalEarned - totalSpent >= 0 ? 'pos' : 'neg'}>
            Net: <strong>{formatMoney(totalEarned - totalSpent, cur, hidden)}</strong>
          </span>
        )}
      </div>

      {/* Results list */}
      {filteredTxns.length === 0 ? (
        <div className="panel" style={{ textAlign: 'center', padding: 32 }}>
          <div className="dim">No matching transactions.</div>
          {(activeFilterCount > 0 || query || typeFilter !== 'ALL') && (
            <button
              type="button"
              className="btn btn-ghost"
              style={{ marginTop: 12, padding: '8px 14px', fontSize: 13 }}
              onClick={() => {
                onQuery('');
                onTypeFilter('ALL');
                resetAllFilters();
              }}
            >
              Reset search & filters
            </button>
          )}
        </div>
      ) : isAmountSort ? (
        <div className="panel" style={{ padding: '6px 12px' }}>
          {filteredTxns.map((t, i) => (
            <React.Fragment key={`${t.id}-${t.timestamp}`}>
              {renderTxnRow(t, true)}
              {i < filteredTxns.length - 1 && <div className="divider" />}
            </React.Fragment>
          ))}
        </div>
      ) : (
        [...groupedByDay.entries()].map(([day, txns]) => {
          const dayOut = txns
            .filter((t) => t.type === 'EXPENSE')
            .reduce((s, t) => s + t.amount, 0);
          return (
            <div key={day} style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '0 4px' }}>
                <div className="label">{day}</div>
                {dayOut > 0 && (
                  <div className="label tnum">−{formatMoney(dayOut, cur, hidden)}</div>
                )}
              </div>
              <div className="panel" style={{ padding: '6px 12px' }}>
                {txns.map((t, i) => (
                  <React.Fragment key={`${t.id}-${t.timestamp}`}>
                    {renderTxnRow(t, false)}
                    {i < txns.length - 1 && <div className="divider" />}
                  </React.Fragment>
                ))}
              </div>
            </div>
          );
        })
      )}
    </div>
  );
}
