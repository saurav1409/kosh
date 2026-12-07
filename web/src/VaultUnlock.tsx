import React, { useState } from 'react';
import { deriveKey, isSealed, iterationsOf, MIN_PASSPHRASE, newSalt, open, saltOf, VaultKey, WrongPassphrase } from './vaultCrypto';

/**
 * Asks for the vault passphrase. When the cloud already holds a sealed vault the passphrase must open it;
 * otherwise it creates one (the same passphrase must then be set on the phone).
 */
export function VaultUnlock({ payload, onKey }: { payload: string | null; onKey: (key: VaultKey) => void }) {
  const sealed = isSealed(payload);
  const [pass, setPass] = useState('');
  const [confirm, setConfirm] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (pass.length < MIN_PASSPHRASE) return setError(`Use at least ${MIN_PASSPHRASE} characters`);
    if (!sealed && pass !== confirm) return setError("The two passphrases don't match");
    setBusy(true);
    try {
      if (sealed) {
        const key = await deriveKey(pass, saltOf(payload!), iterationsOf(payload!));
        await open(payload!, key);
        onKey(key);
      } else {
        onKey(await deriveKey(pass, newSalt()));
      }
    } catch (err) {
      setError(err instanceof WrongPassphrase ? 'That passphrase is not right' : String((err as Error)?.message || err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="panel" style={{ maxWidth: 460, margin: '48px auto', padding: 32 }} onSubmit={submit}>
      <h2 style={{ margin: '0 0 10px' }}>{sealed ? 'Unlock your vault' : 'Set a vault passphrase'}</h2>
      <p className="dim" style={{ lineHeight: 1.6, marginTop: 0 }}>
        {sealed
          ? 'Your vault is encrypted with your vault passphrase. Enter it to open the vault in this tab.'
          : 'Your vault is encrypted before it leaves this browser. Choose a passphrase, and set the same one on your phone under Settings → Desktop Web Sync → Vault passphrase.'}{' '}
        It is not stored anywhere, and it can't be recovered if you forget it.
      </p>
      <input
        className="input"
        type="password"
        autoFocus
        placeholder="Vault passphrase"
        value={pass}
        onChange={(e) => setPass(e.target.value)}
        style={{ width: '100%', marginBottom: 10 }}
      />
      {!sealed && (
        <input
          className="input"
          type="password"
          placeholder="Type it again"
          value={confirm}
          onChange={(e) => setConfirm(e.target.value)}
          style={{ width: '100%', marginBottom: 10 }}
        />
      )}
      {error && <p style={{ color: 'var(--danger, #e5484d)', margin: '4px 0 10px' }}>{error}</p>}
      <button className="btn btn-primary" type="submit" disabled={busy}>
        {busy ? 'Working…' : sealed ? 'Unlock' : 'Set passphrase'}
      </button>
    </form>
  );
}
