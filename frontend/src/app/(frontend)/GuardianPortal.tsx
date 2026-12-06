"use client";

import { useCallback, useEffect, useState } from "react";
import {
  fetchMyPlayers,
  fetchPlayerAccount,
  fetchPlayerAttendance,
  fetchPlayerMatches,
  type ApiUser,
  type MyPlayer,
  type PlayerAccount,
  type PlayerAttendanceSummary,
  type PlayerMatch,
} from "@/lib/api";
import { formatMoney } from "@/lib/map-overview";
import PlayerDocumentsModal from "./PlayerDocumentsModal";

const STATE_LABEL: Record<string, string> = {
  ACTIVE: "Activo",
  IN_EVALUATION: "En evaluación",
  PROMOTION_APPROVED: "Ascenso aprobado",
  SUSPENDED: "Deshabilitado",
  PENDING_REGISTRATION: "Matrícula pendiente",
  WITHDRAWN: "Retirado",
  SUBMITTED: "Inscripción enviada",
  COMMITTEE_PENDING: "En revisión del comité",
  CATEGORY_ASSIGNED: "Categoría asignada",
  REJECTED: "Inscripción rechazada",
  SEASON_CLOSED: "Temporada cerrada",
};
const CHARGE_LABEL: Record<string, string> = { PENDING: "Pendiente", PARTIAL: "Pago parcial", SETTLED: "Pagado", VOIDED: "Anulado" };
const MATCH_LABEL: Record<string, string> = { CONFIRMED: "Programado", CANCELLED: "Cancelado", COMPLETED: "Jugado" };

type ChildData = {
  account: PlayerAccount | null;
  attendance: PlayerAttendanceSummary | null;
  matches: PlayerMatch[];
};

const day = (iso: string) => new Intl.DateTimeFormat("es-CO", { day: "numeric", month: "short", year: "numeric", timeZone: "UTC" }).format(new Date(iso.length === 10 ? `${iso}T12:00:00Z` : iso));
const when = (iso: string) => new Intl.DateTimeFormat("es-CO", { dateStyle: "medium", timeStyle: "short", timeZone: "America/Bogota" }).format(new Date(iso));

/** Vista del acudiente: solo sus jugadores, con asistencia, estado de cuenta, partidos y documentos. */
export default function GuardianPortal({ user, onLogout }: { user: ApiUser; onLogout: () => void }) {
  const [players, setPlayers] = useState<MyPlayer[] | null>(null);
  const [details, setDetails] = useState<Record<string, ChildData>>({});
  const [error, setError] = useState("");
  const [documentsFor, setDocumentsFor] = useState<MyPlayer | null>(null);

  const load = useCallback(async () => {
    const mine = await fetchMyPlayers();
    setPlayers(mine);
    const entries = await Promise.all(
      mine.map(async (player) => {
        const [account, attendance, matches] = await Promise.all([
          fetchPlayerAccount(player.id).catch(() => null),
          fetchPlayerAttendance(player.id).catch(() => null),
          fetchPlayerMatches(player.id).catch(() => [] as PlayerMatch[]),
        ]);
        return [player.id, { account, attendance, matches }] as const;
      }),
    );
    setDetails(Object.fromEntries(entries));
  }, []);

  useEffect(() => {
    let cancelled = false;
    load().catch((failure) => {
      if (!cancelled) setError(failure instanceof Error ? failure.message : "No fue posible cargar la información.");
    });
    return () => { cancelled = true; };
  }, [load]);

  return (
    <main className="min-h-screen bg-slate-100">
      <header className="flex items-center justify-between gap-3 bg-white px-5 py-4 shadow-sm">
        <div>
          <strong className="block text-slate-900">CanchaTrack · Portal del acudiente</strong>
          <span className="text-xs text-slate-500">{user.fullName}</span>
        </div>
        <button type="button" className="min-h-10 rounded-lg bg-slate-100 px-4 text-sm font-bold text-slate-700" onClick={onLogout}>Cerrar sesión</button>
      </header>

      <div className="mx-auto grid max-w-3xl gap-5 px-4 py-6">
        {error && <div className="form-error">{error}</div>}
        {!players && !error && <p className="modal-note">Cargando la información de tus jugadores…</p>}
        {players && players.length === 0 && (
          <div className="panel p-6 text-sm text-slate-600">Todavía no hay jugadores vinculados a tu cuenta. Si ya inscribiste a tu hijo, la coordinación del club debe vincularlo contigo.</div>
        )}

        {players?.map((player) => {
          const data = details[player.id];
          const account = data?.account;
          const attendance = data?.attendance;
          return (
            <section className="panel guardian-card" key={player.id}>
              <div className="guardian-head">
                <div>
                  <div className="section-title">{player.firstName} {player.lastName}</div>
                  <div className="section-subtitle">Código {player.code}</div>
                </div>
                <span className={`status-chip ${player.status === "ACTIVE" ? "status-ok" : "status-warn"}`}>{STATE_LABEL[player.status] ?? player.status}</span>
              </div>

              {!data && <p className="modal-note">Cargando…</p>}

              {data && (
                <div className="guardian-grid">
                  <div className="guardian-block">
                    <strong>Asistencia</strong>
                    {attendance && attendance.sessions > 0 ? (
                      <>
                        <span className="guardian-figure">{attendance.percentage != null ? `${attendance.percentage}%` : "—"}</span>
                        <span className="enroll-note">{attendance.present} presentes · {attendance.late} tarde · {attendance.excused} excusas · {attendance.absent} ausencias en {attendance.sessions} sesiones.</span>
                      </>
                    ) : <span className="enroll-note">Aún no hay sesiones cerradas.</span>}
                  </div>

                  <div className="guardian-block">
                    <strong>Estado de cuenta</strong>
                    {account ? (
                      <>
                        <span className={`guardian-figure ${account.balance > 0 ? "orange-copy" : "green-copy"}`}>{account.balance > 0 ? formatMoney(account.balance) : "Al día"}</span>
                        <span className="enroll-note">Cargado {formatMoney(account.charged)} · Pagado {formatMoney(account.paid)}</span>
                      </>
                    ) : <span className="enroll-note">No disponible.</span>}
                  </div>
                </div>
              )}

              {account && account.charges.length > 0 && (
                <div className="guardian-list">
                  <strong>Cobros</strong>
                  {account.charges.map((charge) => (
                    <div className="guardian-row" key={charge.id}>
                      <span>{charge.feeName} · vence {day(charge.dueDate)}</span>
                      <span>{formatMoney(charge.netAmount)} · {CHARGE_LABEL[charge.status] ?? charge.status}</span>
                    </div>
                  ))}
                </div>
              )}

              {account && account.payments.some((payment) => !payment.voided) && (
                <div className="guardian-list">
                  <strong>Pagos registrados</strong>
                  {account.payments.filter((payment) => !payment.voided).map((payment) => (
                    <div className="guardian-row" key={payment.id}>
                      <span>{when(payment.paidAt)}</span>
                      <span>{formatMoney(payment.amount)} · {payment.method}</span>
                    </div>
                  ))}
                </div>
              )}

              {data && data.matches.length > 0 && (
                <div className="guardian-list">
                  <strong>Partidos</strong>
                  {data.matches.map((match) => (
                    <div className="guardian-row" key={match.matchId}>
                      <span>vs {match.opponent}{match.tournamentName ? ` · ${match.tournamentName}` : ""} · {when(match.startAt)}</span>
                      <span>{MATCH_LABEL[match.matchStatus] ?? match.matchStatus}{match.scoreFor != null && match.scoreAgainst != null ? ` · ${match.scoreFor}-${match.scoreAgainst}` : ""}</span>
                    </div>
                  ))}
                </div>
              )}

              <div className="modal-actions">
                <button type="button" className="button button-soft" onClick={() => setDocumentsFor(player)}>Documentos</button>
              </div>
            </section>
          );
        })}
      </div>

      {documentsFor && (
        <PlayerDocumentsModal
          player={{ id: documentsFor.id, name: `${documentsFor.firstName} ${documentsFor.lastName}`, number: documentsFor.code }}
          onClose={() => setDocumentsFor(null)}
          onChanged={() => undefined}
        />
      )}
    </main>
  );
}
