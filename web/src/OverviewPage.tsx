import React, { useMemo } from 'react';
import { ArrowRight } from 'lucide-react';
import {
  Account,
  CHART_COLORS,
  deriveWorkspace,
  formatMoney,
  formatMonthLabel,
  formatShort,
  HOLDING_KINDS,
  monthKeyOf,
  Txn,
  WorkspaceState,
} from './types';

export function OverviewPage({
  ws,
  derived,
  month,
  hidden,
  header,
  onEditTxn,
  onOpenAccount,
  onNavigate,
  onViewIncome,
  onFilterCategory,
}: {
  ws: WorkspaceState;
  derived: ReturnType<typeof deriveWorkspace>;
  month: string;
  hidden: boolean;
  header: React.ReactNode;
  onEditTxn: (t: Txn) => void;
  onOpenAccount: (a: Account) => void;
  onNavigate: (page: 'activity' | 'calendar' | 'insights' | 'wealth') => void;
  onViewIncome: () => void;
  onFilterCategory: (category: string) => void;
}) {
  const cur = ws.currency;
  const currentMonthKey = monthKeyOf(Date.now());
  const isCurrentMonth = month === currentMonthKey;
  const [yr, mo] = month.split('-').map(Number);
  const daysInMonth = new Date(yr, mo, 0).getDate();
  const elapsedDays = isCurrentMonth ? Math.max(1, new Date().getDate()) : daysInMonth;

  const monthTxns = ws.txnsByMonth[month] || [];
  const expenseTxns = useMemo(() => monthTxns.filter((t) => t.type === 'EXPENSE'), [monthTxns]);
  const incomeTxns = useMemo(() => monthTxns.filter((t) => t.type === 'INCOME'), [monthTxns]);

  const spent = useMemo(() => expenseTxns.reduce((s, t) => s + t.amount, 0), [expenseTxns]);
  const earned = useMemo(() => incomeTxns.reduce((s, t) => s + t.amount, 0), [incomeTxns]);
  const net = earned - spent;
  const dailyAvg = spent / elapsedDays;
  const savingsRate = earned > 0 ? (net / earned) * 100 : null;

  const budgetMap = useMemo(() => {
    const m = new Map<string, number>();
    for (const c of ws.meta.categories) {
      if (c.budget && c.budget > 0) m.set(c.name, c.budget);
    }
    return m;
  }, [ws.meta.categories]);

  const byCategory = useMemo(() => {
    const map = new Map<string, { amount: number; count: number }>();
    for (const t of expenseTxns) {
      const prev = map.get(t.category) || { amount: 0, count: 0 };
      map.set(t.category, { amount: prev.amount + t.amount, count: prev.count + 1 });
    }
    return [...map.entries()]
      .map(([name, info]) => ({ name, amount: info.amount, count: info.count }))
      .sort((a, b) => b.amount - a.amount);
  }, [expenseTxns]);

  // Wealth composition for the hero card
  const { cashAndBank, investmentsTotal, owedToYou } = useMemo(() => {
    let liquid = 0;
    for (const a of ws.meta.accounts) {
      const b = derived.balances.get(a.id) || 0;
      if (b > 0) liquid += b;
    }
    let inv = 0;
    for (const h of derived.holdings) {
      if (!HOLDING_KINDS[h.kind]?.liability) inv += Math.max(0, h.currentValue);
    }
    let peoplePos = 0;
    for (const p of derived.people) {
      if (p.amount > 0) peoplePos += p.amount;
    }
    return { cashAndBank: liquid, investmentsTotal: inv, owedToYou: peoplePos };
  }, [ws.meta.accounts, derived.balances, derived.holdings, derived.people]);

  const pts = ws.meta.points.slice(-30);
  const delta = pts.length >= 2 ? derived.netWorth - pts[0].value : 0;
  const deltaPct = pts.length >= 2 && Math.abs(pts[0].value) > 0 ? (delta / Math.abs(pts[0].value)) * 100 : null;

  const totalAssetsAndLiab = Math.max(1, cashAndBank + investmentsTotal + owedToYou + derived.liabilities);
  const recentTxns = derived.allTxns.slice(0, 7);

  const sortedAccounts = useMemo(
    () =>
      [...ws.meta.accounts].sort(
        (a, b) => Math.abs(derived.balances.get(b.id) || 0) - Math.abs(derived.balances.get(a.id) || 0),
      ),
    [ws.meta.accounts, derived.balances],
  );

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      {header}

      {/* Hero Net Worth Panel */}
      <div className="hero-panel overview-hero">
        <div className="overview-hero-left">
          <div className="label">Net worth</div>
          <div className="tnum" style={{ fontSize: 38, fontWeight: 700, marginTop: 6, letterSpacing: '-0.02em' }}>
            {formatMoney(derived.netWorth, cur, hidden)}
          </div>
          {pts.length >= 2 && (
            <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginTop: 8, flexWrap: 'wrap' }}>
              <span className={`overview-delta-pill tnum ${delta >= 0 ? 'pos' : 'neg'}`}>
                {delta >= 0 ? '▲' : '▼'} {formatMoney(Math.abs(delta), cur, hidden)}
                {deltaPct != null ? ` (${deltaPct >= 0 ? '+' : ''}${deltaPct.toFixed(1)}%)` : ''}
              </span>
              <span className="dim" style={{ fontSize: 12 }}>
                across last {pts.length} snapshots
              </span>
            </div>
          )}

          {/* Asset & liability breakdown */}
          <div className="overview-wealth-bar">
            {cashAndBank > 0 && (
              <div
                style={{
                  width: `${(cashAndBank / totalAssetsAndLiab) * 100}%`,
                  background: '#7AC7F8',
                }}
                title={`Accounts & Cash: ${formatMoney(cashAndBank, cur, hidden)}`}
              />
            )}
            {investmentsTotal + owedToYou > 0 && (
              <div
                style={{
                  width: `${((investmentsTotal + owedToYou) / totalAssetsAndLiab) * 100}%`,
                  background: 'var(--accent)',
                }}
                title={`Investments & Lending: ${formatMoney(investmentsTotal + owedToYou, cur, hidden)}`}
              />
            )}
            {derived.liabilities > 0 && (
              <div
                style={{
                  width: `${(derived.liabilities / totalAssetsAndLiab) * 100}%`,
                  background: 'var(--neg)',
                }}
                title={`Liabilities: ${formatMoney(derived.liabilities, cur, hidden)}`}
              />
            )}
          </div>

          <div className="overview-hero-stats">
            <div>
              <div className="label" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                <span className="overview-dot" style={{ background: '#7AC7F8' }} /> Accounts & cash
              </div>
              <div className="tnum" style={{ fontSize: 16, fontWeight: 600, marginTop: 4 }}>
                {formatMoney(cashAndBank, cur, hidden)}
              </div>
            </div>
            <div>
              <div className="label" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                <span className="overview-dot" style={{ background: 'var(--accent)' }} /> Investments
              </div>
              <div className="tnum" style={{ fontSize: 16, fontWeight: 600, marginTop: 4 }}>
                {formatMoney(investmentsTotal + owedToYou, cur, hidden)}
              </div>
            </div>
            <div>
              <div className="label" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                <span className="overview-dot" style={{ background: 'var(--neg)' }} /> You owe
              </div>
              <div className="tnum" style={{ fontSize: 16, fontWeight: 600, marginTop: 4 }}>
                {formatMoney(derived.liabilities, cur, hidden)}
              </div>
            </div>
          </div>
        </div>

        {pts.length >= 2 && (
          <div className="overview-hero-chart">
            <AreaSparkline points={pts} cur={cur} hidden={hidden} positive={delta >= 0} />
          </div>
        )}
      </div>

      {/* Monthly KPI Strip */}
      <div className="grid-3">
        <div
          className="panel overview-kpi-card"
          onClick={() => onNavigate('calendar')}
          title="Open Calendar expenditure view"
        >
          <div className="label">Spent · {formatMonthLabel(month)}</div>
          <div className="tnum" style={{ fontSize: 26, fontWeight: 700, marginTop: 8 }}>
            {formatMoney(spent, cur, hidden)}
          </div>
          <div className="dim tnum" style={{ fontSize: 12, marginTop: 6 }}>
            {expenseTxns.length} {expenseTxns.length === 1 ? 'expense' : 'expenses'} ·{' '}
            {formatShort(dailyAvg, cur, hidden)}/day avg
          </div>
        </div>

        <div
          className="panel overview-kpi-card"
          onClick={onViewIncome}
          title="View income in Activity"
        >
          <div className="label">Income · {formatMonthLabel(month)}</div>
          <div className="tnum pos" style={{ fontSize: 26, fontWeight: 700, marginTop: 8 }}>
            {formatMoney(earned, cur, hidden)}
          </div>
          <div className="dim tnum" style={{ fontSize: 12, marginTop: 6 }}>
            {incomeTxns.length} {incomeTxns.length === 1 ? 'entry' : 'entries'} this month
          </div>
        </div>

        <div
          className="panel overview-kpi-card"
          onClick={() => onNavigate('insights')}
          title="Open Insights breakdown"
        >
          <div className="label">{net >= 0 ? 'Saved' : 'Overspent'}</div>
          <div className={`tnum ${net >= 0 ? 'pos' : 'neg'}`} style={{ fontSize: 26, fontWeight: 700, marginTop: 8 }}>
            {formatMoney(Math.abs(net), cur, hidden)}
          </div>
          <div className="dim tnum" style={{ fontSize: 12, marginTop: 6 }}>
            {savingsRate != null
              ? `${savingsRate >= 0 ? '' : '−'}${Math.abs(savingsRate).toFixed(0)}% savings rate`
              : earned === 0 && spent > 0
              ? 'No income recorded yet'
              : 'Balanced month'}
          </div>
        </div>
      </div>

      {/* Main Two-Column Section: Spending Categories (height-locked & filled) + Recent Transactions */}
      <div className="grid-2 overview-main-row">
        <div className="panel overview-cat-panel">
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexShrink: 0 }}>
            <div className="label">Spending categories · {formatMonthLabel(month)}</div>
            <button
              type="button"
              className="overview-link-btn"
              onClick={() => onNavigate('insights')}
            >
              Insights <ArrowRight size={13} />
            </button>
          </div>

          {byCategory.length === 0 ? (
            <div className="dim" style={{ flex: 1, display: 'flex', alignItems: 'center', justifyContent: 'center', padding: 24 }}>
              No expenses recorded in {formatMonthLabel(month)}.
            </div>
          ) : (
            <div
              className={`overview-cat-list thin-scroll ${
                byCategory.length >= 3 && byCategory.length <= 7 ? 'spread' : ''
              }`}
            >
              {byCategory.map((item, i) => {
                const pct = spent > 0 ? Math.round((item.amount / spent) * 100) : 0;
                const budget = budgetMap.get(item.name);
                const over = budget != null && item.amount > budget;
                const barColor = over ? 'var(--neg)' : CHART_COLORS[i % CHART_COLORS.length];
                const barWidth = budget
                  ? Math.min(100, (item.amount / budget) * 100)
                  : byCategory[0].amount > 0
                  ? Math.max(2, (item.amount / byCategory[0].amount) * 100)
                  : 0;
                return (
                  <div
                    key={item.name}
                    className="overview-cat-row"
                    onClick={() => onFilterCategory(item.name)}
                    title={`View ${item.name} transactions in Activity`}
                  >
                    <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                      <div className="overview-cat-emoji">{derived.emojiOf(item.name)}</div>
                      <div style={{ flex: 1, minWidth: 0 }}>
                        <div style={{ display: 'flex', alignItems: 'baseline', justifyContent: 'space-between', gap: 8 }}>
                          <span style={{ fontWeight: 600, fontSize: 14, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                            {item.name}
                          </span>
                          <span className="tnum" style={{ fontWeight: 600, fontSize: 14, flexShrink: 0 }}>
                            {formatMoney(item.amount, cur, hidden)}
                          </span>
                        </div>
                        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8, marginTop: 2 }}>
                          <span className={over ? 'neg' : 'dim'} style={{ fontSize: 11 }}>
                            {item.count} {item.count === 1 ? 'txn' : 'txns'}
                            {budget != null
                              ? over
                                ? ` · ${formatShort(item.amount - budget, cur, hidden)} over budget`
                                : ` · ${formatShort(budget - item.amount, cur, hidden)} left`
                              : ''}
                          </span>
                          <span className="dim tnum" style={{ fontSize: 11 }}>
                            {pct}%
                          </span>
                        </div>
                        <div className="meter-track" style={{ height: 5, marginTop: 6 }}>
                          <div
                            className="meter-fill"
                            style={{
                              width: `${barWidth}%`,
                              background: barColor,
                            }}
                          />
                        </div>
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
          )}

          {byCategory.length > 0 && (
            <div className="overview-panel-footer">
              <span className="dim tnum" style={{ fontSize: 12 }}>
                {byCategory.length} {byCategory.length === 1 ? 'category' : 'categories'} ·{' '}
                <strong style={{ color: 'var(--text)' }}>{formatMoney(spent, cur, hidden)}</strong>
              </span>
              <button
                type="button"
                className="overview-link-btn"
                onClick={() => onNavigate('calendar')}
              >
                Daily calendar <ArrowRight size={13} />
              </button>
            </div>
          )}
        </div>

        <div className="panel" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
            <div className="label">Recent transactions</div>
            <button
              type="button"
              className="overview-link-btn"
              onClick={() => onNavigate('activity')}
            >
              View all <ArrowRight size={13} />
            </button>
          </div>

          {recentTxns.length === 0 ? (
            <div className="dim" style={{ padding: '24px 0', textAlign: 'center' }}>
              No transactions yet.
            </div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column' }}>
              {recentTxns.map((t, i) => {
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
                const dateShort = new Date(t.timestamp).toLocaleDateString('en-US', {
                  day: 'numeric',
                  month: 'short',
                });
                const sign = t.type === 'EXPENSE' ? '−' : t.type === 'INCOME' ? '+' : '';
                return (
                  <React.Fragment key={`${t.id}-${t.timestamp}`}>
                    <div className="row-item" onClick={() => onEditTxn(t)}>
                      <div className="overview-cat-emoji">{derived.emojiOf(t.category)}</div>
                      <div style={{ flex: 1, minWidth: 0 }}>
                        <div
                          style={{
                            fontWeight: 600,
                            fontSize: 14,
                            whiteSpace: 'nowrap',
                            overflow: 'hidden',
                            textOverflow: 'ellipsis',
                          }}
                        >
                          {t.note || t.category}
                        </div>
                        <div className="dim" style={{ fontSize: 12 }}>
                          {[dateShort, t.note ? t.category : null, accName].filter(Boolean).join(' · ')}
                        </div>
                      </div>
                      <div
                        className={`tnum ${t.type === 'INCOME' ? 'pos' : t.type === 'TRANSFER' ? 'dim' : ''}`}
                        style={{ fontWeight: 600, fontSize: 14 }}
                      >
                        {sign}
                        {formatMoney(t.amount, cur, hidden)}
                      </div>
                    </div>
                    {i < recentTxns.length - 1 && <div className="divider" />}
                  </React.Fragment>
                );
              })}
            </div>
          )}
        </div>
      </div>

      {/* Quick Accounts Snapshot Strip */}
      {sortedAccounts.length > 0 && (
        <div className="panel" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
            <div className="label">Accounts & cards ({sortedAccounts.length})</div>
            <button
              type="button"
              className="overview-link-btn"
              onClick={() => onNavigate('wealth')}
            >
              Wealth & investments <ArrowRight size={13} />
            </button>
          </div>
          <div className="overview-accounts-grid">
            {sortedAccounts.map((a) => {
              const bal = derived.balances.get(a.id) || 0;
              const icon =
                a.type === 'CREDIT_CARD' ? '💳' : a.type === 'CASH' ? '💵' : a.type === 'WALLET' ? '👛' : '🏦';
              return (
                <div
                  key={a.id}
                  className="overview-acc-tile"
                  onClick={() => onOpenAccount(a)}
                  title={`Open ${a.name} statement`}
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: 8, minWidth: 0 }}>
                    <span style={{ fontSize: 17 }}>{icon}</span>
                    <div style={{ minWidth: 0 }}>
                      <div
                        style={{
                          fontWeight: 600,
                          fontSize: 13,
                          whiteSpace: 'nowrap',
                          overflow: 'hidden',
                          textOverflow: 'ellipsis',
                        }}
                      >
                        {a.name}
                      </div>
                      <div className="dim" style={{ fontSize: 11 }}>
                        {a.bank || a.type}
                        {a.last4 ? ` · ••${a.last4}` : ''}
                      </div>
                    </div>
                  </div>
                  <div className={`tnum ${bal < 0 ? 'neg' : ''}`} style={{ fontWeight: 700, fontSize: 15, marginTop: 10 }}>
                    {formatMoney(bal, cur, hidden)}
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}

function AreaSparkline({
  points,
  cur,
  hidden,
  positive,
}: {
  points: { day: string; value: number }[];
  cur: WorkspaceState['currency'];
  hidden: boolean;
  positive: boolean;
}) {
  const values = points.map((p) => p.value);
  const min = Math.min(...values);
  const max = Math.max(...values);
  const span = max - min || 1;
  const w = 440;
  const h = 112;
  const padY = 12;

  const coords = values.map((v, i) => {
    const x = (i / (values.length - 1)) * w;
    const y = h - padY - ((v - min) / span) * (h - padY * 2);
    return { x, y };
  });

  const linePath = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' ');
  const areaPath = `${linePath} L${w},${h} L0,${h} Z`;
  const last = coords[coords.length - 1];
  const stroke = positive ? 'var(--pos)' : 'var(--neg)';
  const gradId = positive ? 'nw-grad-pos' : 'nw-grad-neg';

  const fmtDay = (iso: string) => {
    const [y, m, d] = iso.split('-').map(Number);
    if (!y || !m || !d) return iso;
    return new Date(y, m - 1, d).toLocaleDateString('en-US', { day: 'numeric', month: 'short' });
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 6, width: '100%' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 11 }} className="dim tnum">
        <span>High: {formatShort(max, cur, hidden)}</span>
        <span>Low: {formatShort(min, cur, hidden)}</span>
      </div>
      <div style={{ position: 'relative', width: '100%', height: 112 }}>
        <svg
          viewBox={`0 0 ${w} ${h}`}
          preserveAspectRatio="none"
          style={{ width: '100%', height: '100%', display: 'block', overflow: 'visible' }}
        >
          <defs>
            <linearGradient id={gradId} x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" stopColor={stroke} stopOpacity="0.28" />
              <stop offset="100%" stopColor={stroke} stopOpacity="0.0" />
            </linearGradient>
          </defs>
          <path d={areaPath} fill={`url(#${gradId})`} />
          <path
            d={linePath}
            fill="none"
            stroke={stroke}
            strokeWidth="2.5"
            vectorEffect="non-scaling-stroke"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
        </svg>
        <span
          style={{
            position: 'absolute',
            right: -3,
            top: `calc(${(last.y / h) * 100}% - 4px)`,
            width: 8,
            height: 8,
            borderRadius: 999,
            background: stroke,
            boxShadow: `0 0 0 3px color-mix(in srgb, ${stroke} 24%, transparent)`,
          }}
        />
      </div>
      <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 11 }} className="dim">
        <span>{fmtDay(points[0].day)}</span>
        <span>{fmtDay(points[points.length - 1].day)}</span>
      </div>
    </div>
  );
}
