"use client";

import { useEffect, useState, type FormEvent } from "react";
import type { EnrollmentReceipt, GuardianProfile, OpenCall } from "@/lib/api";

export type GuardianChoice =
  | { mode: "existing"; guardian: GuardianProfile }
  | { mode: "new"; documentType: string; documentNumber: string; fullName: string; email: string; phone: string };

export type EnrollFormInput = {
  callId: string;
  guardian: GuardianChoice;
  relationship: string;
  player: { firstName: string; lastName: string; documentType: string; documentNumber: string; birthDate: string };
  signedForm: File;
};

export type EnrollResult =
  | { ok: true; receipt: EnrollmentReceipt; guardianCreated: boolean; guardianEmail: string }
  | { ok: false; error: string; fieldErrors: string[] };

export type GuardianLookupResult = { ok: true; guardian: GuardianProfile | null } | { ok: false; error: string };

const MAX_FILE_BYTES = 10 * 1024 * 1024;
const ACCEPTED_TYPES = ["application/pdf", "image/png", "image/jpeg"];

const todayIso = () => new Date().toISOString().slice(0, 10);

const emptyPlayer = { firstName: "", lastName: "", documentType: "TI", documentNumber: "", birthDate: "" };

function formatWindow(call: OpenCall) {
  const format = new Intl.DateTimeFormat("es-CO", { day: "numeric", month: "short", timeZone: "America/Bogota" });
  return `${call.name} · cierra el ${format.format(new Date(call.endAt))}`;
}

/**
 * Inscripción asistida por la coordinación: el coordinador registra al jugador a nombre de su acudiente y sube la
 * autorización firmada, que respalda el consentimiento de datos y de participación (RN-02).
 */
export default function EnrollPlayerModal({
  calls,
  callsError,
  onClose,
  onLookupGuardian,
  onEnroll,
}: {
  calls: OpenCall[];
  callsError: string;
  onClose: () => void;
  onLookupGuardian: (documentType: string, documentNumber: string) => Promise<GuardianLookupResult>;
  onEnroll: (input: EnrollFormInput) => Promise<EnrollResult>;
}) {
  const [callId, setCallId] = useState(calls[0]?.id ?? "");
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
  const [signedForm, setSignedForm] = useState<File | null>(null);
  const [fileError, setFileError] = useState("");
  const [confirmed, setConfirmed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [fieldErrors, setFieldErrors] = useState<string[]>([]);
  const [done, setDone] = useState<Extract<EnrollResult, { ok: true }> | null>(null);

  useEffect(() => {
    if (!callId && calls[0]) setCallId(calls[0].id);
  }, [calls, callId]);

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

  const chooseFile = (file: File | null) => {
    setFileError("");
    if (!file) {
      setSignedForm(null);
      return;
    }
    if (!ACCEPTED_TYPES.includes(file.type)) {
      setSignedForm(null);
      setFileError("La autorización debe ser un PDF, PNG o JPG.");
      return;
    }
    if (file.size > MAX_FILE_BYTES) {
      setSignedForm(null);
      setFileError("El archivo supera los 10 MB.");
      return;
    }
    setSignedForm(file);
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError("");
    setFieldErrors([]);
    if (!callId) return setError("Selecciona una convocatoria abierta.");
    if (!lookup.searched) return setError("Busca al acudiente por su documento antes de continuar.");
    if (!lookup.guardian && (!newGuardian.fullName.trim() || !newGuardian.email.trim())) {
      return setError("Completa el nombre y el correo del acudiente nuevo.");
    }
    if (!signedForm) return setError("Adjunta la autorización firmada por el acudiente.");
    if (!confirmed) return setError("Confirma que el acudiente firmó la autorización.");

    const guardian: GuardianChoice = lookup.guardian
      ? { mode: "existing", guardian: lookup.guardian }
      : { mode: "new", documentType: guardianType, documentNumber: guardianNumber.trim(), ...newGuardian };
    setBusy(true);
    const result = await onEnroll({ callId, guardian, relationship, player, signedForm });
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
        <div className="section-subtitle">A nombre de su acudiente, con la autorización firmada como respaldo</div>
      </div>
      <button type="button" onClick={onClose} disabled={busy} aria-label="Cerrar">×</button>
    </div>
  );

  if (done) {
    const { receipt, guardianCreated, guardianEmail } = done;
    return (
      <div className="modal-layer" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget) onClose(); }}>
        <section className="player-modal enroll-modal" role="dialog" aria-modal="true" aria-labelledby="enroll-title">
          {heading}
          <div className="player-form">
            <div className="enroll-receipt" role="status">
              <strong>Inscripción radicada · {receipt.filingCode}</strong>
              <span>Jugador {receipt.playerCode} en estado «Radicada».</span>
            </div>
            <p className="enroll-note">
              El jugador aparecerá en la plantilla cuando el comité técnico le asigne su categoría.
              {guardianCreated && ` Se envió a ${guardianEmail} un enlace para que el acudiente cree su contraseña.`}
              {receipt.missingDocuments.length > 0 && ` Documentos obligatorios pendientes: ${receipt.missingDocuments.join(", ")}.`}
            </p>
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
            Convocatoria
            <select value={callId} onChange={(event) => setCallId(event.target.value)} disabled={calls.length === 0}>
              {calls.length === 0 && <option value="">Sin convocatorias abiertas</option>}
              {calls.map((call) => <option key={call.id} value={call.id}>{formatWindow(call)}</option>)}
            </select>
          </label>
          {callsError && <div className="form-error form-wide">{callsError}</div>}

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

          <div className="enroll-section form-wide">Autorización firmada</div>
          <label className="form-wide">
            Formulario firmado por el acudiente (PDF, PNG o JPG, máx. 10 MB)
            <input type="file" accept="application/pdf,image/png,image/jpeg" onChange={(event) => chooseFile(event.target.files?.[0] ?? null)} aria-invalid={fileError ? true : undefined} />
          </label>
          {fileError && <div className="form-error form-wide">{fileError}</div>}
          <label className="form-wide enroll-check">
            <input type="checkbox" checked={confirmed} onChange={(event) => setConfirmed(event.target.checked)} />
            <span>El acudiente firmó la autorización de tratamiento de datos personales y de participación del menor.</span>
          </label>

          {error && <div className="form-error form-wide" role="alert">{error}</div>}
          {fieldErrors.length > 0 && <ul className="form-wide enroll-errors">{fieldErrors.map((message) => <li key={message}>{message}</li>)}</ul>}
          <div className="modal-actions form-wide">
            <button type="button" className="button button-soft" onClick={onClose} disabled={busy}>Cancelar</button>
            <button type="submit" className="button button-primary" disabled={busy || calls.length === 0}>{busy ? "Inscribiendo…" : "Inscribir jugador"}</button>
          </div>
        </form>
      </section>
    </div>
  );
}
