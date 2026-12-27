export type VaultItemType = 'LOGIN' | 'BANK' | 'CARD' | 'IDENTITY' | 'NOTE';

export interface VaultCustomField {
  id: string;
  label: string;
  value: string;
  secret: boolean;
}

export interface VaultItem {
  id: string;
  type: VaultItemType;
  title: string;
  subtitle: string;
  favorite: boolean;
  tags: string[];
  fields: Record<string, string>;
  customFields: VaultCustomField[];
  notes: string;
  createdAt: number;
  updatedAt: number;
}

export interface VaultFieldSpec {
  key: string;
  label: string;
  placeholder?: string;
  secret?: boolean;
  isPassword?: boolean;
  isUrl?: boolean;
  isCardNumber?: boolean;
}

export const VAULT_TYPES: Record<
  VaultItemType,
  { label: string; singular: string; emoji: string; titlePlaceholder: string }
> = {
  LOGIN: {
    label: 'Logins',
    singular: 'Website Login',
    emoji: '🔑',
    titlePlaceholder: 'e.g., Gmail, Amazon, Zerodha',
  },
  BANK: {
    label: 'Bank Accounts',
    singular: 'Bank Account',
    emoji: '🏦',
    titlePlaceholder: 'e.g., HDFC Salary Account',
  },
  CARD: {
    label: 'Cards',
    singular: 'Credit / Debit Card',
    emoji: '💳',
    titlePlaceholder: 'e.g., ICICI Amazon Pay Credit Card',
  },
  IDENTITY: {
    label: 'Codes & IDs',
    singular: 'Code / ID',
    emoji: '🪪',
    titlePlaceholder: 'e.g., PAN Card, Passport, Locker Code',
  },
  NOTE: {
    label: 'Secure Notes',
    singular: 'Secure Note',
    emoji: '📝',
    titlePlaceholder: 'e.g., Wi-Fi & Backup Recovery Codes',
  },
};

export const VAULT_TYPE_ORDER: VaultItemType[] = ['LOGIN', 'BANK', 'CARD', 'IDENTITY', 'NOTE'];

export const VAULT_SCHEMAS: Record<VaultItemType, VaultFieldSpec[]> = {
  LOGIN: [
    { key: 'url', label: 'Website / App URL', placeholder: 'https://example.com', isUrl: true },
    { key: 'username', label: 'Username / Email / Phone', placeholder: 'name@example.com' },
    { key: 'password', label: 'Password', placeholder: 'Enter or generate password', secret: true, isPassword: true },
    { key: 'totpSecret', label: '2FA / Recovery Info', placeholder: 'Backup codes or authenticator note', secret: true },
  ],
  BANK: [
    { key: 'bankName', label: 'Bank Name', placeholder: 'e.g., HDFC Bank, Chase' },
    { key: 'accountHolder', label: 'Account Holder', placeholder: 'Full name on account' },
    { key: 'accountType', label: 'Account Type', placeholder: 'Savings / Current / Salary / NRE' },
    { key: 'accountNumber', label: 'Account Number', placeholder: 'Full account number', secret: true },
    { key: 'ifsc', label: 'IFSC / Routing / Sort Code', placeholder: 'e.g., HDFC0001234' },
    { key: 'micr', label: 'MICR No.', placeholder: '9-digit MICR code' },
    { key: 'swift', label: 'SWIFT / BIC Code', placeholder: 'Optional international code' },
    { key: 'branch', label: 'Branch', placeholder: 'Branch name or city' },
    { key: 'branchCode', label: 'PR Code / Branch Code', placeholder: 'Branch or PR code' },
    { key: 'branchPhone', label: 'Branch Phone / Helpline', placeholder: 'Branch phone or RM contact' },
    { key: 'customerId', label: 'Customer ID / CIF / CRN', placeholder: 'Login / CIF ID' },
    { key: 'netbankingPassword', label: 'I-Banking / NetBanking Password', placeholder: 'Online login password', secret: true, isPassword: true },
    { key: 'transactionPassword', label: 'Transaction / Profile Password', placeholder: 'Optional transaction password', secret: true, isPassword: true },
    { key: 'upiPin', label: 'UPI PIN / MPIN', placeholder: '4 or 6 digit PIN', secret: true },
    { key: 'atmPin', label: 'Debit / ATM PIN', placeholder: '4 digit PIN', secret: true },
    { key: 'rmContact', label: 'RM / Additional Contact', placeholder: 'Optional RM phone or email' },
  ],
  CARD: [
    { key: 'cardCategory', label: 'Card Type', placeholder: 'Credit Card / Debit Card / Forex' },
    { key: 'network', label: 'Network', placeholder: 'Visa / Mastercard / RuPay / Amex' },
    { key: 'bankName', label: 'Issuing Bank', placeholder: 'e.g., ICICI, Amex, Citi' },
    { key: 'cardholderName', label: 'Holder (Name on Card)', placeholder: 'Cardholder full name' },
    { key: 'cardNumber', label: 'Card Number', placeholder: '1234 5678 9012 3456', secret: true, isCardNumber: true },
    { key: 'expiry', label: 'Expiration (MM/YY)', placeholder: '08/29' },
    { key: 'cvv', label: 'Security Code (CVV)', placeholder: '3 or 4 digits', secret: true },
    { key: 'pin', label: 'Card / ATM PIN', placeholder: '4 digit PIN', secret: true },
    { key: 'paymentLimitInternet', label: 'Payment Limit (Internet)', placeholder: 'Online / e-commerce limit' },
    { key: 'paymentLimitShop', label: 'Payment Limit (Shop / POS)', placeholder: 'Retail / tap / swipe limit' },
    { key: 'creditLimit', label: 'Credit Limit', placeholder: 'e.g., ₹5,00,000' },
    { key: 'branchCode', label: 'Branch Code', placeholder: 'Issuing branch code' },
    { key: 'billingDay', label: 'Statement / Due Date', placeholder: 'e.g., Bill 12th, Due 2nd' },
    { key: 'customerCare', label: 'Helpline / Block Number', placeholder: '24x7 card support number' },
  ],
  IDENTITY: [
    { key: 'idNumber', label: 'Code / ID Number', placeholder: 'Secret code or document number', secret: true },
    { key: 'docType', label: 'Document / Code Type', placeholder: 'Code / PIN / PAN / Aadhaar / Passport / License' },
    { key: 'holderName', label: 'Full Name', placeholder: 'Name as printed on document' },
    { key: 'issuingAuthority', label: 'Issuing Authority / Country', placeholder: 'e.g., Govt of India' },
    { key: 'issueDate', label: 'Issue Date', placeholder: 'YYYY-MM-DD' },
    { key: 'expiryDate', label: 'Expiry Date', placeholder: 'YYYY-MM-DD (if applicable)' },
  ],
  NOTE: [],
};

export function createVaultId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return 'v-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 10);
}

export function formatCardNumber(raw: string): string {
  const digits = raw.replace(/\D/g, '');
  if (!digits) return raw;
  if (digits.length === 15) {
    return `${digits.slice(0, 4)} ${digits.slice(4, 10)} ${digits.slice(10)}`;
  }
  return digits.replace(/(.{4})/g, '$1 ').trim();
}

export function maskSecret(raw: string, keepLast4 = false): string {
  const trimmed = raw.trim();
  if (!trimmed) return '';
  if (keepLast4) {
    const digits = trimmed.replace(/\D/g, '');
    if (digits.length >= 6) return `•••• •••• •••• ${digits.slice(-4)}`;
    if (trimmed.length >= 6) return `••••••${trimmed.slice(-4)}`;
  }
  const len = Math.max(6, Math.min(14, trimmed.length));
  return '•'.repeat(len);
}

export function displaySubtitle(item: VaultItem): string {
  if (item.subtitle?.trim()) return item.subtitle.trim();
  const f = item.fields || {};
  switch (item.type) {
    case 'LOGIN':
      return (
        f.username?.trim() ||
        f.url?.replace(/^https?:\/\//i, '').replace(/\/$/, '').trim() ||
        'Website login'
      );
    case 'BANK': {
      const digits = (f.accountNumber || '').replace(/\D/g, '');
      const parts = [f.bankName?.trim(), digits.length >= 4 ? `•••• ${digits.slice(-4)}` : ''].filter(Boolean);
      return parts.join(' · ') || f.accountType?.trim() || 'Bank account';
    }
    case 'CARD': {
      const digits = (f.cardNumber || '').replace(/\D/g, '');
      const parts = [
        f.bankName?.trim() || f.network?.trim(),
        digits.length >= 4 ? `•••• ${digits.slice(-4)}` : '',
        f.expiry?.trim(),
      ].filter(Boolean);
      return parts.join(' · ') || f.cardCategory?.trim() || 'Card';
    }
    case 'IDENTITY': {
      const idVal = (f.idNumber || '').trim();
      const parts = [f.docType?.trim(), idVal.length >= 4 ? `•••• ${idVal.slice(-4)}` : ''].filter(Boolean);
      return parts.join(' · ') || 'ID & document';
    }
    case 'NOTE': {
      const firstLine = (item.notes || '')
        .split('\n')
        .map((s) => s.trim())
        .find(Boolean);
      if (firstLine) return firstLine.slice(0, 64);
      if (item.customFields.length > 0) {
        return `${item.customFields.length} custom ${item.customFields.length === 1 ? 'field' : 'fields'}`;
      }
      return 'Secure note';
    }
  }
}

export function matchesVaultQuery(item: VaultItem, rawQuery: string): boolean {
  const q = rawQuery.trim().toLowerCase();
  if (!q) return true;
  const meta = VAULT_TYPES[item.type];
  if (item.title.toLowerCase().includes(q)) return true;
  if (item.subtitle?.toLowerCase().includes(q)) return true;
  if (meta.label.toLowerCase().includes(q) || meta.singular.toLowerCase().includes(q)) return true;
  if (item.tags.some((t) => t.toLowerCase().includes(q))) return true;
  if (item.notes?.toLowerCase().includes(q)) return true;

  const secretKeys = new Set(VAULT_SCHEMAS[item.type].filter((s) => s.secret).map((s) => s.key));
  for (const [k, v] of Object.entries(item.fields || {})) {
    if (!secretKeys.has(k) && v.toLowerCase().includes(q)) return true;
  }
  for (const cf of item.customFields || []) {
    if (cf.label.toLowerCase().includes(q)) return true;
    if (!cf.secret && cf.value.toLowerCase().includes(q)) return true;
  }
  if (/^[\d\s•*xX-]+$/.test(q)) {
    const digits = q.replace(/\D/g, '');
    if (digits.length >= 2 && digits.length <= 4) {
      const cardLast4 = (item.fields?.cardNumber || '').replace(/\D/g, '').slice(-4);
      const acctLast4 = (item.fields?.accountNumber || '').replace(/\D/g, '').slice(-4);
      if (cardLast4.includes(digits) || acctLast4.includes(digits)) return true;
    }
  }
  return false;
}

export function sortVaultItems(items: VaultItem[]): VaultItem[] {
  return [...items].sort((a, b) => {
    if (a.favorite !== b.favorite) return a.favorite ? -1 : 1;
    return b.updatedAt - a.updatedAt;
  });
}

export function parseVaultPayload(raw: string): VaultItem[] {
  if (!raw?.trim()) return [];
  const obj = JSON.parse(raw);
  const arr = Array.isArray(obj?.items) ? obj.items : Array.isArray(obj) ? obj : [];
  const out: VaultItem[] = [];
  for (const entry of arr) {
    if (!entry || typeof entry !== 'object') continue;
    const title = String(entry.title || '').trim();
    if (!title) continue;
    const rawType = String(entry.type || 'NOTE').toUpperCase();
    const type: VaultItemType = (VAULT_TYPE_ORDER.includes(rawType as VaultItemType) ? rawType : 'NOTE') as VaultItemType;
    const fields: Record<string, string> = {};
    if (entry.fields && typeof entry.fields === 'object') {
      for (const [k, v] of Object.entries(entry.fields)) {
        if (k && v != null && String(v).length > 0) fields[k] = String(v);
      }
    }
    const customFields: VaultCustomField[] = Array.isArray(entry.customFields)
      ? entry.customFields
          .filter((cf: unknown) => cf && typeof cf === 'object')
          .map((cf: Record<string, unknown>) => ({
            id: String(cf.id || createVaultId()),
            label: String(cf.label || '').trim(),
            value: String(cf.value || ''),
            secret: Boolean(cf.secret),
          }))
          .filter((cf: VaultCustomField) => cf.label.length > 0 || cf.value.length > 0)
      : [];
    const tags: string[] = Array.isArray(entry.tags)
      ? entry.tags.map((t: unknown) => String(t || '').trim()).filter(Boolean)
      : [];
    const now = Date.now();
    const createdAt = Number(entry.createdAt) > 0 ? Number(entry.createdAt) : now;
    const updatedAt = Number(entry.updatedAt) > 0 ? Number(entry.updatedAt) : createdAt;

    out.push({
      id: String(entry.id || createVaultId()),
      type,
      title,
      subtitle: String(entry.subtitle || ''),
      favorite: Boolean(entry.favorite),
      tags,
      fields,
      customFields,
      notes: String(entry.notes || ''),
      createdAt,
      updatedAt,
    });
  }
  return sortVaultItems(out);
}

export function generateStrongPassword(opts: {
  length?: number;
  upper?: boolean;
  lower?: boolean;
  digits?: boolean;
  symbols?: boolean;
} = {}): string {
  const length = Math.max(8, Math.min(48, opts.length ?? 16));
  const u = 'ABCDEFGHJKLMNPQRSTUVWXYZ';
  const l = 'abcdefghijkmnopqrstuvwxyz';
  const d = '23456789';
  const s = '!@#$%^&*-_=+?';

  const pools: string[] = [];
  if (opts.upper !== false) pools.push(u);
  if (opts.lower !== false) pools.push(l);
  if (opts.digits !== false) pools.push(d);
  if (opts.symbols !== false) pools.push(s);
  if (pools.length === 0) pools.push(u, l, d);

  const randInt = (max: number) => {
    const buf = new Uint32Array(1);
    crypto.getRandomValues(buf);
    return buf[0] % max;
  };

  const chars: string[] = [];
  for (const pool of pools) {
    if (chars.length < length) chars.push(pool[randInt(pool.length)]);
  }
  const all = pools.join('');
  while (chars.length < length) {
    chars.push(all[randInt(all.length)]);
  }
  for (let i = chars.length - 1; i > 0; i--) {
    const j = randInt(i + 1);
    [chars[i], chars[j]] = [chars[j], chars[i]];
  }
  return chars.join('');
}

export function passwordStrength(pw: string): { label: string; score: number; tone: 'neg' | 'warn' | 'pos' } {
  if (!pw) return { label: 'Empty', score: 0, tone: 'neg' };
  let pts = 0;
  if (pw.length >= 8) pts++;
  if (pw.length >= 12) pts++;
  if (pw.length >= 16) pts++;
  if (/[A-Z]/.test(pw) && /[a-z]/.test(pw)) pts++;
  if (/\d/.test(pw)) pts++;
  if (/[^A-Za-z0-9]/.test(pw)) pts++;
  if (pts <= 2) return { label: 'Weak', score: 0.3, tone: 'neg' };
  if (pts <= 4) return { label: 'Fair', score: 0.65, tone: 'warn' };
  return { label: 'Strong', score: 1, tone: 'pos' };
}

export interface VaultDuplicateGroup {
  key: string;
  items: VaultItem[];
  merged: VaultItem;
  hasPasswordConflict: boolean;
  removeCount: number;
}

const SECRET_CONFLICT_KEYS = [
  'password',
  'totpSecret',
  'netbankingPassword',
  'transactionPassword',
  'upiPin',
  'atmPin',
  'pin',
  'cvv',
  'idNumber',
];

function normText(s?: string): string {
  return (s || '').trim().toLowerCase().replace(/\s+/g, ' ');
}

function hostOf(url?: string): string {
  const raw = (url || '').trim().toLowerCase();
  if (!raw) return '';
  const noScheme = raw.replace(/^https?:\/\//, '').replace(/^www\./, '');
  return noScheme.split(/[/?#]/)[0].trim();
}

export function vaultDedupKey(item: VaultItem): string {
  const titleNorm = normText(item.title);
  const f = item.fields || {};
  switch (item.type) {
    case 'LOGIN': {
      const user = normText(f.username);
      const host = hostOf(f.url);
      if (host && user) return `LOGIN:h:${host}|${user}`;
      if (user) return `LOGIN:t:${titleNorm}|${user}`;
      return `LOGIN:t:${titleNorm}`;
    }
    case 'BANK': {
      const digits = (f.accountNumber || '').replace(/\D/g, '');
      if (digits.length >= 6) return `BANK:n:${digits}`;
      return `BANK:t:${titleNorm}|${normText(f.bankName)}${digits ? `|${digits}` : ''}`;
    }
    case 'CARD': {
      const digits = (f.cardNumber || '').replace(/\D/g, '');
      if (digits.length >= 6) return `CARD:n:${digits}`;
      return `CARD:t:${titleNorm}|${normText(f.bankName)}${digits ? `|${digits}` : ''}`;
    }
    case 'IDENTITY': {
      const idNorm = (f.idNumber || '').replace(/\s+/g, '').toLowerCase();
      if (idNorm) return `IDENTITY:n:${idNorm}`;
      return `IDENTITY:t:${titleNorm}|${normText(f.docType)}`;
    }
    case 'NOTE':
      return `NOTE:t:${titleNorm}`;
  }
}

function itemRichness(item: VaultItem): number {
  const fieldCount = Object.values(item.fields || {}).filter((v) => v && v.trim().length > 0).length;
  return fieldCount + (item.customFields?.length || 0) + (item.notes?.trim() ? 1 : 0) + (item.tags?.length || 0);
}

export function findVaultDuplicateGroups(items: VaultItem[]): VaultDuplicateGroup[] {
  const buckets = new Map<string, VaultItem[]>();
  for (const item of items) {
    const key = vaultDedupKey(item);
    const list = buckets.get(key);
    if (list) list.push(item);
    else buckets.set(key, [item]);
  }

  const groups: VaultDuplicateGroup[] = [];
  for (const [key, list] of buckets.entries()) {
    if (list.length <= 1) continue;
    const ordered = [...list].sort((a, b) => {
      if (b.updatedAt !== a.updatedAt) return b.updatedAt - a.updatedAt;
      return itemRichness(b) - itemRichness(a);
    });
    const keeper = ordered[0];

    const mergedFields: Record<string, string> = {};
    for (let i = ordered.length - 1; i >= 0; i--) {
      for (const [k, v] of Object.entries(ordered[i].fields || {})) {
        if (v && v.trim().length > 0) mergedFields[k] = v;
      }
    }

    const seenCustom = new Set<string>();
    const mergedCustom: VaultCustomField[] = [];
    for (const item of ordered) {
      for (const cf of item.customFields || []) {
        const sig = `${cf.label.trim().toLowerCase()}|${cf.value.trim()}`;
        if (!seenCustom.has(sig)) {
          seenCustom.add(sig);
          mergedCustom.push(cf);
        }
      }
    }

    const seenTags = new Set<string>();
    const mergedTags: string[] = [];
    for (const item of ordered) {
      for (const raw of item.tags || []) {
        const t = raw.trim();
        if (t && !seenTags.has(t)) {
          seenTags.add(t);
          mergedTags.push(t);
        }
      }
    }

    const noteParts: string[] = [];
    for (const item of ordered) {
      const n = (item.notes || '').trim();
      if (n && !noteParts.some((p) => p.toLowerCase().includes(n.toLowerCase()))) {
        noteParts.push(n);
      }
    }

    const hasPasswordConflict = SECRET_CONFLICT_KEYS.some((k) => {
      const vals = new Set(
        ordered.map((it) => (it.fields?.[k] || '').trim()).filter((v) => v.length > 0),
      );
      return vals.size > 1;
    });

    const subtitle = ordered.map((it) => (it.subtitle || '').trim()).find(Boolean) || '';
    const createdAt = Math.min(...ordered.map((it) => it.createdAt || Date.now()));
    const updatedAt = Math.max(Date.now(), ...ordered.map((it) => it.updatedAt || 0));

    const merged: VaultItem = {
      ...keeper,
      subtitle,
      favorite: ordered.some((it) => it.favorite),
      tags: mergedTags,
      fields: mergedFields,
      customFields: mergedCustom,
      notes: noteParts.join('\n---\n'),
      createdAt,
      updatedAt,
    };

    groups.push({
      key,
      items: ordered,
      merged,
      hasPasswordConflict,
      removeCount: ordered.length - 1,
    });
  }

  return groups.sort((a, b) => b.removeCount - a.removeCount);
}

export function applyVaultDedup(items: VaultItem[], groupsToMerge: VaultDuplicateGroup[]): VaultItem[] {
  if (groupsToMerge.length === 0) return items;
  const removeItems = new Set<VaultItem>();
  const replacements = new Map<VaultItem, VaultItem>();
  const removeIds = new Set<string>();
  const replacementById = new Map<string, VaultItem>();
  for (const g of groupsToMerge) {
    const keeper = g.items[0];
    if (keeper) replacements.set(keeper, g.merged);
    replacementById.set(g.merged.id, g.merged);
    for (let i = 0; i < g.items.length; i++) {
      const it = g.items[i];
      if (i > 0) {
        removeItems.add(it);
        if (it.id !== g.merged.id) removeIds.add(it.id);
      }
    }
  }
  const emittedIds = new Set<string>();
  const out: VaultItem[] = [];
  for (const it of items) {
    if (removeItems.has(it) || removeIds.has(it.id)) continue;
    const rep = replacements.get(it) || replacementById.get(it.id);
    if (rep) {
      if (emittedIds.has(rep.id)) continue;
      emittedIds.add(rep.id);
      out.push(rep);
    } else {
      out.push(it);
    }
  }
  return out;
}
