import React, { useMemo, useState } from 'react';
import { ArrowLeft, ChevronLeft, ChevronRight, Download, Pencil } from 'lucide-react';
import { Account, deriveWorkspace, formatMoney, Txn, WorkspaceState } from './types';

/** One statement line: the transaction, what it did to this account, and the balance after it. */
interface Line {
  t: Txn;
  delta: number;
  balance: number;
}

const DAY = 86_400_000;
const startOfDay = (y: number, m: number, d: number) => new Date(y, m, d).getTime();
const daysIn = (y: number, m: number) => new Date(y, m + 1, 0).getDate();
// en-GB writes September as "Sept"; the phone app (and most bank statements) use "Sep".
const fmt = (ts: number, opts: Intl.DateTimeFormatOptions) => new Date(ts).toLocaleDateString('en-GB', opts).replace('Sept', 'Sep');

/**
 * Everything that happened in one account, laid out like a bank statement: oldest first, money in
 * and out, and the running balance after every line. One month (or card billing cycle) at a time,
 * or the whole history. Mirrors the phone app's statement screen.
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
  const [allTime, setAllTime] = useState(false);
  const [newestFirst, setNewestFirst] = useState(false);

  // A month is held as (year, monthIndex). A card with a statement date is shown one billing cycle
  // at a time (the cycle that ends in that month); everything else one calendar month at a time.
  const range = (y: number, m: number): [number, number] => {
    if (cycleDay == null) return [startOfDay(y, m, 1), startOfDay(y, m, daysIn(y, m)) + DAY];
    const py = m === 0 ? y - 1 : y;
    const pm = m === 0 ? 11 : m - 1;
    return [startOfDay(py, pm, Math.min(cycleDay, daysIn(py, pm))) + DAY, startOfDay(y, m, Math.min(cycleDay, daysIn(y, m))) + DAY];
  };
  const latest = useMemo(() => {
    const now = new Date();
    let y = now.getFullYear();
    let m = now.getMonth();
    if (now.getTime() >= range(y, m)[1]) {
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
  const [from, to] = range(Math.floor(monthIdx / 12), monthIdx % 12);

  const lines = useMemo<Line[]>(() => {
    let balance = account.openingBalance || 0;
    const out: Line[] = [];
    // allTxns is newest first; a statement is built from the oldest transaction forward.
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

  const shown = useMemo(
    () => (allTime ? lines : lines.filter((l) => l.t.timestamp >= from && l.t.timestamp < to)),
    [lines, allTime, from, to],
  );
  const opening = useMemo(() => {
    if (allTime) return account.openingBalance || 0;
    let o = account.openingBalance || 0;
    for (const l of lines) {
      if (l.t.timestamp >= from) break;
      o = l.balance;
    }
    return o;
  }, [lines, allTime, from, account.openingBalance]);
  const moneyIn = shown.reduce((s, l) => s + Math.max(0, l.delta), 0);
  const moneyOut = shown.reduce((s, l) => s + Math.max(0, -l.delta), 0);
  const closing = opening + moneyIn - moneyOut;
  const current = derived.balances.get(account.id) ?? account.openingBalance ?? 0;
  const money = (v: number) => formatMoney(v, cur, hidden);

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

  const exportCsv = () => {
    const q = (s: string) => `"${s.replace(/"/g, '""')}"`;
    const n = (v: number) => v.toFixed(2);
    const d = (ts: number) => fmt(ts, { day: '2-digit', month: 'short', year: 'numeric' });
    const rows = [
      'Date,Details,Category,Money in,Money out,Balance',
      `,${q('Opening balance')},,,,${n(opening)}`,
      ...shown.map((l) =>
        [d(l.t.timestamp), q(describe(l)), q(l.t.category), l.delta >= 0 ? n(l.delta) : '', l.delta < 0 ? n(-l.delta) : '', n(l.balance)].join(','),
      ),
      `,${q('Closing balance')},,,,${n(closing)}`,
    ];
    const period = allTime ? 'all' : `${new Date(from).toISOString().slice(0, 10)} to ${new Date(to - DAY).toISOString().slice(0, 10)}`;
    const name = `${account.name} ${period}`.replace(/[^A-Za-z0-9 _-]/g, '').trim().replace(/ +/g, '-');
    const blob = new Blob(['﻿' + rows.join('\r\n')], { type: 'text/csv;charset=utf-8;' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = `${name}.csv`;
    a.click();
    URL.revokeObjectURL(a.href);
  };

  const typeLabel = card ? 'Credit card' : account.type === 'CASH' ? 'Cash' : account.type === 'WALLET' ? 'Wallet' : 'Bank';
  const limit = card && account.creditLimit ? account.creditLimit : null;
  const owed = Math.max(0, -current);
  const used = limit ? owed / limit : 0;
  const ordered = newestFirst ? [...shown].reverse() : shown;
  const periodLabel =
    cycleDay != null
      ? `${fmt(from, { day: 'numeric', month: 'short' })} – ${fmt(to - DAY, { day: 'numeric', month: 'short', year: 'numeric' })}`
      : new Date(from).toLocaleDateString('en-US', { month: 'short', year: 'numeric' });

  const edge = (label: string, value: number) => (
    <tr style={{ background: 'var(--surface-hi)' }}>
      <td />
      <td style={{ fontWeight: 600 }}>{label}</td>
      <td />
      <td />
      <td className="tnum" style={{ textAlign: 'right', fontWeight: 600 }}>
        {money(value)}
      </td>
    </tr>
  );

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
        <button className="btn btn-ghost" style={{ padding: '7px 10px' }} onClick={onBack} title="Back">
          <ArrowLeft size={16} />
        </button>
        <h1 style={{ margin: 0, fontSize: 26, fontWeight: 700, flex: 1, minWidth: 0 }}>{account.name}</h1>
        <button className="btn btn-ghost" onClick={exportCsv}>
          <Download size={15} /> Export CSV
        </button>
        <button className="btn btn-ghost" onClick={() => onEditAccount(account)}>
          <Pencil size={14} /> Edit
        </button>
      </div>

      <div className="panel">
        <div className="label">
          {[typeLabel, account.bank, account.last4 ? `••${account.last4}` : null, cycleDay ? `Statement on day ${cycleDay}` : null]
            .filter(Boolean)
            .join(' · ')}
        </div>
        <div className={`tnum ${card && current < -0.004 ? 'neg' : ''}`} style={{ fontSize: 32, fontWeight: 700, marginTop: 6 }}>
          {money(card ? Math.abs(current) : current)}
        </div>
        <div className="dim" style={{ fontSize: 13 }}>
          {!card ? 'Balance today' : current < -0.004 ? 'You owe this today' : current > 0.004 ? 'In credit today' : 'Nothing due'}
        </div>
        {limit != null && (
          <div style={{ marginTop: 16 }}>
            <div className="meter-track" style={{ height: 8 }}>
              <div
                className="meter-fill"
                style={{ width: `${Math.min(100, used * 100)}%`, background: used >= 0.8 ? 'var(--neg)' : 'var(--accent)' }}
              />
            </div>
            <div style={{ display: 'flex', justifyContent: 'space-between', marginTop: 8, fontSize: 14 }}>
              <span style={{ color: used >= 0.8 ? 'var(--neg)' : 'var(--accent)', fontWeight: 600 }}>
                {Math.round(used * 100)}% of {money(limit)} limit used
              </span>
              <span className={owed <= limit ? 'dim' : 'neg'}>
                {owed <= limit ? `${money(limit - owed)} left` : `${money(owed - limit)} over`}
              </span>
            </div>
          </div>
        )}
      </div>

      <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
        <button className={`chip ${!allTime ? 'active' : ''}`} onClick={() => setAllTime(false)}>
          {cycleDay != null ? 'Cycle' : 'Monthly'}
        </button>
        <button className={`chip ${allTime ? 'active' : ''}`} onClick={() => setAllTime(true)}>
          All time
        </button>
        <div style={{ flex: 1 }} />
        {!allTime && (
          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <button className="btn btn-ghost" style={{ padding: '7px 10px' }} onClick={() => setMonthIdx((m) => m - 1)}>
              <ChevronLeft size={16} />
            </button>
            <span style={{ minWidth: 92, textAlign: 'center', fontWeight: 600 }}>{periodLabel}</span>
            <button
              className="btn btn-ghost"
              style={{ padding: '7px 10px', opacity: monthIdx >= latest ? 0.35 : 1 }}
              disabled={monthIdx >= latest}
              onClick={() => setMonthIdx((m) => m + 1)}
            >
              <ChevronRight size={16} />
            </button>
          </div>
        )}
      </div>

      <div className="grid-3">
        <div className="panel">
          <div className="label">Money in</div>
          <div className="tnum pos" style={{ fontSize: 20, fontWeight: 700, marginTop: 4 }}>+{money(moneyIn)}</div>
        </div>
        <div className="panel">
          <div className="label">Money out</div>
          <div className="tnum" style={{ fontSize: 20, fontWeight: 700, marginTop: 4 }}>−{money(moneyOut)}</div>
        </div>
        <div className="panel">
          <div className="label">Transactions</div>
          <div className="tnum" style={{ fontSize: 20, fontWeight: 700, marginTop: 4 }}>{shown.length}</div>
        </div>
      </div>

      <div className="panel" style={{ padding: 0, overflowX: 'auto' }}>
        <table className="table">
          <thead>
            <tr>
              <th style={{ width: 72 }}>Date</th>
              <th>Details</th>
              <th style={{ textAlign: 'right' }}>Money in</th>
              <th style={{ textAlign: 'right' }}>Money out</th>
              <th
                className="sortable sorted"
                style={{ textAlign: 'right' }}
                onClick={() => setNewestFirst((v) => !v)}
                title={newestFirst ? 'Newest first. Click for oldest first' : 'Oldest first. Click for newest first'}
              >
                Balance {newestFirst ? '↑' : '↓'}
              </th>
            </tr>
          </thead>
          <tbody>
            {newestFirst ? edge('Closing balance', closing) : edge('Opening balance', opening)}
            {ordered.length === 0 && (
              <tr>
                <td colSpan={5} className="dim" style={{ textAlign: 'center', padding: 28 }}>
                  {allTime
                    ? 'No transactions in this account yet.'
                    : cycleDay != null
                    ? 'No transactions in this billing cycle.'
                    : 'No transactions in this month.'}
                </td>
              </tr>
            )}
            {ordered.map((l) => {
              const title = describe(l);
              const other = otherName(l);
              const sub = [
                l.t.category !== title ? l.t.category : null,
                other && l.t.note.trim() ? (l.delta < 0 ? `to ${other}` : `from ${other}`) : null,
              ]
                .filter(Boolean)
                .join(' · ');
              return (
                <tr key={l.t.syncId || l.t.id} className="clickable" onClick={() => onEditTxn(l.t)}>
                  <td style={{ whiteSpace: 'nowrap' }}>
                    {fmt(l.t.timestamp, allTime ? { day: 'numeric', month: 'short', year: '2-digit' } : { day: 'numeric', month: 'short' })}
                  </td>
                  <td style={{ width: '100%', maxWidth: 0 }}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                      <span style={{ flexShrink: 0 }}>{derived.emojiOf(l.t.category)}</span>
                      <div style={{ minWidth: 0 }}>
                        <div style={{ fontWeight: 500, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>{title}</div>
                        {sub && (
                          <div className="dim" style={{ fontSize: 12, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                            {sub}
                          </div>
                        )}
                      </div>
                    </div>
                  </td>
                  <td className="tnum pos" style={{ textAlign: 'right', whiteSpace: 'nowrap' }}>
                    {l.delta >= 0 ? money(l.delta) : ''}
                  </td>
                  <td className="tnum" style={{ textAlign: 'right', whiteSpace: 'nowrap' }}>
                    {l.delta < 0 ? money(-l.delta) : ''}
                  </td>
                  <td className="tnum dim" style={{ textAlign: 'right', whiteSpace: 'nowrap' }}>
                    {money(l.balance)}
                  </td>
                </tr>
              );
            })}
            {newestFirst ? edge('Opening balance', opening) : edge('Closing balance', closing)}
          </tbody>
        </table>
      </div>
    </div>
  );
}
