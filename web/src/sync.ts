import { collection, doc, onSnapshot, setDoc, Unsubscribe } from 'firebase/firestore';
import { db } from './firebase';
import { CurrencySpec, Txn, WorkspacePayload, WorkspaceState } from './types';
import { sortVaultItems, VaultItem } from './vaultTypes';
import { seal, VaultKey } from './vaultCrypto';

const WEB_DEVICE_ID = (() => {
  const key = 'kosh.web.deviceId';
  let id = localStorage.getItem(key);
  if (!id) {
    id = 'web:' + Math.random().toString(36).slice(2, 12);
    localStorage.setItem(key, id);
  }
  return id;
})();

const EMPTY_META: WorkspacePayload = {
  koshBackup: 3,
  accounts: [],
  categories: [],
  holdings: [],
  people: [],
  recurring: [],
  rules: [],
  points: [],
  settings: [],
};

export function subscribeWorkspaces(
  uid: string,
  onChange: (workspaces: Record<string, WorkspaceState>) => void,
): Unsubscribe {
  const state: Record<string, WorkspaceState> = {};
  const monthUnsubs = new Map<string, Unsubscribe>();

  const emit = () => {
    const copy: Record<string, WorkspaceState> = {};
    for (const [k, v] of Object.entries(state)) {
      copy[k] = { ...v, txnsByMonth: { ...v.txnsByMonth } };
    }
    onChange(copy);
  };

  const metaCol = collection(db, 'users', uid, 'kosh_meta');
  const unsubMeta = onSnapshot(metaCol, (snap) => {
    for (const d of snap.docs) {
      const data = d.data();
      const code = String(data.code || d.id);
      const currency: CurrencySpec = {
        code,
        symbol: String(data.symbol || (code === 'INR' ? '₹' : '$')),
        name: String(data.name || code),
        indianGrouping: Boolean(data.indianGrouping),
        custom: Boolean(data.custom),
      };
      let parsed: WorkspacePayload = EMPTY_META;
      try {
        if (typeof data.payload === 'string') {
          const obj = JSON.parse(data.payload);
          parsed = {
            koshBackup: obj.koshBackup || 3,
            accounts: obj.accounts || [],
            categories: obj.categories || [],
            holdings: obj.holdings || [],
            people: obj.people || [],
            recurring: obj.recurring || [],
            rules: obj.rules || [],
            points: obj.points || [],
            settings: obj.settings || [],
          };
        }
      } catch {
        // ignore malformed payload
      }
      state[code] = {
        currency,
        updatedAt: Number(data.updatedAt || 0),
        meta: parsed,
        txnsByMonth: state[code]?.txnsByMonth || {},
      };

      if (!monthUnsubs.has(code)) {
        const mCol = collection(db, 'users', uid, 'kosh_meta', code, 'months');
        const unsubM = onSnapshot(mCol, (mSnap) => {
          const byMonth: Record<string, Txn[]> = {};
          for (const md of mSnap.docs) {
            const mData = md.data();
            const mKey = String(mData.month || md.id);
            try {
              const obj = JSON.parse(String(mData.payload || '{}'));
              byMonth[mKey] = Array.isArray(obj.txns) ? obj.txns : [];
            } catch {
              byMonth[mKey] = [];
            }
          }
          if (state[code]) {
            state[code] = { ...state[code], txnsByMonth: byMonth };
            emit();
          }
        });
        monthUnsubs.set(code, unsubM);
      }
    }
    emit();
  });

  return () => {
    unsubMeta();
    for (const u of monthUnsubs.values()) u();
    monthUnsubs.clear();
  };
}

export async function saveMonthTxns(uid: string, code: string, monthKey: string, txns: Txn[]) {
  const payload = JSON.stringify({
    koshBackup: 3,
    txns: [...txns].sort((a, b) => b.timestamp - a.timestamp || b.id - a.id),
  });
  await setDoc(doc(db, 'users', uid, 'kosh_meta', code, 'months', monthKey), {
    month: monthKey,
    updatedAt: Date.now(),
    updatedBy: WEB_DEVICE_ID,
    payload,
  });
}

export async function saveWorkspaceMeta(uid: string, currency: CurrencySpec, meta: WorkspacePayload) {
  const payload = JSON.stringify({ ...meta, koshBackup: 3, txns: [] });
  await setDoc(doc(db, 'users', uid, 'kosh_meta', currency.code), {
    code: currency.code,
    symbol: currency.symbol,
    name: currency.name,
    indianGrouping: currency.indianGrouping,
    custom: currency.custom,
    updatedAt: Date.now(),
    updatedBy: WEB_DEVICE_ID,
    payload,
  });
}

/** The vault document as stored: `payload` is sealed with the vault passphrase (or plain, from an older app). */
export function subscribeVault(
  uid: string,
  onChange: (payload: string | null, updatedAt: number) => void,
): Unsubscribe {
  const ref = doc(db, 'users', uid, 'kosh_vault', 'vault');
  return onSnapshot(ref, (snap) => {
    if (!snap.exists()) {
      onChange(null, 0);
      return;
    }
    const data = snap.data();
    onChange(typeof data.payload === 'string' ? data.payload : null, Number(data.updatedAt || 0));
  });
}

/** Saves the vault sealed with the vault key. It is never written unencrypted. */
export async function saveVaultItems(uid: string, items: VaultItem[], key: VaultKey) {
  const sorted = sortVaultItems(items);
  const payload = await seal(JSON.stringify({ vaultVersion: 1, items: sorted }), key);
  await setDoc(doc(db, 'users', uid, 'kosh_vault', 'vault'), {
    version: 2,
    updatedAt: Date.now(),
    updatedBy: WEB_DEVICE_ID,
    payload,
  });
}
