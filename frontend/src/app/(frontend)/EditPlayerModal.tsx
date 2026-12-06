"use client";

import { useEffect, useState, type FormEvent } from "react";
import { ApiError, fetchPlayerProfile, updatePlayer, type UpdatePlayerInput } from "@/lib/api";

const DOCUMENT_TYPES = ["TI", "RC", "CC", "CE", "PA"];

/** Corrección de los datos de un jugador por la coordinación (nombre, documento y fecha de nacimiento). */
export default function EditPlayerModal({ player, onClose, onSaved }: {
  player: { id: string; name: string; number: string };
  onClose: () => void;
  onSaved: (message: string) => Promise<void>;
}) {
  const [form, setForm] = useState<UpdatePlayerInput | null>(null);
  const [error, setError] = useState("");
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let cancelled = false;
    fetchPlayerProfile(player.id)
      .then((profile) => {
        if (!cancelled) setForm({ firstName: profile.firstName, lastName: profile.lastName, documentType: profile.documentType, documentNumber: profile.documentNumber, birthDate: profile.birthDate });
      })
      .catch((failure) => {
        if (!cancelled) setError(failure instanceof Error ? failure.message : "No fue posible cargar al jugador.");
      });
    return () => {
      cancelled = true;
    };
  }, [player.id]);

  const set = (field: keyof UpdatePlayerInput, value: string) => {
    setForm((current) => (current ? { ...current, [field]: value } : current));
    setFieldErrors((current) => ({ ...current, [field]: "" }));
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!form) return;
    setBusy(true);
    setError("");
    try {
      await updatePlayer(player.id, { ...form, firstName: form.firstName.trim(), lastName: form.lastName.trim(), documentNumber: form.documentNumber.trim() });
      await onSaved(`Los datos de ${form.firstName.trim()} ${form.lastName.trim()} fueron actualizados.`);
      onClose();
    } catch (failure) {
      if (failure instanceof ApiError && Object.keys(failure.fieldErrors).length > 0) setFieldErrors(failure.fieldErrors);
      setError(failure instanceof Error ? failure.message : "No fue posible guardar los cambios.");
    } finally {
      setBusy(false);
    }
  };

  const invalid = (field: string) => (fieldErrors[field] ? true : undefined);

  return (
    <div className="modal-layer" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget && !busy) onClose(); }}>
      <section className="player-modal" role="dialog" aria-modal="true" aria-labelledby="edit-player-title">
        <div className="modal-heading">
          <div>
            <div className="section-title" id="edit-player-title">Editar jugador</div>
            <div className="section-subtitle">{player.name} · Código {player.number}</div>
          </div>
          <button type="button" onClick={onClose} disabled={busy} aria-label="Cerrar">×</button>
        </div>
        {!form ? (
          <div className="player-form">
            {error ? <div className="form-error">{error}</div> : <p className="modal-note">Cargando datos del jugador…</p>}
            {error && <div className="modal-actions"><button type="button" className="button button-soft" onClick={onClose}>Cerrar</button></div>}
          </div>
        ) : (
          <form className="player-form event-form" onSubmit={submit}>
            <label>Nombres<input value={form.firstName} maxLength={100} aria-invalid={invalid("player.firstName") ?? invalid("firstName")} onChange={(event) => set("firstName", event.target.value)} required /></label>
            <label>Apellidos<input value={form.lastName} maxLength={100} aria-invalid={invalid("player.lastName") ?? invalid("lastName")} onChange={(event) => set("lastName", event.target.value)} required /></label>
            <label>Tipo de documento
              <select value={form.documentType} onChange={(event) => set("documentType", event.target.value)}>
                {DOCUMENT_TYPES.map((type) => <option key={type} value={type}>{type}</option>)}
              </select>
            </label>
            <label>Número de documento<input value={form.documentNumber} maxLength={30} aria-invalid={invalid("documentNumber")} onChange={(event) => set("documentNumber", event.target.value)} required /></label>
            <label className="form-wide">Fecha de nacimiento<input type="date" value={form.birthDate} max={new Date().toISOString().slice(0, 10)} aria-invalid={invalid("birthDate")} onChange={(event) => set("birthDate", event.target.value)} required /></label>
            {error && <div className="form-error form-wide">{error}</div>}
            <div className="modal-actions form-wide">
              <button type="button" className="button button-soft" onClick={onClose} disabled={busy}>Cancelar</button>
              <button type="submit" className="button button-primary" disabled={busy}>{busy ? "Guardando…" : "Guardar cambios"}</button>
            </div>
          </form>
        )}
      </section>
    </div>
  );
}
