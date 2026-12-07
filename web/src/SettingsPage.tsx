import React, { useMemo, useState } from 'react';
import { Eye, EyeOff, Moon, Pencil, Plus, Sun, Trash2, X } from 'lucide-react';
import { Category, deriveWorkspace, formatMoney, WorkspaceState } from './types';

const BUILT_IN_NAMES = new Set(['Other', 'Other Income']);
const RESERVED_NAMES = new Set([
  'Transfer',
  'Credit Card Payment',
  'Lending',
  'Lending Settlement',
  'Investment',
  'Investment Redemption',
]);

const EMOJI_PRESETS = [
  '🍔', '🛒', '☕', '🚕', '🚗', '⛽', '🏠', '💡',
  '📱', '🎬', '✈️', '🏥', '💊', '👕', '🎓', '🎁',
  '🏋️', '🐾', '🧾', '🛡️', '💼', '💰', '📈', '🏦',
  '💳', '🎉', '📚', '🔧', '🪴', '🧴', '🎮', '🔖',
];

export function SettingsPage({
  ws,
  derived,
  userEmail,
  theme,
  onTheme,
  hidden,
  onToggleHidden,
  onSaveCategory,
  onDeleteCategory,
}: {
  ws: WorkspaceState;
  derived: ReturnType<typeof deriveWorkspace>;
  userEmail: string | null;
  theme: 'dark' | 'light';
  onTheme: (t: 'dark' | 'light') => void;
  hidden: boolean;
  onToggleHidden: () => void;
  onSaveCategory: (next: Category, previousName: string | null) => Promise<void>;
  onDeleteCategory: (cat: Category) => Promise<void>;
}) {
  const cur = ws.currency;
  const [editingCat, setEditingCat] = useState<Category | 'new' | null>(null);
  const [newIncomeDefault, setNewIncomeDefault] = useState(false);

  const txnCountByCat = useMemo(() => {
    const map = new Map<string, number>();
    for (const t of derived.allTxns) {
      map.set(t.category, (map.get(t.category) || 0) + 1);
    }
    return map;
  }, [derived.allTxns]);

  const spendingCats = useMemo(
    () => ws.meta.categories.filter((c) => !c.income),
    [ws.meta.categories],
  );
  const incomeCats = useMemo(
    () => ws.meta.categories.filter((c) => c.income),
    [ws.meta.categories],
  );

  const totalBudget = useMemo(
    () => spendingCats.reduce((sum, c) => sum + (c.budget && c.budget > 0 ? c.budget : 0), 0),
    [spendingCats],
  );
  const budgetedCount = useMemo(
    () => spendingCats.filter((c) => c.budget && c.budget > 0).length,
    [spendingCats],
  );

  const openNew = (income = false) => {
    setNewIncomeDefault(income);
    setEditingCat('new');
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}>
        <div>
          <h1 style={{ margin: 0, fontSize: 26, fontWeight: 700 }}>Settings · {cur.code}</h1>
          <div className="dim" style={{ fontSize: 13, marginTop: 4 }}>
            Changes sync automatically with your Kosh mobile app.
          </div>
        </div>
        <button className="btn btn-primary" onClick={() => openNew(false)}>
          <Plus size={16} /> New category
        </button>
      </div>

      {/* Categories & Budgets */}
      <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <div className="grid-3">
          <div className="panel" style={{ padding: 18 }}>
            <div className="label">Spending categories</div>
            <div className="tnum" style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
              {spendingCats.length}
            </div>
            <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
              {budgetedCount} with monthly budgets
            </div>
          </div>
          <div className="panel" style={{ padding: 18 }}>
            <div className="label">Income categories</div>
            <div className="tnum" style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
              {incomeCats.length}
            </div>
            <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
              Salary, freelance, refunds & more
            </div>
          </div>
          <div className="panel" style={{ padding: 18 }}>
            <div className="label">Total monthly budget</div>
            <div className="tnum" style={{ fontSize: 24, fontWeight: 700, marginTop: 6 }}>
              {totalBudget > 0 ? formatMoney(totalBudget, cur, hidden) : '—'}
            </div>
            <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
              Sum of active spending budgets
            </div>
          </div>
        </div>

        <div className="grid-2" style={{ alignItems: 'start' }}>
          {/* Spending categories panel */}
          <div className="panel" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 4 }}>
              <div className="label">Spending categories ({spendingCats.length})</div>
              <button
                className="chip"
                style={{ padding: '4px 10px', fontSize: 12 }}
                onClick={() => openNew(false)}
              >
                + Add
              </button>
            </div>
            {spendingCats.length === 0 ? (
              <div className="dim" style={{ fontSize: 14 }}>
                No spending categories yet.
              </div>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column' }}>
                {spendingCats.map((c, i) => {
                  const count = txnCountByCat.get(c.name) || 0;
                  return (
                    <React.Fragment key={c.name}>
                      <div className="row-item" onClick={() => setEditingCat(c)}>
                        <div className="cat-emoji-badge">{c.emoji || '🔖'}</div>
                        <div style={{ flex: 1, minWidth: 0 }}>
                          <div style={{ fontWeight: 600, display: 'flex', alignItems: 'center', gap: 8 }}>
                            <span style={{ whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                              {c.name}
                            </span>
                            {BUILT_IN_NAMES.has(c.name) && (
                              <span className="cat-builtin-pill">Default</span>
                            )}
                          </div>
                          <div className="dim" style={{ fontSize: 12 }}>
                            {count} {count === 1 ? 'transaction' : 'transactions'}
                          </div>
                        </div>
                        <div className="dim tnum" style={{ fontSize: 13, textAlign: 'right', whiteSpace: 'nowrap' }}>
                          {c.budget && c.budget > 0 ? `${formatMoney(c.budget, cur, hidden)} / mo` : 'No budget'}
                        </div>
                        <Pencil size={14} className="dim" style={{ flexShrink: 0 }} />
                      </div>
                      {i < spendingCats.length - 1 && <div className="divider" />}
                    </React.Fragment>
                  );
                })}
              </div>
            )}
          </div>

          {/* Income categories panel */}
          <div className="panel" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 4 }}>
              <div className="label">Income categories ({incomeCats.length})</div>
              <button
                className="chip"
                style={{ padding: '4px 10px', fontSize: 12 }}
                onClick={() => openNew(true)}
              >
                + Add
              </button>
            </div>
            {incomeCats.length === 0 ? (
              <div className="dim" style={{ fontSize: 14 }}>
                No income categories yet.
              </div>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column' }}>
                {incomeCats.map((c, i) => {
                  const count = txnCountByCat.get(c.name) || 0;
                  return (
                    <React.Fragment key={c.name}>
                      <div className="row-item" onClick={() => setEditingCat(c)}>
                        <div className="cat-emoji-badge">{c.emoji || '🔖'}</div>
                        <div style={{ flex: 1, minWidth: 0 }}>
                          <div style={{ fontWeight: 600, display: 'flex', alignItems: 'center', gap: 8 }}>
                            <span style={{ whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                              {c.name}
                            </span>
                            {BUILT_IN_NAMES.has(c.name) && (
                              <span className="cat-builtin-pill">Default</span>
                            )}
                          </div>
                          <div className="dim" style={{ fontSize: 12 }}>
                            {count} {count === 1 ? 'transaction' : 'transactions'}
                          </div>
                        </div>
                        <Pencil size={14} className="dim" style={{ flexShrink: 0 }} />
                      </div>
                      {i < incomeCats.length - 1 && <div className="divider" />}
                    </React.Fragment>
                  );
                })}
              </div>
            )}
          </div>
        </div>
      </div>

      {/* Appearance & Workspace info */}
      <div className="grid-2">
        <div className="panel" style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
          <div className="label">Appearance</div>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12 }}>
            <div>
              <div style={{ fontWeight: 600 }}>Theme</div>
              <div className="dim" style={{ fontSize: 12 }}>
                Switch between dark and light mode
              </div>
            </div>
            <div style={{ display: 'flex', gap: 6 }}>
              <button
                className={`chip ${theme === 'dark' ? 'active' : ''}`}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
                onClick={() => onTheme('dark')}
              >
                <Moon size={13} /> Dark
              </button>
              <button
                className={`chip ${theme === 'light' ? 'active' : ''}`}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
                onClick={() => onTheme('light')}
              >
                <Sun size={13} /> Light
              </button>
            </div>
          </div>
          <div className="divider" />
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12 }}>
            <div>
              <div style={{ fontWeight: 600 }}>Privacy mode</div>
              <div className="dim" style={{ fontSize: 12 }}>
                Mask balances and transaction amounts on screen
              </div>
            </div>
            <button
              className={`chip ${hidden ? 'active' : ''}`}
              style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
              onClick={onToggleHidden}
            >
              {hidden ? <EyeOff size={13} /> : <Eye size={13} />}
              {hidden ? 'Hidden' : 'Visible'}
            </button>
          </div>
        </div>

        <div className="panel" style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <div className="label">Sync & workspace</div>
          <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 14 }}>
            <span className="dim">Account</span>
            <span style={{ fontWeight: 500 }}>{userEmail || '—'}</span>
          </div>
          <div className="divider" />
          <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 14 }}>
            <span className="dim">Active workspace</span>
            <span style={{ fontWeight: 600 }}>
              {cur.symbol} {cur.code} · {cur.name}
            </span>
          </div>
          <div className="divider" />
          <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 14 }}>
            <span className="dim">Last synced</span>
            <span className="tnum">
              {ws.updatedAt
                ? new Date(ws.updatedAt).toLocaleString('en-US', {
                    month: 'short',
                    day: 'numeric',
                    hour: 'numeric',
                    minute: '2-digit',
                  })
                : 'Just now'}
            </span>
          </div>
          <div className="divider" />
          <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 14 }}>
            <span className="dim">Records</span>
            <span className="tnum">
              {ws.meta.accounts.length} accounts · {derived.allTxns.length} transactions
            </span>
          </div>
        </div>
      </div>

      {editingCat && (
        <CategoryModal
          ws={ws}
          initial={editingCat === 'new' ? null : editingCat}
          defaultIncome={newIncomeDefault}
          affectedCount={editingCat === 'new' ? 0 : txnCountByCat.get(editingCat.name) || 0}
          onClose={() => setEditingCat(null)}
          onSave={async (cat, prevName) => {
            await onSaveCategory(cat, prevName);
            setEditingCat(null);
          }}
          onDelete={async (cat) => {
            await onDeleteCategory(cat);
            setEditingCat(null);
          }}
        />
      )}
    </div>
  );
}

function CategoryModal({
  ws,
  initial,
  defaultIncome,
  affectedCount,
  onClose,
  onSave,
  onDelete,
}: {
  ws: WorkspaceState;
  initial: Category | null;
  defaultIncome: boolean;
  affectedCount: number;
  onClose: () => void;
  onSave: (cat: Category, previousName: string | null) => Promise<void>;
  onDelete: (cat: Category) => Promise<void>;
}) {
  const builtIn = initial ? BUILT_IN_NAMES.has(initial.name) : false;
  const [name, setName] = useState(initial?.name || '');
  const [emoji, setEmoji] = useState(initial?.emoji || '🔖');
  const [income, setIncome] = useState(initial ? initial.income : defaultIncome);
  const [budget, setBudget] = useState(
    initial?.budget != null && initial.budget > 0 ? String(initial.budget) : '',
  );
  const [error, setError] = useState<string | null>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [saving, setSaving] = useState(false);

  const fallbackName = income ? 'Other Income' : 'Other';

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = name.trim();
    if (!trimmed) {
      setError('Please enter a category name.');
      return;
    }
    if (RESERVED_NAMES.has(trimmed)) {
      setError(`"${trimmed}" is a reserved system category name.`);
      return;
    }
    const existingConflict = ws.meta.categories.find(
      (c) =>
        c.name.toLowerCase() === trimmed.toLowerCase() &&
        (!initial || c.name !== initial.name),
    );
    if (existingConflict) {
      setError(`A category named "${existingConflict.name}" already exists.`);
      return;
    }

    const parsedBudget = parseFloat(budget);
    const nextCat: Category = {
      name: builtIn && initial ? initial.name : trimmed,
      emoji: emoji.trim() || '🔖',
      income,
      budget: !income && !Number.isNaN(parsedBudget) && parsedBudget > 0 ? parsedBudget : null,
    };

    setSaving(true);
    setError(null);
    try {
      await onSave(nextCat, initial ? initial.name : null);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Failed to save category.');
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!initial || builtIn) return;
    setSaving(true);
    setError(null);
    try {
      await onDelete(initial);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : 'Failed to delete category.');
      setSaving(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <form className="modal" onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
          <h3 style={{ margin: 0 }}>{initial ? `Edit ${initial.name}` : 'New category'}</h3>
          <button type="button" className="btn btn-ghost" style={{ padding: 6 }} onClick={onClose}>
            <X size={16} />
          </button>
        </div>

        {!initial && (
          <div style={{ display: 'flex', gap: 8 }}>
            <button
              type="button"
              className={`chip ${!income ? 'active' : ''}`}
              onClick={() => setIncome(false)}
            >
              Spending
            </button>
            <button
              type="button"
              className={`chip ${income ? 'active' : ''}`}
              onClick={() => setIncome(true)}
            >
              Income
            </button>
          </div>
        )}

        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            Name
          </div>
          <input
            className="input"
            placeholder="Category name (e.g. Dining, Subscriptions)"
            value={name}
            onChange={(e) => {
              setName(e.target.value);
              setError(null);
            }}
            disabled={builtIn}
            required
            autoFocus={!builtIn}
          />
          {builtIn && (
            <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
              Default fallback category name cannot be changed.
            </div>
          )}
          {initial && !builtIn && name.trim() && name.trim() !== initial.name && affectedCount > 0 && (
            <div className="dim" style={{ fontSize: 12, marginTop: 4 }}>
              Renaming will also update {affectedCount} existing{' '}
              {affectedCount === 1 ? 'transaction' : 'transactions'}.
            </div>
          )}
        </div>

        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            Emoji
          </div>
          <div style={{ display: 'flex', gap: 10, alignItems: 'center' }}>
            <div className="cat-emoji-badge" style={{ width: 44, height: 44, fontSize: 22 }}>
              {emoji.trim() || '🔖'}
            </div>
            <input
              className="input"
              placeholder="Paste or type an emoji"
              value={emoji}
              onChange={(e) => setEmoji(e.target.value.slice(0, 8))}
            />
          </div>
          <div className="emoji-picker-grid">
            {EMOJI_PRESETS.map((em) => (
              <button
                key={em}
                type="button"
                className={`emoji-opt ${emoji === em ? 'active' : ''}`}
                onClick={() => setEmoji(em)}
              >
                {em}
              </button>
            ))}
          </div>
        </div>

        {!income && (
          <div>
            <div className="label" style={{ marginBottom: 6 }}>
              Monthly budget (optional · {ws.currency.symbol})
            </div>
            <input
              className="input tnum"
              type="number"
              min="0"
              step="any"
              placeholder={`Leave blank for no budget (${ws.currency.symbol})`}
              value={budget}
              onChange={(e) => setBudget(e.target.value)}
            />
          </div>
        )}

        {error && (
          <div className="neg" style={{ fontSize: 13 }}>
            {error}
          </div>
        )}

        {confirmDelete && initial && !builtIn ? (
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
              {affectedCount > 0
                ? `${affectedCount} ${affectedCount === 1 ? 'transaction' : 'transactions'} will be moved to "${fallbackName}".`
                : `Any future references will fall back to "${fallbackName}".`}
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
            {initial && !builtIn && (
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
