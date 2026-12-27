import React, { useEffect, useMemo, useState } from 'react';
import {
  ArrowLeft,
  ChevronLeft,
  ChevronRight,
  Download,
  Pencil,
  Printer,
  Search,
  X,
} from 'lucide-react';
import { Account, deriveWorkspace, formatMoney, Txn, WorkspaceState } from './types';

/** One statement line: the transaction, what it did to this account, and the running balance after it. */
interface Line {
  t: Txn;
  delta: number;
  balance: number;
}

type PeriodMode = 'monthly' | '30d' | '90d' | 'all' | 'custom';
type FlowFilter = 'all' | 'credit' | 'debit';

const startOfDay = (y: number, m: number, d: number) => new Date(y, m, d).getTime();
const daysIn = (y: number, m: number) => new Date(y, m + 1, 0).getDate();
const fmt = (ts: number, opts: Intl.DateTimeFormatOptions) =>
  new Date(ts).toLocaleDateString('en-GB', opts).replace('Sept', 'Sep');
const toIso = (ts: number) => {
  const d = new Date(ts);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};
const parseIsoStart = (iso: string) => {
  const [y, m, d] = iso.split('-').map(Number);
  return y && m && d ? startOfDay(y, m - 1, d) : null;
};
const parseIsoEnd = (iso: string) => {
  const [y, m, d] = iso.split('-').map(Number);
  return y && m && d ? startOfDay(y, m - 1, d + 1) : null;
};

/**
 * Online-banking style account statement: opening & closing balance, period presets + custom dates,
 * search & debit/credit filter, Debit (Dr) / Credit (Cr) / Running Balance ledger, CSV & Print/PDF export.
 */
export function StatementPage({
  ws,
  derived,
  account,
  hidden,
  onBack,
  onEditAccount,
  onEditTxn,
}: {
  ws: WorkspaceState;
  derived: ReturnType<typeof deriveWorkspace>;
  account: Account;
  hidden: boolean;
  onBack: () => void;
  onEditAccount: (a: Account) => void;
  onEditTxn: (t: Txn) => void;
}) {
  const cur = ws.currency;
  const card = account.type === 'CREDIT_CARD';
  const cycleDay = card && account.statementDay ? account.statementDay : null;

  const [period, setPeriod] = useState<PeriodMode>('monthly');
  const [flowFilter, setFlowFilter] = useState<FlowFilter>('all');
  const [search, setSearch] = useState('');
  const [newestFirst, setNewestFirst] = useState(false);

  const todayParts = useMemo(() => {
    const n = new Date();
    return { y: n.getFullYear(), m: n.getMonth(), d: n.getDate() };
  }, []);

  const [customFrom, setCustomFrom] = useState(() =>
    toIso(startOfDay(todayParts.y, todayParts.m, todayParts.d - 29)),
  );
  const [customTo, setCustomTo] = useState(() =>
    toIso(startOfDay(todayParts.y, todayParts.m, todayParts.d)),
  );

  const monthRange = (y: number, m: number): [number, number] => {
    if (cycleDay == null) return [startOfDay(y, m, 1), startOfDay(y, m + 1, 1)];
    const py = m === 0 ? y - 1 : y;
    const pm = m === 0 ? 11 : m - 1;
    return [
      startOfDay(py, pm, Math.min(cycleDay, daysIn(py, pm)) + 1),
      startOfDay(y, m, Math.min(cycleDay, daysIn(y, m)) + 1),
    ];
  };

  const latest = useMemo(() => {
    const now = new Date();
    let y = now.getFullYear();
    let m = now.getMonth();
    if (now.getTime() >= monthRange(y, m)[1]) {
      m += 1;
      if (m > 11) {
        m = 0;
        y += 1;
      }
    }
    return y * 12 + m;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [cycleDay]);

  const [monthIdx, setMonthIdx] = useState(latest);

  useEffect(() => {
    setMonthIdx(latest);
  }, [cycleDay, latest]);

  const [from, to]: [number | null, number | null] = useMemo(() => {
    if (period === 'all') return [null, null];
    if (period === '30d') {
      return [
        startOfDay(todayParts.y, todayParts.m, todayParts.d - 29),
        startOfDay(todayParts.y, todayParts.m, todayParts.d + 1),
      ];
    }
    if (period === '90d') {
      return [
        startOfDay(todayParts.y, todayParts.m, todayParts.d - 89),
        startOfDay(todayParts.y, todayParts.m, todayParts.d + 1),
      ];
    }
    if (period === 'custom') {
      const loIso = customFrom && customTo && customFrom > customTo ? customTo : customFrom;
      const hiIso = customFrom && customTo && customFrom > customTo ? customFrom : customTo;
      return [parseIsoStart(loIso), parseIsoEnd(hiIso)];
    }
    return monthRange(Math.floor(monthIdx / 12), monthIdx % 12);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [period, monthIdx, cycleDay, todayParts, customFrom, customTo]);

  // Complete chronological ledger for this account (oldest -> newest)
  const lines = useMemo<Line[]>(() => {
    let balance = account.openingBalance || 0;
    const out: Line[] = [];
    for (let i = derived.allTxns.length - 1; i >= 0; i--) {
      const t = derived.allTxns[i];
      let delta: number;
      if (t.type === 'TRANSFER') {
        if (t.accountId === t.toAccountId) continue;
        if (t.toAccountId === account.id) delta = t.amount;
        else if (t.accountId === account.id) delta = -t.amount;
        else continue;
      } else if (t.accountId === account.id) {
        delta = t.type === 'EXPENSE' ? -t.amount : t.amount;
      } else continue;
      balance += delta;
      out.push({ t, delta, balance });
    }
    return out;
  }, [derived.allTxns, account]);

  const otherName = (l: Line) => {
    if (l.t.type !== 'TRANSFER') return null;
    const id = l.t.accountId === account.id ? l.t.toAccountId : l.t.accountId;
    return id != null ? derived.accountMap.get(id)?.name ?? null : null;
  };

  const describe = (l: Line) => {
    if (l.t.note.trim()) return l.t.note;
    const other = otherName(l);
    if (!other) return l.t.category;
    return l.delta < 0 ? `To ${other}` : `From ${other}`;
  };

  const periodLines = useMemo(
    () =>
      lines.filter((l) => {
        if (from != null && l.t.timestamp < from) return false;
        if (to != null && l.t.timestamp >= to) return false;
        return true;
      }),
    [lines, from, to],
  );

  const opening = useMemo(() => {
    if (from == null) return account.openingBalance || 0;
    let o = account.openingBalance || 0;
    for (const l of lines) {
      if (l.t.timestamp >= from) break;
      o = l.balance;
    }
    return o;
  }, [lines, from, account.openingBalance]);

  const shown = useMemo(() => {
    const q = search.trim().toLowerCase();
    return periodLines.filter((l) => {
      if (flowFilter === 'credit' && l.delta < 0) return false;
      if (flowFilter === 'debit' && l.delta >= 0) return false;
      if (!q) return true;
      const text = [
        describe(l),
        l.t.category,
        l.t.refNo || '',
        l.t.tags || '',
        l.t.rawText || '',
        String(l.t.amount),
      ]
        .join(' ')
        .toLowerCase();
      return text.includes(q);
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [periodLines, flowFilter, search]);

  const totalCredits = periodLines.reduce((s, l) => s + Math.max(0, l.delta), 0);
  const totalDebits = periodLines.reduce((s, l) => s + Math.max(0, -l.delta), 0);
  const closing = opening + totalCredits - totalDebits;
  const current = derived.balances.get(account.id) ?? account.openingBalance ?? 0;
  const money = (v: number) => formatMoney(v, cur, hidden);

  const isFiltered = flowFilter !== 'all' || search.trim().length > 0;
  const ordered = newestFirst ? [...shown].reverse() : shown;

  const periodLabel = useMemo(() => {
    if (period === 'all') return 'All time';
    if (period === '30d') return 'Last 30 days';
    if (period === '90d') return 'Last 90 days';
    if (period === 'custom') {
      const loIso = customFrom && customTo && customFrom > customTo ? customTo : customFrom;
      const hiIso = customFrom && customTo && customFrom > customTo ? customFrom : customTo;
      return `${loIso} to ${hiIso}`;
    }
    if (from == null || to == null) return '';
    return cycleDay != null
      ? `${fmt(from, { day: 'numeric', month: 'short' })} – ${fmt(to - 1, { day: 'numeric', month: 'short', year: 'numeric' })}`
      : new Date(from).toLocaleDateString('en-US', { month: 'short', year: 'numeric' });
  }, [period, from, to, cycleDay, customFrom, customTo]);

  const exportCsv = () => {
    const q = (s: string) => {
      const safe = /^[=+\-@\t\r]/.test(s) ? `'${s}` : s;
      return `"${safe.replace(/"/g, '""')}"`;
    };
    const n = (v: number) => v.toFixed(2);
    const d = (ts: number) => fmt(ts, { day: '2-digit', month: 'short', year: 'numeric' });
    const rows = [
      'Date,Description,Category,Reference,Debit (Dr),Credit (Cr),Balance',
      ...(!isFiltered ? [`,${q('Opening balance')},,,,,${n(opening)}`] : []),
      ...shown.map((l) =>
        [
          d(l.t.timestamp),
          q(describe(l)),
          q(l.t.category),
          q(l.t.refNo || ''),
          l.delta < 0 ? n(-l.delta) : '',
          l.delta >= 0 ? n(l.delta) : '',
          n(l.balance),
        ].join(','),
      ),
      ...(!isFiltered ? [`,${q('Closing balance')},,,,,${n(closing)}`] : []),
    ];
    const safePeriod = periodLabel.replace(/[^A-Za-z0-9 _-]/g, '').trim().replace(/ +/g, '-');
    const name = `${account.name}-${safePeriod || 'statement'}`.replace(/[^A-Za-z0-9_-]/g, '');
    const blob = new Blob(['\uFEFF' + rows.join('\r\n')], { type: 'text/csv;charset=utf-8;' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = `${name}.csv`;
    a.click();
    URL.revokeObjectURL(a.href);
  };

  const typeLabel = card ? 'Credit Card' : account.type === 'CASH' ? 'Cash' : account.type === 'WALLET' ? 'Wallet' : 'Bank Account';
  const limit = card && account.creditLimit != null && account.creditLimit > 0 ? account.creditLimit : null;
  const owed = Math.max(0, -current);
  const used = limit ? owed / limit : 0;

  const edgeRow = (label: string, value: number) => (
    <tr style={{ background: 'var(--surface-hi)' }}>
      <td className="dim" style={{ whiteSpace: 'nowrap', fontSize: 12 }}>
        {label === 'Opening balance'
          ? from != null
            ? fmt(from, { day: '2-digit', month: 'short', year: '2-digit' })
            : '—'
          : to != null
          ? fmt(to - 1, { day: '2-digit', month: 'short', year: '2-digit' })
          : fmt(Date.now(), { day: '2-digit', month: 'short', year: '2-digit' })}
      </td>
      <td colSpan={2} style={{ fontWeight: 600 }}>
        {label}
      </td>
      <td />
      <td />
      <td className="tnum" style={{ textAlign: 'right', fontWeight: 700, whiteSpace: 'nowrap' }}>
        {money(value)}
      </td>
    </tr>
  );

  return (
    <div className="statement-root" style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      {/* Top Bar */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
        <button className="btn btn-ghost no-print" style={{ padding: '7px 11px' }} onClick={onBack} title="Back">
          <ArrowLeft size={16} />
        </button>
        <div style={{ flex: 1, minWidth: 0 }}>
          <h1 style={{ margin: 0, fontSize: 26, fontWeight: 700 }}>{account.name}</h1>
          <div className="dim" style={{ fontSize: 13, marginTop: 2 }}>
            {[typeLabel, account.bank, account.last4 ? `A/c •••• ${account.last4}` : null, `Statement: ${periodLabel}`]
              .filter(Boolean)
              .join(' · ')}
          </div>
        </div>
        <button className="btn btn-ghost no-print" onClick={() => window.print()} title="Print or Save as PDF">
          <Printer size={15} /> Print / PDF
        </button>
        <button className="btn btn-ghost no-print" onClick={exportCsv}>
          <Download size={15} /> CSV
        </button>
        <button className="btn btn-primary no-print" onClick={() => onEditAccount(account)}>
          <Pencil size={14} /> Adjust / Edit
        </button>
      </div>

      {/* Bank Statement Summary Strip */}
      <div className="hero-panel" style={{ padding: '22px 26px' }}>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(170px, 1fr))', gap: 18, alignItems: 'end' }}>
          <div>
            <div className="label">{!card ? 'Current balance' : current < -0.004 ? 'Current outstanding' : 'Credit balance'}</div>
            <div className={`tnum ${card && current < -0.004 ? 'neg' : ''}`} style={{ fontSize: 30, fontWeight: 700, marginTop: 4 }}>
              {money(card ? Math.abs(current) : current)}
            </div>
          </div>
          <div>
            <div className="label">Opening balance</div>
            <div className="tnum" style={{ fontSize: 19, fontWeight: 600, marginTop: 4 }}>
              {money(opening)}
            </div>
          </div>
          <div>
            <div className="label">Total Credits (Cr)</div>
            <div className="tnum pos" style={{ fontSize: 19, fontWeight: 600, marginTop: 4 }}>
              +{money(totalCredits)}
            </div>
          </div>
          <div>
            <div className="label">Total Debits (Dr)</div>
            <div className="tnum neg" style={{ fontSize: 19, fontWeight: 600, marginTop: 4 }}>
              −{money(totalDebits)}
            </div>
          </div>
        </div>

        {limit != null && (
          <div style={{ marginTop: 18, paddingTop: 14, borderTop: '1px solid var(--line)' }}>
            <div className="meter-track" style={{ height: 7 }}>
              <div
                className="meter-fill"
                style={{ width: `${Math.min(100, used * 100)}%`, background: used >= 0.8 ? 'var(--neg)' : 'var(--accent)' }}
              />
            </div>
            <div style={{ display: 'flex', justifyContent: 'space-between', marginTop: 8, fontSize: 13 }}>
              <span style={{ color: used >= 0.8 ? 'var(--neg)' : 'var(--accent)', fontWeight: 600 }}>
                {Math.round(used * 100)}% of {money(limit)} credit limit used
              </span>
              <span className={owed <= limit ? 'dim' : 'neg'}>
                {owed <= limit ? `${money(limit - owed)} available` : `${money(owed - limit)} over limit`}
              </span>
            </div>
          </div>
        )}
      </div>

      {/* Period & Search Controls */}
      <div className="panel no-print" style={{ padding: '14px 18px', display: 'flex', flexDirection: 'column', gap: 12 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
          {(
            [
              ['monthly', cycleDay != null ? 'Billing cycle' : 'Monthly'],
              ['30d', 'Last 30 days'],
              ['90d', 'Last 90 days'],
              ['all', 'All time'],
              ['custom', 'Custom range'],
            ] as const
          ).map(([id, label]) => (
            <button
              key={id}
              type="button"
              className={`chip ${period === id ? 'active' : ''}`}
              onClick={() => setPeriod(id)}
            >
              {label}
            </button>
          ))}
          <div style={{ flex: 1 }} />
          {period === 'monthly' && (
            <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
              <button className="btn btn-ghost" style={{ padding: '6px 10px' }} onClick={() => setMonthIdx((m) => m - 1)}>
                <ChevronLeft size={16} />
              </button>
              <span style={{ minWidth: 96, textAlign: 'center', fontWeight: 600, fontSize: 13.5 }}>{periodLabel}</span>
              <button
                className="btn btn-ghost"
                style={{ padding: '6px 10px', opacity: monthIdx >= latest ? 0.35 : 1 }}
                disabled={monthIdx >= latest}
                onClick={() => setMonthIdx((m) => m + 1)}
              >
                <ChevronRight size={16} />
              </button>
            </div>
          )}
        </div>

        {period === 'custom' && (
          <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
              <span className="dim" style={{ fontSize: 12 }}>From</span>
              <input
                type="date"
                className="input"
                style={{ width: 'auto', padding: '7px 10px', fontSize: 13 }}
                value={customFrom}
                onChange={(e) => setCustomFrom(e.target.value)}
              />
            </div>
            <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
              <span className="dim" style={{ fontSize: 12 }}>To</span>
              <input
                type="date"
                className="input"
                style={{ width: 'auto', padding: '7px 10px', fontSize: 13 }}
                value={customTo}
                onChange={(e) => setCustomTo(e.target.value)}
              />
            </div>
          </div>
        )}

        <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
          <div style={{ position: 'relative', flex: '1 1 240px', minWidth: 200 }}>
            <Search size={15} style={{ position: 'absolute', left: 12, top: 12, color: 'var(--dim)' }} />
            <input
              className="input"
              style={{ paddingLeft: 36, paddingRight: search ? 32 : 14, paddingTop: 9, paddingBottom: 9, fontSize: 13.5 }}
              placeholder="Search description, category, ref / UTR, or SMS…"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
            {search && (
              <button
                type="button"
                onClick={() => setSearch('')}
                style={{
                  position: 'absolute',
                  right: 8,
                  top: 8,
                  border: 'none',
                  background: 'transparent',
                  color: 'var(--dim)',
                  cursor: 'pointer',
                  padding: 4,
                }}
              >
                <X size={14} />
              </button>
            )}
          </div>
          <div style={{ display: 'flex', gap: 6 }}>
            {(
              [
                ['all', `All (${periodLines.length})`],
                ['credit', 'Credits (Cr)'],
                ['debit', 'Debits (Dr)'],
              ] as const
            ).map(([id, label]) => (
              <button
                key={id}
                type="button"
                className={`chip ${flowFilter === id ? 'active' : ''}`}
                onClick={() => setFlowFilter(id)}
              >
                {label}
              </button>
            ))}
          </div>
        </div>
      </div>

      {/* Online Banking Ledger Table */}
      <div className="panel" style={{ padding: 0, overflowX: 'auto' }}>
        <table className="table">
          <thead>
            <tr>
              <th style={{ width: 104, whiteSpace: 'nowrap' }}>Date</th>
              <th>Description / Particulars</th>
              <th style={{ whiteSpace: 'nowrap' }}>Ref / Source</th>
              <th style={{ textAlign: 'right', whiteSpace: 'nowrap' }}>Debit (Dr)</th>
              <th style={{ textAlign: 'right', whiteSpace: 'nowrap' }}>Credit (Cr)</th>
              <th
                className="sortable sorted"
                style={{ textAlign: 'right', whiteSpace: 'nowrap' }}
                onClick={() => setNewestFirst((v) => !v)}
                title={newestFirst ? 'Newest first. Click for oldest first' : 'Oldest first. Click for newest first'}
              >
                Balance {newestFirst ? '↑' : '↓'}
              </th>
            </tr>
          </thead>
          <tbody>
            {!isFiltered && (newestFirst ? edgeRow('Closing balance', closing) : edgeRow('Opening balance', opening))}

            {ordered.length === 0 && (
              <tr>
                <td colSpan={6} className="dim" style={{ textAlign: 'center', padding: 32 }}>
                  {isFiltered
                    ? 'No transactions match your search or filter.'
                    : period === 'all'
                    ? 'No transactions in this account yet.'
                    : 'No transactions in this period.'}
                </td>
              </tr>
            )}

            {ordered.map((l) => {
              const other = otherName(l);
              const sub = [
                l.t.category,
                other ? (l.delta < 0 ? `to ${other}` : `from ${other}`) : null,
              ]
                .filter(Boolean)
                .join(' · ');
              const sourceLabel =
                l.t.source === 'SMS'
                  ? 'SMS'
                  : l.t.source === 'NOTIFICATION'
                  ? 'Alert'
                  : 'Manual';
              return (
                <tr key={`${l.t.id}-${l.t.timestamp}`} className="clickable" onClick={() => onEditTxn(l.t)}>
                  <td className="dim tnum" style={{ whiteSpace: 'nowrap', fontSize: 13 }}>
                    {fmt(l.t.timestamp, { day: '2-digit', month: 'short', year: '2-digit' })}
                  </td>
                  <td>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                      <span style={{ fontSize: 17 }}>{derived.emojiOf(l.t.category)}</span>
                      <div style={{ minWidth: 0 }}>
                        <div style={{ fontWeight: 600 }}>{describe(l)}</div>
                        <div className="dim" style={{ fontSize: 12 }}>
                          {sub}
                        </div>
                      </div>
                    </div>
                  </td>
                  <td style={{ whiteSpace: 'nowrap' }}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                      <span className="cat-builtin-pill">{sourceLabel}</span>
                      {l.t.refNo && (
                        <span className="dim vault-mono" style={{ fontSize: 11.5 }}>
                          {l.t.refNo}
                        </span>
                      )}
                    </div>
                  </td>
                  <td className="tnum" style={{ textAlign: 'right', whiteSpace: 'nowrap', fontWeight: l.delta < 0 ? 600 : 400 }}>
                    {l.delta < 0 ? money(-l.delta) : ''}
                  </td>
                  <td className="tnum pos" style={{ textAlign: 'right', whiteSpace: 'nowrap', fontWeight: l.delta >= 0 ? 600 : 400 }}>
                    {l.delta >= 0 ? money(l.delta) : ''}
                  </td>
                  <td
                    className={`tnum ${l.balance < -0.004 ? 'neg' : ''}`}
                    style={{ textAlign: 'right', whiteSpace: 'nowrap', fontWeight: 600 }}
                  >
                    {money(l.balance)}
                  </td>
                </tr>
              );
            })}

            {!isFiltered && (newestFirst ? edgeRow('Opening balance', opening) : edgeRow('Closing balance', closing))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
