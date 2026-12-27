import { deleteDoc, doc, getDoc, writeBatch } from 'firebase/firestore';
import { db } from './firebase';

export const ALLOWED_RECEIPT_MIMES = new Set([
  'application/pdf',
  'image/jpeg',
  'image/png',
  'image/webp',
  'image/heic',
]);

export function sanitizeReceiptMime(mime: string | null | undefined, fallback = 'application/octet-stream'): string {
  const clean = (mime || '').trim().toLowerCase().split(';')[0].trim();
  if (ALLOWED_RECEIPT_MIMES.has(clean)) return clean;
  return ALLOWED_RECEIPT_MIMES.has(fallback) ? fallback : 'application/octet-stream';
}

export interface ReceiptAttachment {
  id: string;
  name: string;
  mimeType: string;
  sizeBytes: number;
}

export interface WarrantyInfo {
  expiryDate?: string;
  extendedExpiryDate?: string;
  brandModel: string;
  serialNumber: string;
  supportContact: string;
  notes: string;
  attachments: ReceiptAttachment[];
}

export const EMPTY_WARRANTY: WarrantyInfo = {
  brandModel: '',
  serialNumber: '',
  supportContact: '',
  notes: '',
  attachments: [],
};

export const MAX_PDF_BYTES = 2_500_000;
const CHUNK_BYTES = 550_000;
const MAX_SIDE = 1800;

export function isWarrantyEmpty(w: WarrantyInfo | null | undefined): boolean {
  if (!w) return true;
  return (
    !w.expiryDate?.trim() &&
    !w.extendedExpiryDate?.trim() &&
    !w.brandModel.trim() &&
    !w.serialNumber.trim() &&
    !w.supportContact.trim() &&
    !w.notes.trim() &&
    w.attachments.length === 0
  );
}

export function parseWarranty(raw?: string | null): WarrantyInfo | null {
  if (!raw || !raw.trim()) return null;
  try {
    const o = JSON.parse(raw);
    const attachments: ReceiptAttachment[] = Array.isArray(o.attachments)
      ? o.attachments
          .filter((f: unknown) => f && typeof f === 'object' && typeof (f as Record<string, unknown>).id === 'string')
          .map((f: Record<string, unknown>) => {
            const id = String(f.id).trim();
            return {
              id,
              name: String(f.name || id),
              mimeType: String(f.mimeType || (id.toLowerCase().endsWith('.pdf') ? 'application/pdf' : 'image/jpeg')),
              sizeBytes: Number(f.sizeBytes || 0),
            };
          })
          .filter((f: ReceiptAttachment) => f.id.length > 0)
      : [];
    const info: WarrantyInfo = {
      expiryDate: typeof o.expiryDate === 'string' && o.expiryDate.trim() ? o.expiryDate.trim() : undefined,
      extendedExpiryDate:
        typeof o.extendedExpiryDate === 'string' && o.extendedExpiryDate.trim()
          ? o.extendedExpiryDate.trim()
          : undefined,
      brandModel: String(o.brandModel || ''),
      serialNumber: String(o.serialNumber || ''),
      supportContact: String(o.supportContact || ''),
      notes: String(o.notes || ''),
      attachments,
    };
    return isWarrantyEmpty(info) ? null : info;
  } catch {
    return null;
  }
}

export function serializeWarranty(w: WarrantyInfo | null | undefined): string | null {
  if (!w || isWarrantyEmpty(w)) return null;
  const o: Record<string, unknown> = {};
  if (w.expiryDate?.trim()) o.expiryDate = w.expiryDate.trim();
  if (w.extendedExpiryDate?.trim()) o.extendedExpiryDate = w.extendedExpiryDate.trim();
  if (w.brandModel.trim()) o.brandModel = w.brandModel.trim();
  if (w.serialNumber.trim()) o.serialNumber = w.serialNumber.trim();
  if (w.supportContact.trim()) o.supportContact = w.supportContact.trim();
  if (w.notes.trim()) o.notes = w.notes.trim();
  if (w.attachments.length > 0) o.attachments = w.attachments;
  return JSON.stringify(o);
}

export function effectiveExpiryIso(w: WarrantyInfo | null | undefined): string | null {
  if (!w) return null;
  const a = w.expiryDate?.trim() || null;
  const b = w.extendedExpiryDate?.trim() || null;
  if (a && b) return b > a ? b : a;
  return a || b;
}

export function daysUntilExpiry(w: WarrantyInfo | null | undefined): number | null {
  const iso = effectiveExpiryIso(w);
  if (!iso) return null;
  const [y, m, d] = iso.split('-').map(Number);
  if (!y || !m || !d) return null;
  const target = new Date(y, m - 1, d);
  const now = new Date();
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  return Math.round((target.getTime() - today.getTime()) / 86_400_000);
}

export function warrantyShortBadge(w: WarrantyInfo | null | undefined): string | null {
  if (!w || isWarrantyEmpty(w)) return null;
  const iso = effectiveExpiryIso(w);
  const days = daysUntilExpiry(w);
  if (days !== null) {
    if (days < 0) return '🛡️ Warranty expired';
    if (days === 0) return '🛡️ Warranty ends today';
    if (days <= 60) return `🛡️ Warranty · ${days}d left`;
    if (iso) {
      const [y, m, d] = iso.split('-').map(Number);
      const label = new Date(y, m - 1, d).toLocaleDateString('en-US', { month: 'short', year: 'numeric' });
      return `🛡️ Warranty · ${label}`;
    }
  }
  if (w.attachments.length > 0) {
    return `📄 ${w.attachments.length} ${w.attachments.length === 1 ? 'receipt' : 'receipts'}`;
  }
  return '🛡️ Warranty';
}

export function formatBytes(bytes: number): string {
  if (!bytes || bytes <= 0) return '';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function addMonthsIso(baseIso: string, months: number): string {
  const [y, m, d] = baseIso.split('-').map(Number);
  if (!y || !m || !d) return baseIso;
  const totalMonths = m - 1 + months;
  const targetYear = y + Math.floor(totalMonths / 12);
  const targetMonth = ((totalMonths % 12) + 12) % 12;
  const lastDay = new Date(targetYear, targetMonth + 1, 0).getDate();
  const clampedDay = Math.min(d, lastDay);
  return `${targetYear}-${String(targetMonth + 1).padStart(2, '0')}-${String(clampedDay).padStart(2, '0')}`;
}

function bytesToBase64(bytes: Uint8Array): string {
  let bin = '';
  const step = 0x8000;
  for (let i = 0; i < bytes.length; i += step) {
    bin += String.fromCharCode(...bytes.subarray(i, i + step));
  }
  return btoa(bin);
}

function base64ToBytes(b64: string): Uint8Array {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

async function compressImageToJpeg(file: File): Promise<Uint8Array> {
  const bitmap = await createImageBitmap(file);
  const longest = Math.max(bitmap.width, bitmap.height);
  const scale = longest > MAX_SIDE ? MAX_SIDE / longest : 1;
  const w = Math.max(1, Math.round(bitmap.width * scale));
  const h = Math.max(1, Math.round(bitmap.height * scale));
  const canvas = document.createElement('canvas');
  canvas.width = w;
  canvas.height = h;
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('Canvas unavailable');
  ctx.drawImage(bitmap, 0, 0, w, h);
  bitmap.close();
  const blob: Blob = await new Promise((resolve, reject) =>
    canvas.toBlob((b) => (b ? resolve(b) : reject(new Error('Could not compress image'))), 'image/jpeg', 0.82),
  );
  return new Uint8Array(await blob.arrayBuffer());
}

export async function prepareReceiptFile(file: File): Promise<{ att: ReceiptAttachment; bytes: Uint8Array }> {
  const nameLower = file.name.toLowerCase();
  const isPdf = file.type === 'application/pdf' || nameLower.endsWith('.pdf');
  const uuid = crypto.randomUUID();

  if (isPdf) {
    const bytes = new Uint8Array(await file.arrayBuffer());
    if (bytes.length === 0) throw new Error('That PDF file is empty');
    if (bytes.length > MAX_PDF_BYTES) {
      throw new Error(`PDF is too large (${formatBytes(bytes.length)}). Max size is 2.5 MB.`);
    }
    const id = `rcpt_${uuid}.pdf`;
    const safeName = (file.name.trim() || 'Receipt.pdf').slice(0, 140);
    return {
      att: { id, name: safeName, mimeType: 'application/pdf', sizeBytes: bytes.length },
      bytes,
    };
  }

  // Try decoding & compressing images (JPG, PNG, WebP, and HEIC where supported by the browser).
  try {
    const jpegBytes = await compressImageToJpeg(file);
    if (jpegBytes.length === 0) throw new Error('That file is empty');
    if (jpegBytes.length > MAX_PDF_BYTES) {
      throw new Error(`Image is too large (${formatBytes(jpegBytes.length)}). Max size is 2.5 MB.`);
    }
    const id = `rcpt_${uuid}.jpg`;
    const base = file.name.trim().replace(/\.[^.]+$/, '') || 'Receipt';
    return {
      att: { id, name: `${base.slice(0, 130)}.jpg`, mimeType: 'image/jpeg', sizeBytes: jpegBytes.length },
      bytes: jpegBytes,
    };
  } catch (err) {
    if (err instanceof Error && (err.message.includes('too large') || err.message.includes('is empty'))) {
      throw err;
    }
    // Fallback for HEIC on desktop browsers without native HEIC decoding: store original if within limit.
    const raw = new Uint8Array(await file.arrayBuffer());
    if (raw.length === 0) throw new Error('That file is empty');
    if (raw.length > MAX_PDF_BYTES) {
      throw new Error(`File is too large (${formatBytes(raw.length)}). Max size is 2.5 MB.`);
    }
    const ext = nameLower.endsWith('.heic')
      ? 'heic'
      : nameLower.endsWith('.png')
      ? 'png'
      : nameLower.endsWith('.webp')
      ? 'webp'
      : 'jpg';
    const guessedMime =
      ext === 'heic' ? 'image/heic' : ext === 'png' ? 'image/png' : ext === 'webp' ? 'image/webp' : '';
    const mime = sanitizeReceiptMime(file.type || guessedMime, 'application/octet-stream');
    const id = `rcpt_${uuid}.${ext}`;
    const safeName = (file.name.trim() || `Receipt.${ext}`).slice(0, 140);
    return {
      att: { id, name: safeName, mimeType: mime, sizeBytes: raw.length },
      bytes: raw,
    };
  }
}

function webDeviceId(): string {
  try {
    return (localStorage.getItem('kosh.web.deviceId') || 'web:client').slice(0, 80);
  } catch {
    return 'web:client';
  }
}

export async function uploadReceiptFile(uid: string, att: ReceiptAttachment, bytes: Uint8Array): Promise<void> {
  const chunks: string[] = [];
  for (let offset = 0; offset < bytes.length; offset += CHUNK_BYTES) {
    chunks.push(bytesToBase64(bytes.subarray(offset, Math.min(offset + CHUNK_BYTES, bytes.length))));
  }
  if (chunks.length === 0) chunks.push('');
  if (chunks.length > 6) throw new Error('File exceeds maximum sync size');

  const safeName = (att.name.trim() || att.id || 'receipt').slice(0, 180);
  const safeMime = sanitizeReceiptMime(att.mimeType, 'application/octet-stream').slice(0, 80);
  const docRef = doc(db, 'users', uid, 'kosh_files', att.id);
  const batch = writeBatch(db);
  batch.set(docRef, {
    fileId: att.id,
    name: safeName,
    mimeType: safeMime,
    sizeBytes: bytes.length,
    chunkCount: chunks.length,
    data: chunks[0],
    updatedAt: Date.now(),
    updatedBy: webDeviceId(),
  });
  for (let i = 1; i < chunks.length; i++) {
    batch.set(doc(db, 'users', uid, 'kosh_files', att.id, 'chunks', String(i)), {
      index: i,
      data: chunks[i],
    });
  }
  await batch.commit();
}

export async function downloadReceiptFile(uid: string, fileId: string): Promise<{ bytes: Uint8Array; mimeType: string; name: string }> {
  const docRef = doc(db, 'users', uid, 'kosh_files', fileId);
  const snap = await getDoc(docRef);
  if (!snap.exists()) throw new Error('Receipt file not found in cloud yet');
  const data = snap.data();
  const chunkCount = Math.max(1, Math.min(6, Number(data.chunkCount || 1)));
  const expectedSize = Number(data.sizeBytes);
  const parts: Uint8Array[] = [];
  if (typeof data.data === 'string' && data.data.length > 0) {
    parts.push(base64ToBytes(data.data));
  } else if (expectedSize > 0 || chunkCount > 1) {
    throw new Error('Receipt file is incomplete in cloud (missing chunk 1)');
  }
  for (let i = 1; i < chunkCount; i++) {
    const cSnap = await getDoc(doc(db, 'users', uid, 'kosh_files', fileId, 'chunks', String(i)));
    const cData = cSnap.data();
    if (!cSnap.exists() || typeof cData?.data !== 'string' || cData.data.length === 0) {
      throw new Error(`Receipt file is incomplete in cloud (missing chunk ${i + 1} of ${chunkCount})`);
    }
    parts.push(base64ToBytes(cData.data));
  }
  const total = parts.reduce((s, p) => s + p.length, 0);
  if (Number.isFinite(expectedSize) && expectedSize >= 0 && total !== expectedSize) {
    throw new Error(`Receipt file is corrupted (expected ${expectedSize} B, got ${total} B)`);
  }
  const out = new Uint8Array(total);
  let offset = 0;
  for (const p of parts) {
    out.set(p, offset);
    offset += p.length;
  }
  const rawMime = typeof data.mimeType === 'string' && data.mimeType.trim()
    ? data.mimeType
    : fileId.toLowerCase().endsWith('.pdf')
    ? 'application/pdf'
    : 'image/jpeg';
  return {
    bytes: out,
    mimeType: sanitizeReceiptMime(rawMime, 'application/octet-stream'),
    name: (String(data.name || fileId).trim() || fileId).slice(0, 180),
  };
}

export async function deleteReceiptFile(uid: string, fileId: string): Promise<void> {
  try {
    const docRef = doc(db, 'users', uid, 'kosh_files', fileId);
    const snap = await getDoc(docRef);
    const chunkCount = snap.exists() ? Math.max(1, Math.min(6, Number(snap.data().chunkCount || 1))) : 1;
    for (let i = 1; i < chunkCount; i++) {
      await deleteDoc(doc(db, 'users', uid, 'kosh_files', fileId, 'chunks', String(i))).catch(() => {});
    }
    await deleteDoc(docRef);
  } catch {
    // ignore best-effort cleanup
  }
}
