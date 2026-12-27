import {
  createVaultId,
  sortVaultItems,
  VaultCustomField,
  VaultItem,
  VaultItemType,
} from './vaultTypes';

export interface VaultExcelParseResult {
  items: VaultItem[];
  warnings: string[];
  sheetCount: number;
}

interface SheetTable {
  name: string;
  rows: string[][];
}

// ------------------------------------------------------------------ Column Headers (export)

const BANK_HEADERS = [
  'Title',
  'Bank name',
  'Account no.',
  'IFSC Code',
  'Branch',
  'Customer id',
  'I banking password',
  'Micr no',
  'Branch phone no',
  'Pr code / Branch code',
  'Account Holder',
  'Account Type',
  'SWIFT',
  'Transaction Password',
  'UPI PIN',
  'ATM PIN',
  'RM Contact',
  'Tags',
  'Note',
  'Custom Fields',
];

const CARD_HEADERS = [
  'Card name',
  'Card Number',
  'Pin',
  'Holder',
  'Expiration',
  'Security Code',
  'Payment Limit Internet',
  'Payment Limit Shop',
  'Note',
  'Branch code',
  'Issuing Bank',
  'Network',
  'Card Type',
  'Credit Limit',
  'Statement / Due Date',
  'Helpline',
  'Tags',
  'Custom Fields',
];

const LOGIN_HEADERS = [
  'Account',
  'Email',
  'Password',
  'Web Site',
  'Note',
  '2FA / Recovery',
  'Tags',
  'Custom Fields',
];

const CODE_HEADERS = [
  'Item name',
  'Code',
  'Document Type',
  'Full Name',
  'Issuing Authority',
  'Issue Date',
  'Expiry Date',
  'Tags',
  'Note',
  'Custom Fields',
];

const NOTE_HEADERS = ['Title', 'Note', 'Tags', 'Custom Fields'];

// ------------------------------------------------------------------ Public API

export function isExcelOrCsvBytes(bytes: Uint8Array): boolean {
  if (bytes.length >= 2 && bytes[0] === 0x50 && bytes[1] === 0x4b) return true;
  const head = new TextDecoder('utf-8', { fatal: false })
    .decode(bytes.subarray(0, Math.min(64, bytes.length)))
    .replace(/^\uFEFF/, '')
    .trimStart();
  return !(head.startsWith('{') || head.startsWith('['));
}

export async function parseVaultExcelOrCsv(bytes: Uint8Array): Promise<VaultExcelParseResult> {
  const isZip = bytes.length >= 2 && bytes[0] === 0x50 && bytes[1] === 0x4b;
  const sheets: SheetTable[] = isZip
    ? await readAllXlsxSheets(bytes)
    : [{ name: 'Sheet1', rows: readCsvTable(new TextDecoder('utf-8').decode(bytes)) }];

  const items: VaultItem[] = [];
  const warnings: string[] = [];

  for (const sheet of sheets) {
    if (/^(guide|instructions)$/i.test(sheet.name.trim())) continue;
    parseSheetInto(sheet, items, warnings);
  }

  if (items.length === 0 && warnings.length === 0) {
    warnings.push(
      'No recognizable vault rows were found. Make sure columns have headers like Bank name, Card name, Account, or Item name.',
    );
  }
  return { items, warnings, sheetCount: sheets.length };
}

export function exportVaultXlsx(items: VaultItem[]): Uint8Array {
  const byType: Record<VaultItemType, VaultItem[]> = {
    LOGIN: [],
    BANK: [],
    CARD: [],
    IDENTITY: [],
    NOTE: [],
  };
  for (const item of sortVaultItems(items)) byType[item.type].push(item);

  const sheets: Array<[string, string]> = [
    [
      'Logins',
      buildSheetXml(
        LOGIN_HEADERS,
        byType.LOGIN.map((item) => [
          item.title,
          item.fields.username || '',
          item.fields.password || '',
          item.fields.url || '',
          item.notes || '',
          item.fields.totpSecret || '',
          item.tags.join(', '),
          encodeCustomFields(item.customFields),
        ]),
      ),
    ],
    [
      'Bank Accounts',
      buildSheetXml(
        BANK_HEADERS,
        byType.BANK.map((item) => [
          item.title,
          item.fields.bankName || '',
          item.fields.accountNumber || '',
          item.fields.ifsc || '',
          item.fields.branch || '',
          item.fields.customerId || '',
          item.fields.netbankingPassword || '',
          item.fields.micr || '',
          item.fields.branchPhone || '',
          item.fields.branchCode || '',
          item.fields.accountHolder || '',
          item.fields.accountType || '',
          item.fields.swift || '',
          item.fields.transactionPassword || '',
          item.fields.upiPin || '',
          item.fields.atmPin || '',
          item.fields.rmContact || '',
          item.tags.join(', '),
          item.notes || '',
          encodeCustomFields(item.customFields),
        ]),
      ),
    ],
    [
      'Cards',
      buildSheetXml(
        CARD_HEADERS,
        byType.CARD.map((item) => [
          item.title,
          item.fields.cardNumber || '',
          item.fields.pin || '',
          item.fields.cardholderName || '',
          item.fields.expiry || '',
          item.fields.cvv || '',
          item.fields.paymentLimitInternet || '',
          item.fields.paymentLimitShop || '',
          item.notes || '',
          item.fields.branchCode || '',
          item.fields.bankName || '',
          item.fields.network || '',
          item.fields.cardCategory || '',
          item.fields.creditLimit || '',
          item.fields.billingDay || '',
          item.fields.customerCare || '',
          item.tags.join(', '),
          encodeCustomFields(item.customFields),
        ]),
      ),
    ],
    [
      'Codes & IDs',
      buildSheetXml(
        CODE_HEADERS,
        byType.IDENTITY.map((item) => [
          item.title,
          item.fields.idNumber || '',
          item.fields.docType || '',
          item.fields.holderName || '',
          item.fields.issuingAuthority || '',
          item.fields.issueDate || '',
          item.fields.expiryDate || '',
          item.tags.join(', '),
          item.notes || '',
          encodeCustomFields(item.customFields),
        ]),
      ),
    ],
    [
      'Secure Notes',
      buildSheetXml(
        NOTE_HEADERS,
        byType.NOTE.map((item) => [
          item.title,
          item.notes || '',
          item.tags.join(', '),
          encodeCustomFields(item.customFields),
        ]),
      ),
    ],
  ];

  const enc = new TextEncoder();
  const files: Array<{ name: string; data: Uint8Array }> = [
    { name: '[Content_Types].xml', data: enc.encode(contentTypesXml(sheets.length)) },
    { name: '_rels/.rels', data: enc.encode(rootRelsXml()) },
    { name: 'xl/workbook.xml', data: enc.encode(workbookXml(sheets.map(([n]) => n))) },
    { name: 'xl/_rels/workbook.xml.rels', data: enc.encode(workbookRelsXml(sheets.length)) },
    { name: 'xl/styles.xml', data: enc.encode(stylesXml()) },
    ...sheets.map(([, xml], idx) => ({
      name: `xl/worksheets/sheet${idx + 1}.xml`,
      data: enc.encode(xml),
    })),
  ];

  return buildZipStore(files);
}

/** Merges imported items into existing vault items by ID or natural key. */
export function mergeVaultItems(
  existing: VaultItem[],
  imported: VaultItem[],
): { merged: VaultItem[]; added: number; updated: number } {
  const next = existing.map((x) => ({ ...x, fields: { ...x.fields }, customFields: [...x.customFields], tags: [...x.tags] }));
  let added = 0;
  let updated = 0;
  const now = Date.now();

  for (const inc of imported) {
    let idx = next.findIndex((cur) => cur.id === inc.id);
    if (idx < 0) {
      const incKey = naturalKey(inc);
      idx = next.findIndex((cur) => naturalKey(cur) === incKey);
    }
    if (idx >= 0) {
      const prev = next[idx];
      const mergedFields = { ...prev.fields, ...inc.fields };
      const customSeen = new Set<string>();
      const mergedCustom: VaultCustomField[] = [];
      for (const cf of [...prev.customFields, ...inc.customFields]) {
        const k = `${cf.label.trim().toLowerCase()}|${cf.value.trim()}`;
        if (!customSeen.has(k)) {
          customSeen.add(k);
          mergedCustom.push(cf);
        }
      }
      const mergedTags = Array.from(new Set([...prev.tags, ...inc.tags].map((t) => t.trim()).filter(Boolean)));
      next[idx] = {
        ...prev,
        title: inc.title,
        subtitle: inc.subtitle || prev.subtitle,
        favorite: prev.favorite || inc.favorite,
        tags: mergedTags,
        fields: mergedFields,
        customFields: mergedCustom,
        notes: inc.notes || prev.notes,
        updatedAt: Math.max(now, inc.updatedAt),
      };
      updated++;
    } else {
      next.push({ ...inc, updatedAt: inc.updatedAt > 0 ? inc.updatedAt : now });
      added++;
    }
  }
  return { merged: sortVaultItems(next), added, updated };
}

function naturalKey(item: VaultItem): string {
  const title = item.title.trim().toLowerCase();
  let disc = '';
  if (item.type === 'LOGIN') disc = (item.fields.username || '').trim().toLowerCase();
  else if (item.type === 'BANK') disc = (item.fields.accountNumber || '').replace(/\D/g, '');
  else if (item.type === 'CARD') disc = (item.fields.cardNumber || '').replace(/\D/g, '');
  else if (item.type === 'IDENTITY') disc = (item.fields.docType || '').trim().toLowerCase();
  return `${item.type}|${title}|${disc}`;
}

// ------------------------------------------------------------------ Table Detection & Mapping

const BANK_ACCT_KEYS = new Set(['accountno', 'accountnumber', 'acctno', 'accno', 'acno']);

function norm(h: string): string {
  return h.trim().toLowerCase().replace(/[^a-z0-9]/g, '');
}

function inferTypeFromSheetName(name: string): VaultItemType | null {
  const n = norm(name);
  if (n.includes('bank')) return 'BANK';
  if (n.includes('card') || n.includes('credit') || n.includes('debit')) return 'CARD';
  if (n.includes('login') || n.includes('password') || n.includes('website') || n.includes('account')) return 'LOGIN';
  if (n.includes('code') || n.includes('pin') || n.includes('id') || n.includes('doc')) return 'IDENTITY';
  if (n.includes('note')) return 'NOTE';
  return null;
}

function detectHeaderRowType(row: string[], fallbackHint: VaultItemType | null): VaultItemType | null {
  const cols = new Set(row.map(norm).filter(Boolean));
  if (cols.size < 2) return null;

  const hasAny = (list: string[]) => list.some((k) => cols.has(k));

  if (
    cols.has('bankname') ||
    (Array.from(cols).some((c) => BANK_ACCT_KEYS.has(c)) &&
      hasAny(['ifsc', 'ifsccode', 'micr', 'micrno', 'customerid', 'ibankingpassword', 'netbankingpassword', 'branch', 'branchcode', 'prcodebranchcode']))
  ) {
    return 'BANK';
  }

  if (
    hasAny(['cardname', 'cardnumber', 'cardno']) ||
    (hasAny(['securitycode', 'cvv', 'cvc']) &&
      hasAny(['expiration', 'expiry', 'holder', 'cardholder', 'paymentlimitinternet', 'paymentlimitshop']))
  ) {
    return 'CARD';
  }

  if (
    hasAny(['account', 'service', 'site', 'website', 'url', 'app', 'login', 'title', 'name']) &&
    hasAny(['password', 'pass', 'pwd']) &&
    hasAny(['email', 'username', 'userid', 'website', 'url', 'loginid', 'account'])
  ) {
    return 'LOGIN';
  }

  if (
    hasAny(['itemname', 'item', 'codename', 'document', 'documentname', 'idname', 'title', 'name']) &&
    hasAny(['code', 'idnumber', 'idno', 'documentnumber', 'docnumber', 'passcode', 'secretcode'])
  ) {
    return 'IDENTITY';
  }

  if (hasAny(['title', 'name']) && hasAny(['note', 'notes']) && (fallbackHint === 'NOTE' || cols.size <= 4)) {
    return 'NOTE';
  }

  if (fallbackHint && hasAny(['name', 'title', 'item', 'account', 'bank', 'card'])) {
    return fallbackHint;
  }
  return null;
}

function parseSheetInto(sheet: SheetTable, outItems: VaultItem[], warnings: string[]) {
  let activeType: VaultItemType | null = null;
  let activeRawHeaders: string[] = [];
  let activeNormHeaders: string[] = [];
  const sheetHint = inferTypeFromSheetName(sheet.name);

  for (let rIdx = 0; rIdx < sheet.rows.length; rIdx++) {
    const row = sheet.rows[rIdx];
    if (row.every((c) => !c.trim())) continue;

    const detected = detectHeaderRowType(row, activeType === null ? sheetHint : null);
    if (detected) {
      activeType = detected;
      activeRawHeaders = row.map((c) => c.trim());
      activeNormHeaders = activeRawHeaders.map(norm);
      continue;
    }

    if (!activeType) continue;
    const item = parseRow(activeType, activeRawHeaders, activeNormHeaders, row, sheet.name, rIdx + 1, warnings);
    if (item) outItems.push(item);
  }
}

function parseRow(
  type: VaultItemType,
  rawHeaders: string[],
  normHeaders: string[],
  row: string[],
  sheetName: string,
  rowNum: number,
  warnings: string[],
): VaultItem | null {
  const fields: Record<string, string> = {};
  const customFields: VaultCustomField[] = [];
  let title = '';
  let notes = '';
  let tags: string[] = [];

  const putField = (key: string, rawHeader: string, value: string, isSecret: boolean) => {
    if (!value) return;
    const existing = fields[key];
    if (!existing) {
      fields[key] = value;
    } else if (existing.toLowerCase() !== value.toLowerCase()) {
      customFields.push({
        id: createVaultId(),
        label: `${rawHeader} (2)`,
        value,
        secret: isSecret,
      });
    }
  };

  const maxCols = Math.max(normHeaders.length, row.length);
  for (let col = 0; col < maxCols; col++) {
    const hNorm = normHeaders[col] || '';
    const hRaw = rawHeaders[col] || `Column ${col + 1}`;
    const rawVal = (row[col] || '').trim();
    if (!rawVal || !hNorm) continue;

    if (hNorm === 'tags' || hNorm === 'tag') {
      tags = Array.from(
        new Set(
          rawVal
            .split(/[,\s]+/)
            .map((t) => t.trim().replace(/^#/, ''))
            .filter(Boolean),
        ),
      );
      continue;
    }
    if (hNorm === 'customfields') {
      customFields.push(...decodeCustomFields(rawVal));
      continue;
    }
    if (['note', 'notes', 'remarks', 'comment', 'comments', 'description'].includes(hNorm)) {
      notes = notes ? `${notes}\n${rawVal}` : rawVal;
      continue;
    }

    if (type === 'BANK') {
      if (['title', 'name', 'accounttitle'].includes(hNorm)) {
        if (!title) title = rawVal;
      } else if (['bankname', 'bank'].includes(hNorm)) {
        if (!title) title = rawVal;
        putField('bankName', hRaw, rawVal, false);
      } else if (BANK_ACCT_KEYS.has(hNorm)) {
        putField('accountNumber', hRaw, cleanNumericText(rawVal), true);
      } else if (['ifsc', 'ifsccode', 'routing', 'routingnumber', 'sortcode'].includes(hNorm)) {
        putField('ifsc', hRaw, rawVal.toUpperCase(), false);
      } else if (['branch', 'branchname', 'branchaddress'].includes(hNorm)) {
        putField('branch', hRaw, rawVal, false);
      } else if (['customerid', 'custid', 'cif', 'cifno', 'crn', 'userid', 'loginid'].includes(hNorm)) {
        putField('customerId', hRaw, cleanNumericText(rawVal), false);
      } else if (
        ['ibankingpassword', 'internetbankingpassword', 'netbankingpassword', 'bankingpassword', 'loginpassword', 'password'].includes(hNorm)
      ) {
        putField('netbankingPassword', hRaw, rawVal, true);
      } else if (['transactionpassword', 'txpassword', 'profilepassword'].includes(hNorm)) {
        putField('transactionPassword', hRaw, rawVal, true);
      } else if (['micr', 'micrno', 'micrcode'].includes(hNorm)) {
        putField('micr', hRaw, cleanNumericText(rawVal), false);
      } else if (['branchphoneno', 'branchphone', 'phoneno', 'phone', 'helpline', 'contact'].includes(hNorm)) {
        putField('branchPhone', hRaw, cleanNumericText(rawVal), false);
      } else if (['prcodebranchcode', 'branchcode', 'prcode', 'bsb', 'brcode'].includes(hNorm)) {
        putField('branchCode', hRaw, cleanNumericText(rawVal), false);
      } else if (['accountholder', 'holder', 'holdername'].includes(hNorm)) {
        putField('accountHolder', hRaw, rawVal, false);
      } else if (['accounttype', 'type'].includes(hNorm)) {
        putField('accountType', hRaw, rawVal, false);
      } else if (['swift', 'swiftcode', 'bic', 'swiftbic'].includes(hNorm)) {
        putField('swift', hRaw, rawVal.toUpperCase(), false);
      } else if (['upipin', 'mpin'].includes(hNorm)) {
        putField('upiPin', hRaw, cleanNumericText(rawVal), true);
      } else if (['atmpin', 'debitpin', 'pin'].includes(hNorm)) {
        putField('atmPin', hRaw, cleanNumericText(rawVal), true);
      } else if (['rmcontact', 'rm'].includes(hNorm)) {
        putField('rmContact', hRaw, rawVal, false);
      } else {
        customFields.push({ id: createVaultId(), label: hRaw, value: rawVal, secret: looksSecret(hNorm) });
      }
    } else if (type === 'CARD') {
      if (['cardname', 'title', 'name', 'card'].includes(hNorm)) {
        if (!title) title = rawVal;
        else putField('bankName', hRaw, rawVal, false);
      } else if (['cardnumber', 'cardno', 'number'].includes(hNorm)) {
        putField('cardNumber', hRaw, cleanNumericText(rawVal), true);
      } else if (['pin', 'cardpin', 'atmpin'].includes(hNorm)) {
        putField('pin', hRaw, cleanNumericText(rawVal), true);
      } else if (['holder', 'cardholder', 'cardholdername', 'nameoncard'].includes(hNorm)) {
        putField('cardholderName', hRaw, rawVal, false);
      } else if (['expiration', 'expiry', 'expirydate', 'exp', 'validdate', 'validthru', 'validuntil'].includes(hNorm)) {
        putField('expiry', hRaw, cleanExpiry(rawVal), false);
      } else if (['securitycode', 'cvv', 'cvc', 'cvv2', 'cid'].includes(hNorm)) {
        putField('cvv', hRaw, cleanNumericText(rawVal), true);
      } else if (['paymentlimitinternet', 'internetlimit', 'onlinelimit', 'ecomlimit', 'ecommerce'].includes(hNorm)) {
        putField('paymentLimitInternet', hRaw, cleanNumericText(rawVal), false);
      } else if (['paymentlimitshop', 'shoplimit', 'poslimit', 'retaillimit', 'contactlesslimit'].includes(hNorm)) {
        putField('paymentLimitShop', hRaw, cleanNumericText(rawVal), false);
      } else if (['branchcode', 'prcodebranchcode', 'prcode'].includes(hNorm)) {
        putField('branchCode', hRaw, cleanNumericText(rawVal), false);
      } else if (['issuingbank', 'bank', 'bankname'].includes(hNorm)) {
        putField('bankName', hRaw, rawVal, false);
      } else if (['network', 'cardnetwork'].includes(hNorm)) {
        putField('network', hRaw, rawVal, false);
      } else if (['cardtype', 'cardcategory', 'type'].includes(hNorm)) {
        putField('cardCategory', hRaw, rawVal, false);
      } else if (['creditlimit', 'limit'].includes(hNorm)) {
        putField('creditLimit', hRaw, cleanNumericText(rawVal), false);
      } else if (['statementduedate', 'billingday', 'billingdate', 'duedate'].includes(hNorm)) {
        putField('billingDay', hRaw, rawVal, false);
      } else if (['helpline', 'customercare', 'blocknumber'].includes(hNorm)) {
        putField('customerCare', hRaw, cleanNumericText(rawVal), false);
      } else {
        customFields.push({ id: createVaultId(), label: hRaw, value: rawVal, secret: looksSecret(hNorm) });
      }
    } else if (type === 'LOGIN') {
      if (['account', 'title', 'name', 'service', 'site', 'app', 'application'].includes(hNorm)) {
        if (!title) title = rawVal;
        else customFields.push({ id: createVaultId(), label: hRaw, value: rawVal, secret: false });
      } else if (['email', 'username', 'userid', 'login', 'loginid', 'user', 'phone'].includes(hNorm)) {
        putField('username', hRaw, rawVal, false);
      } else if (['password', 'pass', 'pwd', 'secret'].includes(hNorm)) {
        putField('password', hRaw, rawVal, true);
      } else if (['website', 'url', 'web', 'link', 'domain'].includes(hNorm)) {
        putField('url', hRaw, rawVal, false);
      } else if (['2farecovery', '2fa', 'totp', 'totpsecret', 'recovery', 'recoverycodes'].includes(hNorm)) {
        putField('totpSecret', hRaw, rawVal, true);
      } else {
        customFields.push({ id: createVaultId(), label: hRaw, value: rawVal, secret: looksSecret(hNorm) });
      }
    } else if (type === 'IDENTITY') {
      if (['itemname', 'item', 'title', 'name', 'codename', 'documentname', 'idname'].includes(hNorm)) {
        if (!title) title = rawVal;
        else putField('docType', hRaw, rawVal, false);
      } else if (['code', 'idnumber', 'idno', 'documentnumber', 'docnumber', 'number', 'passcode', 'secretcode', 'value'].includes(hNorm)) {
        putField('idNumber', hRaw, cleanNumericText(rawVal), true);
      } else if (['documenttype', 'doctype', 'type', 'category'].includes(hNorm)) {
        putField('docType', hRaw, rawVal, false);
      } else if (['fullname', 'holdername', 'holder'].includes(hNorm)) {
        putField('holderName', hRaw, rawVal, false);
      } else if (['issuingauthority', 'authority', 'issuer', 'country'].includes(hNorm)) {
        putField('issuingAuthority', hRaw, rawVal, false);
      } else if (['issuedate', 'issued'].includes(hNorm)) {
        putField('issueDate', hRaw, cleanIsoDate(rawVal), false);
      } else if (['expirydate', 'expiration', 'expiry', 'validuntil'].includes(hNorm)) {
        putField('expiryDate', hRaw, cleanIsoDate(rawVal), false);
      } else {
        customFields.push({ id: createVaultId(), label: hRaw, value: rawVal, secret: looksSecret(hNorm) });
      }
    } else {
      if (['title', 'name', 'itemname', 'subject'].includes(hNorm)) {
        if (!title) title = rawVal;
        else notes = notes ? `${notes}\n${rawVal}` : rawVal;
      } else {
        customFields.push({ id: createVaultId(), label: hRaw, value: rawVal, secret: looksSecret(hNorm) });
      }
    }
  }

  if (!title) {
    if (type === 'BANK') title = [fields.bankName, fields.branch].filter(Boolean).join(' · ');
    else if (type === 'CARD') {
      const last4 = (fields.cardNumber || '').replace(/\D/g, '').slice(-4);
      title = fields.bankName || (last4 ? `Card •••• ${last4}` : '');
    } else if (type === 'LOGIN') {
      title = (fields.url || '').replace(/^https?:\/\//i, '').split('/')[0] || fields.username || '';
    } else if (type === 'IDENTITY') {
      title = fields.docType || '';
    } else {
      title = (notes.split('\n').map((s) => s.trim()).find(Boolean) || '').slice(0, 48);
    }
  }

  if (!title && Object.keys(fields).length === 0 && customFields.length === 0 && !notes) return null;
  if (!title) {
    warnings.push(`${sheetName} row ${rowNum} skipped: missing title/name.`);
    return null;
  }

  const now = Date.now();
  return {
    id: createVaultId(),
    type,
    title,
    subtitle: '',
    favorite: false,
    tags,
    fields,
    customFields,
    notes,
    createdAt: now,
    updatedAt: now,
  };
}

function looksSecret(normHeader: string): boolean {
  return ['pass', 'pwd', 'pin', 'cvv', 'cvc', 'secret', 'code', 'token', 'key', 'otp'].some((k) =>
    normHeader.includes(k),
  );
}

function cleanNumericText(raw: string): string {
  const s = raw.trim();
  if (!s) return '';
  if (/^\d+\.0+$/.test(s)) return s.split('.')[0];
  if (/^[+-]?\d+(\.\d+)?[eE][+-]?\d+$/.test(s)) {
    const n = Number(s);
    if (Number.isFinite(n) && Math.abs(n) < 1e20) {
      return n.toLocaleString('fullwide', { useGrouping: false, maximumFractionDigits: 0 });
    }
  }
  return s;
}

function excelSerialToDate(serial: number): Date {
  const epoch = Date.UTC(1899, 11, 30);
  return new Date(epoch + Math.round(serial) * 86_400_000);
}

function cleanExpiry(raw: string): string {
  const s = raw.trim();
  if (!s) return '';
  const n = Number(s);
  if (/^\d+(\.\d+)?$/.test(s) && n >= 20000 && n <= 80000) {
    const d = excelSerialToDate(n);
    const mm = String(d.getUTCMonth() + 1).padStart(2, '0');
    const yy = String(d.getUTCFullYear()).slice(-2);
    return `${mm}/${yy}`;
  }
  return s;
}

function cleanIsoDate(raw: string): string {
  const s = raw.trim();
  if (!s) return '';
  const n = Number(s);
  if (/^\d+(\.\d+)?$/.test(s) && n >= 20000 && n <= 80000) {
    return excelSerialToDate(n).toISOString().slice(0, 10);
  }
  return s;
}

function encodeCustomFields(fields: VaultCustomField[]): string {
  return fields
    .map((cf) => `${cf.secret ? '[secret] ' : ''}${cf.label}: ${cf.value}`)
    .join(' | ');
}

function decodeCustomFields(raw: string): VaultCustomField[] {
  if (!raw.trim()) return [];
  const out: VaultCustomField[] = [];
  for (const part of raw.split('|')) {
    const trimmed = part.trim();
    const idx = trimmed.indexOf(':');
    if (idx <= 0) continue;
    let label = trimmed.slice(0, idx).trim();
    const value = trimmed.slice(idx + 1).trim();
    const secret = /^\[secret\]/i.test(label);
    if (secret) label = label.replace(/^\[secret\]/i, '').trim();
    if (label || value) out.push({ id: createVaultId(), label, value, secret });
  }
  return out;
}

// ------------------------------------------------------------------ CSV Reader (RFC 4180)

export function readCsvTable(raw: string): string[][] {
  const text = raw.replace(/^\uFEFF/, '');
  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let inQuotes = false;

  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if (inQuotes) {
      if (ch === '"') {
        if (i + 1 < text.length && text[i + 1] === '"') {
          cell += '"';
          i++;
        } else {
          inQuotes = false;
        }
      } else {
        cell += ch;
      }
    } else if (ch === '"') {
      inQuotes = true;
    } else if (ch === ',') {
      row.push(cell);
      cell = '';
    } else if (ch === '\r') {
      if (i + 1 < text.length && text[i + 1] === '\n') i++;
      row.push(cell);
      cell = '';
      rows.push(row);
      row = [];
    } else if (ch === '\n') {
      row.push(cell);
      cell = '';
      rows.push(row);
      row = [];
    } else {
      cell += ch;
    }
  }
  if (cell.length > 0 || row.length > 0) {
    row.push(cell);
    rows.push(row);
  }
  return rows;
}

// ------------------------------------------------------------------ Multi-sheet XLSX Reader (Pure TS + Web Streams)

async function readAllXlsxSheets(bytes: Uint8Array): Promise<SheetTable[]> {
  const entries = await unzipEntries(bytes);
  const dec = new TextDecoder('utf-8');

  const sharedStringsXml = entries.get('xl/sharedstrings.xml');
  const sharedStrings = sharedStringsXml ? parseSharedStrings(dec.decode(sharedStringsXml)) : [];

  const wbBytes = entries.get('xl/workbook.xml');
  const relsBytes = entries.get('xl/_rels/workbook.xml.rels');

  const resolved: Array<[string, Uint8Array]> = [];
  if (wbBytes && relsBytes) {
    const relMap = parseRelationships(dec.decode(relsBytes));
    const sheetDefs = parseWorkbookSheets(dec.decode(wbBytes));
    for (const [name, rid] of sheetDefs) {
      const target = relMap.get(rid);
      if (!target) continue;
      const clean = target.replace(/^\/+/, '').toLowerCase();
      const data = entries.get(clean) || entries.get(`xl/${clean}`);
      if (data) resolved.push([name, data]);
    }
  }

  if (resolved.length === 0) {
    const fallbackKeys = Array.from(entries.keys())
      .filter((k) => k.startsWith('xl/worksheets/sheet') && k.endsWith('.xml'))
      .sort();
    fallbackKeys.forEach((k, i) => {
      const data = entries.get(k);
      if (data) resolved.push([`Sheet${i + 1}`, data]);
    });
  }

  if (resolved.length === 0) {
    throw new Error('No worksheets found inside Excel file');
  }

  return resolved.map(([name, data]) => ({
    name,
    rows: parseSheetXml(dec.decode(data), sharedStrings),
  }));
}

async function unzipEntries(bytes: Uint8Array): Promise<Map<string, Uint8Array>> {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  // Find End of Central Directory (0x06054b50) searching backwards
  let eocd = -1;
  const minOffset = Math.max(0, bytes.length - 65557);
  for (let i = bytes.length - 22; i >= minOffset; i--) {
    if (view.getUint32(i, true) === 0x06054b50) {
      eocd = i;
      break;
    }
  }
  if (eocd < 0) throw new Error('Invalid .xlsx archive (missing ZIP central directory)');

  const cdEntries = view.getUint16(eocd + 10, true);
  let cdOffset = view.getUint32(eocd + 16, true);
  const dec = new TextDecoder('utf-8');
  const map = new Map<string, Uint8Array>();

  for (let i = 0; i < cdEntries; i++) {
    if (view.getUint32(cdOffset, true) !== 0x02014b50) break;
    const method = view.getUint16(cdOffset + 10, true);
    const compSize = view.getUint32(cdOffset + 20, true);
    const nameLen = view.getUint16(cdOffset + 28, true);
    const extraLen = view.getUint16(cdOffset + 30, true);
    const commentLen = view.getUint16(cdOffset + 32, true);
    const localOffset = view.getUint32(cdOffset + 42, true);

    const name = dec.decode(bytes.subarray(cdOffset + 46, cdOffset + 46 + nameLen)).toLowerCase();
    cdOffset += 46 + nameLen + extraLen + commentLen;

    if (name.endsWith('/')) continue;
    if (view.getUint32(localOffset, true) !== 0x04034b50) continue;
    const localNameLen = view.getUint16(localOffset + 26, true);
    const localExtraLen = view.getUint16(localOffset + 28, true);
    const dataStart = localOffset + 30 + localNameLen + localExtraLen;
    const rawData = bytes.subarray(dataStart, dataStart + compSize);

    if (method === 0) {
      map.set(name, rawData);
    } else if (method === 8) {
      map.set(name, await inflateRaw(rawData));
    }
  }
  return map;
}

const MAX_INFLATE_BYTES = 25 * 1024 * 1024;

async function inflateRaw(data: Uint8Array): Promise<Uint8Array> {
  const ds = new DecompressionStream('deflate-raw');
  const writer = ds.writable.getWriter();
  const copy = new Uint8Array(data.byteLength);
  copy.set(data);
  const writePromise = writer.write(copy).then(() => writer.close());
  const reader = ds.readable.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > MAX_INFLATE_BYTES) {
        await reader.cancel('Decompressed entry exceeds 25 MB limit').catch(() => {});
        throw new Error('Excel file is too large to import (exceeds 25 MB decompressed limit).');
      }
      chunks.push(value);
    }
    await writePromise;
  } catch (err) {
    await writePromise.catch(() => {});
    throw err;
  }
  const out = new Uint8Array(total);
  let pos = 0;
  for (const c of chunks) {
    out.set(c, pos);
    pos += c.byteLength;
  }
  return out;
}

function parseXmlDoc(xml: string): Document {
  return new DOMParser().parseFromString(xml, 'application/xml');
}

function parseWorkbookSheets(xml: string): Array<[string, string]> {
  const doc = parseXmlDoc(xml);
  const nodes = doc.getElementsByTagName('sheet');
  const out: Array<[string, string]> = [];
  for (let i = 0; i < nodes.length; i++) {
    const el = nodes[i];
    const name = el.getAttribute('name') || `Sheet${i + 1}`;
    const rid =
      el.getAttribute('r:id') ||
      el.getAttributeNS('http://schemas.openxmlformats.org/officeDocument/2006/relationships', 'id') ||
      el.getAttribute('id') ||
      '';
    if (rid) out.push([name, rid]);
  }
  return out;
}

function parseRelationships(xml: string): Map<string, string> {
  const doc = parseXmlDoc(xml);
  const nodes = doc.getElementsByTagName('Relationship');
  const map = new Map<string, string>();
  for (let i = 0; i < nodes.length; i++) {
    const id = nodes[i].getAttribute('Id') || '';
    const target = nodes[i].getAttribute('Target') || '';
    if (id && target) map.set(id, target);
  }
  return map;
}

function parseSharedStrings(xml: string): string[] {
  const doc = parseXmlDoc(xml);
  const sis = doc.getElementsByTagName('si');
  const out: string[] = [];
  for (let i = 0; i < sis.length; i++) {
    const ts = sis[i].getElementsByTagName('t');
    let text = '';
    for (let j = 0; j < ts.length; j++) text += ts[j].textContent || '';
    out.push(text);
  }
  return out;
}

function colIndexFromRef(ref: string): number {
  let idx = 0;
  for (let i = 0; i < ref.length; i++) {
    const code = ref.charCodeAt(i);
    if (code >= 65 && code <= 90) idx = idx * 26 + (code - 64);
    else if (code >= 97 && code <= 122) idx = idx * 26 + (code - 96);
    else break;
  }
  return Math.max(0, idx - 1);
}

function parseSheetXml(xml: string, sharedStrings: string[]): string[][] {
  const doc = parseXmlDoc(xml);
  const rowNodes = doc.getElementsByTagName('row');
  const rows: string[][] = [];

  for (let i = 0; i < rowNodes.length; i++) {
    const rowEl = rowNodes[i];
    const current = new Map<number, string>();
    let nextCol = 0;
    let maxCol = -1;

    for (let j = 0; j < rowEl.childNodes.length; j++) {
      const child = rowEl.childNodes[j];
      if (child.nodeType !== 1) continue;
      const cellEl = child as Element;
      if (cellEl.localName !== 'c' && cellEl.tagName.split(':').pop() !== 'c') continue;
      const ref = cellEl.getAttribute('r') || '';
      const col = ref ? colIndexFromRef(ref) : nextCol;
      const type = cellEl.getAttribute('t') || '';

      let value = '';
      if (type === 's') {
        const vText = firstChildText(cellEl, 'v');
        const idx = vText ? parseInt(vText.trim(), 10) : NaN;
        value = Number.isFinite(idx) ? sharedStrings[idx] || '' : '';
      } else if (type === 'inlineStr') {
        const ts = cellEl.getElementsByTagName('t');
        for (let k = 0; k < ts.length; k++) value += ts[k].textContent || '';
      } else if (type === 'b') {
        value = firstChildText(cellEl, 'v')?.trim() === '1' ? 'TRUE' : 'FALSE';
      } else {
        value = firstChildText(cellEl, 'v') || '';
      }

      current.set(col, value);
      if (col > maxCol) maxCol = col;
      nextCol = col + 1;
    }

    if (maxCol < 0) rows.push([]);
    else {
      const arr = new Array<string>(maxCol + 1);
      for (let c = 0; c <= maxCol; c++) arr[c] = current.get(c) || '';
      rows.push(arr);
    }
  }
  return rows;
}

function firstChildText(parent: Element, localName: string): string | null {
  for (let i = 0; i < parent.childNodes.length; i++) {
    const ch = parent.childNodes[i];
    if (ch.nodeType === 1) {
      const el = ch as Element;
      if (el.localName === localName || el.tagName.split(':').pop() === localName) {
        return el.textContent;
      }
    }
  }
  return null;
}

// ------------------------------------------------------------------ Multi-sheet XLSX Writer (ZIP STORE)

function colLetter(index: number): string {
  let n = index;
  let s = '';
  while (n >= 0) {
    s = String.fromCharCode(65 + (n % 26)) + s;
    n = Math.floor(n / 26) - 1;
  }
  return s;
}

function escapeXml(s: string): string {
  let out = '';
  for (let i = 0; i < s.length; i++) {
    const ch = s[i];
    if (ch === '&') out += '&amp;';
    else if (ch === '<') out += '&lt;';
    else if (ch === '>') out += '&gt;';
    else if (ch === '"') out += '&quot;';
    else if (ch === "'") out += '&apos;';
    else {
      const code = s.charCodeAt(i);
      if (code === 9 || code === 10 || code === 13 || code >= 32) out += ch;
    }
  }
  return out;
}

function textCell(col: number, row: number, text: string, style = 2): string {
  const ref = `${colLetter(col)}${row}`;
  const styleAttr = style ? ` s="${style}"` : '';
  const preserve = text.startsWith(' ') || text.endsWith(' ') || text.includes('\n') ? ' xml:space="preserve"' : '';
  return `<c r="${ref}"${styleAttr} t="inlineStr"><is><t${preserve}>${escapeXml(text)}</t></is></c>`;
}

function buildSheetXml(headers: string[], rows: string[][]): string {
  let out =
    '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
    '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">' +
    '<sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>';
  headers.forEach((h, i) => {
    const w = Math.max(16, Math.min(34, h.length + 8));
    out += `<col min="${i + 1}" max="${i + 1}" width="${w}" customWidth="1"/>`;
  });
  out += '</cols><sheetData><row r="1">';
  headers.forEach((h, col) => {
    out += textCell(col, 1, h, 1);
  });
  out += '</row>';
  rows.forEach((row, idx) => {
    const r = idx + 2;
    out += `<row r="${r}">`;
    row.forEach((val, col) => {
      if (val) out += textCell(col, r, val, 2);
    });
    out += '</row>';
  });
  out += '</sheetData></worksheet>';
  return out;
}

function contentTypesXml(sheetCount: number): string {
  let overrides = '';
  for (let i = 1; i <= sheetCount; i++) {
    overrides += `<Override PartName="/xl/worksheets/sheet${i}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>`;
  }
  return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>${overrides}<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>`;
}

function rootRelsXml(): string {
  return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>`;
}

function workbookXml(sheetNames: string[]): string {
  const sheets = sheetNames
    .map((n, i) => `<sheet name="${escapeXml(n)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>`)
    .join('');
  return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>${sheets}</sheets></workbook>`;
}

function workbookRelsXml(sheetCount: number): string {
  let rels = '';
  for (let i = 1; i <= sheetCount; i++) {
    rels += `<Relationship Id="rId${i}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${i}.xml"/>`;
  }
  rels += `<Relationship Id="rId${sheetCount + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>`;
  return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">${rels}</Relationships>`;
}

function stylesXml(): string {
  return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFE8F0D8"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="3"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/><xf numFmtId="49" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs></styleSheet>`;
}

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    table[n] = c >>> 0;
  }
  return table;
})();

function crc32(data: Uint8Array): number {
  let c = 0xffffffff;
  for (let i = 0; i < data.length; i++) c = CRC_TABLE[(c ^ data[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function buildZipStore(files: Array<{ name: string; data: Uint8Array }>): Uint8Array {
  const enc = new TextEncoder();
  const localParts: Uint8Array[] = [];
  const cdParts: Uint8Array[] = [];
  let offset = 0;

  for (const f of files) {
    const nameBytes = enc.encode(f.name);
    const crc = crc32(f.data);
    const size = f.data.length;

    const lh = new Uint8Array(30 + nameBytes.length);
    const lhv = new DataView(lh.buffer);
    lhv.setUint32(0, 0x04034b50, true);
    lhv.setUint16(4, 20, true);
    lhv.setUint16(6, 0x0800, true); // UTF-8
    lhv.setUint16(8, 0, true); // STORE
    lhv.setUint32(14, crc, true);
    lhv.setUint32(18, size, true);
    lhv.setUint32(22, size, true);
    lhv.setUint16(26, nameBytes.length, true);
    lh.set(nameBytes, 30);

    localParts.push(lh, f.data);

    const cd = new Uint8Array(46 + nameBytes.length);
    const cdv = new DataView(cd.buffer);
    cdv.setUint32(0, 0x02014b50, true);
    cdv.setUint16(4, 20, true);
    cdv.setUint16(6, 20, true);
    cdv.setUint16(8, 0x0800, true);
    cdv.setUint16(10, 0, true);
    cdv.setUint32(16, crc, true);
    cdv.setUint32(20, size, true);
    cdv.setUint32(24, size, true);
    cdv.setUint16(28, nameBytes.length, true);
    cdv.setUint32(42, offset, true);
    cd.set(nameBytes, 46);
    cdParts.push(cd);

    offset += lh.length + size;
  }

  let cdSize = 0;
  for (const p of cdParts) cdSize += p.length;

  const eocd = new Uint8Array(22);
  const ev = new DataView(eocd.buffer);
  ev.setUint32(0, 0x06054b50, true);
  ev.setUint16(8, files.length, true);
  ev.setUint16(10, files.length, true);
  ev.setUint32(12, cdSize, true);
  ev.setUint32(16, offset, true);

  const out = new Uint8Array(offset + cdSize + 22);
  let pos = 0;
  for (const p of localParts) {
    out.set(p, pos);
    pos += p.length;
  }
  for (const p of cdParts) {
    out.set(p, pos);
    pos += p.length;
  }
  out.set(eocd, pos);
  return out;
}
