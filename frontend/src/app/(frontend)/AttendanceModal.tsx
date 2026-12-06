"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  closeAttendance,
  correctAttendance,
  fetchAttendance,
  syncAttendance,
  type AttendanceSheet,
  type AttendanceStatus,
  type RosterEntry,
} from "@/lib/api";

const STATUS_LABEL: Record<AttendanceStatus, string> = {
  PRESENT: "Presente",
  LATE: "Tarde",
  EXCUSED: "Excusa",
  ABSENT: "Ausente",
};
const STATUSES: AttendanceStatus[] = ["PRESENT", "LATE", "EXCUSED", "ABSENT"];

type Draft = { status: AttendanceStatus; excuseAccepted: boolean };

/**
 * Toma de asistencia de una sesión. Con la sesión abierta se marcan los jugadores y se guardan en un lote
 * idempotente; al cerrar, quienes no tienen marca quedan ausentes y solo se corrige con justificación (RN-15).
 */
export default function AttendanceModal({ event, onClose, onChanged }: {
  event: { id: string; title: string; date: string; time: string; location: string; startAt: string };
  onClose: () => void;
  onChanged: (message: string) => void;
}) {
  const [sheet, setSheet] = useState<AttendanceSheet | null>(null);
  const [drafts, setDrafts] = useState<Record<string, Draft>>({});
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [correcting, setCorrecting] = useState<RosterEntry | null>(null);
  const [correction, setCorrection] = useState<{ status: AttendanceStatus; excuseAccepted: boolean; reason: string }>({ status: "PRESENT", excuseAccepted: false, reason: "" });
  // Un reintento del mismo envío reutiliza la clave; si cambian las marcas se genera otra.
  const submitKey = useRef<{ signature: string; key: string } | null>(null);

  const notStarted = new Date(event.startAt).getTime() > Date.now();

  const load = useCallback(async () => {
    const next = await fetchAttendance(event.id);
    setSheet(next);
    return next;
  }, [event.id]);

  useEffect(() => {
    let cancelled = false;
    load().catch((failure) => {
      if (!cancelled) setError(failure instanceof Error ? failure.message : "No fue posible cargar la asistencia.");
    });
    return () => {
      cancelled = true;
    };
  }, [load]);

  const pending = useMemo(
    () => (sheet?.entries ?? []).filter((entry) => !entry.status && drafts[entry.playerId]),
    [sheet, drafts],
  );
  const unmarked = (sheet?.entries ?? []).filter((entry) => !entry.status && !drafts[entry.playerId]).length;

  const mark = (playerId: string, status: AttendanceStatus) =>
    setDrafts((current) => ({ ...current, [playerId]: { status, excuseAccepted: status === "EXCUSED" ? (current[playerId]?.excuseAccepted ?? false) : false } }));

  const markEveryone = (status: AttendanceStatus) =>
    setDrafts((current) => {
      const next = { ...current };
      for (const entry of sheet?.entries ?? []) if (!entry.status && !next[entry.playerId]) next[entry.playerId] = { status, excuseAccepted: false };
      return next;
    });

  const run = async (action: () => Promise<void>) => {
    setBusy(true);
    setError("");
    setNotice("");
    try {
      await action();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "No fue posible completar la acción.");
    } finally {
      setBusy(false);
    }
  };

  const save = () =>
    run(async () => {
      const marks = pending.map((entry) => ({ playerId: entry.playerId, ...drafts[entry.playerId] }));
      const signature = JSON.stringify(marks);
      if (submitKey.current?.signature !== signature) submitKey.current = { signature, key: globalThis.crypto.randomUUID() };
      const result = await syncAttendance(event.id, marks, submitKey.current.key);
      submitKey.current = null;
      setDrafts({});
      await load();
      setNotice(
        result.rejected > 0
          ? `Se guardaron ${result.accepted} marcas; ${result.rejected} fueron rechazadas: ${result.rejections.map((r) => r.reason).join(" ")}`
          : `Se guardaron ${result.accepted} marcas.`,
      );
    });

  const close = () =>
    run(async () => {
      if (pending.length > 0) {
        // Las marcas sin guardar no cuentan: se guardan primero para no perderlas al cerrar.
        const marks = pending.map((entry) => ({ playerId: entry.playerId, ...drafts[entry.playerId] }));
        await syncAttendance(event.id, marks);
        setDrafts({});
      }
      const result = await closeAttendance(event.id);
      await load();
      setNotice(`Sesión cerrada: ${result.total} registros, ${result.autoAbsent} ausentes automáticos.`);
      onChanged("La sesión de asistencia fue cerrada.");
    });

  const openCorrection = (entry: RosterEntry) => {
    setCorrecting(entry);
    setCorrection({ status: entry.status ?? "PRESENT", excuseAccepted: entry.excuseAccepted, reason: "" });
    setError("");
  };

  const submitCorrection = () =>
    run(async () => {
      if (!correcting) return;
      await correctAttendance(event.id, {
        playerId: correcting.playerId,
        status: correction.status,
        excuseAccepted: correction.status === "EXCUSED" && correction.excuseAccepted,
        reason: correction.reason.trim(),
      });
      setCorrecting(null);
      await load();
      setNotice("La corrección quedó registrada con su justificación.");
      onChanged("Se corrigió una marca de asistencia.");
    });

  const closed = sheet?.closed ?? false;

  return (
    <div className="modal-layer" role="presentation" onMouseDown={(e) => { if (e.target === e.currentTarget && !busy) onClose(); }}>
      <section className="player-modal attendance-modal" role="dialog" aria-modal="true" aria-labelledby="attendance-title">
        <div className="modal-heading">
          <div>
            <div className="section-title" id="attendance-title">Asistencia · {event.title}</div>
            <div className="section-subtitle">{event.date} · {event.time} · {event.location}{closed ? " · Sesión cerrada" : ""}</div>
          </div>
          <button type="button" onClick={onClose} disabled={busy} aria-label="Cerrar">×</button>
        </div>
        <div className="attendance-body">
          {!sheet && !error && <p className="modal-note">Cargando la lista de la categoría…</p>}
          {notStarted && !closed && <div className="form-error">La sesión aún no ha comenzado: la asistencia se habilita a la hora de inicio.</div>}
          {sheet && sheet.entries.length === 0 && <p className="modal-note">La categoría no tiene jugadores activos en su plantilla.</p>}
          {sheet && sheet.entries.length > 0 && (
            <>
              {!closed && !notStarted && (
                <div className="attendance-bulk">
                  <span>Marcar a todos los pendientes como:</span>
                  <button type="button" className="button button-soft" disabled={busy} onClick={() => markEveryone("PRESENT")}>Presentes</button>
                  <button type="button" className="button button-soft" disabled={busy} onClick={() => markEveryone("ABSENT")}>Ausentes</button>
                </div>
              )}
              <div className="attendance-list">
                {sheet.entries.map((entry) => {
                  const draft = drafts[entry.playerId];
                  const saved = entry.status;
                  return (
                    <div className="attendance-row" key={entry.playerId}>
                      <div className="player-copy">
                        <strong>{entry.firstName} {entry.lastName}</strong>
                        <span>Código {entry.code}</span>
                      </div>
                      {saved ? (
                        <div className="attendance-saved">
                          <span className={`status-chip attendance-${saved.toLowerCase()}`}>{STATUS_LABEL[saved]}{saved === "EXCUSED" && entry.excuseAccepted ? " · aceptada" : ""}</span>
                          {closed && <button type="button" className="button button-ghost" disabled={busy} onClick={() => openCorrection(entry)}>Corregir</button>}
                        </div>
                      ) : closed || notStarted ? (
                        <span className="status-chip">Sin marca</span>
                      ) : (
                        <div className="attendance-choices" role="group" aria-label={`Asistencia de ${entry.firstName}`}>
                          {STATUSES.map((status) => (
                            <button
                              type="button"
                              key={status}
                              className={`attendance-choice attendance-${status.toLowerCase()}${draft?.status === status ? " selected" : ""}`}
                              aria-pressed={draft?.status === status}
                              disabled={busy}
                              onClick={() => mark(entry.playerId, status)}
                            >{STATUS_LABEL[status]}</button>
                          ))}
                          {draft?.status === "EXCUSED" && (
                            <label className="attendance-excuse">
                              <input type="checkbox" checked={draft.excuseAccepted} disabled={busy} onChange={(e) => setDrafts((c) => ({ ...c, [entry.playerId]: { ...draft, excuseAccepted: e.target.checked } }))} /> Excusa aceptada
                            </label>
                          )}
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            </>
          )}

          {correcting && (
            <div className="attendance-correction">
              <strong>Corregir a {correcting.firstName} {correcting.lastName}</strong>
              <div className="attendance-choices">
                {STATUSES.map((status) => (
                  <button type="button" key={status} className={`attendance-choice attendance-${status.toLowerCase()}${correction.status === status ? " selected" : ""}`} aria-pressed={correction.status === status} disabled={busy} onClick={() => setCorrection((c) => ({ ...c, status, excuseAccepted: status === "EXCUSED" ? c.excuseAccepted : false }))}>{STATUS_LABEL[status]}</button>
                ))}
                {correction.status === "EXCUSED" && (
                  <label className="attendance-excuse"><input type="checkbox" checked={correction.excuseAccepted} onChange={(e) => setCorrection((c) => ({ ...c, excuseAccepted: e.target.checked }))} /> Excusa aceptada</label>
                )}
              </div>
              <label className="attendance-reason">Justificación (obligatoria)
                <textarea value={correction.reason} maxLength={2000} rows={2} onChange={(e) => setCorrection((c) => ({ ...c, reason: e.target.value }))} />
              </label>
              <div className="modal-actions">
                <button type="button" className="button button-soft" disabled={busy} onClick={() => setCorrecting(null)}>Cancelar</button>
                <button type="button" className="button button-primary" disabled={busy || !correction.reason.trim()} onClick={submitCorrection}>{busy ? "Guardando…" : "Registrar corrección"}</button>
              </div>
            </div>
          )}

          {error && <div className="form-error">{error}</div>}
          {notice && <div className="attendance-notice">{notice}</div>}
        </div>

        {sheet && !closed && sheet.entries.length > 0 && !notStarted && (
          <div className="modal-actions attendance-actions">
            <span className="attendance-count">{pending.length} por guardar · {unmarked} sin marcar</span>
            <button type="button" className="button button-soft" disabled={busy || pending.length === 0} onClick={save}>{busy ? "Guardando…" : "Guardar marcas"}</button>
            <button type="button" className="button button-primary" disabled={busy} onClick={close} title="Los jugadores sin marca quedan como ausentes y la sesión se bloquea">Cerrar sesión</button>
          </div>
        )}
        {(closed || sheet?.entries.length === 0 || notStarted) && (
          <div className="modal-actions"><button type="button" className="button button-soft" onClick={onClose}>Cerrar ventana</button></div>
        )}
      </section>
    </div>
  );
}
