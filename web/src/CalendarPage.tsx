import React, { useEffect, useMemo, useState } from 'react';
import { Plus } from 'lucide-react';
import {
  deriveWorkspace,
  formatMoney,
  formatMonthLabel,
  formatShort,
  monthKeyOf,
  Txn,
  WorkspaceState,
} from './types';

const WEEKDAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];

function isoDateOf(year: number, month1Based: number, day: number): string {
  return `${year}-${String(month1Based).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
}

export function CalendarPage({
  ws,
  derived,
  month,
  onMonth,
  hidden,
  header,
  onEditTxn,
  onAddTxn,
}: {
  ws: WorkspaceState;
  derived: ReturnType<typeof deriveWorkspace>;
  month: string;
  onMonth: (m: string) => void;
  hidden: boolean;
  header: React.ReactNode;
  onEditTxn: (t: Txn) => void;
  onAddTxn: (defaultDate?: string) => void;
}) {
  const cur = ws.currency;
  const now = new Date();
  const todayYear = now.getFullYear();
  const todayMonth = now.getMonth() + 1;
  const todayDate = now.getDate();
  const currentMonthKey = monthKeyOf(now.getTime());
  const isCurrentMonth = month === currentMonthKey;

  const [yr, mo] = month.split('-').map(Number);
  const daysInMonth = new Date(yr, mo, 0).getDate();
  // Monday = 0 ... Sunday = 6 (matches Android Activity.kt MonthGrid)
  const leadingBlanks = (new Date(yr, mo - 1, 1).getDay() + 6) % 7;

  const [selectedDay, setSelectedDay] = useState<number>(() => (isCurrentMonth ? todayDate : 0));

  useEffect(() => {
    setSelectedDay(month === currentMonthKey ? new Date().getDate() : 0);
  }, [month, currentMonthKey]);

  const monthTxns = ws.txnsByMonth[month] || [];

  const { spendByDay, incomeByDay, txnsByDay, spent, earned, maxSpend, activeSpendDays, topDays } = useMemo(() => {
    const spend = new Array<number>(daysInMonth + 1).fill(0);
    const income = new Array<number>(daysInMonth + 1).fill(0);
    const byDay: Txn[][] = Array.from({ length: daysInMonth + 1 }, () => []);
    let totalSpent = 0;
    let totalEarned = 0;

    for (const t of monthTxns) {
      const d = new Date(t.timestamp).getDate();
      if (d < 1 || d > daysInMonth) continue;
      byDay[d].push(t);
      if (t.type === 'EXPENSE') {
        spend[d] += t.amount;
        totalSpent += t.amount;
      } else if (t.type === 'INCOME') {
        income[d] += t.amount;
        totalEarned += t.amount;
      }
    }

    let maxVal = 0;
    let spendDays = 0;
    const ranked: { day: number; amount: number; count: number }[] = [];
    for (let d = 1; d <= daysInMonth; d++) {
      if (spend[d] > 0) {
        spendDays++;
        if (spend[d] > maxVal) maxVal = spend[d];
        ranked.push({ day: d, amount: spend[d], count: byDay[d].length });
      }
    }
    ranked.sort((a, b) => b.amount - a.amount);

    return {
      spendByDay: spend,
      incomeByDay: income,
      txnsByDay: byDay,
      spent: totalSpent,
      earned: totalEarned,
      maxSpend: maxVal,
      activeSpendDays: spendDays,
      topDays: ranked.slice(0, 5),
    };
  }, [monthTxns, daysInMonth]);

  const net = earned - spent;
  const totalSlots = Math.ceil((leadingBlanks + daysInMonth) / 7) * 7;

  const selectedTxns = selectedDay >= 1 && selectedDay <= daysInMonth ? txnsByDay[selectedDay] : [];
  const selectedSpent = selectedDay >= 1 && selectedDay <= daysInMonth ? spendByDay[selectedDay] : 0;
  const selectedIncome = selectedDay >= 1 && selectedDay <= daysInMonth ? incomeByDay[selectedDay] : 0;
  const selectedDateObj = selectedDay >= 1 && selectedDay <= daysInMonth ? new Date(yr, mo - 1, selectedDay) : null;
  const selectedIsToday = isCurrentMonth && selectedDay === todayDate;
  const selectedIso = selectedDay >= 1 && selectedDay <= daysInMonth ? isoDateOf(yr, mo, selectedDay) : undefined;

  const isFutureDay = (d: number) => {
    if (yr > todayYear) return true;
    if (yr < todayYear) return false;
    if (mo > todayMonth) return true;
    if (mo < todayMonth) return false;
    return d > todayDate;
  };

  const jumpToToday = () => {
    if (month !== currentMonthKey) onMonth(currentMonthKey);
    setSelectedDay(todayDate);
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      {header}

      {/* Monthly summary strip */}
      <div className="grid-3">
        <div className="panel" style={{ padding: 18 }}>
          <div className="label">Spent · {formatMonthLabel(month)}</div>
          <div className="tnum" style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
            {formatMoney(spent, cur, hidden)}
          </div>
          <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
            {activeSpendDays > 0
              ? `Across ${activeSpendDays} ${activeSpendDays === 1 ? 'day' : 'days'}`
              : 'No expenses this month'}
          </div>
        </div>
        <div className="panel" style={{ padding: 18 }}>
          <div className="label">Income · {formatMonthLabel(month)}</div>
          <div className="tnum pos" style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
            {formatMoney(earned, cur, hidden)}
          </div>
          <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
            {monthTxns.filter((t) => t.type === 'INCOME').length} income entries
          </div>
        </div>
        <div className="panel" style={{ padding: 18 }}>
          <div className="label">{net >= 0 ? 'Saved' : 'Overspent'}</div>
          <div className={`tnum ${net >= 0 ? '' : 'neg'}`} style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
            {formatMoney(Math.abs(net), cur, hidden)}
          </div>
          <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
            {monthTxns.length} total {monthTxns.length === 1 ? 'transaction' : 'transactions'}
          </div>
        </div>
      </div>

      {/* Main split layout: Calendar Grid + Day Detail Panel */}
      <div className="calendar-layout">
        <div className="panel" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 10 }}>
            <div className="label">Daily expenditure · {formatMonthLabel(month)}</div>
            {(!isCurrentMonth || selectedDay !== todayDate) && (
              <button className="chip" style={{ padding: '4px 11px', fontSize: 12 }} onClick={jumpToToday}>
                Today
              </button>
            )}
          </div>

          <div className="cal-weekdays">
            {WEEKDAYS.map((w) => (
              <div key={w} className="cal-weekday">
                {w}
              </div>
            ))}
          </div>

          <div className="cal-grid">
            {Array.from({ length: totalSlots }, (_, idx) => {
              const d = idx - leadingBlanks + 1;
              if (d < 1 || d > daysInMonth) {
                return <div key={`blank-${idx}`} className="cal-cell empty" aria-hidden="true" />;
              }

              const spend = spendByDay[d];
              const inc = incomeByDay[d];
              const count = txnsByDay[d].length;
              const isSelected = d === selectedDay;
              const isToday = isCurrentMonth && d === todayDate;
              const future = isFutureDay(d);

              // Same perceptual curve as Android: 8%..40% accent tint based on sqrt(spend / maxSpend)
              const heatPct =
                !isSelected && spend > 0 && maxSpend > 0
                  ? Math.round((0.08 + 0.32 * Math.sqrt(spend / maxSpend)) * 100)
                  : 0;

              const cellStyle: React.CSSProperties =
                heatPct > 0
                  ? { background: `color-mix(in srgb, var(--accent) ${heatPct}%, transparent)` }
                  : {};

              return (
                <button
                  key={d}
                  type="button"
                  className={`cal-cell ${isSelected ? 'selected' : ''} ${isToday ? 'today' : ''} ${future ? 'future' : ''} ${heatPct > 0 ? 'has-spend' : ''}`}
                  style={cellStyle}
                  onClick={() => setSelectedDay((curDay) => (curDay === d ? 0 : d))}
                  aria-pressed={isSelected}
                  title={
                    spend > 0
                      ? `${d} ${formatMonthLabel(month)}: ${formatMoney(spend, cur, hidden)} spent`
                      : inc > 0
                      ? `${d} ${formatMonthLabel(month)}: +${formatMoney(inc, cur, hidden)} income`
                      : `${d} ${formatMonthLabel(month)}`
                  }
                >
                  <div className="cal-day-top">
                    <span className="cal-day-num tnum">{d}</span>
                    {inc > 0 && spend > 0 && (
                      <span
                        className="cal-inc-dot"
                        style={{ background: isSelected ? 'var(--on-accent)' : 'var(--pos)' }}
                        title={`Income: ${formatMoney(inc, cur, hidden)}`}
                      />
                    )}
                  </div>
                  <div className="cal-day-amt tnum">
                    {spend > 0 ? (
                      <span>{hidden ? '••' : formatShort(spend, cur, false)}</span>
                    ) : inc > 0 ? (
                      <span className={isSelected ? '' : 'pos'}>
                        +{hidden ? '••' : formatShort(inc, cur, false)}
                      </span>
                    ) : count > 0 ? (
                      <span className={isSelected ? '' : 'dim'} style={{ opacity: 0.7 }}>
                        ••
                      </span>
                    ) : (
                      '\u00A0'
                    )}
                  </div>
                </button>
              );
            })}
          </div>

          {/* Intensity legend */}
          <div className="cal-legend">
            <span className="dim" style={{ fontSize: 12 }}>
              Click any date to inspect transactions
            </span>
            <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 11 }} className="dim">
              <span>Less</span>
              {[0, 14, 24, 34, 42].map((pct) => (
                <span
                  key={pct}
                  className="cal-legend-swatch"
                  style={{
                    background:
                      pct === 0
                        ? 'var(--surface-hi)'
                        : `color-mix(in srgb, var(--accent) ${pct}%, transparent)`,
                  }}
                />
              ))}
              <span>More</span>
            </div>
          </div>
        </div>

        {/* Right panel: Selected day breakdown */}
        <div className="panel cal-detail">
          {selectedDateObj ? (
            <>
              <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 10 }}>
                <div>
                  <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                    <div className="label">Selected day</div>
                    {selectedIsToday && <span className="cal-today-badge">Today</span>}
                  </div>
                  <div style={{ fontSize: 18, fontWeight: 700, marginTop: 4 }}>
                    {selectedDateObj.toLocaleDateString('en-US', {
                      weekday: 'short',
                      day: 'numeric',
                      month: 'short',
                      year: 'numeric',
                    })}
                  </div>
                </div>
                <button
                  className="btn btn-primary"
                  style={{ padding: '7px 12px', fontSize: 13 }}
                  onClick={() => onAddTxn(selectedIso)}
                >
                  <Plus size={15} /> Add
                </button>
              </div>

              <div className="cal-day-stats">
                <div>
                  <div className="label">Spent</div>
                  <div className="tnum" style={{ fontSize: 18, fontWeight: 700, marginTop: 3 }}>
                    {formatMoney(selectedSpent, cur, hidden)}
                  </div>
                </div>
                {selectedIncome > 0 && (
                  <div>
                    <div className="label">Income</div>
                    <div className="tnum pos" style={{ fontSize: 18, fontWeight: 700, marginTop: 3 }}>
                      +{formatMoney(selectedIncome, cur, hidden)}
                    </div>
                  </div>
                )}
                <div style={{ marginLeft: 'auto', textAlign: 'right' }}>
                  <div className="label">Entries</div>
                  <div className="tnum" style={{ fontSize: 18, fontWeight: 700, marginTop: 3 }}>
                    {selectedTxns.length}
                  </div>
                </div>
              </div>

              <div className="divider" />

              {selectedTxns.length === 0 ? (
                <div style={{ padding: '24px 8px', textAlign: 'center' }} className="dim">
                  Nothing recorded on this day.
                </div>
              ) : (
                <div style={{ display: 'flex', flexDirection: 'column' }}>
                  {selectedTxns.map((t, i) => {
                    const accName =
                      t.type === 'TRANSFER'
                        ? [
                            t.accountId ? derived.accountMap.get(t.accountId)?.name : null,
                            t.toAccountId ? derived.accountMap.get(t.toAccountId)?.name : null,
                          ]
                            .filter(Boolean)
                            .join(' → ')
                        : t.accountId
                        ? derived.accountMap.get(t.accountId)?.name
                        : '';
                    const sign = t.type === 'EXPENSE' ? '−' : t.type === 'INCOME' ? '+' : '';
                    return (
                      <React.Fragment key={`${t.id}-${t.timestamp}`}>
                        <div className="row-item" onClick={() => onEditTxn(t)}>
                          <span style={{ fontSize: 20 }}>{derived.emojiOf(t.category)}</span>
                          <div style={{ flex: 1, minWidth: 0 }}>
                            <div
                              style={{
                                fontWeight: 600,
                                whiteSpace: 'nowrap',
                                overflow: 'hidden',
                                textOverflow: 'ellipsis',
                              }}
                            >
                              {t.note || t.category}
                            </div>
                            <div className="dim" style={{ fontSize: 12 }}>
                              {[t.note ? t.category : null, accName].filter(Boolean).join(' · ')}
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
                        {i < selectedTxns.length - 1 && <div className="divider" />}
                      </React.Fragment>
                    );
                  })}
                </div>
              )}
            </>
          ) : (
            <>
              <div>
                <div className="label">Day details</div>
                <p className="dim" style={{ fontSize: 14, lineHeight: 1.55, margin: '8px 0 0' }}>
                  Click any date on the calendar to view that day&apos;s expenditure and transactions.
                </p>
              </div>

              {topDays.length > 0 && (
                <>
                  <div className="divider" />
                  <div>
                    <div className="label" style={{ marginBottom: 10 }}>
                      Highest spend days · {formatMonthLabel(month)}
                    </div>
                    <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
                      {topDays.map((item) => {
                        const dObj = new Date(yr, mo - 1, item.day);
                        return (
                          <div
                            key={item.day}
                            className="row-item"
                            onClick={() => setSelectedDay(item.day)}
                          >
                            <div className="cal-mini-date tnum">{item.day}</div>
                            <div style={{ flex: 1, minWidth: 0 }}>
                              <div style={{ fontWeight: 600, fontSize: 14 }}>
                                {dObj.toLocaleDateString('en-US', {
                                  weekday: 'short',
                                  day: 'numeric',
                                  month: 'short',
                                })}
                              </div>
                              <div className="dim" style={{ fontSize: 12 }}>
                                {item.count} {item.count === 1 ? 'transaction' : 'transactions'}
                              </div>
                            </div>
                            <div className="tnum" style={{ fontWeight: 600 }}>
                              {formatMoney(item.amount, cur, hidden)}
                            </div>
                          </div>
                        );
                      })}
                    </div>
                  </div>
                </>
              )}
            </>
          )}
        </div>
      </div>
    </div>
  );
}
