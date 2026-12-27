import React, { useEffect, useMemo, useState } from 'react';
import {
  CHART_COLORS,
  deriveWorkspace,
  formatMoney,
  formatMonthLabel,
  formatShort,
  monthKeyOf,
  shiftMonth,
  Txn,
  WorkspaceState,
} from './types';

export function InsightsPage({
  ws,
  derived,
  month,
  hidden,
  header,
  onEditTxn,
}: {
  ws: WorkspaceState;
  derived: ReturnType<typeof deriveWorkspace>;
  month: string;
  hidden: boolean;
  header: React.ReactNode;
  onEditTxn: (t: Txn) => void;
}) {
  const cur = ws.currency;
  const currentMonthKey = monthKeyOf(Date.now());
  const isCurrentMonth = month === currentMonthKey;
  const [pickedSlice, setPickedSlice] = useState<number>(-1);
  const [pickedDay, setPickedDay] = useState<number>(-1);

  useEffect(() => {
    setPickedSlice(-1);
    setPickedDay(-1);
  }, [month, ws.currency.code]);

  const monthTxns = ws.txnsByMonth[month] || [];
  const prevMonthKey = shiftMonth(month, -1);
  const prevMonthTxns = ws.txnsByMonth[prevMonthKey] || [];

  const [yr, mo] = month.split('-').map(Number);
  const daysInMonth = new Date(yr, mo, 0).getDate();
  const todayDay = new Date().getDate();
  const elapsedDays = isCurrentMonth ? Math.max(1, todayDay) : daysInMonth;

  const spent = useMemo(() => monthTxns.filter((t) => t.type === 'EXPENSE').reduce((s, t) => s + t.amount, 0), [monthTxns]);
  const earned = useMemo(() => monthTxns.filter((t) => t.type === 'INCOME').reduce((s, t) => s + t.amount, 0), [monthTxns]);
  const saved = earned - spent;
  const savingsRate = earned > 0 ? (saved / earned) * 100 : null;
  const dailyAvg = spent / elapsedDays;
  const projected = isCurrentMonth ? dailyAvg * daysInMonth : spent;

  // Same-day comparison against previous month
  const prevSameDaySpent = useMemo(() => {
    return prevMonthTxns
      .filter((t) => {
        if (t.type !== 'EXPENSE') return false;
        if (!isCurrentMonth) return true;
        return new Date(t.timestamp).getDate() <= todayDay;
      })
      .reduce((s, t) => s + t.amount, 0);
  }, [prevMonthTxns, isCurrentMonth, todayDay]);

  const byCategory = useMemo(() => {
    const map = new Map<string, number>();
    for (const t of monthTxns) {
      if (t.type === 'EXPENSE') map.set(t.category, (map.get(t.category) || 0) + t.amount);
    }
    return [...map.entries()].sort((a, b) => b[1] - a[1]);
  }, [monthTxns]);

  const budgetMap = useMemo(() => {
    const m = new Map<string, number>();
    for (const c of ws.meta.categories) {
      if (c.budget && c.budget > 0) m.set(c.name, c.budget);
    }
    return m;
  }, [ws.meta.categories]);

  // Daily spending array
  const dailySpend = useMemo(() => {
    const arr = new Array<number>(daysInMonth).fill(0);
    for (const t of monthTxns) {
      if (t.type !== 'EXPENSE') continue;
      const d = new Date(t.timestamp).getDate();
      if (d >= 1 && d <= daysInMonth) arr[d - 1] += t.amount;
    }
    return arr;
  }, [monthTxns, daysInMonth]);

  const maxDaily = Math.max(1, ...dailySpend);
  const peakDayIdx = dailySpend.reduce((best, v, i) => (v > dailySpend[best] ? i : best), 0);

  // Month-over-month category deltas
  const catDeltas = useMemo(() => {
    const prevMap = new Map<string, number>();
    for (const t of prevMonthTxns) {
      if (t.type !== 'EXPENSE') continue;
      if (isCurrentMonth && new Date(t.timestamp).getDate() > todayDay) continue;
      prevMap.set(t.category, (prevMap.get(t.category) || 0) + t.amount);
    }
    const curMap = new Map(byCategory);
    const allCats = new Set([...curMap.keys(), ...prevMap.keys()]);
    return [...allCats]
      .map((cat) => {
        const nowV = curMap.get(cat) || 0;
        const prevV = prevMap.get(cat) || 0;
        return { cat, nowV, prevV, delta: nowV - prevV };
      })
      .filter((x) => Math.abs(x.delta) >= 1)
      .sort((a, b) => Math.abs(b.delta) - Math.abs(a.delta))
      .slice(0, 6);
  }, [byCategory, prevMonthTxns, isCurrentMonth, todayDay]);

  // Top merchants this month
  const topMerchants = useMemo(() => {
    const map = new Map<string, { total: number; count: number; cat: string }>();
    for (const t of monthTxns) {
      if (t.type !== 'EXPENSE') continue;
      const key = (t.note || t.category).trim();
      const prev = map.get(key) || { total: 0, count: 0, cat: t.category };
      map.set(key, { total: prev.total + t.amount, count: prev.count + 1, cat: t.category });
    }
    return [...map.entries()]
      .map(([name, info]) => ({ name, ...info }))
      .sort((a, b) => b.total - a.total)
      .slice(0, 6);
  }, [monthTxns]);

  // Spending by account / card
  const byAccount = useMemo(() => {
    const map = new Map<string, { name: string; emoji: string; total: number; count: number }>();
    for (const t of monthTxns) {
      if (t.type !== 'EXPENSE') continue;
      const acc = t.accountId != null ? derived.accountMap.get(t.accountId) : null;
      const key = acc ? String(acc.id) : 'none';
      const emoji = !acc ? '❔' : acc.type === 'CREDIT_CARD' ? '💳' : acc.type === 'CASH' ? '💵' : '🏦';
      const prev = map.get(key) || { name: acc?.name || 'No account', emoji, total: 0, count: 0 };
      map.set(key, { ...prev, total: prev.total + t.amount, count: prev.count + 1 });
    }
    return [...map.values()].sort((a, b) => b.total - a.total);
  }, [monthTxns, derived.accountMap]);

  // Last 6 months series anchored to the selected month
  const months6 = Array.from({ length: 6 }, (_, i) => shiftMonth(month, i - 5));
  const series6 = months6.map((mk) => {
    const l = ws.txnsByMonth[mk] || [];
    return {
      mk,
      inVal: l.filter((t) => t.type === 'INCOME').reduce((s, t) => s + t.amount, 0),
      outVal: l.filter((t) => t.type === 'EXPENSE').reduce((s, t) => s + t.amount, 0),
    };
  });
  const max6 = Math.max(1, ...series6.flatMap((x) => [x.inVal, x.outVal]));

  const activeSlice = pickedSlice >= 0 && pickedSlice < byCategory.length ? byCategory[pickedSlice] : null;
  const activeSliceTxns = useMemo(() => {
    if (!activeSlice) return [];
    const catName = activeSlice[0];
    return monthTxns
      .filter((t) => t.type === 'EXPENSE' && t.category === catName)
      .sort((a, b) => b.timestamp - a.timestamp || b.id - a.id);
  }, [activeSlice, monthTxns]);
  const monthShort = formatMonthLabel(month).split(' ')[0];
  const paceDelta = spent - prevSameDaySpent;
  const pacePct = prevSameDaySpent > 0 ? Math.round((paceDelta / prevSameDaySpent) * 100) : null;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      {header}

      {/* Top 4 KPI Cards */}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(210px, 1fr))', gap: 14 }}>
        <div className="panel" style={{ padding: 18 }}>
          <div className="label">Spent · {formatMonthLabel(month)}</div>
          <div className="tnum" style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
            {formatMoney(spent, cur, hidden)}
          </div>
          <div className={paceDelta <= 0 ? 'pos' : 'neg'} style={{ fontSize: 12, marginTop: 4 }}>
            {prevSameDaySpent > 0
              ? `${paceDelta <= 0 ? '▼' : '▲'} ${formatShort(Math.abs(paceDelta), cur, hidden)} (${pacePct != null && pacePct > 0 ? '+' : ''}${pacePct}%) vs ${isCurrentMonth ? `day ${todayDay} ` : ''}${formatMonthLabel(prevMonthKey).split(' ')[0]}`
              : 'No spend recorded last month'}
          </div>
        </div>

        <div className="panel" style={{ padding: 18 }}>
          <div className="label">Savings rate</div>
          <div className={`tnum ${saved >= 0 ? 'pos' : 'neg'}`} style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
            {savingsRate != null ? `${savingsRate >= 0 ? '' : '−'}${Math.abs(savingsRate).toFixed(1)}%` : '—'}
          </div>
          <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
            {earned > 0
              ? `${formatMoney(Math.abs(saved), cur, hidden)} ${saved >= 0 ? 'saved' : 'over income'}`
              : 'No income recorded yet'}
          </div>
        </div>

        <div className="panel" style={{ padding: 18 }}>
          <div className="label">Daily average</div>
          <div className="tnum" style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
            {formatMoney(dailyAvg, cur, hidden)}
            <span className="dim" style={{ fontSize: 13, fontWeight: 500 }}>
              {' '}
              / day
            </span>
          </div>
          <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
            {dailySpend[peakDayIdx] > 0
              ? `Peak: ${peakDayIdx + 1} ${monthShort} · ${formatShort(dailySpend[peakDayIdx], cur, hidden)}`
              : 'No spending days yet'}
          </div>
        </div>

        <div className="panel" style={{ padding: 18 }}>
          <div className="label">{isCurrentMonth ? 'Month-end pace' : 'Total income'}</div>
          <div className={`tnum ${isCurrentMonth ? '' : 'pos'}`} style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
            {formatMoney(isCurrentMonth ? projected : earned, cur, hidden)}
          </div>
          <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
            {isCurrentMonth
              ? `At current pace across ${daysInMonth} days`
              : `${monthTxns.filter((t) => t.type === 'EXPENSE').length} expense transactions`}
          </div>
        </div>
      </div>

      {/* Main Row: Interactive Donut + 6-Month Income vs Spending */}
      <div className="grid-2 insights-main-row">
        <div className="panel insights-breakdown-panel">
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexShrink: 0 }}>
            <div className="label">Spending breakdown · {formatMonthLabel(month)}</div>
            {activeSlice && (
              <button className="chip" style={{ padding: '4px 10px', fontSize: 11 }} onClick={() => setPickedSlice(-1)}>
                Clear selection
              </button>
            )}
          </div>

          <div
            className="breakdown-top"
            style={{
              flex: activeSlice ? '0 0 auto' : '1 1 auto',
              minHeight: 0,
            }}
          >
            <InteractiveDonut
              values={byCategory.map((c) => c[1])}
              selected={pickedSlice}
              onSelect={(i) => setPickedSlice((curIdx) => (curIdx === i ? -1 : i))}
              centerTop={activeSlice ? `${derived.emojiOf(activeSlice[0])} ${activeSlice[0]}` : 'SPENT'}
              centerMain={formatMoney(activeSlice ? activeSlice[1] : spent, cur, hidden)}
              centerSub={
                activeSlice && spent > 0
                  ? `${Math.round((activeSlice[1] / spent) * 100)}% of spend`
                  : earned > 0
                  ? `${formatShort(Math.abs(saved), cur, hidden)} ${saved >= 0 ? 'saved' : 'over'}`
                  : undefined
              }
            />

            <div
              className="breakdown-cat-list thin-scroll"
              style={{ maxHeight: activeSlice ? 196 : '100%' }}
            >
              {byCategory.length === 0 ? (
                <div className="dim">No spending recorded for {formatMonthLabel(month)}.</div>
              ) : (
                byCategory.map(([cat, amt], i) => {
                  const pct = spent > 0 ? Math.round((amt / spent) * 100) : 0;
                  const budget = budgetMap.get(cat);
                  const over = budget != null && amt > budget;
                  const color = CHART_COLORS[i % CHART_COLORS.length];
                  const isPicked = pickedSlice === i;
                  return (
                    <div
                      key={cat}
                      onClick={() => setPickedSlice((curIdx) => (curIdx === i ? -1 : i))}
                      style={{
                        padding: '6px 8px',
                        borderRadius: 10,
                        background: isPicked ? 'var(--surface-hi)' : 'transparent',
                        cursor: 'pointer',
                        transition: 'background 140ms',
                      }}
                    >
                      <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 13 }}>
                        <span style={{ width: 9, height: 9, borderRadius: 99, background: color, flexShrink: 0 }} />
                        <span style={{ flex: 1, fontWeight: isPicked ? 600 : 500, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                          {derived.emojiOf(cat)} {cat}
                        </span>
                        <span className="dim tnum">{pct}%</span>
                        <span className="tnum" style={{ fontWeight: 600, minWidth: 68, textAlign: 'right' }}>
                          {formatMoney(amt, cur, hidden)}
                        </span>
                      </div>
                      <div className="meter-track" style={{ height: 4, marginTop: 5 }}>
                        <div
                          className="meter-fill"
                          style={{
                            width: `${Math.min(100, budget ? (amt / budget) * 100 : spent > 0 ? (amt / byCategory[0][1]) * 100 : 0)}%`,
                            background: over ? 'var(--neg)' : color,
                          }}
                        />
                      </div>
                      {budget != null && (
                        <div className={over ? 'neg' : 'dim'} style={{ fontSize: 11, marginTop: 3 }}>
                          {over
                            ? `${formatMoney(amt - budget, cur, hidden)} over ${formatMoney(budget, cur, hidden)} budget`
                            : `${formatMoney(budget - amt, cur, hidden)} left of ${formatMoney(budget, cur, hidden)}`}
                        </div>
                      )}
                    </div>
                  );
                })
              )}
            </div>
          </div>

          {activeSlice && (
            <div className="breakdown-txns-wrap">
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexShrink: 0 }}>
                <div className="label">
                  {derived.emojiOf(activeSlice[0])} {activeSlice[0]} · {activeSliceTxns.length}{' '}
                  {activeSliceTxns.length === 1 ? 'transaction' : 'transactions'}
                </div>
                <div className="tnum dim" style={{ fontSize: 12, fontWeight: 600 }}>
                  {formatMoney(activeSlice[1], cur, hidden)}
                </div>
              </div>
              <div className="breakdown-txn-list thin-scroll">
                {activeSliceTxns.map((t, idx) => {
                  const accName = t.accountId ? derived.accountMap.get(t.accountId)?.name : null;
                  const dateLabel = new Date(t.timestamp).toLocaleDateString('en-US', {
                    day: 'numeric',
                    month: 'short',
                  });
                  return (
                    <React.Fragment key={`${t.id}-${t.timestamp}`}>
                      <div className="breakdown-txn-row" onClick={() => onEditTxn(t)}>
                        <span className="dim tnum" style={{ fontSize: 12, minWidth: 44, flexShrink: 0 }}>
                          {dateLabel}
                        </span>
                        <div style={{ flex: 1, minWidth: 0 }}>
                          <div
                            style={{
                              fontSize: 13,
                              fontWeight: 500,
                              whiteSpace: 'nowrap',
                              overflow: 'hidden',
                              textOverflow: 'ellipsis',
                            }}
                          >
                            {t.note || t.category}
                          </div>
                          {accName && (
                            <div
                              className="dim"
                              style={{
                                fontSize: 11,
                                whiteSpace: 'nowrap',
                                overflow: 'hidden',
                                textOverflow: 'ellipsis',
                              }}
                            >
                              {accName}
                            </div>
                          )}
                        </div>
                        <span className="tnum" style={{ fontSize: 13, fontWeight: 600, flexShrink: 0 }}>
                          {formatMoney(t.amount, cur, hidden)}
                        </span>
                      </div>
                      {idx < activeSliceTxns.length - 1 && <div className="divider" />}
                    </React.Fragment>
                  );
                })}
              </div>
            </div>
          )}
        </div>

        <div className="panel" style={{ display: 'flex', flexDirection: 'column', minHeight: 460 }}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 12 }}>
            <div className="label">Last 6 months · Income vs Spending</div>
            <div style={{ display: 'flex', gap: 12, fontSize: 12 }} className="dim">
              <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
                <span style={{ width: 8, height: 8, borderRadius: 99, background: 'var(--pos)' }} /> Income
              </span>
              <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
                <span style={{ width: 8, height: 8, borderRadius: 99, background: 'var(--neg)' }} /> Spending
              </span>
            </div>
          </div>

          <div style={{ display: 'flex', alignItems: 'flex-end', gap: 14, height: 140, padding: '8px 0' }}>
            {series6.map((m) => (
              <div key={m.mk} style={{ flex: 1, display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 6, height: '100%' }}>
                <div style={{ flex: 1, display: 'flex', alignItems: 'flex-end', gap: 4, width: '100%', justifyContent: 'center' }}>
                  <div
                    title={`${formatMonthLabel(m.mk)} Income: ${formatMoney(m.inVal, cur, hidden)}`}
                    style={{
                      width: 14,
                      height: `${Math.max(3, (m.inVal / max6) * 100)}%`,
                      background: 'var(--pos)',
                      borderRadius: 4,
                      opacity: m.mk === month ? 1 : 0.85,
                    }}
                  />
                  <div
                    title={`${formatMonthLabel(m.mk)} Spent: ${formatMoney(m.outVal, cur, hidden)}`}
                    style={{
                      width: 14,
                      height: `${Math.max(3, (m.outVal / max6) * 100)}%`,
                      background: 'var(--neg)',
                      borderRadius: 4,
                      opacity: m.mk === month ? 1 : 0.85,
                    }}
                  />
                </div>
                <span style={{ fontSize: 11, color: m.mk === month ? 'var(--accent)' : 'var(--dim)', fontWeight: m.mk === month ? 600 : 400 }}>
                  {formatMonthLabel(m.mk).split(' ')[0]}
                </span>
              </div>
            ))}
          </div>

          <div style={{ overflowX: 'auto', marginTop: 10 }}>
          <table className="table">
            <thead>
              <tr>
                <th>Month</th>
                <th style={{ textAlign: 'right' }}>Income</th>
                <th style={{ textAlign: 'right' }}>Spent</th>
                <th style={{ textAlign: 'right' }}>Net</th>
              </tr>
            </thead>
            <tbody>
              {[...series6].reverse().map((m) => {
                const net = m.inVal - m.outVal;
                const isSel = m.mk === month;
                return (
                  <tr key={m.mk} style={{ background: isSel ? 'var(--surface-hi)' : 'transparent' }}>
                    <td style={{ fontWeight: isSel ? 600 : 400 }}>{formatMonthLabel(m.mk)}</td>
                    <td className="tnum pos" style={{ textAlign: 'right' }}>
                      {formatShort(m.inVal, cur, hidden)}
                    </td>
                    <td className="tnum" style={{ textAlign: 'right' }}>
                      {formatShort(m.outVal, cur, hidden)}
                    </td>
                    <td className={`tnum ${net >= 0 ? 'pos' : 'neg'}`} style={{ textAlign: 'right', fontWeight: 600 }}>
                      {formatShort(net, cur, hidden)}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
          </div>
        </div>
      </div>

      {/* Full-width Daily Spending Bar Chart */}
      <div className="panel">
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 14, flexWrap: 'wrap', gap: 8 }}>
          <div>
            <div className="label">Daily spending · {formatMonthLabel(month)}</div>
            <div className="tnum" style={{ fontSize: 15, fontWeight: 600, marginTop: 4 }}>
              {pickedDay >= 0
                ? `${pickedDay + 1} ${monthShort}: ${dailySpend[pickedDay] > 0 ? formatMoney(dailySpend[pickedDay], cur, hidden) : 'No spending'}`
                : `${formatMoney(dailyAvg, cur, hidden)} average a day`}
            </div>
          </div>
          {dailySpend[peakDayIdx] > 0 && (
            <div className="dim" style={{ fontSize: 12 }}>
              Highest day: {peakDayIdx + 1} {monthShort} ({formatMoney(dailySpend[peakDayIdx], cur, hidden)})
            </div>
          )}
        </div>
        <div style={{ display: 'flex', alignItems: 'flex-end', gap: 4, height: 110 }}>
          {dailySpend.map((v, i) => {
            const isToday = isCurrentMonth && i + 1 === todayDay;
            const isPicked = pickedDay === i;
            const bg = isPicked || isToday ? 'var(--accent)' : v > 0 ? 'color-mix(in srgb, var(--dim) 55%, transparent)' : 'var(--surface-hi)';
            return (
              <div
                key={i}
                onMouseEnter={() => setPickedDay(i)}
                onMouseLeave={() => setPickedDay(-1)}
                title={`${i + 1} ${monthShort}: ${formatMoney(v, cur, hidden)}`}
                style={{
                  flex: 1,
                  height: '100%',
                  display: 'flex',
                  alignItems: 'flex-end',
                  cursor: 'pointer',
                }}
              >
                <div
                  style={{
                    width: '100%',
                    height: `${v > 0 ? Math.max(6, (v / maxDaily) * 100) : 3}%`,
                    background: bg,
                    borderRadius: 4,
                    transition: 'height 200ms, background 140ms',
                  }}
                />
              </div>
            );
          })}
        </div>
        <div className="dim tnum" style={{ display: 'flex', justifyContent: 'space-between', fontSize: 11, marginTop: 6 }}>
          <span>1 {monthShort}</span>
          <span>{Math.round(daysInMonth / 2)} {monthShort}</span>
          <span>{daysInMonth} {monthShort}</span>
        </div>
      </div>

      {/* Bottom 3-Column Deep Insights: MoM Movers, Top Merchants, Spending by Account */}
      <div className="grid-3">
        <div className="panel">
          <div className="label" style={{ marginBottom: 12 }}>
            {isCurrentMonth ? `Vs day ${todayDay} of ${formatMonthLabel(prevMonthKey).split(' ')[0]}` : `Vs ${formatMonthLabel(prevMonthKey)}`}
          </div>
          {catDeltas.length === 0 ? (
            <div className="dim" style={{ fontSize: 13 }}>No category changes to compare yet.</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
              {catDeltas.map((d) => (
                <div key={d.cat} style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 13 }}>
                  <span style={{ flex: 1, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                    {derived.emojiOf(d.cat)} {d.cat}
                  </span>
                  <span className="dim tnum" style={{ fontSize: 12 }}>
                    {formatShort(d.prevV, cur, hidden)} → {formatShort(d.nowV, cur, hidden)}
                  </span>
                  <span className={`tnum ${d.delta <= 0 ? 'pos' : 'neg'}`} style={{ fontWeight: 600, minWidth: 62, textAlign: 'right' }}>
                    {d.delta <= 0 ? '▼' : '▲'} {formatShort(Math.abs(d.delta), cur, hidden)}
                  </span>
                </div>
              ))}
            </div>
          )}
        </div>

        <div className="panel">
          <div className="label" style={{ marginBottom: 12 }}>
            Top merchants · {monthShort}
          </div>
          {topMerchants.length === 0 ? (
            <div className="dim" style={{ fontSize: 13 }}>No expenses recorded this month.</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
              {topMerchants.map((m) => (
                <div key={m.name} style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 13 }}>
                  <span>{derived.emojiOf(m.cat)}</span>
                  <div style={{ flex: 1, minWidth: 0 }}>
                    <div style={{ fontWeight: 500, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>{m.name}</div>
                    <div className="dim" style={{ fontSize: 11 }}>
                      {m.count} {m.count === 1 ? 'txn' : 'txns'}
                    </div>
                  </div>
                  <div className="tnum" style={{ fontWeight: 600 }}>
                    {formatMoney(m.total, cur, hidden)}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>

        <div className="panel">
          <div className="label" style={{ marginBottom: 12 }}>
            Spending by account · {monthShort}
          </div>
          {byAccount.length === 0 ? (
            <div className="dim" style={{ fontSize: 13 }}>No account spending this month.</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
              {byAccount.map((a, i) => {
                const share = spent > 0 ? Math.round((a.total / spent) * 100) : 0;
                return (
                  <div key={a.name}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 13, marginBottom: 5 }}>
                      <span>{a.emoji}</span>
                      <span style={{ flex: 1, fontWeight: 500 }}>{a.name}</span>
                      <span className="dim tnum">{share}%</span>
                      <span className="tnum" style={{ fontWeight: 600 }}>
                        {formatMoney(a.total, cur, hidden)}
                      </span>
                    </div>
                    <div className="meter-track" style={{ height: 4 }}>
                      <div
                        className="meter-fill"
                        style={{
                          width: `${Math.min(100, (a.total / byAccount[0].total) * 100)}%`,
                          background: CHART_COLORS[i % CHART_COLORS.length],
                        }}
                      />
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}

function InteractiveDonut({
  values,
  selected,
  onSelect,
  centerTop,
  centerMain,
  centerSub,
}: {
  values: number[];
  selected: number;
  onSelect: (i: number) => void;
  centerTop: string;
  centerMain: string;
  centerSub?: string;
}) {
  const total = values.reduce((a, b) => a + b, 0);
  const r = 74;
  const circ = 2 * Math.PI * r;
  let offset = 0;
  const hasSel = selected >= 0 && selected < values.length;

  return (
    <div style={{ position: 'relative', width: 196, height: 196, flexShrink: 0, margin: '0 auto' }}>
      <svg width="196" height="196" viewBox="0 0 196 196" style={{ transform: 'rotate(-90deg)' }}>
        <circle cx="98" cy="98" r={r} fill="none" stroke="var(--surface-hi)" strokeWidth="20" />
        {total > 0 &&
          values.map((v, i) => {
            const len = (v / total) * circ;
            const picked = selected === i;
            const el = (
              <circle
                key={i}
                cx="98"
                cy="98"
                r={r}
                fill="none"
                stroke={CHART_COLORS[i % CHART_COLORS.length]}
                strokeWidth={picked ? 25 : 20}
                strokeOpacity={hasSel && !picked ? 0.28 : 1}
                strokeDasharray={`${Math.max(0, len - 2)} ${circ}`}
                strokeDashoffset={-offset}
                style={{ cursor: 'pointer', transition: 'stroke-width 180ms, stroke-opacity 180ms' }}
                onClick={() => onSelect(i)}
              />
            );
            offset += len;
            return el;
          })}
      </svg>
      <div
        style={{
          position: 'absolute',
          inset: 0,
          display: 'flex',
          flexDirection: 'column',
          alignItems: 'center',
          justifyContent: 'center',
          textAlign: 'center',
          padding: 24,
          pointerEvents: 'none',
        }}
      >
        <div className="label" style={{ maxWidth: 120, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
          {centerTop}
        </div>
        <div className="tnum" style={{ fontWeight: 700, fontSize: 17, marginTop: 3 }}>
          {centerMain}
        </div>
        {centerSub && (
          <div className="dim" style={{ fontSize: 11, marginTop: 2 }}>
            {centerSub}
          </div>
        )}
      </div>
    </div>
  );
}
