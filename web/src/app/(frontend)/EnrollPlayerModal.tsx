"use client";

import { useState, type FormEvent } from "react";
import type { DigitizedPlayer, GuardianProfile } from "@/lib/api";

export type GuardianChoice =
  | { mode: "existing"; guardian: GuardianProfile }
  | { mode: "new"; documentType: string; documentNumber: string; fullName: string; email: string; phone: string };

export type DigitizeFormInput = {
  guardian: GuardianChoice;
  categoryId: string;
  relationship: string;
  player: { firstName: string; lastName: string; documentType: string; documentNumber: string; birthDate: string };
};

export type DigitizeResult =
  | { ok: true; player: DigitizedPlayer; guardianCreated: boolean; guardianEmail: string; setupUrl: string | null; setupExpiresAt: string | null }
  | { ok: false; error: string; fieldErrors: string[] };

export type GuardianLookupResult = { ok: true; guardian: GuardianProfile | null } | { ok: false; error: string };

export type CategoryOption = { id: string; label: string };

const todayIso = () => new Date().toISOString().slice(0, 10);

const emptyPlayer = { firstName: "", lastName: "", documentType: "TI", documentNumber: "", birthDate: "" };

/**
 * Digitalización de un jugador que ya se inscribió de forma presencial: la coordinación lo registra en su categoría
 * y a nombre de su acudiente. No hay convocatoria ni autorización que subir: el trámite ya se hizo en papel.
 */
export default function EnrollPlayerModal({
  categories,
  onClose,
  onLookupGuardian,
  onDigitize,
}: {
  categories: CategoryOption[];
  onClose: () => void;
  onLookupGuardian: (documentType: string, documentNumber: string) => Promise<GuardianLookupResult>;
  onDigitize: (input: DigitizeFormInput) => Promise<DigitizeResult>;
}) {
  const [categoryId, setCategoryId] = useState(categories[0]?.id ?? "");
  const [guardianType, setGuardianType] = useState("CC");
  const [guardianNumber, setGuardianNumber] = useState("");
  const [lookup, setLookup] = useState<{ busy: boolean; searched: boolean; guardian: GuardianProfile | null; error: string }>({
    busy: false,
    searched: false,
    guardian: null,
    error: "",
  });
  const [newGuardian, setNewGuardian] = useState({ fullName: "", email: "", phone: "" });
  const [relationship, setRelationship] = useState("");
  const [player, setPlayer] = useState(emptyPlayer);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [fieldErrors, setFieldErrors] = useState<string[]>([]);
  const [done, setDone] = useState<Extract<DigitizeResult, { ok: true }> | null>(null);

  const resetLookup = () => setLookup({ busy: false, searched: false, guardian: null, error: "" });

  const search = async () => {
    if (!guardianNumber.trim()) {
      setLookup({ busy: false, searched: false, guardian: null, error: "Escribe el número de documento del acudiente." });
      return;
    }
    setLookup({ busy: true, searched: false, guardian: null, error: "" });
    const result = await onLookupGuardian(guardianType, guardianNumber);
    if (!result.ok) setLookup({ busy: false, searched: false, guardian: null, error: result.error });
    else setLookup({ busy: false, searched: true, guardian: result.guardian, error: "" });
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError("");
    setFieldErrors([]);
    if (!categoryId) return setError("Selecciona la categoría del jugador.");
    if (!lookup.searched) return setError("Busca al acudiente por su documento antes de continuar.");
    if (!lookup.guardian && (!newGuardian.fullName.trim() || !newGuardian.email.trim())) {
      return setError("Completa el nombre y el correo del acudiente nuevo.");
    }

    const guardian: GuardianChoice = lookup.guardian
      ? { mode: "existing", guardian: lookup.guardian }
      : { mode: "new", documentType: guardianType, documentNumber: guardianNumber.trim(), ...newGuardian };
    setBusy(true);
    const result = await onDigitize({ guardian, categoryId, relationship, player });
    setBusy(false);
    if (result.ok) setDone(result);
    else {
      setError(result.error);
      setFieldErrors(result.fieldErrors);
    }
  };

  const heading = (
    <div className="modal-heading">
      <div>
        <div className="section-title" id="enroll-title">Inscribir jugador</div>
        <div className="section-subtitle">Digitaliza a un jugador que ya se inscribió de forma presencial</div>
      </div>
      <button type="button" onClick={onClose} disabled={busy} aria-label="Cerrar">×</button>
    </div>
  );

  if (done) {
    const { player: created, guardianCreated, guardianEmail } = done;
    return (
      <div className="modal-layer" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget) onClose(); }}>
        <section className="player-modal enroll-modal" role="dialog" aria-modal="true" aria-labelledby="enroll-title">
          {heading}
          <div className="player-form">
            <div className="enroll-receipt" role="status">
              <strong>Jugador registrado · {created.playerCode}</strong>
              <span>Quedó activo en la categoría {created.categoryName}.</span>
            </div>
            {done.setupUrl ? (
              <SetupLinkBox url={done.setupUrl} email={guardianEmail} created={guardianCreated} expiresAt={done.setupExpiresAt} />
            ) : guardianCreated && (
              <p className="enroll-note">Se envió a {guardianEmail} un enlace para que el acudiente cree su contraseña.</p>
            )}
            <div className="modal-actions">
              <button type="button" className="button button-primary" onClick={onClose}>Cerrar</button>
            </div>
          </div>
        </section>
      </div>
    );
  }

  return (
    <div className="modal-layer" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget && !busy) onClose(); }}>
      <section className="player-modal enroll-modal" role="dialog" aria-modal="true" aria-labelledby="enroll-title">
        {heading}
        <form className="player-form event-form" onSubmit={submit}>
          <label className="form-wide">
            Categoría
            <select value={categoryId} onChange={(event) => setCategoryId(event.target.value)} disabled={categories.length === 0}>
              {categories.length === 0 && <option value="">Sin categorías activas</option>}
              {categories.map((category) => <option key={category.id} value={category.id}>{category.label}</option>)}
            </select>
          </label>

          <div className="enroll-section form-wide">Acudiente</div>
          <label>
            Tipo de documento
            <select value={guardianType} onChange={(event) => { setGuardianType(event.target.value); resetLookup(); }}>
              <option value="CC">Cédula de ciudadanía</option>
              <option value="CE">Cédula de extranjería</option>
              <option value="PA">Pasaporte</option>
            </select>
          </label>
          <label>
            Número de documento
            <input value={guardianNumber} onChange={(event) => { setGuardianNumber(event.target.value); resetLookup(); }} inputMode="numeric" autoComplete="off" />
          </label>
          <div className="form-wide enroll-lookup">
            <button type="button" className="button button-soft" onClick={search} disabled={lookup.busy}>{lookup.busy ? "Buscando…" : "Buscar acudiente"}</button>
            {lookup.guardian && <span className="enroll-found">{lookup.guardian.fullName} · {lookup.guardian.email}</span>}
            {lookup.searched && !lookup.guardian && <span className="enroll-note">No está registrado: complete sus datos para crearlo.</span>}
          </div>
          {lookup.error && <div className="form-error form-wide">{lookup.error}</div>}
          {lookup.searched && !lookup.guardian && <>
            <label className="form-wide">
              Nombre completo del acudiente
              <input value={newGuardian.fullName} onChange={(event) => setNewGuardian({ ...newGuardian, fullName: event.target.value })} maxLength={200} />
            </label>
            <label>
              Correo
              <input type="email" value={newGuardian.email} onChange={(event) => setNewGuardian({ ...newGuardian, email: event.target.value })} maxLength={254} />
            </label>
            <label>
              Teléfono (opcional)
              <input value={newGuardian.phone} onChange={(event) => setNewGuardian({ ...newGuardian, phone: event.target.value })} maxLength={30} />
            </label>
          </>}
          <label className="form-wide">
            Parentesco con el jugador (opcional)
            <input value={relationship} onChange={(event) => setRelationship(event.target.value)} maxLength={40} placeholder="Madre, padre, tutor…" />
          </label>

          <div className="enroll-section form-wide">Jugador</div>
          <label>
            Nombres
            <input value={player.firstName} onChange={(event) => setPlayer({ ...player, firstName: event.target.value })} maxLength={100} required />
          </label>
          <label>
            Apellidos
            <input value={player.lastName} onChange={(event) => setPlayer({ ...player, lastName: event.target.value })} maxLength={100} required />
          </label>
          <label>
            Tipo de documento
            <select value={player.documentType} onChange={(event) => setPlayer({ ...player, documentType: event.target.value })}>
              <option value="TI">Tarjeta de identidad</option>
              <option value="RC">Registro civil</option>
              <option value="CC">Cédula de ciudadanía</option>
              <option value="CE">Cédula de extranjería</option>
              <option value="PA">Pasaporte</option>
            </select>
          </label>
          <label>
            Número de documento
            <input value={player.documentNumber} onChange={(event) => setPlayer({ ...player, documentNumber: event.target.value })} maxLength={30} required />
          </label>
          <label className="form-wide">
            Fecha de nacimiento
            <input type="date" max={todayIso()} value={player.birthDate} onChange={(event) => setPlayer({ ...player, birthDate: event.target.value })} required />
          </label>

          {error && <div className="form-error form-wide" role="alert">{error}</div>}
          {fieldErrors.length > 0 && <ul className="form-wide enroll-errors">{fieldErrors.map((message) => <li key={message}>{message}</li>)}</ul>}
          <div className="modal-actions form-wide">
            <button type="button" className="button button-soft" onClick={onClose} disabled={busy}>Cancelar</button>
            <button type="submit" className="button button-primary" disabled={busy || categories.length === 0}>{busy ? "Registrando…" : "Registrar jugador"}</button>
          </div>
        </form>
      </section>
    </div>
  );
}

/** Enlace de primera contraseña: se entrega solo al acudiente (es una credencial de un solo uso). */
function SetupLinkBox({ url, email, created, expiresAt }: { url: string; email: string; created: boolean; expiresAt: string | null }) {
  const [copied, setCopied] = useState(false);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(url);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  };
  const until = expiresAt ? new Date(expiresAt).toLocaleString("es-CO", { timeZone: "America/Bogota", dateStyle: "short", timeStyle: "short" }) : "";
  return (
    <div className="enroll-link" role="status">
      <strong>{created ? "Cuenta del acudiente creada" : "El acudiente aún no ha activado su cuenta"} · {email}</strong>
      <span>El correo puede no llegar. Entrega este enlace solo al acudiente para que cree su contraseña (sirve una vez{until ? `, vence ${until}` : ""}).</span>
      <input readOnly value={url} onFocus={(event) => event.currentTarget.select()} aria-label="Enlace para crear la contraseña" />
      <button type="button" className="button button-soft" onClick={copy}>{copied ? "Copiado" : "Copiar enlace"}</button>
    </div>
  );
}
