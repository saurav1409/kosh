// Seals the vault with a key made from the user's vault passphrase, in the same format as the phone
// (app/src/main/java/app/kosh/data/VaultCrypto.kt): PBKDF2-HMAC-SHA256 then AES-256-GCM.
// Envelope: {"enc":"AES-256-GCM","kdf":"PBKDF2-HMAC-SHA256","iter","salt","iv","ct"}, binary values Base64.
// The passphrase and the key stay in this tab's memory only.

export const ENC = 'AES-256-GCM';
export const KDF = 'PBKDF2-HMAC-SHA256';
export const ITERATIONS = 310_000;
export const MIN_ITERATIONS = 100_000;
export const MIN_PASSPHRASE = 8;

export interface VaultKey {
  key: CryptoKey;
  salt: Uint8Array;
  iterations: number;
}

interface Envelope {
  enc: string;
  kdf: string;
  iter: number;
  salt: string;
  iv: string;
  ct: string;
}

const b64e = (b: Uint8Array) => {
  let s = '';
  for (const x of b) s += String.fromCharCode(x);
  return btoa(s);
};
const b64d = (s: string) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));

function parseEnvelope(payload: unknown): Envelope | null {
  if (typeof payload !== 'string') return null;
  try {
    const obj = JSON.parse(payload);
    if (!obj || typeof obj !== 'object' || Array.isArray(obj)) return null;
    if (obj.enc !== ENC) return null;
    if (typeof obj.salt !== 'string' || !obj.salt) return null;
    if (typeof obj.iv !== 'string' || !obj.iv) return null;
    if (typeof obj.ct !== 'string' || !obj.ct) return null;
    return obj as Envelope;
  } catch {
    return null;
  }
}

export function isSealed(payload: unknown): boolean {
  return parseEnvelope(payload) !== null;
}

export function saltOf(envelope: string): Uint8Array {
  const env = parseEnvelope(envelope);
  if (!env) throw new Error('Invalid vault envelope: missing or malformed salt/iv/ct');
  return b64d(env.salt);
}

export function iterationsOf(envelope: string): number {
  const env = parseEnvelope(envelope);
  const iter = Number(env?.iter);
  if (!Number.isFinite(iter) || iter < MIN_ITERATIONS) return ITERATIONS;
  return Math.floor(iter);
}

export function sameSalt(a: Uint8Array, b: Uint8Array): boolean {
  return a.length === b.length && a.every((x, i) => x === b[i]);
}

export function newSalt(): Uint8Array {
  return crypto.getRandomValues(new Uint8Array(16));
}

export async function deriveKey(passphrase: string, salt: Uint8Array, iterations = ITERATIONS): Promise<VaultKey> {
  const base = await crypto.subtle.importKey('raw', new TextEncoder().encode(passphrase), 'PBKDF2', false, ['deriveKey']);
  const key = await crypto.subtle.deriveKey(
    { name: 'PBKDF2', hash: 'SHA-256', salt: salt as BufferSource, iterations },
    base,
    { name: 'AES-GCM', length: 256 },
    false,
    ['encrypt', 'decrypt'],
  );
  return { key, salt, iterations };
}

export async function seal(plain: string, k: VaultKey): Promise<string> {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ct = new Uint8Array(
    await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, k.key, new TextEncoder().encode(plain)),
  );
  const env: Envelope = { enc: ENC, kdf: KDF, iter: k.iterations, salt: b64e(k.salt), iv: b64e(iv), ct: b64e(ct) };
  return JSON.stringify(env);
}

export class WrongPassphrase extends Error {
  constructor() {
    super('That vault passphrase is not right');
  }
}

export async function open(envelope: string, k: VaultKey): Promise<string> {
  const env = parseEnvelope(envelope);
  if (!env || env.enc !== ENC || env.kdf !== KDF) {
    throw new WrongPassphrase();
  }
  try {
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: b64d(env.iv) as BufferSource }, k.key, b64d(env.ct) as BufferSource);
    return new TextDecoder().decode(plain);
  } catch {
    throw new WrongPassphrase();
  }
}
