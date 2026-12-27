export type TxnType = 'EXPENSE' | 'INCOME' | 'TRANSFER';
export type AccountType = 'BANK' | 'CASH' | 'WALLET' | 'CREDIT_CARD';
export type HoldingKind =
  | 'FD'
  | 'EQUITY'
  | 'MUTUAL_FUND'
  | 'GOLD'
  | 'RETIREMENT'
  | 'REAL_ESTATE'
  | 'CRYPTO'
  | 'OTHER'
  | 'LOAN';

export interface CurrencySpec {
  code: string;
  symbol: string;
  name: string;
  indianGrouping: boolean;
  custom: boolean;
}

export interface Account {
  id: number;
  name: string;
  type: AccountType;
  openingBalance: number;
  last4?: string | null;
  bank?: string | null;
  statementDay?: number | null;
  creditLimit?: number | null;
  dueDay?: number | null;
}

export interface Txn {
  id: number;
  amount: number;
  type: TxnType;
  accountId?: number | null;
  toAccountId?: number | null;
  category: string;
  note: string;
  timestamp: number;
  source: string;
  reviewed: boolean;
  rawText?: string | null;
  refNo?: string | null;
  altText?: string | null;
  personId?: number | null;
  holdingId?: number | null;
  tags?: string | null;
  photo?: string | null;
  warranty?: string | null;
  refundFor?: string | null;
  recurringId?: number | null;
  /** Stable id shared by every device, used by sync to tell transactions apart. */
  syncId?: string;
}

export interface Category {
  name: string;
  emoji: string;
  income: boolean;
  budget?: number | null;
}

export interface Holding {
  id: number;
  name: string;
  kind: HoldingKind;
  invested: number;
  currentValue: number;
  note: string;
  institution?: string | null;
  reference?: string | null;
  rate?: number | null;
  startDate?: string | null;
  maturityDate?: string | null;
  maturityValue?: number | null;
  units?: number | null;
  monthly?: number | null;
  risk?: string | null;
}

export interface Person {
  id: number;
  name: string;
  amount: number;
}

export interface NwPoint {
  day: string;
  value: number;
}

export interface SettingItem {
  name: string;
  value: string;
}

export interface WorkspacePayload {
  koshBackup: number;
  accounts: Account[];
  categories: Category[];
  holdings: Holding[];
  people: Person[];
  recurring: unknown[];
  rules: unknown[];
  points: NwPoint[];
  settings: SettingItem[];
}

export interface WorkspaceState {
  currency: CurrencySpec;
  updatedAt: number;
  meta: WorkspacePayload;
  txnsByMonth: Record<string, Txn[]>;
}

export const HOLDING_KINDS: Record<HoldingKind, { label: string; emoji: string; liability?: boolean }> = {
  FD: { label: 'Fixed deposit', emoji: '🏦' },
  EQUITY: { label: 'Stocks', emoji: '📈' },
  MUTUAL_FUND: { label: 'Mutual fund', emoji: '🥧' },
  GOLD: { label: 'Gold', emoji: '🪙' },
  RETIREMENT: { label: 'EPF / PPF / NPS', emoji: '🛡️' },
  REAL_ESTATE: { label: 'Property', emoji: '🏠' },
  CRYPTO: { label: 'Crypto', emoji: '🔗' },
  OTHER: { label: 'Other asset', emoji: '🔖' },
  LOAN: { label: 'Loan', emoji: '📉', liability: true },
};

export const CHART_COLORS = [
  '#C8F169',
  '#7AC7F8',
  '#F5B971',
  '#E98AA8',
  '#B39DDB',
  '#64D2B8',
  '#FFD57E',
  '#F27474',
];

/** Every amount on the site carries two decimals (₹20.00), so figures read uniformly. */
export function formatMoney(v: number, cur: CurrencySpec, hidden = false): string {
  if (hidden) return `${cur.symbol}••••••`;
  const abs = Math.abs(v);
  const formatted = new Intl.NumberFormat(cur.indianGrouping ? 'en-IN' : 'en-US', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(abs);
  return `${v < -0.005 ? '−' : ''}${cur.symbol}${formatted}`;
}

/** Escapes a CSV cell and neutralizes spreadsheet formula injection (CWE-1236). */
export function csvSafeCell(v: unknown): string {
  let s = v == null ? '' : String(v);
  if (/^[=+\-@\t\r]/.test(s)) s = `'${s}`;
  return `"${s.replace(/"/g, '""')}"`;
}

/** Compact amounts (₹1.08Cr, ₹1.80K, ₹512.00), also always with two decimals. */
export function formatShort(v: number, cur: CurrencySpec, hidden = false): string {
  if (hidden) return `${cur.symbol}•••`;
  const a = Math.abs(v);
  let body: string;
  if (cur.indianGrouping) {
    if (a >= 1e7) body = `${(a / 1e7).toFixed(2)}Cr`;
    else if (a >= 1e5) body = `${(a / 1e5).toFixed(2)}L`;
    else if (a >= 1e3) body = `${(a / 1e3).toFixed(2)}K`;
    else body = a.toFixed(2);
  } else {
    if (a >= 1e9) body = `${(a / 1e9).toFixed(2)}B`;
    else if (a >= 1e6) body = `${(a / 1e6).toFixed(2)}M`;
    else if (a >= 1e3) body = `${(a / 1e3).toFixed(2)}K`;
    else body = a.toFixed(2);
  }
  return `${v < -0.005 ? '−' : ''}${cur.symbol}${body}`;
}

export function monthKeyOf(ts: number): string {
  const d = new Date(ts);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

export function formatMonthLabel(monthKey: string): string {
  const [y, m] = monthKey.split('-').map(Number);
  return new Date(y, m - 1, 1).toLocaleDateString('en-US', { month: 'short', year: 'numeric' });
}

export function shiftMonth(monthKey: string, delta: number): string {
  const [y, m] = monthKey.split('-').map(Number);
  const d = new Date(y, m - 1 + delta, 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

export interface RedeemedHolding {
  holding: Holding;
  principal: number;
  redeemedAmount: number;
  gain: number;
  redeemedAt: number;
  creditedAccounts: string[];
  transactions: Txn[];
}

export function deriveWorkspace(ws: WorkspaceState) {
  const seenTxnKeys = new Set<string>();
  const allTxns = Object.values(ws.txnsByMonth)
    .flat()
    .sort((a, b) => b.timestamp - a.timestamp || b.id - a.id)
    .filter((t) => {
      const key = t.syncId ? `s:${t.syncId}` : `i:${t.id}`;
      if (seenTxnKeys.has(key)) return false;
      seenTxnKeys.add(key);
      return true;
    });

  const balances = new Map<number, number>();
  for (const a of ws.meta.accounts) balances.set(a.id, a.openingBalance || 0);
  const addBal = (id: number | null | undefined, delta: number) => {
    if (id != null && balances.has(id)) balances.set(id, (balances.get(id) || 0) + delta);
  };
  for (const t of allTxns) {
    if (t.type === 'EXPENSE') addBal(t.accountId, -t.amount);
    else if (t.type === 'INCOME') addBal(t.accountId, t.amount);
    else if (t.type === 'TRANSFER' && t.accountId !== t.toAccountId) {
      addBal(t.accountId, -t.amount);
      addBal(t.toAccountId, t.amount);
    }
  }

  const holdingDeltas = new Map<number, number>();
  const personDeltas = new Map<number, number>();
  for (const t of allTxns) {
    if (t.type !== 'TRANSFER') continue;
    if (t.holdingId != null) {
      const sign = t.category === 'Investment Redemption' ? -1 : 1;
      holdingDeltas.set(t.holdingId, (holdingDeltas.get(t.holdingId) || 0) + sign * t.amount);
    }
    if (t.personId != null) {
      const sign = t.category === 'Lending Settlement' ? -1 : 1;
      personDeltas.set(t.personId, (personDeltas.get(t.personId) || 0) + sign * t.amount);
    }
  }

  const holdings = ws.meta.holdings.map((h) => {
    const d = holdingDeltas.get(h.id) || 0;
    if (d === 0) return h;
    if (HOLDING_KINDS[h.kind]?.liability) {
      return { ...h, currentValue: Math.max(0, h.currentValue - d) };
    }
    return {
      ...h,
      invested: Math.max(0, h.invested + d),
      currentValue: Math.max(0, h.currentValue + d),
    };
  });

  const people = ws.meta.people.map((p) => ({
    ...p,
    amount: p.amount + (personDeltas.get(p.id) || 0),
  }));

  let assets = 0;
  let liabilities = 0;
  for (const a of ws.meta.accounts) {
    const b = balances.get(a.id) || 0;
    if (b >= 0) assets += b;
    else liabilities += -b;
  }
  for (const h of holdings) {
    if (HOLDING_KINDS[h.kind]?.liability) liabilities += Math.max(0, h.currentValue);
    else assets += Math.max(0, h.currentValue);
  }
  for (const p of people) {
    if (p.amount > 0) assets += p.amount;
    else if (p.amount < 0) liabilities += -p.amount;
  }

  const catEmoji = new Map<string, string>();
  for (const c of ws.meta.categories) catEmoji.set(c.name, c.emoji);
  const emojiOf = (cat: string) =>
    catEmoji.get(cat) ||
    (cat === 'Transfer'
      ? '🔁'
      : cat === 'Credit Card Payment'
      ? '💳'
      : cat === 'Lending' || cat === 'Lending Settlement'
      ? '🤝'
      : cat === 'Investment' || cat === 'Investment Redemption'
      ? '📈'
      : '🔖');

  const accountMap = new Map<number, Account>();
  for (const a of ws.meta.accounts) accountMap.set(a.id, a);

  const holdingTxns = new Map<number, Txn[]>();
  for (const t of allTxns) {
    if (t.type !== 'TRANSFER' || t.holdingId == null) continue;
    const list = holdingTxns.get(t.holdingId);
    if (list) list.push(t);
    else holdingTxns.set(t.holdingId, [t]);
  }

  const storedById = new Map<number, Holding>();
  for (const h of ws.meta.holdings) storedById.set(h.id, h);

  const isRedeemed = (h: Holding) =>
    !HOLDING_KINDS[h.kind]?.liability &&
    h.currentValue <= 0.005 &&
    (holdingTxns.get(h.id) || []).some((t) => t.category === 'Investment Redemption');

  const activeInvestments = holdings.filter((h) => !HOLDING_KINDS[h.kind]?.liability && !isRedeemed(h));

  const redeemedInvestments: RedeemedHolding[] = holdings
    .filter(isRedeemed)
    .map((h) => {
      const linked = holdingTxns.get(h.id) || [];
      const redemptions = linked.filter((t) => t.category === 'Investment Redemption');
      const addedIn = linked
        .filter((t) => t.category !== 'Investment Redemption')
        .reduce((s, t) => s + t.amount, 0);
      const baseInvested = storedById.get(h.id)?.invested || 0;
      const principal = Math.max(0, baseInvested + addedIn);
      const redeemedAmount = redemptions.reduce((s, t) => s + t.amount, 0);
      const gain = principal > 0 ? redeemedAmount - principal : 0;
      const redeemedAt = redemptions.reduce((m, t) => Math.max(m, t.timestamp), 0);
      const creditedAccounts = [
        ...new Set(
          redemptions
            .map((t) => (t.toAccountId != null ? accountMap.get(t.toAccountId)?.name : null))
            .filter((x): x is string => Boolean(x)),
        ),
      ];
      return {
        holding: h,
        principal,
        redeemedAmount,
        gain,
        redeemedAt,
        creditedAccounts,
        transactions: linked,
      };
    })
    .sort((a, b) => b.redeemedAt - a.redeemedAt);

  return {
    allTxns,
    balances,
    holdings,
    holdingDeltas,
    holdingTxns,
    activeInvestments,
    redeemedInvestments,
    people,
    assets,
    liabilities,
    netWorth: assets - liabilities,
    emojiOf,
    accountMap,
  };
}
