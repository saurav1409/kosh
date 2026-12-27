import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  createUserWithEmailAndPassword,
  onAuthStateChanged,
  sendPasswordResetEmail,
  signInWithEmailAndPassword,
  signInWithPopup,
  signOut,
  User,
} from 'firebase/auth';
import {
  CalendarDays,
  Check,
  ChevronLeft,
  ChevronRight,
  Download,
  Eye,
  EyeOff,
  Home,
  Lock,
  LogOut,
  Moon,
  Pencil,
  PieChart,
  Plus,
  Receipt,
  Settings,
  ShieldCheck,
  Sun,
  Trash2,
  Wallet,
  X,
} from 'lucide-react';
import { auth, googleProvider } from './firebase';
import { ActivityFilter, ActivityPage, EMPTY_ACTIVITY_FILTER } from './ActivityPage';
import { CalendarPage } from './CalendarPage';
import { InsightsPage } from './InsightsPage';
import { OverviewPage } from './OverviewPage';
import { SettingsPage } from './SettingsPage';
import { VaultPage } from './VaultPage';
import { StatementPage } from './StatementPage';
import { saveMonthTxns, saveVaultItems, saveWorkspaceMeta, subscribeVault, subscribeWorkspaces } from './sync';
import { parseVaultPayload, VaultItem } from './vaultTypes';
import { VaultUnlock } from './VaultUnlock';
import { isSealed, open as openVault, saltOf, sameSalt, VaultKey } from './vaultCrypto';
import {
  addMonthsIso,
  daysUntilExpiry,
  deleteReceiptFile,
  downloadReceiptFile,
  EMPTY_WARRANTY,
  formatBytes,
  isWarrantyEmpty,
  parseWarranty,
  prepareReceiptFile,
  ReceiptAttachment,
  serializeWarranty,
  uploadReceiptFile,
  WarrantyInfo,
  warrantyShortBadge,
} from './warranty';

/** Same transaction: by the sync id every device shares, or by row id for older records without one. */
const sameTxn = (a: Txn, b: Txn) => (a.syncId && b.syncId ? a.syncId === b.syncId : a.id === b.id);
import {
  Account,
  AccountType,
  Category,
  CHART_COLORS,
  deriveWorkspace,
  formatMoney,
  formatMonthLabel,
  formatShort,
  HOLDING_KINDS,
  Holding,
  HoldingKind,
  monthKeyOf,
  shiftMonth,
  Txn,
  TxnType,
  WorkspaceState,
} from './types';

type Page = 'overview' | 'activity' | 'calendar' | 'insights' | 'wealth' | 'vault' | 'settings';

export default function App() {
  const [user, setUser] = useState<User | null>(null);
  const [authReady, setAuthReady] = useState(false);
  const [theme, setTheme] = useState<'dark' | 'light'>(
    () => (localStorage.getItem('kosh.web.theme') as 'dark' | 'light') || 'dark',
  );
  const [hidden, setHidden] = useState(false);
  const [workspaces, setWorkspaces] = useState<Record<string, WorkspaceState>>({});
  const [vaultItems, setVaultItems] = useState<VaultItem[]>([]);
  const [vaultUpdatedAt, setVaultUpdatedAt] = useState<number>(0);
  const [vaultPayload, setVaultPayload] = useState<string | null>(null);
  const [vaultKey, setVaultKey] = useState<VaultKey | null>(null);
  const [vaultOpen, setVaultOpen] = useState(false);
  const [activeCode, setActiveCode] = useState<string>('INR');
  const [page, setPageRaw] = useState<Page>('overview');
  // The account whose statement is open, shown in place of the current page until you leave it.
  const [statementId, setStatementId] = useState<number | null>(null);
  const setPage = (p: Page) => {
    setStatementId(null);
    setPageRaw(p);
  };
  const [month, setMonth] = useState<string>(() => monthKeyOf(Date.now()));
  const [query, setQuery] = useState('');
  const [typeFilter, setTypeFilter] = useState<'ALL' | TxnType>('ALL');
  const [activityFilter, setActivityFilter] = useState<ActivityFilter>(EMPTY_ACTIVITY_FILTER);
  const [editingTxn, setEditingTxn] = useState<Txn | { newDate?: string } | null>(null);
  const [editingAccount, setEditingAccount] = useState<Account | 'new' | null>(null);
  const [editingHolding, setEditingHolding] = useState<Holding | 'new' | null>(null);
  const [redeemingHolding, setRedeemingHolding] = useState<Holding | null>(null);
  const [toast, setToast] = useState<string | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (toastTimerRef.current != null) window.clearTimeout(toastTimerRef.current);
    };
  }, []);

  useEffect(() => {
    document.documentElement.setAttribute('data-theme', theme);
    localStorage.setItem('kosh.web.theme', theme);
  }, [theme]);

  useEffect(() => {
    return onAuthStateChanged(auth, (u) => {
      setUser(u);
      setAuthReady(true);
    });
  }, []);

  useEffect(() => {
    if (!user) {
      setWorkspaces({});
      setVaultItems([]);
      setVaultUpdatedAt(0);
      setVaultPayload(null);
      setVaultKey(null);
      return;
    }
    const unsubWs = subscribeWorkspaces(user.uid, (next) => {
      setWorkspaces(next);
      setActiveCode((prev) => (next[prev] ? prev : Object.keys(next)[0] || 'INR'));
    });
    const unsubVault = subscribeVault(user.uid, (payload, updatedAt) => {
      setVaultPayload(payload);
      setVaultUpdatedAt(updatedAt);
    });
    return () => {
      unsubWs();
      unsubVault();
    };
  }, [user]);

  // Opens the vault document with the key held in this tab. A vault sealed under a different passphrase
  // (changed on the phone) asks for the passphrase again.
  useEffect(() => {
    let cancelled = false;
    (async () => {
      if (!vaultPayload) {
        setVaultItems([]);
        setVaultOpen(!!vaultKey);
        return;
      }
      if (!isSealed(vaultPayload)) {
        // Unencrypted copy from an older app version: readable, and sealed on the next save.
        try { setVaultItems(parseVaultPayload(vaultPayload)); } catch { setVaultItems([]); }
        setVaultOpen(!!vaultKey);
        return;
      }
      if (!vaultKey || !sameSalt(vaultKey.salt, saltOf(vaultPayload))) {
        if (vaultKey) setVaultKey(null);
        setVaultItems([]);
        setVaultOpen(false);
        return;
      }
      try {
        const items = parseVaultPayload(await openVault(vaultPayload, vaultKey));
        if (!cancelled) { setVaultItems(items); setVaultOpen(true); }
      } catch {
        if (!cancelled) { setVaultKey(null); setVaultItems([]); setVaultOpen(false); }
      }
    })();
    return () => { cancelled = true; };
  }, [vaultPayload, vaultKey]);

  // Auto-lock the unlocked vault after 10 minutes of inactivity in this tab (including backgrounded tabs).
  useEffect(() => {
    if (!vaultKey) return;
    const IDLE_MS = 10 * 60 * 1000;
    let lastActiveAt = Date.now();
    const lockExpired = () => {
      setVaultKey(null);
      setVaultItems([]);
      setVaultOpen(false);
      showToast('Vault auto-locked after 10 minutes of inactivity');
    };
    let timer = window.setTimeout(lockExpired, IDLE_MS);
    const reset = () => {
      lastActiveAt = Date.now();
      window.clearTimeout(timer);
      timer = window.setTimeout(lockExpired, IDLE_MS);
    };
    const onVisibility = () => {
      if (document.visibilityState === 'visible' && Date.now() - lastActiveAt >= IDLE_MS) {
        window.clearTimeout(timer);
        lockExpired();
      }
    };
    const events: (keyof WindowEventMap)[] = ['mousemove', 'keydown', 'pointerdown', 'scroll'];
    events.forEach((ev) => window.addEventListener(ev, reset, { passive: true }));
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      window.clearTimeout(timer);
      events.forEach((ev) => window.removeEventListener(ev, reset));
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [vaultKey]);

  const lockVaultNow = () => {
    setVaultKey(null);
    setVaultItems([]);
    setVaultOpen(false);
    showToast('Vault locked');
  };

  const showToast = (msg: string) => {
    setToast(msg);
    if (toastTimerRef.current != null) window.clearTimeout(toastTimerRef.current);
    toastTimerRef.current = window.setTimeout(() => {
      toastTimerRef.current = null;
      setToast(null);
    }, 2800);
  };

  if (!authReady) {
    return (
      <div className="auth-shell">
        <div className="dim">Loading Kosh…</div>
      </div>
    );
  }

  if (!user) {
    return <AuthScreen />;
  }

  const codes = Object.keys(workspaces);
  const ws = workspaces[activeCode];

  return (
    <div className="layout">
      <aside className="sidebar">
        <div style={{ display: 'flex', alignItems: 'center', gap: 12, padding: '4px 6px' }}>
          <div className="brand-dot">K</div>
          <div>
            <div style={{ fontWeight: 700, fontSize: 16 }}>Kosh</div>
            <div className="dim" style={{ fontSize: 12 }}>
              Desktop Sync
            </div>
          </div>
        </div>

        {codes.length > 0 && (
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
            {codes.map((c) => {
              const spec = workspaces[c].currency;
              return (
                <button
                  key={c}
                  className={`chip ${c === activeCode ? 'active' : ''}`}
                  onClick={() => {
                    setActiveCode(c);
                    setStatementId(null);
                    setQuery('');
                    setTypeFilter('ALL');
                    setActivityFilter(EMPTY_ACTIVITY_FILTER);
                  }}
                >
                  {spec.symbol} {spec.code}
                </button>
              );
            })}
          </div>
        )}

        <nav style={{ display: 'flex', flexDirection: 'column', gap: 4, flex: 1 }}>
          <button className={`nav-btn ${page === 'overview' ? 'active' : ''}`} onClick={() => setPage('overview')}>
            <Home size={18} /> Overview
          </button>
          <button className={`nav-btn ${page === 'activity' ? 'active' : ''}`} onClick={() => setPage('activity')}>
            <Receipt size={18} /> Activity
          </button>
          <button className={`nav-btn ${page === 'calendar' ? 'active' : ''}`} onClick={() => setPage('calendar')}>
            <CalendarDays size={18} /> Calendar
          </button>
          <button className={`nav-btn ${page === 'insights' ? 'active' : ''}`} onClick={() => setPage('insights')}>
            <PieChart size={18} /> Insights
          </button>
          <button className={`nav-btn ${page === 'wealth' ? 'active' : ''}`} onClick={() => setPage('wealth')}>
            <Wallet size={18} /> Wealth & Investments
          </button>
          <button className={`nav-btn ${page === 'vault' ? 'active' : ''}`} onClick={() => setPage('vault')}>
            <ShieldCheck size={18} /> Secure Vault
            {vaultItems.length > 0 && (
              <span
                style={{
                  marginLeft: 'auto',
                  fontSize: 11,
                  fontWeight: 700,
                  padding: '2px 7px',
                  borderRadius: 999,
                  background: 'var(--surface-hi)',
                  color: 'var(--dim)',
                }}
              >
                {vaultItems.length}
              </span>
            )}
          </button>
          <button className={`nav-btn ${page === 'settings' ? 'active' : ''}`} onClick={() => setPage('settings')}>
            <Settings size={18} /> Settings
          </button>
        </nav>

        {ws && (
          <button className="btn btn-primary" onClick={() => setEditingTxn({})}>
            <Plus size={17} /> Add transaction
          </button>
        )}

        <div className="divider" />

        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          <div style={{ display: 'flex', gap: 8 }}>
            <button
              className="btn btn-ghost"
              style={{ flex: 1, padding: '8px 10px' }}
              onClick={() => setHidden((h) => !h)}
              title="Toggle privacy mode"
            >
              {hidden ? <EyeOff size={16} /> : <Eye size={16} />}
            </button>
            <button
              className="btn btn-ghost"
              style={{ flex: 1, padding: '8px 10px' }}
              onClick={() => setTheme((t) => (t === 'dark' ? 'light' : 'dark'))}
              title="Toggle theme"
            >
              {theme === 'dark' ? <Sun size={16} /> : <Moon size={16} />}
            </button>
            {vaultKey && vaultOpen && (
              <button
                className="btn btn-ghost"
                style={{ flex: 1, padding: '8px 10px', color: 'var(--accent)' }}
                onClick={lockVaultNow}
                title="Lock vault now"
              >
                <Lock size={16} />
              </button>
            )}
          </div>
          <div className="dim" style={{ fontSize: 12, padding: '0 4px', overflow: 'hidden', textOverflow: 'ellipsis' }}>
            {user.email}
          </div>
          <button className="nav-btn" onClick={() => signOut(auth)}>
            <LogOut size={16} /> Sign out
          </button>
        </div>
      </aside>

      <main className="main">
        {page === 'vault' && (!vaultKey || !vaultOpen) ? (
          <VaultUnlock payload={vaultPayload} onKey={setVaultKey} />
        ) : page === 'vault' && vaultKey ? (
          <VaultPage
            items={vaultItems}
            updatedAt={vaultUpdatedAt}
            hidden={hidden}
            onSaveAll={async (next, msg) => {
              await saveVaultItems(user.uid, next, vaultKey);
              if (msg) showToast(msg);
            }}
            onToast={showToast}
          />
        ) : !ws ? (
          <div className="panel" style={{ maxWidth: 520, margin: '48px auto', textAlign: 'center', padding: 36 }}>
            <h2 style={{ margin: '0 0 10px' }}>Waiting for your phone to sync</h2>
            <p className="dim" style={{ lineHeight: 1.6 }}>
              Open <strong>Kosh</strong> on your phone → <strong>Settings → Desktop Web Sync</strong>, sign in with{' '}
              <strong>{user.email}</strong>, and tap <strong>Sync now</strong>. Your data will appear here automatically.
            </p>
          </div>
        ) : (
          <WorkspaceView
            uid={user.uid}
            userEmail={user.email}
            ws={ws}
            page={page}
            onPage={setPage}
            statementId={statementId}
            onOpenStatement={setStatementId}
            month={month}
            onMonth={setMonth}
            query={query}
            onQuery={setQuery}
            typeFilter={typeFilter}
            onTypeFilter={setTypeFilter}
            activityFilter={activityFilter}
            onActivityFilter={setActivityFilter}
            theme={theme}
            onTheme={setTheme}
            hidden={hidden}
            onToggleHidden={() => setHidden((h) => !h)}
            onEditTxn={(t) => setEditingTxn(t)}
            onAddTxn={(defaultDate) => setEditingTxn({ newDate: defaultDate })}
            onEditAccount={(a) => setEditingAccount(a)}
            onAddAccount={() => setEditingAccount('new')}
            onEditHolding={(h) => setEditingHolding(h)}
            onAddHolding={() => setEditingHolding('new')}
            onRedeemHolding={(h) => setRedeemingHolding(h)}
            onSaveHoldingsBulk={async (updatedMap) => {
              const dWs = deriveWorkspace(ws);
              const deltas = dWs.holdingDeltas;
              const derivedById = new Map(dWs.holdings.map((h) => [h.id, h]));
              const nextHoldings = ws.meta.holdings.map((h) => {
                const edited = updatedMap[h.id];
                if (!edited) return h;
                const prevDerived = derivedById.get(h.id);
                const d = deltas.get(h.id) || 0;
                const isLoan = Boolean(HOLDING_KINDS[edited.kind]?.liability);
                const invUnchanged = prevDerived != null && edited.invested === prevDerived.invested;
                const valUnchanged = prevDerived != null && edited.currentValue === prevDerived.currentValue;
                const storedInvested = invUnchanged
                  ? h.invested
                  : isLoan
                  ? Math.max(0, edited.invested)
                  : Math.max(0, Number((edited.invested - d).toFixed(2)));
                const storedValue = valUnchanged
                  ? h.currentValue
                  : isLoan
                  ? Math.max(0, Number((edited.currentValue + d).toFixed(2)))
                  : Math.max(0, Number((edited.currentValue - d).toFixed(2)));
                return {
                  ...edited,
                  invested: storedInvested,
                  currentValue: storedValue,
                };
              });
              await saveWorkspaceMeta(user.uid, ws.currency, { ...ws.meta, holdings: nextHoldings });
              const n = Object.keys(updatedMap).length;
              showToast(`Saved ${n} ${n === 1 ? 'investment' : 'investments'} & synced`);
            }}
            onToast={showToast}
            onSaveCategory={async (nextCat, prevName) => {
              const renamed = prevName !== null && prevName !== nextCat.name;
              const nextCategories =
                prevName === null
                  ? [...ws.meta.categories, nextCat]
                  : ws.meta.categories.map((c) => (c.name === prevName ? nextCat : c));

              const replaceCatInList = (items: unknown[]) =>
                !renamed
                  ? items
                  : items.map((item) =>
                      item && typeof item === 'object' && (item as { category?: unknown }).category === prevName
                        ? { ...(item as Record<string, unknown>), category: nextCat.name }
                        : item,
                    );

              if (renamed && prevName) {
                const updates: Promise<void>[] = [];
                for (const [mKey, txns] of Object.entries(ws.txnsByMonth)) {
                  if (txns.some((t) => t.category === prevName)) {
                    const updated = txns.map((t) =>
                      t.category === prevName ? { ...t, category: nextCat.name } : t,
                    );
                    updates.push(saveMonthTxns(user.uid, ws.currency.code, mKey, updated));
                  }
                }
                await Promise.all(updates);
              }

              await saveWorkspaceMeta(user.uid, ws.currency, {
                ...ws.meta,
                categories: nextCategories,
                rules: replaceCatInList(ws.meta.rules),
                recurring: replaceCatInList(ws.meta.recurring),
              });
              showToast('Category saved & synced to phone');
            }}
            onDeleteCategory={async (cat) => {
              const fallback = cat.income ? 'Other Income' : 'Other';
              const updates: Promise<void>[] = [];
              for (const [mKey, txns] of Object.entries(ws.txnsByMonth)) {
                if (txns.some((t) => t.category === cat.name)) {
                  const updated = txns.map((t) =>
                    t.category === cat.name ? { ...t, category: fallback } : t,
                  );
                  updates.push(saveMonthTxns(user.uid, ws.currency.code, mKey, updated));
                }
              }
              await Promise.all(updates);

              const replaceCatInList = (items: unknown[]) =>
                items.map((item) =>
                  item && typeof item === 'object' && (item as { category?: unknown }).category === cat.name
                    ? { ...(item as Record<string, unknown>), category: fallback }
                    : item,
                );

              const remaining = ws.meta.categories.filter((c) => c.name !== cat.name);
              const nextCategories = remaining.some((c) => c.name === fallback)
                ? remaining
                : [...remaining, { name: fallback, emoji: '🔖', income: cat.income, budget: null }];

              await saveWorkspaceMeta(user.uid, ws.currency, {
                ...ws.meta,
                categories: nextCategories,
                rules: replaceCatInList(ws.meta.rules),
                recurring: replaceCatInList(ws.meta.recurring),
              });
              showToast(`Deleted "${cat.name}" & synced to phone`);
            }}
          />
        )}
      </main>

      {ws && editingTxn && (
        <TxnModal
          uid={user.uid}
          ws={ws}
          initial={'id' in editingTxn ? editingTxn : null}
          defaultDate={'id' in editingTxn ? undefined : editingTxn.newDate}
          onClose={() => setEditingTxn(null)}
          onSave={async (txn, oldMonth) => {
            const newMonth = monthKeyOf(txn.timestamp);
            if (oldMonth && oldMonth !== newMonth) {
              const oldList = (ws.txnsByMonth[oldMonth] || []).filter((x) => !sameTxn(x, txn));
              await saveMonthTxns(user.uid, ws.currency.code, oldMonth, oldList);
            }
            const curList = (ws.txnsByMonth[newMonth] || []).filter((x) => !sameTxn(x, txn));
            await saveMonthTxns(user.uid, ws.currency.code, newMonth, [txn, ...curList]);
            setEditingTxn(null);
            showToast('Saved & synced to phone');
          }}
          onDelete={async (txn) => {
            const mKey = monthKeyOf(txn.timestamp);
            const nextList = (ws.txnsByMonth[mKey] || []).filter((x) => !sameTxn(x, txn));
            await saveMonthTxns(user.uid, ws.currency.code, mKey, nextList);
            const w = parseWarranty(txn.warranty);
            if (w?.attachments.length) {
              w.attachments.forEach((a) => void deleteReceiptFile(user.uid, a.id));
            }
            setEditingTxn(null);
            showToast('Deleted & synced to phone');
          }}
        />
      )}

      {ws && editingAccount && (
        <AccountModal
          ws={ws}
          initial={editingAccount === 'new' ? null : editingAccount}
          onClose={() => setEditingAccount(null)}
          onSave={async (account) => {
            const exists = ws.meta.accounts.some((a) => a.id === account.id);
            const nextAccounts = exists
              ? ws.meta.accounts.map((a) => (a.id === account.id ? account : a))
              : [...ws.meta.accounts, account];
            await saveWorkspaceMeta(user.uid, ws.currency, { ...ws.meta, accounts: nextAccounts });
            setEditingAccount(null);
            showToast('Account saved & synced to phone');
          }}
          onDelete={async (account) => {
            const updates: Promise<void>[] = [];
            for (const [mKey, txns] of Object.entries(ws.txnsByMonth)) {
              if (txns.some((t) => t.accountId === account.id || t.toAccountId === account.id)) {
                const updated = txns.map((t) =>
                  t.accountId === account.id || t.toAccountId === account.id
                    ? {
                        ...t,
                        accountId: t.accountId === account.id ? null : t.accountId,
                        toAccountId: t.toAccountId === account.id ? null : t.toAccountId,
                      }
                    : t,
                );
                updates.push(saveMonthTxns(user.uid, ws.currency.code, mKey, updated));
              }
            }
            await Promise.all(updates);

            const detachFromList = (items: unknown[]) =>
              items.map((item) => {
                if (!item || typeof item !== 'object') return item;
                const obj = item as Record<string, unknown>;
                if (obj.accountId !== account.id && obj.toAccountId !== account.id) return item;
                return {
                  ...obj,
                  ...(obj.accountId === account.id ? { accountId: null } : {}),
                  ...(obj.toAccountId === account.id ? { toAccountId: null } : {}),
                };
              });

            const nextAccounts = ws.meta.accounts.filter((a) => a.id !== account.id);
            await saveWorkspaceMeta(user.uid, ws.currency, {
              ...ws.meta,
              accounts: nextAccounts,
              rules: detachFromList(ws.meta.rules),
              recurring: detachFromList(ws.meta.recurring),
            });
            if (statementId === account.id) setStatementId(null);
            setEditingAccount(null);
            showToast(`Deleted "${account.name}" & synced to phone`);
          }}
        />
      )}

      {ws && editingHolding && (
        <HoldingModal
          ws={ws}
          initial={editingHolding === 'new' ? null : editingHolding}
          onClose={() => setEditingHolding(null)}
          onRedeem={
            editingHolding !== 'new' && !HOLDING_KINDS[editingHolding.kind]?.liability && editingHolding.currentValue > 0
              ? () => {
                  const target = editingHolding;
                  setEditingHolding(null);
                  setRedeemingHolding(target);
                }
              : undefined
          }
          onSave={async (holding) => {
            const exists = ws.meta.holdings.some((h) => h.id === holding.id);
            const nextHoldings = exists
              ? ws.meta.holdings.map((h) => (h.id === holding.id ? holding : h))
              : [...ws.meta.holdings, holding];
            await saveWorkspaceMeta(user.uid, ws.currency, { ...ws.meta, holdings: nextHoldings });
            setEditingHolding(null);
            showToast('Investment saved & synced');
          }}
          onDelete={async (holding) => {
            const list = ws.meta.holdings.filter((h) => h.id !== holding.id);
            await saveWorkspaceMeta(user.uid, ws.currency, { ...ws.meta, holdings: list });
            setEditingHolding(null);
            showToast('Investment removed & synced');
          }}
        />
      )}

      {ws && redeemingHolding && (
        <RedeemHoldingModal
          ws={ws}
          holding={redeemingHolding}
          onClose={() => setRedeemingHolding(null)}
          onRedeem={async (txn, accName) => {
            const mKey = monthKeyOf(txn.timestamp);
            const curList = (ws.txnsByMonth[mKey] || []).filter((x) => !sameTxn(x, txn));
            await saveMonthTxns(user.uid, ws.currency.code, mKey, [txn, ...curList]);
            setRedeemingHolding(null);
            showToast(`Redeemed to ${accName} & synced to phone`);
          }}
        />
      )}

      {toast && (
        <div
          className="no-print"
          style={{
            position: 'fixed',
            bottom: 28,
            right: 28,
            maxWidth: 'calc(100vw - 32px)',
            background: 'var(--surface-solid)',
            backdropFilter: 'blur(24px) saturate(180%)',
            WebkitBackdropFilter: 'blur(24px) saturate(180%)',
            border: '1px solid var(--line-strong)',
            boxShadow: 'var(--shadow-modal)',
            color: 'var(--text)',
            padding: '12px 20px',
            borderRadius: 999,
            fontSize: 13.5,
            fontWeight: 500,
            letterSpacing: '-0.01em',
            zIndex: 60,
          }}
        >
          {toast}
        </div>
      )}
    </div>
  );
}

function AuthScreen() {
  const [mode, setMode] = useState<'in' | 'up'>('in');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [info, setInfo] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setInfo(null);
    try {
      if (mode === 'in') await signInWithEmailAndPassword(auth, email.trim(), password);
      else await createUserWithEmailAndPassword(auth, email.trim(), password);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Authentication failed');
    } finally {
      setBusy(false);
    }
  };

  const resetPassword = async () => {
    if (!email.trim() || !email.includes('@')) {
      setError('Enter your email address first, then click Forgot password.');
      return;
    }
    setBusy(true);
    setError(null);
    setInfo(null);
    try {
      await sendPasswordResetEmail(auth, email.trim());
      setInfo(`Password reset link sent to ${email.trim()}. Check your inbox (and spam folder).`);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Could not send reset email');
    } finally {
      setBusy(false);
    }
  };

  const googleSignIn = async () => {
    setBusy(true);
    setError(null);
    try {
      await signInWithPopup(auth, googleProvider);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Google sign-in failed');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="auth-shell">
      <form className="auth-card" onSubmit={submit}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
          <div className="brand-dot">K</div>
          <div>
            <div style={{ fontSize: 20, fontWeight: 700 }}>Kosh Desktop</div>
            <div className="dim" style={{ fontSize: 13 }}>
              Net worth & expense tracker
            </div>
          </div>
        </div>
        <p className="dim" style={{ fontSize: 13, margin: '4px 0 0', lineHeight: 1.5 }}>
          Sign in with the same account you connected in the Kosh Android app.
        </p>
        <div style={{ display: 'flex', gap: 8 }}>
          <button
            type="button"
            className={`chip ${mode === 'in' ? 'active' : ''}`}
            onClick={() => {
              setMode('in');
              setError(null);
              setInfo(null);
            }}
          >
            Sign in
          </button>
          <button
            type="button"
            className={`chip ${mode === 'up' ? 'active' : ''}`}
            onClick={() => {
              setMode('up');
              setError(null);
              setInfo(null);
            }}
          >
            Create account
          </button>
        </div>
        <input
          className="input"
          type="email"
          aria-label="Email address"
          autoComplete="email"
          placeholder="Email address"
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          required
        />
        <input
          className="input"
          type="password"
          aria-label="Password"
          autoComplete={mode === 'in' ? 'current-password' : 'new-password'}
          placeholder="Password (6+ characters)"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          minLength={6}
          required
        />
        {error && (
          <div className="neg" style={{ fontSize: 13 }}>
            {error}
          </div>
        )}
        {info && (
          <div className="pos" style={{ fontSize: 13 }}>
            {info}
          </div>
        )}
        <button className="btn btn-primary" type="submit" disabled={busy}>
          {busy ? 'Please wait…' : mode === 'in' ? 'Sign in' : 'Create account'}
        </button>
        {mode === 'in' && (
          <button
            type="button"
            className="btn btn-ghost"
            style={{ border: 'none', background: 'transparent', color: 'var(--dim)', padding: '4px 8px', fontSize: 13 }}
            onClick={resetPassword}
            disabled={busy}
          >
            Forgot password? Send reset email
          </button>
        )}
        <div className="divider" />
        <button type="button" className="btn btn-ghost" onClick={googleSignIn} disabled={busy}>
          Continue with Google
        </button>
      </form>
    </div>
  );
}

function WorkspaceView({
  userEmail,
  ws,
  page,
  onPage,
  month,
  onMonth,
  query,
  onQuery,
  typeFilter,
  onTypeFilter,
  activityFilter,
  onActivityFilter,
  theme,
  onTheme,
  hidden,
  onToggleHidden,
  onEditTxn,
  onAddTxn,
  onEditAccount,
  onAddAccount,
  onEditHolding,
  onAddHolding,
  onRedeemHolding,
  onSaveHoldingsBulk,
  onSaveCategory,
  onDeleteCategory,
  onToast,
  statementId,
  onOpenStatement,
}: {
  uid: string;
  userEmail: string | null;
  ws: WorkspaceState;
  page: Page;
  onPage: (p: Page) => void;
  month: string;
  onMonth: (m: string) => void;
  query: string;
  onQuery: (q: string) => void;
  typeFilter: 'ALL' | TxnType;
  onTypeFilter: (t: 'ALL' | TxnType) => void;
  activityFilter: ActivityFilter;
  onActivityFilter: (f: ActivityFilter) => void;
  theme: 'dark' | 'light';
  onTheme: (t: 'dark' | 'light') => void;
  hidden: boolean;
  onToggleHidden: () => void;
  onEditTxn: (t: Txn) => void;
  onAddTxn: (defaultDate?: string) => void;
  onEditAccount: (a: Account) => void;
  onAddAccount: () => void;
  onEditHolding: (h: Holding) => void;
  onAddHolding: () => void;
  onRedeemHolding: (h: Holding) => void;
  onSaveHoldingsBulk: (updated: Record<number, Holding>) => Promise<void>;
  onSaveCategory: (cat: Category, prevName: string | null) => Promise<void>;
  onDeleteCategory: (cat: Category) => Promise<void>;
  onToast: (msg: string) => void;
  statementId: number | null;
  onOpenStatement: (id: number | null) => void;
}) {
  const cur = ws.currency;
  const derived = useMemo(() => deriveWorkspace(ws), [ws]);
  const currentMonthKey = monthKeyOf(Date.now());

  const [invTab, setInvTab] = useState<'active' | 'redeemed'>('active');
  const [invKindFilter, setInvKindFilter] = useState<'ALL' | HoldingKind>('ALL');
  const [quickEdit, setQuickEdit] = useState(false);
  const [invDrafts, setInvDrafts] = useState<Record<number, Holding>>({});
  const [savingBulk, setSavingBulk] = useState(false);

  useEffect(() => {
    setInvTab('active');
    setInvKindFilter('ALL');
    setQuickEdit(false);
    setInvDrafts({});
  }, [ws.currency.code]);

  const [invSort, setInvSort] = useState<{
    col: 'name' | 'kind' | 'institution' | 'reference' | 'invested' | 'currentValue' | 'rate' | 'maturityDate';
    dir: 'asc' | 'desc';
  }>({ col: 'currentValue', dir: 'desc' });

  const toggleSort = (col: typeof invSort.col) => {
    setInvSort((prev) => {
      if (prev.col === col) return { col, dir: prev.dir === 'asc' ? 'desc' : 'asc' };
      const numeric = col === 'invested' || col === 'currentValue' || col === 'rate';
      return { col, dir: numeric ? 'desc' : 'asc' };
    });
  };

  const allInvestments = derived.activeInvestments;
  const redeemedInvestments = derived.redeemedInvestments;

  const invKindsPresent = useMemo(() => {
    const counts = new Map<HoldingKind, number>();
    for (const h of allInvestments) counts.set(h.kind, (counts.get(h.kind) || 0) + 1);
    return [...counts.entries()].sort((a, b) => b[1] - a[1]);
  }, [allInvestments]);

  const investments = useMemo(() => {
    const raw = invKindFilter === 'ALL' ? allInvestments : allInvestments.filter((h) => h.kind === invKindFilter);
    const mult = invSort.dir === 'asc' ? 1 : -1;
    return [...raw].sort((a, b) => {
      const cmpStr = (x?: string | null, y?: string | null) => {
        const ax = (x || '').trim();
        const by = (y || '').trim();
        if (!ax && !by) return 0;
        if (!ax) return 1;
        if (!by) return -1;
        return ax.localeCompare(by, undefined, { sensitivity: 'base', numeric: true }) * mult;
      };
      const cmpNum = (x?: number | null, y?: number | null) => {
        if (x == null && y == null) return 0;
        if (x == null) return 1;
        if (y == null) return -1;
        return (x - y) * mult;
      };
      switch (invSort.col) {
        case 'name':
          return cmpStr(a.name, b.name);
        case 'kind':
          return cmpStr(HOLDING_KINDS[a.kind]?.label || a.kind, HOLDING_KINDS[b.kind]?.label || b.kind);
        case 'institution':
          return cmpStr(a.institution, b.institution);
        case 'reference':
          return cmpStr(a.reference, b.reference);
        case 'invested':
          return cmpNum(a.invested, b.invested);
        case 'currentValue':
          return cmpNum(a.currentValue, b.currentValue);
        case 'rate':
          return cmpNum(a.rate, b.rate);
        case 'maturityDate':
          return cmpStr(a.maturityDate, b.maturityDate);
      }
    });
  }, [allInvestments, invKindFilter, invSort]);

  const monthHeader = (title: string, showMonth = true) => (
    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 20, gap: 12, flexWrap: 'wrap' }}>
      <h1 style={{ margin: 0, fontSize: 26, fontWeight: 700 }}>{title}</h1>
      {showMonth && (
        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
          <button className="btn btn-ghost" style={{ padding: '7px 10px' }} onClick={() => onMonth(shiftMonth(month, -1))}>
            <ChevronLeft size={16} />
          </button>
          <span style={{ minWidth: 92, textAlign: 'center', fontWeight: 600 }}>{formatMonthLabel(month)}</span>
          <button
            className="btn btn-ghost"
            style={{ padding: '7px 10px', opacity: month >= currentMonthKey ? 0.35 : 1 }}
            disabled={month >= currentMonthKey}
            onClick={() => onMonth(shiftMonth(month, 1))}
          >
            <ChevronRight size={16} />
          </button>
        </div>
      )}
    </div>
  );

  const statementAccount = statementId != null ? derived.accountMap.get(statementId) : undefined;
  if (statementAccount) {
    return (
      <StatementPage
        key={statementAccount.id}
        ws={ws}
        derived={derived}
        account={statementAccount}
        hidden={hidden}
        onBack={() => onOpenStatement(null)}
        onEditAccount={onEditAccount}
        onEditTxn={onEditTxn}
      />
    );
  }

  if (page === 'overview') {
    return (
      <OverviewPage
        ws={ws}
        derived={derived}
        month={month}
        hidden={hidden}
        header={monthHeader(`Overview · ${cur.code}`)}
        onEditTxn={onEditTxn}
        onOpenAccount={(a) => onOpenStatement(a.id)}
        onNavigate={(nextPage) => onPage(nextPage)}
        onViewIncome={() => {
          onQuery('');
          onActivityFilter(EMPTY_ACTIVITY_FILTER);
          onTypeFilter('INCOME');
          onPage('activity');
        }}
        onFilterCategory={(cat) => {
          const [y, m] = month.split('-').map(Number);
          const lastDay = new Date(y, m, 0).getDate();
          const fromDate = `${y}-${String(m).padStart(2, '0')}-01`;
          const toDate = `${y}-${String(m).padStart(2, '0')}-${String(lastDay).padStart(2, '0')}`;
          onQuery('');
          onTypeFilter('EXPENSE');
          onActivityFilter({
            ...EMPTY_ACTIVITY_FILTER,
            categories: [cat],
            fromDate,
            toDate,
          });
          onPage('activity');
        }}
      />
    );
  }

  if (page === 'activity') {
    return (
      <ActivityPage
        ws={ws}
        derived={derived}
        month={month}
        query={query}
        onQuery={onQuery}
        typeFilter={typeFilter}
        onTypeFilter={onTypeFilter}
        filter={activityFilter}
        onFilter={onActivityFilter}
        hidden={hidden}
        renderHeader={(showMonth) => monthHeader('Activity', showMonth)}
        onEditTxn={onEditTxn}
        onAddTxn={onAddTxn}
      />
    );
  }

  if (page === 'calendar') {
    return (
      <CalendarPage
        ws={ws}
        derived={derived}
        month={month}
        onMonth={onMonth}
        hidden={hidden}
        header={monthHeader('Calendar')}
        onEditTxn={onEditTxn}
        onAddTxn={onAddTxn}
      />
    );
  }

  if (page === 'insights') {
    return (
      <InsightsPage
        ws={ws}
        derived={derived}
        month={month}
        hidden={hidden}
        header={monthHeader('Insights')}
        onEditTxn={onEditTxn}
      />
    );
  }

  if (page === 'settings') {
    return (
      <SettingsPage
        ws={ws}
        derived={derived}
        userEmail={userEmail}
        theme={theme}
        onTheme={onTheme}
        hidden={hidden}
        onToggleHidden={onToggleHidden}
        onSaveCategory={onSaveCategory}
        onDeleteCategory={onDeleteCategory}
      />
    );
  }

  // Wealth & Investments page
  const sortTh = (col: typeof invSort.col, label: string, right = false) => {
    const active = invSort.col === col;
    return (
      <th
        className={`sortable ${active ? 'sorted' : ''}`}
        style={{ textAlign: right ? 'right' : 'left' }}
        onClick={() => toggleSort(col)}
      >
        {label}
        {active ? (invSort.dir === 'asc' ? ' ▲' : ' ▼') : ''}
      </th>
    );
  };

  const loans = derived.holdings.filter((h) => HOLDING_KINDS[h.kind]?.liability);
  const exportCsv = () => {
    const header = ['ID', 'Name', 'Type', 'Institution', 'Reference', 'Invested', 'Current Value', 'Rate %', 'Start Date', 'Maturity Date', 'Risk', 'Note'];
    const esc = (v: unknown) => {
      const s = String(v ?? '');
      const safe = /^[=+\-@\t\r]/.test(s) ? `'${s}` : s;
      return `"${safe.replace(/"/g, '""')}"`;
    };
    const rows = investments.map((h) =>
      [h.id, h.name, HOLDING_KINDS[h.kind]?.label || h.kind, h.institution, h.reference, h.invested, h.currentValue, h.rate, h.startDate, h.maturityDate, h.risk, h.note]
        .map(esc)
        .join(','),
    );
    const blob = new Blob(['\uFEFF' + [header.join(','), ...rows].join('\n')], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `kosh-${cur.code.toLowerCase()}-investments.csv`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      {monthHeader('Wealth & Investments', false)}
      <div className="grid-2">
        <div className="panel">
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 12, gap: 10 }}>
            <div className="label">Accounts & Cards ({ws.meta.accounts.length})</div>
            <button
              className="chip"
              style={{ padding: '4px 10px', fontSize: 12 }}
              onClick={onAddAccount}
            >
              + Add
            </button>
          </div>
          {ws.meta.accounts.map((a) => {
            const bal = derived.balances.get(a.id) || 0;
            const icon =
              a.type === 'CREDIT_CARD' ? '💳' : a.type === 'CASH' ? '💵' : a.type === 'WALLET' ? '👛' : '🏦';
            const typeLabel =
              a.type === 'CREDIT_CARD'
                ? 'Credit Card'
                : a.type === 'CASH'
                ? 'Cash'
                : a.type === 'WALLET'
                ? 'Wallet'
                : 'Bank';
            return (
              <div key={a.id} className="row-item" onClick={() => onOpenStatement(a.id)} title={`Open ${a.name} statement`}>
                <span style={{ fontSize: 20 }}>{icon}</span>
                <div style={{ flex: 1, minWidth: 0 }}>
                  <div style={{ fontWeight: 600, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                    {a.name}
                  </div>
                  <div className="dim" style={{ fontSize: 12 }}>
                    {[
                      a.bank || typeLabel,
                      a.last4 ? `••${a.last4}` : null,
                      a.type === 'CREDIT_CARD' && a.dueDay ? `Due ${a.dueDay}th` : null,
                    ]
                      .filter(Boolean)
                      .join(' · ')}
                  </div>
                </div>
                <div className={`tnum ${bal < 0 ? 'neg' : ''}`} style={{ fontWeight: 600, whiteSpace: 'nowrap' }}>
                  {formatMoney(bal, cur, hidden)}
                </div>
                <button
                  type="button"
                  className="btn btn-ghost"
                  style={{ padding: '4px 10px', fontSize: 12, flexShrink: 0 }}
                  onClick={(e) => {
                    e.stopPropagation();
                    onOpenStatement(a.id);
                  }}
                >
                  Statement
                </button>
                <button
                  type="button"
                  className="btn btn-ghost"
                  style={{ padding: 6, flexShrink: 0 }}
                  title={`Edit ${a.name}`}
                  onClick={(e) => {
                    e.stopPropagation();
                    onEditAccount(a);
                  }}
                >
                  <Pencil size={13} className="dim" />
                </button>
              </div>
            );
          })}
          {ws.meta.accounts.length === 0 && <div className="dim">No accounts yet.</div>}
        </div>

        <div className="panel">
          <div className="label" style={{ marginBottom: 12 }}>
            Loans & Lending
          </div>
          {loans.map((l) => (
            <div key={l.id} className="row-item" onClick={() => onEditHolding(l)}>
              <span style={{ fontSize: 20 }}>📉</span>
              <div style={{ flex: 1 }}>
                <div style={{ fontWeight: 600 }}>{l.name}</div>
                <div className="dim" style={{ fontSize: 12 }}>
                  {l.institution || 'Loan'}
                </div>
              </div>
              <div className="tnum neg" style={{ fontWeight: 600 }}>
                {formatMoney(l.currentValue, cur, hidden)}
              </div>
            </div>
          ))}
          {derived.people.map((p) => (
            <div key={p.id} className="row-item" style={{ cursor: 'default' }}>
              <span style={{ fontSize: 20 }}>🤝</span>
              <div style={{ flex: 1 }}>
                <div style={{ fontWeight: 600 }}>{p.name}</div>
                <div className="dim" style={{ fontSize: 12 }}>
                  {p.amount > 0 ? 'Owes you' : p.amount < 0 ? 'You owe' : 'Settled'}
                </div>
              </div>
              <div className={`tnum ${p.amount >= 0 ? 'pos' : 'neg'}`} style={{ fontWeight: 600 }}>
                {formatMoney(Math.abs(p.amount), cur, hidden)}
              </div>
            </div>
          ))}
          {loans.length === 0 && derived.people.length === 0 && <div className="dim">No loans or lending balances.</div>}
        </div>
      </div>

      <div className="panel">
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 12, gap: 12, flexWrap: 'wrap' }}>
          <div>
            <div className="label">
              {invTab === 'active'
                ? `Investments (${investments.length}${invKindFilter !== 'ALL' ? ` of ${allInvestments.length}` : ''})`
                : `Redeemed history (${redeemedInvestments.length})`}
            </div>
            <div className="tnum" style={{ fontSize: 22, fontWeight: 700, marginTop: 4 }}>
              {invTab === 'active'
                ? formatMoney(investments.reduce((s, h) => s + h.currentValue, 0), cur, hidden)
                : formatMoney(redeemedInvestments.reduce((s, r) => s + r.redeemedAmount, 0), cur, hidden)}
            </div>
          </div>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
            <div style={{ display: 'flex', gap: 6 }}>
              <button
                type="button"
                className={`chip ${invTab === 'active' ? 'active' : ''}`}
                onClick={() => setInvTab('active')}
              >
                Active ({allInvestments.length})
              </button>
              <button
                type="button"
                className={`chip ${invTab === 'redeemed' ? 'active' : ''}`}
                onClick={() => {
                  setInvTab('redeemed');
                  setQuickEdit(false);
                }}
              >
                Redeemed ({redeemedInvestments.length})
              </button>
            </div>
            {invTab === 'active' && (quickEdit ? (
              <>
                <button
                  className="btn btn-ghost"
                  onClick={() => {
                    setQuickEdit(false);
                    setInvDrafts({});
                  }}
                  disabled={savingBulk}
                >
                  Cancel
                </button>
                <button
                  className="btn btn-primary"
                  disabled={savingBulk || Object.keys(invDrafts).length === 0}
                  onClick={async () => {
                    setSavingBulk(true);
                    try {
                      await onSaveHoldingsBulk(invDrafts);
                      setInvDrafts({});
                      setQuickEdit(false);
                    } catch (err) {
                      onToast(err instanceof Error ? `Save failed: ${err.message}` : 'Failed to save changes');
                    } finally {
                      setSavingBulk(false);
                    }
                  }}
                >
                  <Check size={15} />{' '}
                  {savingBulk
                    ? 'Saving…'
                    : `Save ${Object.keys(invDrafts).length} ${Object.keys(invDrafts).length === 1 ? 'change' : 'changes'}`}
                </button>
              </>
            ) : (
              <>
                {allInvestments.length > 0 && (
                  <button
                    className="btn btn-ghost"
                    onClick={() => {
                      setInvDrafts({});
                      setQuickEdit(true);
                    }}
                  >
                    <Pencil size={14} /> Quick edit
                  </button>
                )}
                <button className="btn btn-ghost" onClick={exportCsv}>
                  <Download size={15} /> CSV
                </button>
                <button className="btn btn-primary" onClick={onAddHolding}>
                  <Plus size={15} /> Add investment
                </button>
              </>
            ))}
          </div>
        </div>

        {invTab === 'redeemed' ? (
          <div style={{ overflowX: 'auto' }}>
            <table className="table">
              <thead>
                <tr>
                  <th>Name</th>
                  <th>Type</th>
                  <th>Institution</th>
                  <th>Reference</th>
                  <th style={{ textAlign: 'right' }}>Principal</th>
                  <th style={{ textAlign: 'right' }}>Redeemed</th>
                  <th style={{ textAlign: 'right' }}>Interest / Gain</th>
                  <th>Credited Account</th>
                  <th>Redeemed On</th>
                </tr>
              </thead>
              <tbody>
                {redeemedInvestments.map((r) => {
                  const h = r.holding;
                  const redeemedDate = r.redeemedAt
                    ? new Date(r.redeemedAt).toLocaleDateString('en-US', { day: 'numeric', month: 'short', year: 'numeric' })
                    : '—';
                  return (
                    <tr key={h.id} className="clickable" onClick={() => onEditHolding(h)}>
                      <td style={{ fontWeight: 600 }}>{h.name}</td>
                      <td>
                        {HOLDING_KINDS[h.kind]?.emoji} {HOLDING_KINDS[h.kind]?.label}
                      </td>
                      <td className="dim">{h.institution || '—'}</td>
                      <td className="dim tnum">{h.reference || '—'}</td>
                      <td className="tnum" style={{ textAlign: 'right' }}>
                        {r.principal > 0 ? formatMoney(r.principal, cur, hidden) : '—'}
                      </td>
                      <td className="tnum" style={{ textAlign: 'right', fontWeight: 600 }}>
                        {formatMoney(r.redeemedAmount, cur, hidden)}
                      </td>
                      <td
                        className={`tnum ${r.gain > 0.5 ? 'pos' : r.gain < -0.5 ? 'neg' : 'dim'}`}
                        style={{ textAlign: 'right', fontWeight: 600 }}
                      >
                        {r.principal > 0 && Math.abs(r.gain) >= 0.5
                          ? `${r.gain >= 0 ? '+' : '−'}${formatMoney(Math.abs(r.gain), cur, hidden)}`
                          : '—'}
                      </td>
                      <td className="dim">{r.creditedAccounts.join(', ') || '—'}</td>
                      <td className="dim">{redeemedDate}</td>
                    </tr>
                  );
                })}
                {redeemedInvestments.length === 0 && (
                  <tr>
                    <td colSpan={9} className="dim">
                      No redeemed FDs or investments yet. When you redeem an investment to an account, its history appears here.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        ) : (
        <>
        {invKindsPresent.length > 1 && (
          <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 14 }}>
            <button
              className={`chip ${invKindFilter === 'ALL' ? 'active' : ''}`}
              onClick={() => setInvKindFilter('ALL')}
            >
              All ({allInvestments.length})
            </button>
            {invKindsPresent.map(([k, count]) => (
              <button
                key={k}
                className={`chip ${invKindFilter === k ? 'active' : ''}`}
                onClick={() => setInvKindFilter(k)}
              >
                {HOLDING_KINDS[k]?.emoji} {HOLDING_KINDS[k]?.label} ({count})
              </button>
            ))}
          </div>
        )}

        <div style={{ overflowX: 'auto' }}>
          <table className="table">
            <thead>
              <tr>
                {sortTh('name', 'Name')}
                {sortTh('kind', 'Type')}
                {sortTh('institution', 'Institution')}
                {sortTh('reference', 'Reference')}
                {sortTh('invested', 'Invested', true)}
                {sortTh('currentValue', 'Current Value', true)}
                {sortTh('rate', 'Rate', true)}
                {sortTh('maturityDate', 'Maturity')}
                {!quickEdit && <th style={{ textAlign: 'right' }}>Action</th>}
              </tr>
            </thead>
            <tbody>
              {investments.map((h) => {
                if (!quickEdit) {
                  return (
                    <tr key={h.id} className="clickable" onClick={() => onEditHolding(h)}>
                      <td style={{ fontWeight: 600 }}>{h.name}</td>
                      <td>
                        {HOLDING_KINDS[h.kind]?.emoji} {HOLDING_KINDS[h.kind]?.label}
                      </td>
                      <td className="dim">{h.institution || '—'}</td>
                      <td className="dim tnum">{h.reference || '—'}</td>
                      <td className="tnum" style={{ textAlign: 'right' }}>
                        {formatMoney(h.invested, cur, hidden)}
                      </td>
                      <td className="tnum" style={{ textAlign: 'right', fontWeight: 600 }}>
                        {formatMoney(h.currentValue, cur, hidden)}
                      </td>
                      <td className="dim tnum" style={{ textAlign: 'right' }}>
                        {h.rate ? `${h.rate}%` : '—'}
                      </td>
                      <td className="dim">{h.maturityDate || '—'}</td>
                      <td style={{ textAlign: 'right', whiteSpace: 'nowrap' }}>
                        {h.currentValue > 0 ? (
                          <button
                            type="button"
                            className="btn btn-ghost"
                            style={{ padding: '4px 10px', fontSize: 12 }}
                            onClick={(e) => {
                              e.stopPropagation();
                              onRedeemHolding(h);
                            }}
                          >
                            Redeem
                          </button>
                        ) : (
                          <span className="dim" style={{ fontSize: 12 }}>Redeemed</span>
                        )}
                      </td>
                    </tr>
                  );
                }
                const row = invDrafts[h.id] || h;
                const dirty = Boolean(invDrafts[h.id]);
                const patch = (p: Partial<Holding>) =>
                  setInvDrafts((prev) => ({ ...prev, [h.id]: { ...(prev[h.id] || h), ...p } }));
                const cellStyle: React.CSSProperties = { padding: '6px 8px', fontSize: 13, borderRadius: 8 };
                return (
                  <tr key={h.id} style={{ background: dirty ? 'color-mix(in srgb, var(--accent) 8%, transparent)' : undefined }}>
                    <td style={{ minWidth: 170 }}>
                      <input
                        className="input"
                        style={cellStyle}
                        value={row.name}
                        onChange={(e) => patch({ name: e.target.value })}
                      />
                    </td>
                    <td style={{ whiteSpace: 'nowrap', fontSize: 13 }}>
                      {HOLDING_KINDS[row.kind]?.emoji} {HOLDING_KINDS[row.kind]?.label}
                    </td>
                    <td style={{ minWidth: 120 }}>
                      <input
                        className="input"
                        style={cellStyle}
                        placeholder="Bank / Broker"
                        value={row.institution || ''}
                        onChange={(e) => patch({ institution: e.target.value || null })}
                      />
                    </td>
                    <td style={{ minWidth: 145 }}>
                      <input
                        className="input tnum"
                        style={cellStyle}
                        placeholder="FD / Folio no."
                        value={row.reference || ''}
                        onChange={(e) => patch({ reference: e.target.value || null })}
                      />
                    </td>
                    <td style={{ minWidth: 105 }}>
                      <input
                        className="input tnum"
                        style={{ ...cellStyle, textAlign: 'right' }}
                        type="number"
                        step="0.01"
                        value={row.invested}
                        onChange={(e) => patch({ invested: parseFloat(e.target.value) || 0 })}
                      />
                    </td>
                    <td style={{ minWidth: 105 }}>
                      <input
                        className="input tnum"
                        style={{ ...cellStyle, textAlign: 'right' }}
                        type="number"
                        step="0.01"
                        value={row.currentValue}
                        onChange={(e) => patch({ currentValue: parseFloat(e.target.value) || 0 })}
                      />
                    </td>
                    <td style={{ minWidth: 74 }}>
                      <input
                        className="input tnum"
                        style={{ ...cellStyle, textAlign: 'right' }}
                        type="number"
                        step="0.01"
                        placeholder="%"
                        value={row.rate ?? ''}
                        onChange={(e) => patch({ rate: e.target.value === '' ? null : parseFloat(e.target.value) })}
                      />
                    </td>
                    <td style={{ minWidth: 132 }}>
                      <input
                        className="input tnum"
                        style={cellStyle}
                        type="date"
                        value={row.maturityDate || ''}
                        onChange={(e) => patch({ maturityDate: e.target.value || null })}
                      />
                    </td>
                  </tr>
                );
              })}
              {investments.length === 0 && (
                <tr>
                  <td colSpan={quickEdit ? 8 : 9} className="dim">
                    No investments recorded yet.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
        </>
        )}
      </div>
    </div>
  );
}

function TxnRowItem({
  txn,
  ws,
  derived,
  hidden,
  onClick,
}: {
  txn: Txn;
  ws: WorkspaceState;
  derived: ReturnType<typeof deriveWorkspace>;
  hidden: boolean;
  onClick: () => void;
}) {
  const accName =
    txn.type === 'TRANSFER'
      ? [txn.accountId ? derived.accountMap.get(txn.accountId)?.name : null, txn.toAccountId ? derived.accountMap.get(txn.toAccountId)?.name : null]
          .filter(Boolean)
          .join(' → ')
      : txn.accountId
      ? derived.accountMap.get(txn.accountId)?.name
      : '';
  const sign = txn.type === 'EXPENSE' ? '−' : txn.type === 'INCOME' ? '+' : '';
  return (
    <div className="row-item" onClick={onClick}>
      <span style={{ fontSize: 20 }}>{derived.emojiOf(txn.category)}</span>
      <div style={{ flex: 1, minWidth: 0 }}>
        <div style={{ fontWeight: 600, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
          {txn.note || txn.category}
        </div>
        <div className="dim" style={{ fontSize: 12 }}>
          {[txn.note ? txn.category : null, accName].filter(Boolean).join(' · ')}
        </div>
      </div>
      <div className={`tnum ${txn.type === 'INCOME' ? 'pos' : txn.type === 'TRANSFER' ? 'dim' : ''}`} style={{ fontWeight: 600 }}>
        {sign}
        {formatMoney(txn.amount, ws.currency, hidden)}
      </div>
    </div>
  );
}

function Sparkline({ values, positive }: { values: number[]; positive: boolean }) {
  const min = Math.min(...values);
  const max = Math.max(...values);
  const span = max - min || 1;
  const w = 600;
  const h = 72;
  const pts = values.map((v, i) => {
    const x = (i / (values.length - 1)) * w;
    const y = h - 6 - ((v - min) / span) * (h - 12);
    return `${x.toFixed(1)},${y.toFixed(1)}`;
  });
  const stroke = positive ? 'var(--pos)' : 'var(--neg)';
  return (
    <svg viewBox={`0 0 ${w} ${h}`} style={{ width: '100%', height: 74, marginTop: 14, display: 'block' }}>
      <polyline fill="none" stroke={stroke} strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" points={pts.join(' ')} />
    </svg>
  );
}

function DonutChart({ values, centerTop, centerMain }: { values: number[]; centerTop: string; centerMain: string }) {
  const total = values.reduce((a, b) => a + b, 0);
  const r = 74;
  const circ = 2 * Math.PI * r;
  let offset = 0;
  return (
    <div style={{ position: 'relative', width: 184, height: 184, flexShrink: 0 }}>
      <svg width="184" height="184" viewBox="0 0 184 184" style={{ transform: 'rotate(-90deg)' }}>
        <circle cx="92" cy="92" r={r} fill="none" stroke="var(--surface-hi)" strokeWidth="20" />
        {total > 0 &&
          values.map((v, i) => {
            const len = (v / total) * circ;
            const el = (
              <circle
                key={i}
                cx="92"
                cy="92"
                r={r}
                fill="none"
                stroke={CHART_COLORS[i % CHART_COLORS.length]}
                strokeWidth="20"
                strokeDasharray={`${Math.max(0, len - 2)} ${circ}`}
                strokeDashoffset={-offset}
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
          padding: 20,
        }}
      >
        <div className="label">{centerTop}</div>
        <div className="tnum" style={{ fontWeight: 700, fontSize: 16, marginTop: 2 }}>
          {centerMain}
        </div>
      </div>
    </div>
  );
}

function TxnModal({
  uid,
  ws,
  initial,
  defaultDate,
  onClose,
  onSave,
  onDelete,
}: {
  uid: string;
  ws: WorkspaceState;
  initial: Txn | null;
  defaultDate?: string;
  onClose: () => void;
  onSave: (t: Txn, oldMonth: string | null) => Promise<void>;
  onDelete: (t: Txn) => Promise<void>;
}) {
  const [type, setType] = useState<TxnType>(initial?.type || 'EXPENSE');
  const [amount, setAmount] = useState(initial ? String(initial.amount) : '');
  const [category, setCategory] = useState(
    initial?.category || ws.meta.categories.find((c) => !c.income)?.name || 'Other',
  );
  const [accountId, setAccountId] = useState<number | ''>(
    initial?.holdingId != null
      ? initial.accountId ?? initial.toAccountId ?? ws.meta.accounts[0]?.id ?? ''
      : initial?.accountId ?? ws.meta.accounts[0]?.id ?? '',
  );
  const [toAccountId, setToAccountId] = useState<number | ''>(initial?.toAccountId ?? '');
  const [transferLink, setTransferLink] = useState<'ACCOUNT' | 'HOLDING'>(
    initial?.holdingId != null ? 'HOLDING' : 'ACCOUNT',
  );
  const [holdingId, setHoldingId] = useState<number | ''>(
    initial?.holdingId ?? ws.meta.holdings[0]?.id ?? '',
  );
  const [holdingDir, setHoldingDir] = useState<'INVEST' | 'REDEEM'>(
    initial?.category === 'Investment Redemption' ? 'REDEEM' : 'INVEST',
  );
  const [note, setNote] = useState(initial?.note || '');
  const initialDateStr = useMemo(() => {
    if (!initial && defaultDate) return defaultDate;
    const d = new Date(initial?.timestamp || Date.now());
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  }, [initial, defaultDate]);
  const [dateStr, setDateStr] = useState(initialDateStr);
  const initialWarranty = useMemo(() => parseWarranty(initial?.warranty) || EMPTY_WARRANTY, [initial]);
  const [warranty, setWarranty] = useState<WarrantyInfo>(initialWarranty);
  const [showWarranty, setShowWarranty] = useState(() => !isWarrantyEmpty(parseWarranty(initial?.warranty)));
  const [pendingFiles, setPendingFiles] = useState<Record<string, Uint8Array>>({});
  const [fileBusy, setFileBusy] = useState(false);
  const [fileErr, setFileErr] = useState<string | null>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !saving) onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [saving, onClose]);

  const cats = ws.meta.categories.filter((c) => (type === 'INCOME' ? c.income : !c.income));

  const switchType = (nextType: TxnType) => {
    setType(nextType);
    if (nextType !== 'TRANSFER') {
      const nextCats = ws.meta.categories.filter((c) => (nextType === 'INCOME' ? c.income : !c.income));
      if (!nextCats.some((c) => c.name === category)) {
        setCategory(nextCats[0]?.name || (nextType === 'INCOME' ? 'Other Income' : 'Other'));
      }
    }
  };

  const handleAttachFiles = async (files: FileList | null) => {
    if (!files || files.length === 0) return;
    setFileBusy(true);
    setFileErr(null);
    try {
      const addedAtts: ReceiptAttachment[] = [];
      const addedBytes: Record<string, Uint8Array> = {};
      for (const f of Array.from(files)) {
        const { att, bytes } = await prepareReceiptFile(f);
        addedAtts.push(att);
        addedBytes[att.id] = bytes;
      }
      setPendingFiles((prev) => ({ ...prev, ...addedBytes }));
      setWarranty((prev) => ({ ...prev, attachments: [...prev.attachments, ...addedAtts] }));
    } catch (err) {
      setFileErr(err instanceof Error ? err.message : 'Could not attach file');
    } finally {
      setFileBusy(false);
    }
  };

  const handleOpenAttachment = async (att: ReceiptAttachment) => {
    setFileBusy(true);
    setFileErr(null);
    try {
      let bytes = pendingFiles[att.id];
      let mime = att.mimeType;
      if (!bytes) {
        const dl = await downloadReceiptFile(uid, att.id);
        bytes = dl.bytes;
        mime = dl.mimeType;
      }
      const copy = new Uint8Array(bytes.byteLength);
      copy.set(bytes);
      const safeInlineMimes = new Set(['application/pdf', 'image/jpeg', 'image/png', 'image/webp']);
      const normalizedMime = (mime || '').toLowerCase().split(';')[0].trim();
      if (safeInlineMimes.has(normalizedMime)) {
        const blob = new Blob([copy], { type: normalizedMime });
        const url = URL.createObjectURL(blob);
        window.open(url, '_blank', 'noopener');
        setTimeout(() => URL.revokeObjectURL(url), 60_000);
      } else {
        const blob = new Blob([copy], { type: 'application/octet-stream' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = att.name || 'receipt';
        a.click();
        URL.revokeObjectURL(url);
      }
    } catch (err) {
      setFileErr(err instanceof Error ? err.message : 'Could not load receipt file');
    } finally {
      setFileBusy(false);
    }
  };

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const val = parseFloat(amount);
    if (!val || val <= 0) {
      setFileErr('Please enter an amount greater than 0.');
      return;
    }
    setSaving(true);
    setFileErr(null);
    try {
      // Upload any newly attached receipt files to Firestore
      for (const att of warranty.attachments) {
        const bytes = pendingFiles[att.id];
        if (bytes) {
          await uploadReceiptFile(uid, att, bytes);
        }
      }
      // Clean up any removed attachments from Firestore
      const nextIds = new Set(warranty.attachments.map((a) => a.id));
      for (const prevAtt of initialWarranty.attachments) {
        if (!nextIds.has(prevAtt.id)) {
          void deleteReceiptFile(uid, prevAtt.id);
        }
      }

      const [y, m, day] = dateStr.split('-').map(Number);
      const ts =
        initial && dateStr === initialDateStr
          ? initial.timestamp
          : new Date(y, m - 1, day, 12, 0).getTime();
      const isHoldingTransfer = type === 'TRANSFER' && transferLink === 'HOLDING' && holdingId !== '';
      const pickedHolding = isHoldingTransfer ? ws.meta.holdings.find((h) => h.id === Number(holdingId)) : undefined;
      const isLoanHolding = Boolean(pickedHolding && HOLDING_KINDS[pickedHolding.kind]?.liability);
      const txn: Txn = {
        ...(initial || {
          id: Date.now(),
          syncId: crypto.randomUUID(),
          source: 'MANUAL',
          reviewed: true,
        }),
        amount: val,
        type,
        category: isHoldingTransfer
          ? holdingDir === 'REDEEM'
            ? 'Investment Redemption'
            : isLoanHolding
            ? 'Loan EMI'
            : 'Investment'
          : type === 'TRANSFER'
          ? initial?.holdingId != null
            ? 'Transfer'
            : initial?.category || 'Transfer'
          : category,
        accountId: isHoldingTransfer
          ? holdingDir === 'INVEST'
            ? accountId === ''
              ? null
              : Number(accountId)
            : null
          : accountId === ''
          ? null
          : Number(accountId),
        toAccountId: isHoldingTransfer
          ? holdingDir === 'REDEEM'
            ? accountId === ''
              ? null
              : Number(accountId)
            : null
          : type === 'TRANSFER' && toAccountId !== ''
          ? Number(toAccountId)
          : null,
        holdingId: isHoldingTransfer ? Number(holdingId) : null,
        note:
          note.trim() ||
          (isHoldingTransfer && pickedHolding
            ? holdingDir === 'REDEEM'
              ? `Redeemed ${pickedHolding.name}`
              : isLoanHolding
              ? `${pickedHolding.name} EMI`
              : `Invested in ${pickedHolding.name}`
            : ''),
        timestamp: ts,
        warranty: serializeWarranty(warranty),
      };
      await onSave(txn, initial ? monthKeyOf(initial.timestamp) : null);
    } catch (err) {
      setFileErr(err instanceof Error ? err.message : 'Could not save transaction');
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!initial) return;
    setSaving(true);
    setFileErr(null);
    try {
      await onDelete(initial);
    } catch (err) {
      setFileErr(err instanceof Error ? err.message : 'Could not delete transaction');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <form className="modal" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
          <h3 style={{ margin: 0 }}>{initial ? 'Edit transaction' : 'New transaction'}</h3>
          <button type="button" className="btn btn-ghost" style={{ padding: 6 }} onClick={onClose}>
            <X size={16} />
          </button>
        </div>

        <div style={{ display: 'flex', gap: 8 }}>
          {(['EXPENSE', 'INCOME', 'TRANSFER'] as const).map((t) => (
            <button key={t} type="button" className={`chip ${type === t ? 'active' : ''}`} onClick={() => switchType(t)}>
              {t === 'EXPENSE' ? 'Spent' : t === 'INCOME' ? 'Received' : 'Transfer'}
            </button>
          ))}
        </div>

        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            Amount ({ws.currency.symbol})
          </div>
          <input
            className="input tnum"
            type="number"
            min="0.01"
            step="0.01"
            placeholder={`Amount (${ws.currency.symbol})`}
            value={amount}
            onChange={(e) => {
              setAmount(e.target.value);
              setFileErr(null);
            }}
            required
            autoFocus
          />
        </div>

        {type !== 'TRANSFER' && (
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Category
            </div>
            <select className="input" value={category} onChange={(e) => setCategory(e.target.value)}>
              {cats.map((c) => (
                <option key={c.name} value={c.name}>
                  {c.emoji} {c.name}
                </option>
              ))}
            </select>
          </div>
        )}

        {type === 'TRANSFER' && ws.meta.holdings.length > 0 && (
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <button
              type="button"
              className={`chip ${transferLink === 'ACCOUNT' ? 'active' : ''}`}
              onClick={() => setTransferLink('ACCOUNT')}
            >
              Between accounts
            </button>
            <button
              type="button"
              className={`chip ${transferLink === 'HOLDING' ? 'active' : ''}`}
              onClick={() => setTransferLink('HOLDING')}
            >
              📈 Investment / FD
            </button>
          </div>
        )}

        {type === 'TRANSFER' && transferLink === 'HOLDING' && ws.meta.holdings.length > 0 && (
          <>
            <div style={{ display: 'flex', gap: 8 }}>
              <button
                type="button"
                className={`chip ${holdingDir === 'REDEEM' ? 'active' : ''}`}
                onClick={() => setHoldingDir('REDEEM')}
              >
                Redeem to account
              </button>
              <button
                type="button"
                className={`chip ${holdingDir === 'INVEST' ? 'active' : ''}`}
                onClick={() => setHoldingDir('INVEST')}
              >
                Add / Invest
              </button>
            </div>
            <div>
              <div className="label" style={{ marginBottom: 6 }}>
                Investment / FD
              </div>
              <select
                className="input"
                value={holdingId}
                onChange={(e) => setHoldingId(e.target.value ? Number(e.target.value) : '')}
                required
              >
                {ws.meta.holdings.map((h) => (
                  <option key={h.id} value={h.id}>
                    {HOLDING_KINDS[h.kind]?.emoji} {h.name}
                  </option>
                ))}
              </select>
            </div>
          </>
        )}

        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            {type === 'TRANSFER'
              ? transferLink === 'HOLDING'
                ? holdingDir === 'REDEEM'
                  ? 'Credit to account'
                  : 'Debit from account'
                : 'From account'
              : 'Account'}
          </div>
          <select className="input" value={accountId} onChange={(e) => setAccountId(e.target.value ? Number(e.target.value) : '')}>
            <option value="">No account</option>
            {ws.meta.accounts.map((a) => (
              <option key={a.id} value={a.id}>
                {a.name}
              </option>
            ))}
          </select>
        </div>

        {type === 'TRANSFER' && transferLink === 'ACCOUNT' && (
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              To account (optional)
            </div>
            <select className="input" value={toAccountId} onChange={(e) => setToAccountId(e.target.value ? Number(e.target.value) : '')}>
              <option value="">To account (optional)</option>
              {ws.meta.accounts.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.name}
                </option>
              ))}
            </select>
          </div>
        )}

        <div className="grid-2">
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Date
            </div>
            <input className="input" type="date" value={dateStr} onChange={(e) => setDateStr(e.target.value)} required />
          </div>
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Note / Merchant
            </div>
            <input className="input" placeholder="Note / Merchant" value={note} onChange={(e) => setNote(e.target.value)} />
          </div>
        </div>

        {/* Opt-in Receipt & Warranty section (collapsed by default for fast entry) */}
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
          <button
            type="button"
            className={`chip ${showWarranty || !isWarrantyEmpty(warranty) ? 'active' : ''}`}
            onClick={() => setShowWarranty((s) => !s)}
          >
            {showWarranty
              ? 'Hide receipt & warranty'
              : warrantyShortBadge(warranty) || '🛡️ Add receipt & warranty'}
          </button>
          {showWarranty && !isWarrantyEmpty(warranty) && (
            <button
              type="button"
              className="btn btn-ghost"
              style={{ padding: '4px 10px', fontSize: 12, color: 'var(--neg)' }}
              onClick={() => setWarranty(EMPTY_WARRANTY)}
            >
              Clear warranty
            </button>
          )}
        </div>

        {showWarranty && (
          <div
            style={{
              background: 'var(--surface-hi)',
              borderRadius: 16,
              padding: 14,
              display: 'flex',
              flexDirection: 'column',
              gap: 12,
              border: '1px solid var(--line)',
            }}
          >
            <div>
              <div className="label" style={{ marginBottom: 6 }}>
                Receipts & warranty files (PDF, JPG, PNG, HEIC)
              </div>
              <label className="btn btn-ghost" style={{ display: 'inline-flex', cursor: 'pointer', fontSize: 13 }}>
                <Plus size={14} /> Attach PDF / Image
                <input
                  type="file"
                  accept="application/pdf,image/jpeg,image/png,image/heic,image/heif,image/webp,.pdf,.jpg,.jpeg,.png,.heic"
                  multiple
                  style={{ display: 'none' }}
                  onChange={(e) => {
                    void handleAttachFiles(e.target.files);
                    e.target.value = '';
                  }}
                />
              </label>
              {warranty.attachments.length > 0 && (
                <div style={{ display: 'flex', flexDirection: 'column', gap: 6, marginTop: 8 }}>
                  {warranty.attachments.map((att) => (
                    <div
                      key={att.id}
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: 8,
                        padding: '8px 10px',
                        borderRadius: 10,
                        background: 'var(--surface)',
                        border: '1px solid var(--line)',
                      }}
                    >
                      <span>{att.mimeType === 'application/pdf' ? '📄' : '🖼️'}</span>
                      <button
                        type="button"
                        onClick={() => void handleOpenAttachment(att)}
                        style={{
                          flex: 1,
                          textAlign: 'left',
                          background: 'none',
                          border: 'none',
                          color: 'var(--text)',
                          cursor: 'pointer',
                          minWidth: 0,
                          padding: 0,
                        }}
                      >
                        <div style={{ fontSize: 13, fontWeight: 500, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                          {att.name}
                        </div>
                        <div className="dim" style={{ fontSize: 11 }}>
                          {[att.mimeType === 'application/pdf' ? 'PDF' : 'Image', formatBytes(att.sizeBytes), 'Click to open']
                            .filter(Boolean)
                            .join(' · ')}
                        </div>
                      </button>
                      <button
                        type="button"
                        className="btn btn-ghost"
                        style={{ padding: 4 }}
                        title="Remove file"
                        onClick={() =>
                          setWarranty((prev) => ({
                            ...prev,
                            attachments: prev.attachments.filter((a) => a.id !== att.id),
                          }))
                        }
                      >
                        <X size={14} />
                      </button>
                    </div>
                  ))}
                </div>
              )}
              {fileBusy && <div className="dim" style={{ fontSize: 12, marginTop: 6 }}>Processing file…</div>}
              {fileErr && <div className="neg" style={{ fontSize: 12, marginTop: 6 }}>{fileErr}</div>}
            </div>

            <div>
              <div className="label" style={{ marginBottom: 6 }}>
                Warranty expiry date
              </div>
              <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 8 }}>
                {[
                  ['6 mo', 6],
                  ['1 yr', 12],
                  ['2 yr', 24],
                  ['3 yr', 36],
                  ['5 yr', 60],
                ].map(([lbl, months]) => {
                  const target = addMonthsIso(dateStr, Number(months));
                  return (
                    <button
                      key={lbl}
                      type="button"
                      className={`chip ${warranty.expiryDate === target ? 'active' : ''}`}
                      style={{ padding: '4px 10px', fontSize: 12 }}
                      onClick={() => setWarranty((w) => ({ ...w, expiryDate: target }))}
                    >
                      {lbl}
                    </button>
                  );
                })}
              </div>
              <div className="grid-2">
                <div>
                  <div className="dim" style={{ fontSize: 11, marginBottom: 4 }}>Manufacturer expiry</div>
                  <input
                    className="input"
                    type="date"
                    value={warranty.expiryDate || ''}
                    onChange={(e) => setWarranty((w) => ({ ...w, expiryDate: e.target.value || undefined }))}
                  />
                </div>
                <div>
                  <div className="dim" style={{ fontSize: 11, marginBottom: 4 }}>Extended warranty (optional)</div>
                  <input
                    className="input"
                    type="date"
                    value={warranty.extendedExpiryDate || ''}
                    onChange={(e) => setWarranty((w) => ({ ...w, extendedExpiryDate: e.target.value || undefined }))}
                  />
                </div>
              </div>
              {(() => {
                const days = daysUntilExpiry(warranty);
                if (days === null) return null;
                const color = days < 0 ? 'var(--neg)' : days <= 30 ? 'var(--warn)' : 'var(--pos)';
                const txt =
                  days < 0
                    ? `Expired ${-days} ${days === -1 ? 'day' : 'days'} ago`
                    : days === 0
                    ? 'Expires today'
                    : `${days} ${days === 1 ? 'day' : 'days'} of warranty remaining`;
                return <div style={{ fontSize: 12, fontWeight: 500, color, marginTop: 6 }}>{txt}</div>;
              })()}
            </div>

            <div className="grid-2">
              <input
                className="input"
                placeholder="Brand / Model (optional)"
                value={warranty.brandModel}
                onChange={(e) => setWarranty((w) => ({ ...w, brandModel: e.target.value }))}
              />
              <input
                className="input"
                placeholder="Serial / IMEI (optional)"
                value={warranty.serialNumber}
                onChange={(e) => setWarranty((w) => ({ ...w, serialNumber: e.target.value }))}
              />
            </div>
            <div className="grid-2">
              <input
                className="input"
                placeholder="Support phone / claim URL"
                value={warranty.supportContact}
                onChange={(e) => setWarranty((w) => ({ ...w, supportContact: e.target.value }))}
              />
              <input
                className="input"
                placeholder="Warranty notes (optional)"
                value={warranty.notes}
                onChange={(e) => setWarranty((w) => ({ ...w, notes: e.target.value }))}
              />
            </div>
          </div>
        )}

        {(initial?.rawText || initial?.altText) && (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
              <div className="label">
                {initial.source === 'SMS' ? 'Original SMS' : 'Original alert'}
              </div>
              <button
                type="button"
                className="filter-link"
                onClick={() => {
                  const full = [initial.rawText, initial.altText].filter(Boolean).join('\n\n');
                  void navigator.clipboard.writeText(full);
                }}
              >
                Copy message
              </button>
            </div>
            {initial.rawText && (
              <div
                style={{
                  background: 'var(--surface-hi)',
                  border: '1px solid var(--line)',
                  borderRadius: 12,
                  padding: '10px 12px',
                  fontSize: 12.5,
                  lineHeight: 1.5,
                  color: 'var(--dim)',
                  whiteSpace: 'pre-wrap',
                  wordBreak: 'break-word',
                  userSelect: 'text',
                }}
              >
                {initial.rawText}
              </div>
            )}
            {initial.altText && (
              <div
                style={{
                  background: 'var(--surface-hi)',
                  border: '1px solid var(--line)',
                  borderRadius: 12,
                  padding: '10px 12px',
                  fontSize: 12.5,
                  lineHeight: 1.5,
                  color: 'var(--dim)',
                  whiteSpace: 'pre-wrap',
                  wordBreak: 'break-word',
                  userSelect: 'text',
                }}
              >
                <div className="label" style={{ marginBottom: 4, fontSize: 10 }}>Second alert</div>
                {initial.altText}
              </div>
            )}
          </div>
        )}

        {fileErr && !showWarranty && (
          <div className="neg" style={{ fontSize: 13 }}>
            {fileErr}
          </div>
        )}

        {confirmDelete && initial ? (
          <div
            style={{
              padding: 14,
              borderRadius: 14,
              background: 'color-mix(in srgb, var(--neg) 12%, transparent)',
              border: '1px solid color-mix(in srgb, var(--neg) 35%, transparent)',
              display: 'flex',
              flexDirection: 'column',
              gap: 10,
            }}
          >
            <div style={{ fontSize: 13, lineHeight: 1.5 }}>
              Delete this transaction? This will sync to your phone.
            </div>
            <div style={{ display: 'flex', gap: 8, justifyContent: 'flex-end' }}>
              <button
                type="button"
                className="btn btn-ghost"
                style={{ padding: '7px 12px', fontSize: 13 }}
                onClick={() => setConfirmDelete(false)}
                disabled={saving}
              >
                Keep
              </button>
              <button
                type="button"
                className="btn btn-danger"
                style={{ padding: '7px 12px', fontSize: 13 }}
                onClick={handleDelete}
                disabled={saving}
              >
                {saving ? 'Deleting…' : 'Confirm delete'}
              </button>
            </div>
          </div>
        ) : (
          <div style={{ display: 'flex', gap: 10, justifyContent: 'flex-end', marginTop: 6 }}>
            {initial && (
              <button
                type="button"
                className="btn btn-danger"
                style={{ marginRight: 'auto' }}
                onClick={() => setConfirmDelete(true)}
                disabled={saving}
              >
                <Trash2 size={15} /> Delete
              </button>
            )}
            <button type="button" className="btn btn-ghost" onClick={onClose} disabled={saving}>
              Cancel
            </button>
            <button type="submit" className="btn btn-primary" disabled={saving}>
              {saving ? 'Saving…' : 'Save'}
            </button>
          </div>
        )}
      </form>
    </div>
  );
}

function AccountModal({
  ws,
  initial,
  onClose,
  onSave,
  onDelete,
}: {
  ws: WorkspaceState;
  initial: Account | null;
  onClose: () => void;
  onSave: (a: Account) => Promise<void>;
  onDelete: (a: Account) => Promise<void>;
}) {
  const derived = useMemo(() => deriveWorkspace(ws), [ws]);
  const currentBalance = initial ? derived.balances.get(initial.id) ?? initial.openingBalance : 0;
  const linkedTxnCount = useMemo(() => {
    if (!initial) return 0;
    return derived.allTxns.filter((t) => t.accountId === initial.id || t.toAccountId === initial.id).length;
  }, [derived.allTxns, initial]);

  const [type, setType] = useState<AccountType>(initial?.type || 'BANK');
  const [name, setName] = useState(initial?.name || '');
  const [bank, setBank] = useState(initial?.bank || '');
  const [balanceStr, setBalanceStr] = useState(() => {
    if (!initial) return '';
    const display = initial.type === 'CREDIT_CARD' ? -currentBalance : currentBalance;
    return String(Number(display.toFixed(2)));
  });
  const [last4, setLast4] = useState(initial?.last4 || '');
  const [creditLimit, setCreditLimit] = useState(
    initial?.creditLimit != null && initial.creditLimit > 0 ? String(initial.creditLimit) : '',
  );
  const [statementDay, setStatementDay] = useState(initial?.statementDay != null ? String(initial.statementDay) : '');
  const [dueDay, setDueDay] = useState(initial?.dueDay != null ? String(initial.dueDay) : '');
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !saving) onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [saving, onClose]);

  const isCard = type === 'CREDIT_CARD';

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const trimmedName = name.trim();
    if (!trimmedName) {
      setError('Please enter an account name.');
      return;
    }

    const parsedStmt = statementDay.trim() ? parseInt(statementDay.trim(), 10) : null;
    if (isCard && parsedStmt !== null && (Number.isNaN(parsedStmt) || parsedStmt < 1 || parsedStmt > 31)) {
      setError('Statement day must be between 1 and 31.');
      return;
    }
    const parsedDue = dueDay.trim() ? parseInt(dueDay.trim(), 10) : null;
    if (isCard && parsedDue !== null && (Number.isNaN(parsedDue) || parsedDue < 1 || parsedDue > 31)) {
      setError('Payment due day must be between 1 and 31.');
      return;
    }

    const entered = balanceStr.trim() !== '' ? parseFloat(balanceStr) : Number.NaN;
    const target = Number.isNaN(entered) ? currentBalance : isCard ? -entered : entered;
    const openingBalance = Number(((initial?.openingBalance || 0) + (target - currentBalance)).toFixed(2));
    const parsedLimit = creditLimit.trim() ? parseFloat(creditLimit) : Number.NaN;

    setSaving(true);
    setError(null);
    try {
      await onSave({
        id: initial?.id || Date.now(),
        name: trimmedName,
        type,
        openingBalance,
        bank: bank.trim() || null,
        last4: type === 'CASH' ? null : last4.trim() || null,
        creditLimit: isCard && !Number.isNaN(parsedLimit) && parsedLimit > 0 ? parsedLimit : null,
        statementDay: isCard ? parsedStmt : null,
        dueDay: isCard ? parsedDue : null,
      });
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Failed to save account.');
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!initial) return;
    setSaving(true);
    setError(null);
    try {
      await onDelete(initial);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Failed to delete account.');
      setSaving(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <form className="modal" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
          <h3 style={{ margin: 0 }}>{initial ? `Edit ${initial.name}` : 'New account / card'}</h3>
          <button type="button" className="btn btn-ghost" style={{ padding: 6 }} onClick={onClose}>
            <X size={16} />
          </button>
        </div>

        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          {(
            [
              ['BANK', '🏦 Bank'],
              ['CREDIT_CARD', '💳 Credit card'],
              ['CASH', '💵 Cash'],
              ['WALLET', '👛 Wallet'],
            ] as const
          ).map(([t, label]) => (
            <button
              key={t}
              type="button"
              className={`chip ${type === t ? 'active' : ''}`}
              onClick={() => {
                if (initial && (t === 'CREDIT_CARD') !== (type === 'CREDIT_CARD')) {
                  const display = t === 'CREDIT_CARD' ? -currentBalance : currentBalance;
                  setBalanceStr(String(Number(display.toFixed(2))));
                }
                setType(t);
              }}
            >
              {label}
            </button>
          ))}
        </div>

        <div className="grid-2">
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Account / Card name
            </div>
            <input
              className="input"
              placeholder={isCard ? 'e.g. Regalia Gold' : 'e.g. HDFC Savings'}
              value={name}
              onChange={(e) => {
                setName(e.target.value);
                setError(null);
              }}
              required
              autoFocus
            />
          </div>
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Bank / Issuer (optional)
            </div>
            <input
              className="input"
              placeholder="e.g. HDFC, Canara, DBS"
              value={bank}
              onChange={(e) => setBank(e.target.value)}
            />
          </div>
        </div>

        <div className={type === 'CASH' ? '' : 'grid-2'}>
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              {isCard ? `Amount you owe (${ws.currency.symbol})` : `Balance right now (${ws.currency.symbol})`}
            </div>
            <input
              className="input tnum"
              type="number"
              step="any"
              placeholder="0"
              value={balanceStr}
              onChange={(e) => setBalanceStr(e.target.value)}
            />
            {initial && (
              <div className="dim" style={{ fontSize: 11, marginTop: 4 }}>
                Adjusts opening balance; keeps all {linkedTxnCount} linked{' '}
                {linkedTxnCount === 1 ? 'transaction' : 'transactions'} intact.
              </div>
            )}
          </div>
          {type !== 'CASH' && (
            <div>
              <div className="label" style={{ marginBottom: 6 }}>
                Last digits (for alert matching)
              </div>
              <input
                className="input tnum"
                placeholder="e.g. 4464"
                value={last4}
                onChange={(e) => setLast4(e.target.value.replace(/\D/g, '').slice(0, 6))}
              />
            </div>
          )}
        </div>

        {isCard && (
          <div className="grid-3">
            <div>
              <div className="label" style={{ marginBottom: 6 }}>
                Credit limit ({ws.currency.symbol})
              </div>
              <input
                className="input tnum"
                type="number"
                min="0"
                step="any"
                placeholder="Optional"
                value={creditLimit}
                onChange={(e) => setCreditLimit(e.target.value)}
              />
            </div>
            <div>
              <div className="label" style={{ marginBottom: 6 }}>
                Statement day (1–31)
              </div>
              <input
                className="input tnum"
                type="number"
                min="1"
                max="31"
                placeholder="e.g. 15"
                value={statementDay}
                onChange={(e) => setStatementDay(e.target.value.replace(/\D/g, '').slice(0, 2))}
              />
            </div>
            <div>
              <div className="label" style={{ marginBottom: 6 }}>
                Due day (1–31)
              </div>
              <input
                className="input tnum"
                type="number"
                min="1"
                max="31"
                placeholder="e.g. 5"
                value={dueDay}
                onChange={(e) => setDueDay(e.target.value.replace(/\D/g, '').slice(0, 2))}
              />
            </div>
          </div>
        )}

        {error && (
          <div className="neg" style={{ fontSize: 13 }}>
            {error}
          </div>
        )}

        {confirmDelete && initial ? (
          <div
            style={{
              padding: 14,
              borderRadius: 14,
              background: 'color-mix(in srgb, var(--neg) 12%, transparent)',
              border: '1px solid color-mix(in srgb, var(--neg) 35%, transparent)',
              display: 'flex',
              flexDirection: 'column',
              gap: 10,
            }}
          >
            <div style={{ fontSize: 13, lineHeight: 1.5 }}>
              Delete <strong>{initial.name}</strong>?{' '}
              {linkedTxnCount > 0
                ? `Its ${linkedTxnCount} ${linkedTxnCount === 1 ? 'transaction' : 'transactions'} will be kept (unlinked from this account).`
                : 'This account has no linked transactions.'}
            </div>
            <div style={{ display: 'flex', gap: 8, justifyContent: 'flex-end' }}>
              <button
                type="button"
                className="btn btn-ghost"
                style={{ padding: '7px 12px', fontSize: 13 }}
                onClick={() => setConfirmDelete(false)}
                disabled={saving}
              >
                Keep
              </button>
              <button
                type="button"
                className="btn btn-danger"
                style={{ padding: '7px 12px', fontSize: 13 }}
                onClick={handleDelete}
                disabled={saving}
              >
                {saving ? 'Deleting…' : 'Confirm delete'}
              </button>
            </div>
          </div>
        ) : (
          <div style={{ display: 'flex', gap: 10, justifyContent: 'flex-end', marginTop: 6 }}>
            {initial && (
              <button
                type="button"
                className="btn btn-danger"
                style={{ marginRight: 'auto' }}
                onClick={() => setConfirmDelete(true)}
                disabled={saving}
              >
                <Trash2 size={15} /> Delete
              </button>
            )}
            <button type="button" className="btn btn-ghost" onClick={onClose} disabled={saving}>
              Cancel
            </button>
            <button type="submit" className="btn btn-primary" disabled={saving || !name.trim()}>
              {saving ? 'Saving…' : 'Save'}
            </button>
          </div>
        )}
      </form>
    </div>
  );
}

function HoldingModal({
  ws,
  initial,
  onClose,
  onRedeem,
  onSave,
  onDelete,
}: {
  ws: WorkspaceState;
  initial: Holding | null;
  onClose: () => void;
  onRedeem?: () => void;
  onSave: (h: Holding) => Promise<void>;
  onDelete: (h: Holding) => Promise<void>;
}) {
  const derived = useMemo(() => deriveWorkspace(ws), [ws]);
  const linkedDelta = initial ? derived.holdingDeltas.get(initial.id) || 0 : 0;
  const storedHolding = initial ? ws.meta.holdings.find((h) => h.id === initial.id) || null : null;
  const initialInvStr = initial ? String(initial.invested) : '';
  const initialValStr = initial ? String(initial.currentValue) : '';
  const initialIsLiability = initial ? Boolean(HOLDING_KINDS[initial.kind]?.liability) : false;

  const [name, setName] = useState(initial?.name || '');
  const [kind, setKind] = useState<HoldingKind>(initial?.kind || 'FD');
  const [institution, setInstitution] = useState(initial?.institution || '');
  const [reference, setReference] = useState(initial?.reference || '');
  const [invested, setInvested] = useState(initialInvStr);
  const [currentValue, setCurrentValue] = useState(initialValStr);
  const [rate, setRate] = useState(initial?.rate != null ? String(initial.rate) : '');
  const [startDate, setStartDate] = useState(initial?.startDate || '');
  const [maturityDate, setMaturityDate] = useState(initial?.maturityDate || '');
  const [note, setNote] = useState(initial?.note || '');
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !saving) onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [saving, onClose]);

  const isLiability = Boolean(HOLDING_KINDS[kind]?.liability);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim()) return;
    setSaving(true);
    setError(null);
    try {
      const inv = parseFloat(invested) || 0;
      const val = currentValue.trim() !== '' ? parseFloat(currentValue) || 0 : inv;
      const sameSignMode = initial != null && isLiability === initialIsLiability;
      const storedInvested =
        storedHolding && sameSignMode && invested === initialInvStr
          ? storedHolding.invested
          : isLiability
          ? Math.max(0, inv)
          : Math.max(0, Number((inv - linkedDelta).toFixed(2)));
      const storedValue =
        storedHolding && sameSignMode && currentValue === initialValStr
          ? storedHolding.currentValue
          : isLiability
          ? Math.max(0, Number((val + linkedDelta).toFixed(2)))
          : Math.max(0, Number((val - linkedDelta).toFixed(2)));
      await onSave({
        id: initial?.id || Date.now(),
        name: name.trim(),
        kind,
        institution: institution.trim() || null,
        reference: reference.trim() || null,
        invested: storedInvested,
        currentValue: storedValue,
        rate: rate ? parseFloat(rate) : null,
        startDate: startDate || null,
        maturityDate: maturityDate || null,
        maturityValue: initial?.maturityValue ?? null,
        units: initial?.units ?? null,
        monthly: initial?.monthly ?? null,
        risk: initial?.risk ?? null,
        note: note.trim(),
      });
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save investment');
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!initial) return;
    setSaving(true);
    setError(null);
    try {
      await onDelete(initial);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to delete investment');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <form className="modal" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
          <h3 style={{ margin: 0 }}>{initial ? `Edit ${initial.name}` : 'New investment'}</h3>
          <button type="button" className="btn btn-ghost" style={{ padding: 6 }} onClick={onClose}>
            <X size={16} />
          </button>
        </div>

        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            Type
          </div>
          <select className="input" value={kind} onChange={(e) => setKind(e.target.value as HoldingKind)}>
            {(Object.keys(HOLDING_KINDS) as HoldingKind[]).map((k) => (
              <option key={k} value={k}>
                {HOLDING_KINDS[k].emoji} {HOLDING_KINDS[k].label}
              </option>
            ))}
          </select>
        </div>

        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            Name
          </div>
          <input className="input" placeholder="e.g. HDFC FD, Nifty 50 Index" value={name} onChange={(e) => setName(e.target.value)} required />
        </div>

        <div className="grid-2">
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Bank / Institution
            </div>
            <input className="input" placeholder="e.g. Canara, Zerodha" value={institution} onChange={(e) => setInstitution(e.target.value)} />
          </div>
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              FD / Folio / Ref No.
            </div>
            <input className="input" placeholder="Account or folio number" value={reference} onChange={(e) => setReference(e.target.value)} />
          </div>
        </div>

        <div className="grid-2">
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              {isLiability ? `Original principal (${ws.currency.symbol})` : `Invested (${ws.currency.symbol})`}
            </div>
            <input className="input tnum" type="number" step="0.01" placeholder="0" value={invested} onChange={(e) => setInvested(e.target.value)} />
          </div>
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              {isLiability ? `Balance remaining (${ws.currency.symbol})` : `Current value (${ws.currency.symbol})`}
            </div>
            <input className="input tnum" type="number" step="0.01" placeholder="0" value={currentValue} onChange={(e) => setCurrentValue(e.target.value)} />
          </div>
        </div>

        <div className="grid-3">
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Interest rate (%)
            </div>
            <input className="input tnum" type="number" step="0.01" placeholder="e.g. 7.5" value={rate} onChange={(e) => setRate(e.target.value)} />
          </div>
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Start date
            </div>
            <input className="input" type="date" value={startDate} onChange={(e) => setStartDate(e.target.value)} />
          </div>
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Maturity date
            </div>
            <input className="input" type="date" value={maturityDate} onChange={(e) => setMaturityDate(e.target.value)} />
          </div>
        </div>

        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            Note (optional)
          </div>
          <input className="input" placeholder="Any extra details or holder name" value={note} onChange={(e) => setNote(e.target.value)} />
        </div>

        {initial && (() => {
          const derived = deriveWorkspace(ws);
          const linkedTxns = derived.holdingTxns.get(initial.id) || [];
          if (linkedTxns.length === 0) return null;
          return (
            <div>
              <div className="label" style={{ marginBottom: 6 }}>
                Linked activity ({linkedTxns.length})
              </div>
              <div
                style={{
                  background: 'var(--surface-hi)',
                  borderRadius: 12,
                  padding: '6px 12px',
                  border: '1px solid var(--line)',
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 6,
                }}
              >
                {linkedTxns.map((t, i) => {
                  const isRedeem = t.category === 'Investment Redemption';
                  const accName =
                    (isRedeem ? t.toAccountId : t.accountId) != null
                      ? derived.accountMap.get(Number(isRedeem ? t.toAccountId : t.accountId))?.name
                      : null;
                  const dt = new Date(t.timestamp).toLocaleDateString('en-US', {
                    day: 'numeric',
                    month: 'short',
                    year: 'numeric',
                  });
                  return (
                    <React.Fragment key={`${t.id}-${t.timestamp}`}>
                      {i > 0 && <div className="divider" />}
                      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', padding: '4px 0', gap: 10 }}>
                        <div>
                          <div style={{ fontSize: 13, fontWeight: 500 }}>
                            {isRedeem
                              ? `Redeemed${accName ? ` → ${accName}` : ''}`
                              : `Invested${accName ? ` from ${accName}` : ''}`}
                          </div>
                          <div className="dim" style={{ fontSize: 11 }}>{dt}</div>
                        </div>
                        <div className={`tnum ${isRedeem ? 'pos' : ''}`} style={{ fontSize: 13, fontWeight: 600 }}>
                          {isRedeem ? '−' : '+'}
                          {formatMoney(t.amount, ws.currency, false)}
                        </div>
                      </div>
                    </React.Fragment>
                  );
                })}
              </div>
            </div>
          );
        })()}

        {error && (
          <div className="neg" style={{ fontSize: 13 }}>
            {error}
          </div>
        )}

        {confirmDelete && initial ? (
          <div
            style={{
              padding: 14,
              borderRadius: 14,
              background: 'color-mix(in srgb, var(--neg) 12%, transparent)',
              border: '1px solid color-mix(in srgb, var(--neg) 35%, transparent)',
              display: 'flex',
              flexDirection: 'column',
              gap: 10,
            }}
          >
            <div style={{ fontSize: 13, lineHeight: 1.5 }}>
              Delete <strong>{initial.name}</strong>? This will sync to your phone.
            </div>
            <div style={{ display: 'flex', gap: 8, justifyContent: 'flex-end' }}>
              <button
                type="button"
                className="btn btn-ghost"
                style={{ padding: '7px 12px', fontSize: 13 }}
                onClick={() => setConfirmDelete(false)}
                disabled={saving}
              >
                Keep
              </button>
              <button
                type="button"
                className="btn btn-danger"
                style={{ padding: '7px 12px', fontSize: 13 }}
                onClick={handleDelete}
                disabled={saving}
              >
                {saving ? 'Deleting…' : 'Confirm delete'}
              </button>
            </div>
          </div>
        ) : (
          <div style={{ display: 'flex', gap: 10, justifyContent: 'flex-end', marginTop: 6, flexWrap: 'wrap' }}>
            {initial && (
              <button
                type="button"
                className="btn btn-danger"
                style={{ marginRight: 'auto' }}
                onClick={() => setConfirmDelete(true)}
                disabled={saving}
              >
                <Trash2 size={15} /> Delete
              </button>
            )}
            {onRedeem && (
              <button type="button" className="btn btn-ghost" onClick={onRedeem} disabled={saving}>
                Redeem to account
              </button>
            )}
            <button type="button" className="btn btn-ghost" onClick={onClose} disabled={saving}>
              Cancel
            </button>
            <button type="submit" className="btn btn-primary" disabled={saving}>
              {saving ? 'Saving…' : 'Save'}
            </button>
          </div>
        )}
      </form>
    </div>
  );
}

function RedeemHoldingModal({
  ws,
  holding,
  onClose,
  onRedeem,
}: {
  ws: WorkspaceState;
  holding: Holding;
  onClose: () => void;
  onRedeem: (txn: Txn, accountName: string) => Promise<void>;
}) {
  const defaultAccount =
    ws.meta.accounts.find((a) => a.type === 'BANK')?.id ?? ws.meta.accounts[0]?.id ?? '';
  const [amount, setAmount] = useState(
    String(holding.maturityValue && holding.maturityValue > 0 ? holding.maturityValue : holding.currentValue),
  );
  const [toAccountId, setToAccountId] = useState<number | ''>(defaultAccount);
  const [dateStr, setDateStr] = useState(() => {
    const d = new Date();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  });
  const [note, setNote] = useState(`Redeemed ${holding.name}`);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !saving) onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [saving, onClose]);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const val = parseFloat(amount);
    if (!val || val <= 0) {
      setError('Please enter a redemption amount greater than 0.');
      return;
    }
    if (toAccountId === '') {
      setError('Please select an account to credit.');
      return;
    }
    setSaving(true);
    setError(null);
    try {
      const [y, m, day] = dateStr.split('-').map(Number);
      const ts = new Date(y, m - 1, day, 12, 0).getTime();
      const accName = ws.meta.accounts.find((a) => a.id === Number(toAccountId))?.name || 'account';
      const txn: Txn = {
        id: Date.now(),
        syncId: crypto.randomUUID(),
        amount: val,
        type: 'TRANSFER',
        category: 'Investment Redemption',
        accountId: null,
        toAccountId: Number(toAccountId),
        holdingId: holding.id,
        note: note.trim() || `Redeemed ${holding.name}`,
        timestamp: ts,
        source: 'MANUAL',
        reviewed: true,
      };
      await onRedeem(txn, accName);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to redeem investment');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <form className="modal" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
          <div>
            <h3 style={{ margin: 0 }}>Redeem {holding.name}</h3>
            <div className="dim" style={{ fontSize: 12, marginTop: 2 }}>
              Current value: {formatMoney(holding.currentValue, ws.currency, false)}
              {holding.maturityValue ? ` · Maturity: ${formatMoney(holding.maturityValue, ws.currency, false)}` : ''}
            </div>
          </div>
          <button type="button" className="btn btn-ghost" style={{ padding: 6 }} onClick={onClose}>
            <X size={16} />
          </button>
        </div>

        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            Amount credited ({ws.currency.symbol})
          </div>
          <input
            className="input tnum"
            type="number"
            step="0.01"
            value={amount}
            onChange={(e) => setAmount(e.target.value)}
            required
            autoFocus
          />
          <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
            Credits the chosen account and reduces this {HOLDING_KINDS[holding.kind]?.label.toLowerCase() || 'investment'} (to {formatMoney(0, ws.currency, false)} on full redemption).
          </div>
        </div>

        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            Credit to account
          </div>
          <select
            className="input"
            value={toAccountId}
            onChange={(e) => setToAccountId(e.target.value ? Number(e.target.value) : '')}
            required
          >
            <option value="" disabled>
              Select an account
            </option>
            {ws.meta.accounts.map((a) => (
              <option key={a.id} value={a.id}>
                {a.name}
              </option>
            ))}
          </select>
        </div>

        <div className="grid-2">
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Redemption date
            </div>
            <input className="input" type="date" value={dateStr} onChange={(e) => setDateStr(e.target.value)} required />
          </div>
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Note
            </div>
            <input className="input" value={note} onChange={(e) => setNote(e.target.value)} placeholder="Redeemed FD" />
          </div>
        </div>

        {error && (
          <div className="neg" style={{ fontSize: 13 }}>
            {error}
          </div>
        )}

        <div style={{ display: 'flex', gap: 10, justifyContent: 'flex-end', marginTop: 6 }}>
          <button type="button" className="btn btn-ghost" onClick={onClose} disabled={saving}>
            Cancel
          </button>
          <button type="submit" className="btn btn-primary" disabled={saving || toAccountId === ''}>
            {saving ? 'Redeeming…' : 'Redeem & credit account'}
          </button>
        </div>
      </form>
    </div>
  );
}
