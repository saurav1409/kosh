import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  Check,
  Copy,
  Download,
  ExternalLink,
  Eye,
  EyeOff,
  FileSpreadsheet,
  KeyRound,
  Pencil,
  Plus,
  RefreshCw,
  Search,
  ShieldCheck,
  Sparkles,
  Star,
  Trash2,
  Upload,
  X,
} from 'lucide-react';
import {
  applyVaultDedup,
  createVaultId,
  displaySubtitle,
  findVaultDuplicateGroups,
  formatCardNumber,
  generateStrongPassword,
  maskSecret,
  matchesVaultQuery,
  parseVaultPayload,
  passwordStrength,
  sortVaultItems,
  VAULT_SCHEMAS,
  VAULT_TYPE_ORDER,
  VAULT_TYPES,
  VaultCustomField,
  VaultItem,
  VaultItemType,
} from './vaultTypes';
import {
  exportVaultXlsx,
  isExcelOrCsvBytes,
  mergeVaultItems,
  parseVaultExcelOrCsv,
} from './vaultExcel';

export function VaultPage({
  items,
  updatedAt,
  hidden,
  onSaveAll,
  onToast,
}: {
  items: VaultItem[];
  updatedAt: number;
  hidden: boolean;
  onSaveAll: (next: VaultItem[], toastMsg?: string) => Promise<void>;
  onToast: (msg: string) => void;
}) {
  const [search, setSearch] = useState('');
  const [filter, setFilter] = useState<'ALL' | 'FAV' | VaultItemType>('ALL');
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [revealed, setRevealed] = useState<Record<string, boolean>>({});
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const [editing, setEditing] = useState<VaultItem | { newType: VaultItemType } | null>(null);
  const [importPreview, setImportPreview] = useState<{
    fileName: string;
    items: VaultItem[];
    warnings: string[];
  } | null>(null);
  const [dedupSelected, setDedupSelected] = useState<Set<string> | null>(null);
  const [importBusy, setImportBusy] = useState(false);
  const [dedupBusy, setDedupBusy] = useState(false);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const clipClearTimerRef = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (clipClearTimerRef.current != null) window.clearTimeout(clipClearTimerRef.current);
    };
  }, []);

  useEffect(() => {
    if (!importPreview && !dedupSelected) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return;
      if (importPreview && !importBusy) setImportPreview(null);
      if (dedupSelected && !dedupBusy) setDedupSelected(null);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [importPreview, importBusy, dedupSelected, dedupBusy]);

  const dupGroups = useMemo(() => findVaultDuplicateGroups(items), [items]);
  const dupCount = useMemo(() => dupGroups.reduce((s, g) => s + g.removeCount, 0), [dupGroups]);

  // Immediately re-mask all secrets whenever global privacy mode turns on or item changes.
  useEffect(() => {
    if (hidden) setRevealed({});
  }, [hidden]);

  useEffect(() => {
    setRevealed({});
  }, [selectedId]);

  const counts = useMemo(() => {
    const map: Record<string, number> = { ALL: items.length, FAV: 0 };
    for (const t of VAULT_TYPE_ORDER) map[t] = 0;
    for (const item of items) {
      map[item.type] = (map[item.type] || 0) + 1;
      if (item.favorite) map.FAV++;
    }
    return map;
  }, [items]);

  const filtered = useMemo(() => {
    return sortVaultItems(
      items.filter((item) => {
        if (filter === 'FAV' && !item.favorite) return false;
        if (filter !== 'ALL' && filter !== 'FAV' && item.type !== filter) return false;
        return matchesVaultQuery(item, search);
      }),
    );
  }, [items, filter, search]);

  const selected = useMemo(() => {
    if (selectedId) {
      const found = filtered.find((i) => i.id === selectedId) || items.find((i) => i.id === selectedId);
      if (found) return found;
    }
    return filtered[0] || null;
  }, [filtered, items, selectedId]);

  const toggleReveal = (key: string) => {
    setRevealed((prev) => ({ ...prev, [key]: !prev[key] }));
  };

  const copyField = async (key: string, label: string, value: string, isSecret = false) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopiedKey(key);
      onToast(isSecret ? `Copied ${label} (clears in 30s)` : `Copied ${label}`);
      setTimeout(() => setCopiedKey((cur) => (cur === key ? null : cur)), 1600);
      if (isSecret) {
        if (clipClearTimerRef.current != null) window.clearTimeout(clipClearTimerRef.current);
        clipClearTimerRef.current = window.setTimeout(() => {
          clipClearTimerRef.current = null;
          navigator.clipboard
            .readText()
            .then((cur) => {
              if (cur === value) return navigator.clipboard.writeText('');
            })
            .catch(() => {
              navigator.clipboard.writeText('').catch(() => {});
            });
        }, 30_000);
      }
    } catch {
      onToast('Could not copy to clipboard');
    }
  };

  const handleToggleFavorite = async (item: VaultItem) => {
    const now = Date.now();
    const next = items.map((i) => (i.id === item.id ? { ...i, favorite: !i.favorite, updatedAt: now } : i));
    try {
      await onSaveAll(next);
    } catch (err) {
      onToast(err instanceof Error ? `Failed to update: ${err.message}` : 'Failed to update favorite');
    }
  };

  const handleSaveItem = async (saved: VaultItem) => {
    const exists = items.some((i) => i.id === saved.id);
    const next = exists ? items.map((i) => (i.id === saved.id ? saved : i)) : [saved, ...items];
    await onSaveAll(next, exists ? `Updated “${saved.title}” & synced` : `Saved “${saved.title}” to Vault & synced`);
    setSelectedId(saved.id);
    setEditing(null);
  };

  const handleDeleteItem = async (item: VaultItem) => {
    if (!confirm(`Delete “${item.title}” from your Secure Vault? This will sync to your phone.`)) return;
    const next = items.filter((i) => i.id !== item.id);
    try {
      await onSaveAll(next, `Deleted “${item.title}”`);
      if (selectedId === item.id) setSelectedId(null);
      setEditing(null);
    } catch (err) {
      onToast(err instanceof Error ? `Delete failed: ${err.message}` : 'Failed to delete item');
    }
  };

  const handleExportExcel = () => {
    if (items.length > 0 && !confirm('Export Vault as an Excel (.xlsx) workbook? Keep the downloaded file in a safe place.')) {
      return;
    }
    const bytes = exportVaultXlsx(items);
    const copy = new Uint8Array(bytes.byteLength);
    copy.set(bytes);
    const blob = new Blob([copy], {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `kosh-vault-${new Date().toISOString().slice(0, 10)}.xlsx`;
    a.click();
    URL.revokeObjectURL(url);
    onToast(
      items.length === 0
        ? 'Downloaded blank Vault Excel template (.xlsx)'
        : `Exported ${items.length} vault ${items.length === 1 ? 'item' : 'items'} to Excel`,
    );
  };

  const handleExportJson = () => {
    if (items.length === 0) {
      onToast('Vault is empty');
      return;
    }
    if (!confirm('Export Vault as a plain JSON file? Keep the downloaded file in a safe place.')) return;
    const blob = new Blob([JSON.stringify({ vaultVersion: 1, items: sortVaultItems(items) }, null, 2)], {
      type: 'application/json',
    });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `kosh-vault-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
    onToast(`Exported ${items.length} vault ${items.length === 1 ? 'item' : 'items'} to JSON`);
  };

  const handleImportFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    try {
      const buf = await file.arrayBuffer();
      const bytes = new Uint8Array(buf);
      let imported: VaultItem[] = [];
      let warnings: string[] = [];

      if (isExcelOrCsvBytes(bytes)) {
        const res = await parseVaultExcelOrCsv(bytes);
        imported = res.items;
        warnings = res.warnings;
      } else {
        const text = new TextDecoder('utf-8').decode(bytes);
        imported = parseVaultPayload(text);
      }

      if (imported.length === 0) {
        onToast(warnings[0] || 'No valid vault items found in that file');
        return;
      }
      setImportPreview({ fileName: file.name, items: imported, warnings });
    } catch (err) {
      onToast(err instanceof Error ? `Import failed: ${err.message}` : 'Could not read that file');
    }
  };

  const confirmImportPreview = async () => {
    if (!importPreview || importBusy) return;
    setImportBusy(true);
    try {
      const { merged, added, updated } = mergeVaultItems(items, importPreview.items);
      const msg =
        added > 0 && updated > 0
          ? `Imported ${added} new and updated ${updated} vault items`
          : added > 0
          ? `Imported ${added} new vault ${added === 1 ? 'item' : 'items'}`
          : `Updated ${updated} vault ${updated === 1 ? 'item' : 'items'}`;
      await onSaveAll(merged, `${msg} & synced`);
      setImportPreview(null);
    } catch (err) {
      onToast(err instanceof Error ? `Import failed: ${err.message}` : 'Failed to save imported items');
    } finally {
      setImportBusy(false);
    }
  };

  const openDedupModal = () => {
    if (dupGroups.length === 0) {
      onToast('No duplicate items found');
      return;
    }
    setDedupSelected(new Set(dupGroups.map((g) => g.key)));
  };

  const confirmDedup = async () => {
    if (!dedupSelected || dedupBusy) return;
    const chosen = dupGroups.filter((g) => dedupSelected.has(g.key));
    const removed = chosen.reduce((s, g) => s + g.removeCount, 0);
    if (removed === 0) {
      setDedupSelected(null);
      return;
    }
    setDedupBusy(true);
    try {
      const next = applyVaultDedup(items, chosen);
      await onSaveAll(next, `Removed ${removed} duplicate ${removed === 1 ? 'item' : 'items'} & synced`);
      setDedupSelected(null);
    } catch (err) {
      onToast(err instanceof Error ? `Dedup failed: ${err.message}` : 'Failed to remove duplicates');
    } finally {
      setDedupBusy(false);
    }
  };

  const defaultNewType: VaultItemType =
    filter !== 'ALL' && filter !== 'FAV' ? filter : 'LOGIN';

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      {/* Header */}
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}>
        <div>
          <h1 style={{ margin: 0, fontSize: 26, fontWeight: 700, display: 'flex', alignItems: 'center', gap: 10 }}>
            <ShieldCheck size={24} style={{ color: 'var(--accent)' }} /> Secure Vault
          </h1>
          <div className="dim" style={{ fontSize: 13, marginTop: 4 }}>
            {items.length} saved {items.length === 1 ? 'item' : 'items'} · Synced with Kosh Android
            {updatedAt > 0 ? ` · Updated ${new Date(updatedAt).toLocaleString()}` : ''}
          </div>
        </div>
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          <input
            ref={fileInputRef}
            type="file"
            accept=".xlsx,.csv,.json,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,text/csv,application/json"
            style={{ display: 'none' }}
            onChange={handleImportFile}
          />
          <button
            className="btn btn-ghost"
            onClick={openDedupModal}
            style={dupCount > 0 ? { color: 'var(--warn)', borderColor: 'color-mix(in srgb, var(--warn) 45%, transparent)' } : undefined}
            title="Find and merge duplicate vault entries"
          >
            <Sparkles size={15} /> {dupCount > 0 ? `Remove duplicates (${dupCount})` : 'Remove duplicates'}
          </button>
          <button
            className="btn btn-ghost"
            onClick={() => fileInputRef.current?.click()}
            title="Import from Excel (.xlsx), CSV, or JSON"
          >
            <Upload size={15} /> Import Excel / CSV
          </button>
          <button
            className="btn btn-ghost"
            onClick={handleExportExcel}
            title={items.length === 0 ? 'Download Vault Excel template (.xlsx)' : 'Export Vault as Excel (.xlsx)'}
          >
            <FileSpreadsheet size={15} /> {items.length === 0 ? 'Excel Template' : 'Export Excel'}
          </button>
          {items.length > 0 && (
            <button className="btn btn-ghost" onClick={handleExportJson} title="Export Vault as JSON">
              <Download size={15} /> JSON
            </button>
          )}
          <button className="btn btn-primary" onClick={() => setEditing({ newType: defaultNewType })}>
            <Plus size={16} /> Add to Vault
          </button>
        </div>
      </div>

      {/* Search + Category filter strip */}
      <div className="panel" style={{ display: 'flex', flexDirection: 'column', gap: 12, padding: 16 }}>
        <div style={{ position: 'relative' }}>
          <Search
            size={16}
            style={{ position: 'absolute', left: 14, top: '50%', transform: 'translateY(-50%)', color: 'var(--dim)' }}
          />
          <input
            className="input"
            style={{ paddingLeft: 40, paddingRight: search ? 36 : 14 }}
            placeholder="Search websites, banks, card last 4 digits, IDs, tags, or notes…"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
          {search && (
            <button
              type="button"
              onClick={() => setSearch('')}
              style={{
                position: 'absolute',
                right: 10,
                top: '50%',
                transform: 'translateY(-50%)',
                border: 'none',
                background: 'transparent',
                color: 'var(--dim)',
                cursor: 'pointer',
              }}
            >
              <X size={16} />
            </button>
          )}
        </div>

        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 7 }}>
          <button className={`chip ${filter === 'ALL' ? 'active' : ''}`} onClick={() => setFilter('ALL')}>
            All ({counts.ALL})
          </button>
          {(counts.FAV > 0 || filter === 'FAV') && (
            <button className={`chip ${filter === 'FAV' ? 'active' : ''}`} onClick={() => setFilter('FAV')}>
              ★ Favorites ({counts.FAV})
            </button>
          )}
          {VAULT_TYPE_ORDER.map((t) => (
            <button key={t} className={`chip ${filter === t ? 'active' : ''}`} onClick={() => setFilter(t)}>
              {VAULT_TYPES[t].emoji} {VAULT_TYPES[t].label}
              {counts[t] > 0 ? ` (${counts[t]})` : ''}
            </button>
          ))}
        </div>
      </div>

      {/* Empty state */}
      {items.length === 0 ? (
        <div className="panel" style={{ padding: 36, textAlign: 'center', display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 14 }}>
          <div className="brand-dot" style={{ width: 56, height: 56, borderRadius: 18 }}>
            <KeyRound size={26} />
          </div>
          <h2 style={{ margin: 0, fontSize: 20 }}>Your Secure Vault is ready</h2>
          <p className="dim" style={{ maxWidth: 520, margin: 0, lineHeight: 1.6, fontSize: 14 }}>
            Store website logins & passwords, bank account numbers & IFSC codes, credit/debit card details, government
            IDs, and secure notes in one place — synced automatically with your Kosh Android app.
          </p>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, justifyContent: 'center', marginTop: 6 }}>
            <button className="btn btn-primary" onClick={() => fileInputRef.current?.click()}>
              <Upload size={15} /> Import Excel (.xlsx / .csv)
            </button>
            {VAULT_TYPE_ORDER.map((t) => (
              <button key={t} className="btn btn-ghost" onClick={() => setEditing({ newType: t })}>
                {VAULT_TYPES[t].emoji} Add {VAULT_TYPES[t].singular}
              </button>
            ))}
          </div>
        </div>
      ) : (
        <div className="vault-layout">
          {/* Left: Item list */}
          <div className="panel vault-list-panel thin-scroll">
            {filtered.length === 0 ? (
              <div className="dim" style={{ padding: 20, textAlign: 'center', fontSize: 14 }}>
                No vault items match your search or filter.
              </div>
            ) : (
              filtered.map((item) => {
                const isActive = selected?.id === item.id;
                return (
                  <div
                    key={item.id}
                    className={`vault-list-row ${isActive ? 'active' : ''}`}
                    onClick={() => setSelectedId(item.id)}
                  >
                    <div className="cat-emoji-badge">{VAULT_TYPES[item.type].emoji}</div>
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                        <span style={{ fontWeight: 600, fontSize: 14, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                          {item.title}
                        </span>
                      </div>
                      <div className="dim" style={{ fontSize: 12, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', marginTop: 2 }}>
                        {displaySubtitle(item)}
                      </div>
                      {item.tags.length > 0 && (
                        <div style={{ fontSize: 11, color: 'var(--accent)', marginTop: 3, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                          {item.tags.map((t) => `#${t}`).join(' ')}
                        </div>
                      )}
                    </div>
                    <button
                      type="button"
                      className="vault-icon-btn"
                      title={item.favorite ? 'Remove from favorites' : 'Pin to favorites'}
                      onClick={(e) => {
                        e.stopPropagation();
                        handleToggleFavorite(item);
                      }}
                    >
                      <Star
                        size={16}
                        fill={item.favorite ? '#f5b971' : 'none'}
                        color={item.favorite ? '#f5b971' : 'var(--dim)'}
                      />
                    </button>
                  </div>
                );
              })
            )}
          </div>

          {/* Right: Selected Item Detail */}
          <div className="panel vault-detail-panel">
            {!selected ? (
              <div className="dim" style={{ padding: 28, textAlign: 'center' }}>
                Select an item from the list to view or copy details.
              </div>
            ) : (
              <VaultDetailView
                item={selected}
                hidden={hidden}
                revealed={revealed}
                copiedKey={copiedKey}
                onToggleReveal={toggleReveal}
                onCopy={copyField}
                onToggleFavorite={() => handleToggleFavorite(selected)}
                onEdit={() => setEditing(selected)}
                onDelete={() => handleDeleteItem(selected)}
              />
            )}
          </div>
        </div>
      )}

      {/* Add / Edit Modal */}
      {editing && (
        <VaultItemModal
          initial={'id' in editing ? editing : null}
          initialType={'id' in editing ? editing.type : editing.newType}
          onClose={() => setEditing(null)}
          onSave={handleSaveItem}
          onDelete={'id' in editing ? () => handleDeleteItem(editing) : undefined}
        />
      )}

      {/* Excel / CSV / JSON Import Preview Modal */}
      {importPreview && (
        <div className="modal-backdrop" onClick={() => setImportPreview(null)}>
          <div className="modal" style={{ maxWidth: 580 }} onClick={(e) => e.stopPropagation()}>
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 10 }}>
              <div>
                <h2 style={{ margin: 0, fontSize: 19 }}>Import into Secure Vault</h2>
                <div className="dim" style={{ fontSize: 12, marginTop: 2 }}>{importPreview.fileName}</div>
              </div>
              <button type="button" className="btn btn-ghost" style={{ padding: 8 }} onClick={() => setImportPreview(null)}>
                <X size={16} />
              </button>
            </div>

            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
              {VAULT_TYPE_ORDER.map((t) => {
                const count = importPreview.items.filter((i) => i.type === t).length;
                if (!count) return null;
                return (
                  <span key={t} className="chip active" style={{ cursor: 'default' }}>
                    {VAULT_TYPES[t].emoji} {count} {count === 1 ? VAULT_TYPES[t].singular : VAULT_TYPES[t].label}
                  </span>
                );
              })}
            </div>

            <div className="vault-fields-box thin-scroll" style={{ maxHeight: 260, overflowY: 'auto' }}>
              {importPreview.items.slice(0, 12).map((item, idx) => (
                <React.Fragment key={item.id}>
                  {idx > 0 && <div className="divider" />}
                  <div className="vault-field-row" style={{ padding: '10px 14px' }}>
                    <span style={{ fontSize: 18 }}>{VAULT_TYPES[item.type].emoji}</span>
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div style={{ fontWeight: 600, fontSize: 14 }}>{item.title}</div>
                      <div className="dim" style={{ fontSize: 12, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                        {displaySubtitle(item)}
                      </div>
                    </div>
                    <span className="cat-builtin-pill">{VAULT_TYPES[item.type].singular}</span>
                  </div>
                </React.Fragment>
              ))}
              {importPreview.items.length > 12 && (
                <div className="dim" style={{ padding: '10px 14px', fontSize: 12, textAlign: 'center', borderTop: '1px solid var(--line)' }}>
                  +{importPreview.items.length - 12} more items
                </div>
              )}
            </div>

            {importPreview.warnings.length > 0 && (
              <div style={{ fontSize: 12, color: 'var(--warn)', background: 'var(--surface-hi)', padding: 10, borderRadius: 12 }}>
                {importPreview.warnings.slice(0, 4).map((w, i) => (
                  <div key={i}>• {w}</div>
                ))}
                {importPreview.warnings.length > 4 && <div>• +{importPreview.warnings.length - 4} more</div>}
              </div>
            )}

            <div className="dim" style={{ fontSize: 12 }}>
              Existing items with matching type, name, and number/username will be updated in place; new items will be added and synced to your phone.
            </div>

            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8 }}>
              <button type="button" className="btn btn-ghost" onClick={() => setImportPreview(null)} disabled={importBusy}>
                Cancel
              </button>
              <button type="button" className="btn btn-primary" onClick={confirmImportPreview} disabled={importBusy}>
                {importBusy
                  ? 'Importing…'
                  : `Import ${importPreview.items.length} ${importPreview.items.length === 1 ? 'item' : 'items'}`}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Remove Duplicates Modal */}
      {dedupSelected && (
        <div className="modal-backdrop" onClick={() => setDedupSelected(null)}>
          <div className="modal" style={{ maxWidth: 600 }} onClick={(e) => e.stopPropagation()}>
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 10 }}>
              <div>
                <h2 style={{ margin: 0, fontSize: 19 }}>Remove duplicates</h2>
                <div className="dim" style={{ fontSize: 12, marginTop: 2 }}>
                  Grouped by website + username, account/card number, or title. Missing fields, tags, and notes merge into the newest copy.
                </div>
              </div>
              <button type="button" className="btn btn-ghost" style={{ padding: 8 }} onClick={() => setDedupSelected(null)}>
                <X size={16} />
              </button>
            </div>

            {dupGroups.length > 1 && (
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', fontSize: 12 }}>
                <span className="dim">
                  {dupGroups.filter((g) => dedupSelected.has(g.key)).length} of {dupGroups.length} groups selected
                </span>
                <button
                  type="button"
                  className="btn btn-ghost"
                  style={{ padding: '4px 10px', fontSize: 12 }}
                  onClick={() =>
                    setDedupSelected(
                      dedupSelected.size === dupGroups.length ? new Set() : new Set(dupGroups.map((g) => g.key)),
                    )
                  }
                >
                  {dedupSelected.size === dupGroups.length ? 'Deselect all' : 'Select all'}
                </button>
              </div>
            )}

            <div className="vault-fields-box thin-scroll" style={{ maxHeight: 340, overflowY: 'auto' }}>
              {dupGroups.map((group, idx) => {
                const checked = dedupSelected.has(group.key);
                return (
                  <React.Fragment key={group.key}>
                    {idx > 0 && <div className="divider" />}
                    <label
                      className="vault-field-row"
                      style={{ padding: '12px 14px', cursor: 'pointer', alignItems: 'center' }}
                    >
                      <input
                        type="checkbox"
                        checked={checked}
                        onChange={(e) => {
                          const next = new Set(dedupSelected);
                          if (e.target.checked) next.add(group.key);
                          else next.delete(group.key);
                          setDedupSelected(next);
                        }}
                      />
                      <span style={{ fontSize: 18 }}>{VAULT_TYPES[group.merged.type].emoji}</span>
                      <div style={{ flex: 1, minWidth: 0 }}>
                        <div style={{ fontWeight: 600, fontSize: 14 }}>{group.merged.title}</div>
                        <div className="dim" style={{ fontSize: 12, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                          {group.items.length} copies → 1 · {displaySubtitle(group.merged)}
                        </div>
                        {group.hasPasswordConflict && (
                          <div style={{ fontSize: 11, color: 'var(--warn)', marginTop: 2, fontWeight: 500 }}>
                            Different passwords/PINs — keeps newest
                          </div>
                        )}
                      </div>
                      <span className="cat-builtin-pill">{VAULT_TYPES[group.merged.type].singular}</span>
                    </label>
                  </React.Fragment>
                );
              })}
            </div>

            {(() => {
              const removeTotal = dupGroups
                .filter((g) => dedupSelected.has(g.key))
                .reduce((s, g) => s + g.removeCount, 0);
              return (
                <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8 }}>
                  <button type="button" className="btn btn-ghost" onClick={() => setDedupSelected(null)} disabled={dedupBusy}>
                    Cancel
                  </button>
                  <button
                    type="button"
                    className="btn btn-primary"
                    disabled={removeTotal === 0 || dedupBusy}
                    onClick={confirmDedup}
                  >
                    {dedupBusy
                      ? 'Removing…'
                      : removeTotal > 0
                      ? `Merge & remove ${removeTotal} ${removeTotal === 1 ? 'duplicate' : 'duplicates'}`
                      : 'Select at least one group'}
                  </button>
                </div>
              );
            })()}
          </div>
        </div>
      )}
    </div>
  );
}

function VaultDetailView({
  item,
  hidden,
  revealed,
  copiedKey,
  onToggleReveal,
  onCopy,
  onToggleFavorite,
  onEdit,
  onDelete,
}: {
  item: VaultItem;
  hidden: boolean;
  revealed: Record<string, boolean>;
  copiedKey: string | null;
  onToggleReveal: (key: string) => void;
  onCopy: (key: string, label: string, value: string, isSecret?: boolean) => void;
  onToggleFavorite: () => void;
  onEdit: () => void;
  onDelete: () => void;
}) {
  const specs = VAULT_SCHEMAS[item.type];
  const populated = specs.filter((s) => Boolean(item.fields[s.key]?.trim()));

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      {/* Top header */}
      <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 12, minWidth: 0 }}>
          <div className="cat-emoji-badge" style={{ width: 46, height: 46, fontSize: 22 }}>
            {VAULT_TYPES[item.type].emoji}
          </div>
          <div style={{ minWidth: 0 }}>
            <div style={{ fontSize: 20, fontWeight: 700, wordBreak: 'break-word' }}>{item.title}</div>
            <div className="dim" style={{ fontSize: 12, marginTop: 2 }}>
              {VAULT_TYPES[item.type].singular} · Updated {new Date(item.updatedAt).toLocaleDateString()}
            </div>
          </div>
        </div>
        <div style={{ display: 'flex', gap: 6 }}>
          <button className="btn btn-ghost" style={{ padding: '8px 10px' }} onClick={onToggleFavorite} title="Toggle favorite">
            <Star size={16} fill={item.favorite ? '#f5b971' : 'none'} color={item.favorite ? '#f5b971' : 'var(--dim)'} />
          </button>
          <button className="btn btn-ghost" style={{ padding: '8px 12px' }} onClick={onEdit}>
            <Pencil size={15} /> Edit
          </button>
          <button className="btn btn-danger" style={{ padding: '8px 10px' }} onClick={onDelete} title="Delete">
            <Trash2 size={15} />
          </button>
        </div>
      </div>

      {/* Visual Card Preview for CARD items */}
      {item.type === 'CARD' && (
        <div className="vault-card-visual">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
            <span style={{ fontWeight: 700, fontSize: 16 }}>
              {item.fields.bankName || item.title}
            </span>
            <span style={{ fontSize: 12, fontWeight: 600, color: '#2997ff', letterSpacing: '0.06em', textTransform: 'uppercase' }}>
              {[item.fields.network, item.fields.cardCategory].filter(Boolean).join(' · ') || 'CARD'}
            </span>
          </div>
          <div
            className="vault-mono"
            style={{ fontSize: 21, letterSpacing: '0.12em', fontWeight: 600, cursor: 'pointer', margin: '10px 0' }}
            onClick={() => !hidden && onToggleReveal('cardNumber')}
            title="Click to toggle card number"
          >
            {item.fields.cardNumber
              ? !hidden && revealed.cardNumber
                ? formatCardNumber(item.fields.cardNumber)
                : maskSecret(item.fields.cardNumber, true)
              : '•••• •••• •••• ••••'}
          </div>
          <div style={{ display: 'flex', justifyContent: 'space-between', gap: 16, flexWrap: 'wrap' }}>
            <div>
              <div style={{ fontSize: 10, opacity: 0.65, letterSpacing: '0.08em' }}>CARDHOLDER</div>
              <div style={{ fontSize: 14, fontWeight: 500, marginTop: 2 }}>{item.fields.cardholderName || '—'}</div>
            </div>
            <div>
              <div style={{ fontSize: 10, opacity: 0.65, letterSpacing: '0.08em' }}>EXPIRES</div>
              <div className="vault-mono" style={{ fontSize: 14, marginTop: 2 }}>{item.fields.expiry || '—'}</div>
            </div>
            <div style={{ cursor: 'pointer' }} onClick={() => !hidden && onToggleReveal('cvv')} title="Click to toggle CVV">
              <div style={{ fontSize: 10, opacity: 0.65, letterSpacing: '0.08em' }}>CVV</div>
              <div className="vault-mono" style={{ fontSize: 14, marginTop: 2 }}>
                {item.fields.cvv ? (!hidden && revealed.cvv ? item.fields.cvv : '•••') : '—'}
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Structured fields */}
      {populated.length > 0 && (
        <div className="vault-fields-box">
          {populated.map((spec, idx) => {
            const rawVal = item.fields[spec.key] || '';
            const isSecret = Boolean(spec.secret);
            const isShown = !isSecret || (!hidden && Boolean(revealed[spec.key]));
            const displayVal = !isShown
              ? maskSecret(rawVal, Boolean(spec.isCardNumber || spec.key === 'accountNumber'))
              : spec.isCardNumber
              ? formatCardNumber(rawVal)
              : rawVal;
            const copyId = `f:${spec.key}`;
            const normalizedUrl = spec.isUrl
              ? /^https?:\/\//i.test(rawVal)
                ? rawVal
                : `https://${rawVal}`
              : null;

            return (
              <React.Fragment key={spec.key}>
                {idx > 0 && <div className="divider" />}
                <div className="vault-field-row">
                  <div style={{ flex: 1, minWidth: 0 }}>
                    <div className="label">{spec.label}</div>
                    <div
                      className={isSecret || spec.isCardNumber || spec.key === 'ifsc' || spec.key === 'swift' ? 'vault-mono' : ''}
                      style={{ fontSize: 15, fontWeight: 500, marginTop: 3, wordBreak: 'break-all' }}
                    >
                      {displayVal}
                    </div>
                  </div>
                  <div style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
                    {normalizedUrl && (
                      <a
                        className="vault-icon-btn"
                        href={normalizedUrl}
                        target="_blank"
                        rel="noopener noreferrer"
                        title="Open website"
                      >
                        <ExternalLink size={16} />
                      </a>
                    )}
                    {isSecret && (
                      <button
                        type="button"
                        className="vault-icon-btn"
                        onClick={() => onToggleReveal(spec.key)}
                        disabled={hidden}
                        title={hidden ? 'Turn off privacy mode to reveal' : isShown ? 'Hide' : 'Reveal'}
                      >
                        {isShown ? <EyeOff size={16} /> : <Eye size={16} />}
                      </button>
                    )}
                    <button
                      type="button"
                      className="vault-icon-btn"
                      onClick={() => onCopy(copyId, spec.label, rawVal, isSecret)}
                      title={`Copy ${spec.label}`}
                    >
                      {copiedKey === copyId ? <Check size={16} className="pos" /> : <Copy size={16} />}
                    </button>
                  </div>
                </div>
              </React.Fragment>
            );
          })}
        </div>
      )}

      {/* Custom Fields */}
      {item.customFields.length > 0 && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          <div className="label">Custom fields</div>
          <div className="vault-fields-box">
            {item.customFields.map((cf, idx) => {
              const key = `cf:${cf.id}`;
              const isShown = !cf.secret || (!hidden && Boolean(revealed[key]));
              return (
                <React.Fragment key={cf.id}>
                  {idx > 0 && <div className="divider" />}
                  <div className="vault-field-row">
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div className="label">{cf.label || `Field ${idx + 1}`}</div>
                      <div className={cf.secret ? 'vault-mono' : ''} style={{ fontSize: 15, fontWeight: 500, marginTop: 3, wordBreak: 'break-all' }}>
                        {isShown ? cf.value : maskSecret(cf.value)}
                      </div>
                    </div>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
                      {cf.secret && (
                        <button
                          type="button"
                          className="vault-icon-btn"
                          onClick={() => onToggleReveal(key)}
                          disabled={hidden}
                          title={isShown ? 'Hide' : 'Reveal'}
                        >
                          {isShown ? <EyeOff size={16} /> : <Eye size={16} />}
                        </button>
                      )}
                      <button
                        type="button"
                        className="vault-icon-btn"
                        onClick={() => onCopy(key, cf.label || 'Field', cf.value, Boolean(cf.secret))}
                        title="Copy value"
                      >
                        {copiedKey === key ? <Check size={16} className="pos" /> : <Copy size={16} />}
                      </button>
                    </div>
                  </div>
                </React.Fragment>
              );
            })}
          </div>
        </div>
      )}

      {/* Notes */}
      {item.notes?.trim() && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
            <div className="label">Notes</div>
            <div style={{ display: 'flex', gap: 4 }}>
              {item.type === 'NOTE' && (
                <button
                  type="button"
                  className="vault-icon-btn"
                  onClick={() => onToggleReveal('notes')}
                  disabled={hidden}
                  title={revealed.notes ? 'Hide note' : 'Reveal note'}
                >
                  {!hidden && revealed.notes ? <EyeOff size={15} /> : <Eye size={15} />}
                </button>
              )}
              <button
                type="button"
                className="vault-icon-btn"
                onClick={() => onCopy('notes', 'Notes', item.notes, item.type === 'NOTE')}
                title="Copy notes"
              >
                {copiedKey === 'notes' ? <Check size={15} className="pos" /> : <Copy size={15} />}
              </button>
            </div>
          </div>
          <div className="vault-fields-box" style={{ padding: 14, whiteSpace: 'pre-wrap', fontSize: 14, lineHeight: 1.6 }}>
            {item.type === 'NOTE' && (hidden || !revealed.notes)
              ? '••••••••••••••••••••••••••••••••'
              : item.notes}
          </div>
        </div>
      )}

      {/* Tags */}
      {item.tags.length > 0 && (
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
          {item.tags.map((t) => (
            <span
              key={t}
              style={{
                padding: '4px 10px',
                borderRadius: 999,
                background: 'var(--surface-hi)',
                color: 'var(--accent)',
                fontSize: 12,
                fontWeight: 600,
              }}
            >
              #{t}
            </span>
          ))}
        </div>
      )}
    </div>
  );
}

function VaultItemModal({
  initial,
  initialType,
  onClose,
  onSave,
  onDelete,
}: {
  initial: VaultItem | null;
  initialType: VaultItemType;
  onClose: () => void;
  onSave: (item: VaultItem) => Promise<void>;
  onDelete?: () => Promise<void>;
}) {
  const [type, setType] = useState<VaultItemType>(initial?.type || initialType);
  const [title, setTitle] = useState(initial?.title || '');
  const [favorite, setFavorite] = useState(initial?.favorite || false);
  const [fields, setFields] = useState<Record<string, string>>(() => ({ ...(initial?.fields || {}) }));
  const [customFields, setCustomFields] = useState<VaultCustomField[]>(() =>
    initial?.customFields ? initial.customFields.map((c) => ({ ...c })) : [],
  );
  const [notes, setNotes] = useState(initial?.notes || '');
  const [tagsText, setTagsText] = useState(initial?.tags?.join(', ') || '');
  const [shown, setShown] = useState<Record<string, boolean>>({});
  const [genOpenFor, setGenOpenFor] = useState<string | null>(null);
  const [genLen, setGenLen] = useState(16);
  const [genSymbols, setGenSymbols] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !busy) onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [busy, onClose]);

  const specs = VAULT_SCHEMAS[type];

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!title.trim()) return;
    setBusy(true);
    setError(null);
    try {
      const allowedKeys = new Set(VAULT_SCHEMAS[type].map((s) => s.key));
      const cleanedFields: Record<string, string> = {};
      for (const [k, v] of Object.entries(fields)) {
        if (!allowedKeys.has(k)) continue;
        const trimmed = v.trim();
        if (trimmed) cleanedFields[k] = trimmed;
      }
      const cleanedCustom = customFields
        .map((cf) => ({ ...cf, label: cf.label.trim(), value: cf.value.trim() }))
        .filter((cf) => cf.label || cf.value);
      const parsedTags = Array.from(
        new Set(
          tagsText
            .split(/[,\s]+/)
            .map((t) => t.trim().replace(/^#/, ''))
            .filter(Boolean),
        ),
      );
      const now = Date.now();
      await onSave({
        id: initial?.id || createVaultId(),
        type,
        title: title.trim(),
        subtitle: '',
        favorite,
        tags: parsedTags,
        fields: cleanedFields,
        customFields: cleanedCustom,
        notes: notes.trim(),
        createdAt: initial?.createdAt || now,
        updatedAt: now,
      });
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save vault item');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <form className="modal" style={{ maxWidth: 600 }} onClick={(e) => e.stopPropagation()} onSubmit={submit}>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 10 }}>
          <h2 style={{ margin: 0, fontSize: 19 }}>
            {initial ? 'Edit Vault Item' : 'Add to Secure Vault'}
          </h2>
          <div style={{ display: 'flex', gap: 6 }}>
            <button
              type="button"
              className="btn btn-ghost"
              style={{ padding: 8 }}
              onClick={() => setFavorite((f) => !f)}
              title="Pin to favorites"
            >
              <Star size={16} fill={favorite ? '#f5b971' : 'none'} color={favorite ? '#f5b971' : 'var(--dim)'} />
            </button>
            <button type="button" className="btn btn-ghost" style={{ padding: 8 }} onClick={onClose}>
              <X size={16} />
            </button>
          </div>
        </div>

        {/* Category selector */}
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
          {VAULT_TYPE_ORDER.map((t) => (
            <button
              key={t}
              type="button"
              className={`chip ${type === t ? 'active' : ''}`}
              onClick={() => setType(t)}
            >
              {VAULT_TYPES[t].emoji} {VAULT_TYPES[t].singular}
            </button>
          ))}
        </div>

        {/* Title */}
        <div>
          <div className="label" style={{ marginBottom: 6 }}>Title *</div>
          <input
            className="input"
            value={title}
            onChange={(e) => setTitle(e.target.value)}
            placeholder={VAULT_TYPES[type].titlePlaceholder}
            required
            autoFocus
          />
        </div>

        {/* Type-specific structured fields */}
        <div className="grid-2" style={{ gap: 12 }}>
          {specs.map((spec) => {
            const val = fields[spec.key] || '';
            const isSecret = Boolean(spec.secret);
            const visible = !isSecret || Boolean(shown[spec.key]);
            const fullWidth = spec.isUrl || spec.isPassword || spec.isCardNumber || spec.key === 'accountNumber' || spec.key === 'totpSecret';
            const strength = spec.isPassword && val ? passwordStrength(val) : null;

            return (
              <div key={spec.key} style={{ gridColumn: fullWidth ? '1 / -1' : undefined }}>
                <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 5 }}>
                  <span className="label">{spec.label}</span>
                  {strength && (
                    <span
                      style={{
                        fontSize: 11,
                        fontWeight: 600,
                        color: strength.tone === 'pos' ? 'var(--pos)' : strength.tone === 'neg' ? 'var(--neg)' : 'var(--warn)',
                      }}
                    >
                      {strength.label}
                    </span>
                  )}
                </div>
                <div style={{ position: 'relative', display: 'flex', alignItems: 'center' }}>
                  <input
                    className={`input ${isSecret ? 'vault-mono' : ''}`}
                    type={visible ? 'text' : 'password'}
                    value={val}
                    onChange={(e) => setFields((prev) => ({ ...prev, [spec.key]: e.target.value }))}
                    placeholder={spec.placeholder}
                    style={{ paddingRight: isSecret ? (spec.isPassword ? 76 : 42) : 14 }}
                  />
                  {(isSecret || spec.isPassword) && (
                    <div style={{ position: 'absolute', right: 8, display: 'flex', gap: 2 }}>
                      {spec.isPassword && (
                        <button
                          type="button"
                          className="vault-icon-btn"
                          title="Generate strong password"
                          onClick={() => setGenOpenFor((cur) => (cur === spec.key ? null : spec.key))}
                          style={{ color: genOpenFor === spec.key ? 'var(--accent)' : undefined }}
                        >
                          <Sparkles size={15} />
                        </button>
                      )}
                      {isSecret && (
                        <button
                          type="button"
                          className="vault-icon-btn"
                          title={visible ? 'Hide' : 'Show'}
                          onClick={() => setShown((prev) => ({ ...prev, [spec.key]: !prev[spec.key] }))}
                        >
                          {visible ? <EyeOff size={15} /> : <Eye size={15} />}
                        </button>
                      )}
                    </div>
                  )}
                </div>

                {/* Inline password generator */}
                {spec.isPassword && genOpenFor === spec.key && (
                  <div
                    style={{
                      marginTop: 8,
                      padding: 12,
                      borderRadius: 14,
                      background: 'var(--surface-hi)',
                      border: '1px solid var(--line)',
                      display: 'flex',
                      flexDirection: 'column',
                      gap: 10,
                    }}
                  >
                    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', fontSize: 13 }}>
                      <span style={{ fontWeight: 600 }}>Password generator</span>
                      <span style={{ color: 'var(--accent)', fontWeight: 600 }}>{genLen} chars</span>
                    </div>
                    <input
                      type="range"
                      min={10}
                      max={32}
                      value={genLen}
                      onChange={(e) => setGenLen(Number(e.target.value))}
                    />
                    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
                      <label style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 13, cursor: 'pointer' }}>
                        <input
                          type="checkbox"
                          checked={genSymbols}
                          onChange={(e) => setGenSymbols(e.target.checked)}
                        />
                        Include symbols (!@#$%)
                      </label>
                      <button
                        type="button"
                        className="btn btn-primary"
                        style={{ padding: '7px 12px', fontSize: 13 }}
                        onClick={() => {
                          const pw = generateStrongPassword({ length: genLen, symbols: genSymbols });
                          setFields((prev) => ({ ...prev, [spec.key]: pw }));
                          setShown((prev) => ({ ...prev, [spec.key]: true }));
                        }}
                      >
                        <RefreshCw size={14} /> Generate
                      </button>
                    </div>
                  </div>
                )}
              </div>
            );
          })}
        </div>

        {/* Notes */}
        <div>
          <div className="label" style={{ marginBottom: 6 }}>
            {type === 'NOTE' ? 'Secure Note' : 'Notes / Recovery Info'}
          </div>
          <textarea
            className="input"
            rows={type === 'NOTE' ? 6 : 3}
            style={{ resize: 'vertical', fontFamily: 'inherit' }}
            value={notes}
            onChange={(e) => setNotes(e.target.value)}
            placeholder="Security questions, backup codes, nominee info, branch notes…"
          />
        </div>

        {/* Custom Key-Value Fields */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
            <span className="label">Custom fields</span>
            <button
              type="button"
              className="filter-link"
              onClick={() =>
                setCustomFields((prev) => [...prev, { id: createVaultId(), label: '', value: '', secret: false }])
              }
            >
              + Add custom field
            </button>
          </div>
          {customFields.map((cf, idx) => (
            <div
              key={cf.id}
              style={{
                padding: 12,
                borderRadius: 14,
                background: 'var(--surface-hi)',
                border: '1px solid var(--line)',
                display: 'flex',
                flexDirection: 'column',
                gap: 8,
              }}
            >
              <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                <input
                  className="input"
                  style={{ flex: '1 1 160px', minWidth: 0, background: 'var(--surface)' }}
                  placeholder="Field name (e.g., Security Q, UPI ID)"
                  value={cf.label}
                  onChange={(e) =>
                    setCustomFields((prev) => prev.map((x, i) => (i === idx ? { ...x, label: e.target.value } : x)))
                  }
                />
                <input
                  className="input"
                  style={{ flex: '1.2 1 180px', minWidth: 0, background: 'var(--surface)' }}
                  placeholder="Value"
                  value={cf.value}
                  onChange={(e) =>
                    setCustomFields((prev) => prev.map((x, i) => (i === idx ? { ...x, value: e.target.value } : x)))
                  }
                />
                <button
                  type="button"
                  className="vault-icon-btn"
                  title="Remove field"
                  onClick={() => setCustomFields((prev) => prev.filter((_, i) => i !== idx))}
                >
                  <X size={16} className="neg" />
                </button>
              </div>
              <label style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 12, color: 'var(--dim)', cursor: 'pointer' }}>
                <input
                  type="checkbox"
                  checked={cf.secret}
                  onChange={(e) =>
                    setCustomFields((prev) => prev.map((x, i) => (i === idx ? { ...x, secret: e.target.checked } : x)))
                  }
                />
                Mask value as secret
              </label>
            </div>
          ))}
        </div>

        {/* Tags */}
        <div>
          <div className="label" style={{ marginBottom: 6 }}>Tags (comma separated)</div>
          <input
            className="input"
            value={tagsText}
            onChange={(e) => setTagsText(e.target.value)}
            placeholder="personal, banking, work, tax"
          />
        </div>

        {error && (
          <div className="neg" style={{ fontSize: 13 }}>
            {error}
          </div>
        )}

        {/* Footer */}
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10, marginTop: 6 }}>
          {onDelete ? (
            <button type="button" className="btn btn-danger" onClick={onDelete} disabled={busy}>
              <Trash2 size={15} /> Delete
            </button>
          ) : (
            <div />
          )}
          <div style={{ display: 'flex', gap: 8 }}>
            <button type="button" className="btn btn-ghost" onClick={onClose} disabled={busy}>
              Cancel
            </button>
            <button type="submit" className="btn btn-primary" disabled={busy || !title.trim()}>
              {busy ? 'Saving…' : initial ? 'Save changes' : 'Save to Vault'}
            </button>
          </div>
        </div>
      </form>
    </div>
  );
}
