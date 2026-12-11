"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import {
  ApiError,
  confirmCallup,
  createAssistedGuardian,
  digitizePlayer,
  downloadCsv,
  fetchMatchByEvent,
  fetchOverview,
  fetchVenues,
  issueGuardianSetupLink,
  buildPasswordSetupUrl,
  loadSession,
  logout,
  lookupGuardian,
  proposeCallup,
  recordPayment,
  reinstatePlayer,
  scheduleEvent,
  scheduleMatch,
  rescheduleEvent,
  rescheduleMatch,
  suspendPlayer,
  withdrawPlayer,
  type ClubOverview,
  type Session,
  type Venue,
} from "@/lib/api";
import { formatMoney, mapOverview } from "@/lib/map-overview";
import CanchaTrackApp, { type CallupLoad, type NewEventInput, type UpdateEventInput, type PlayerData, type ReportKind, type TeamData } from "./CanchaTrackApp";
import type { DigitizeFormInput, DigitizeResult, GuardianLookupResult } from "./EnrollPlayerModal";
import LoginScreen from "./LoginScreen";
import GuardianPortal from "./GuardianPortal";

type Phase = "starting" | "login" | "loading" | "ready" | "failed";

const CLUB_OFFSET = "-05:00"; // Colombia no usa horario de verano.
const STAFF_ROLES = ["COORDINATOR", "COACH", "EVALUATOR", "COMMITTEE"];

/** Cuenta de acudiente sin ningún rol del personal: no usa el tablero del club, sino su portal. */
const isGuardianOnly = (user: { roles: string[] }) => user.roles.includes("GUARDIAN") && !user.roles.some((role) => STAFF_ROLES.includes(role));

export default function ClubApp() {
  const [phase, setPhase] = useState<Phase>("starting");
  const [session, setSession] = useState<Session | null>(null);
  const [overview, setOverview] = useState<ClubOverview | null>(null);
  const [venues, setVenues] = useState<Venue[]>([]);
  const [message, setMessage] = useState("");
  // El tablero del club responde 403 a quien no es personal: esa cuenta ve el portal del acudiente.
  const [portalOnly, setPortalOnly] = useState(false);

  const signOut = useCallback((notice = "") => {
    logout();
    setSession(null);
    setOverview(null);
    setPortalOnly(false);
    setMessage(notice);
    setPhase("login");
  }, []);

  const load = useCallback(async () => {
    const stored = loadSession();
    if (stored && isGuardianOnly(stored.user)) {
      setPhase("ready"); // el portal del acudiente carga sus propios datos
      return;
    }
    try {
      const [data, places] = await Promise.all([fetchOverview(), fetchVenues().catch(() => [] as Venue[])]);
      setOverview(data);
      setVenues(places.filter((venue) => venue.active));
      setPhase("ready");
    } catch (failure) {
      if (failure instanceof ApiError && failure.status === 401) {
        signOut("Tu sesión venció. Inicia sesión de nuevo.");
      } else if (failure instanceof ApiError && failure.status === 403) {
        setPortalOnly(true);
        setPhase("ready");
      } else {
        setMessage(failure instanceof Error ? failure.message : "No fue posible cargar el tablero.");
        setPhase("failed");
      }
    }
  }, [signOut]);

  useEffect(() => {
    const stored = loadSession();
    if (stored) {
      setSession(stored);
      setPhase("loading");
      void load();
    } else {
      setPhase("login");
    }
  }, [load]);

  const data = useMemo(() => (overview ? mapOverview(overview) : null), [overview]);

  const handleLogin = (next: Session) => {
    setSession(next);
    setMessage("");
    setPhase("loading");
    void load();
  };

  const handleCreateEvent = async (input: NewEventInput): Promise<{ ok: true; message: string } | { ok: false; error: string }> => {
    const team = data?.teams.find((item) => item.id === input.categoryId);
    if (!team?.coachId) return { ok: false, error: "Esta categoría aún no tiene entrenador asignado." };
    const startAt = `${input.date}T${input.time}:00${CLUB_OFFSET}`;
    const endAt = `${input.date}T${input.endTime}:00${CLUB_OFFSET}`;
    try {
      if (input.eventType === "FRIENDLY_MATCH") {
        await scheduleMatch({ categoryId: input.categoryId, venueId: input.venueId, headCoachId: team.coachId, opponent: input.opponent ?? "", startAt, endAt });
      } else {
        await scheduleEvent({ eventType: input.eventType, categoryId: input.categoryId, venueId: input.venueId, headCoachId: team.coachId, startAt, endAt });
      }
      await load();
      return { ok: true, message: input.eventType === "FRIENDLY_MATCH" ? "El partido fue agregado al calendario." : "El evento fue agregado al calendario." };
    } catch (failure) {
      return { ok: false, error: failure instanceof Error ? failure.message : "No fue posible crear el evento." };
    }
  };

  const handleUpdateEvent = async (input: UpdateEventInput): Promise<{ ok: true; message: string } | { ok: false; error: string }> => {
    const { event } = input;
    const body = {
      venueId: input.venueId,
      startAt: `${input.date}T${input.time}:00${CLUB_OFFSET}`,
      endAt: `${input.date}T${input.endTime}:00${CLUB_OFFSET}`,
    };
    try {
      if (event.type === "match") {
        const detail = await fetchMatchByEvent(event.categoryId, event.id);
        if (!detail) return { ok: false, error: "No se encontró el partido de este evento." };
        await rescheduleMatch(detail.match.id, body);
      } else {
        await rescheduleEvent(event.id, body);
      }
      await load();
      return { ok: true, message: "El evento fue reprogramado y se avisó del cambio." };
    } catch (failure) {
      return { ok: false, error: failure instanceof Error ? failure.message : "No fue posible guardar los cambios." };
    }
  };

  const handleRecordPayment = async (playerId: string, chargeId: string, amount: number, playerName: string) => {
    try {
      await recordPayment(playerId, chargeId, amount);
      await load();
      return { ok: true as const, message: `Pago de ${playerName} por ${formatMoney(amount)} registrado.` };
    } catch (failure) {
      return { ok: false as const, error: failure instanceof Error ? failure.message : "No fue posible registrar el pago." };
    }
  };

  const fail = (failure: unknown, fallback: string) => ({ ok: false as const, error: failure instanceof Error ? failure.message : fallback });

  const handleSetPlayerStatus = async (player: PlayerData, mode: "suspend" | "reinstate" | "withdraw", reason: string) => {
    try {
      if (mode === "suspend") await suspendPlayer(player.id, reason);
      else if (mode === "withdraw") await withdrawPlayer(player.id, reason);
      else await reinstatePlayer(player.id, reason || undefined);
      await load();
      const done = mode === "suspend" ? "fue deshabilitado" : mode === "withdraw" ? "fue retirado" : "fue rehabilitado";
      return { ok: true as const, message: `${player.name} ${done}.` };
    } catch (failure) {
      return fail(failure, "No fue posible cambiar el estado del jugador.");
    }
  };

  const handleLookupGuardian = async (documentType: string, documentNumber: string): Promise<GuardianLookupResult> => {
    try {
      return { ok: true, guardian: await lookupGuardian(documentType, documentNumber) };
    } catch (failure) {
      return fail(failure, "No fue posible buscar al acudiente.");
    }
  };

  const handleDigitizePlayer = async (input: DigitizeFormInput): Promise<DigitizeResult> => {
    let guardianCreated = false;
    let setupExpiresAt: string | null = null;
    try {
      let guardian = input.guardian.mode === "existing" ? input.guardian.guardian : null;
      if (input.guardian.mode === "new") {
        const draft = input.guardian;
        // Si un intento anterior ya creó al acudiente (y falló después), se reutiliza en lugar de duplicarlo.
        guardian = await lookupGuardian(draft.documentType, draft.documentNumber);
        if (!guardian) {
          guardian = await createAssistedGuardian({
            email: draft.email,
            fullName: draft.fullName,
            documentType: draft.documentType,
            documentNumber: draft.documentNumber,
            phone: draft.phone,
          });
          guardianCreated = true;
        }
      }
      if (!guardian) throw new Error("No fue posible determinar al acudiente.");
      const player = await digitizePlayer({
        guardianId: guardian.id,
        categoryId: input.categoryId,
        relationship: input.relationship,
        player: input.player,
      });
      await load();
      // El correo puede no llegar (Render bloquea el SMTP): si la cuenta aún no se activó, se entrega el enlace a la coordinación.
      let setupUrl: string | null = null;
      if (!guardian.emailVerified) {
        try {
          const link = await issueGuardianSetupLink(guardian.id);
          setupUrl = buildPasswordSetupUrl(link.token);
          setupExpiresAt = link.expiresAt;
        } catch {
          /* sin enlace: queda el correo como camino */
        }
      }
      return { ok: true, player, guardianCreated, guardianEmail: guardian.email, setupUrl, setupExpiresAt };
    } catch (failure) {
      const fieldErrors = failure instanceof ApiError ? Object.values(failure.fieldErrors) : [];
      const prefix = guardianCreated ? "El acudiente quedó registrado, pero el jugador no se registró. " : "";
      return { ok: false, error: prefix + (failure instanceof Error ? failure.message : "No fue posible registrar al jugador."), fieldErrors };
    }
  };

  const handleLoadCallup = async (categoryId: string, eventId: string): Promise<CallupLoad> => {
    try {
      return { ok: true, detail: await fetchMatchByEvent(categoryId, eventId) };
    } catch (failure) {
      return fail(failure, "No fue posible cargar la convocatoria.");
    }
  };

  const handleProposeCallup = async (matchId: string, playerIds: string[]) => {
    try {
      await proposeCallup(matchId, playerIds);
      return { ok: true as const, message: "Jugadores propuestos para la convocatoria." };
    } catch (failure) {
      return fail(failure, "No fue posible proponer la convocatoria.");
    }
  };

  const handleConfirmCallup = async (matchId: string) => {
    try {
      await confirmCallup(matchId);
      return { ok: true as const, message: "Convocatoria confirmada." };
    } catch (failure) {
      return fail(failure, "No fue posible confirmar la convocatoria.");
    }
  };

  const handleDownloadReport = async (kind: ReportKind, team: TeamData) => {
    const pad = (value: number) => String(value).padStart(2, "0");
    const iso = (date: Date) => `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
    const today = new Date();
    const from = new Date(today);
    from.setDate(from.getDate() - 120);
    const query = `categoryId=${encodeURIComponent(team.id)}`;
    const path = kind === "attendance"
      ? `/reports/attendance/export?${query}&from=${iso(from)}&to=${iso(today)}`
      : `/reports/${kind}/export?${query}`;
    const slug = team.label.normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
    try {
      await downloadCsv(path, `${kind}-${slug}-${iso(today)}.csv`);
      return { ok: true as const, message: "Reporte descargado." };
    } catch (failure) {
      return fail(failure, "No fue posible descargar el reporte.");
    }
  };

  if (phase === "starting" || phase === "loading") {
    return <main className="grid min-h-screen place-items-center bg-slate-100 text-sm text-slate-500">Cargando el tablero…</main>;
  }
  if (phase === "login" || !session) {
    return <LoginScreen onLogin={handleLogin} notice={message} />;
  }
  if (portalOnly || isGuardianOnly(session.user)) {
    return <GuardianPortal user={session.user} onLogout={() => signOut()} />;
  }
  if (phase === "failed" || !data) {
    return (
      <main className="grid min-h-screen place-items-center bg-slate-100 px-4">
        <div className="max-w-md rounded-2xl bg-white p-8 text-center shadow-xl shadow-slate-900/5">
          <strong className="block text-slate-900">No se pudo cargar el tablero</strong>
          <p className="my-3 text-sm text-slate-500">{message}</p>
          <div className="flex justify-center gap-3">
            <button type="button" className="min-h-10 rounded-lg bg-blue-600 px-4 text-sm font-bold text-white" onClick={() => { setPhase("loading"); void load(); }}>Reintentar</button>
            <button type="button" className="min-h-10 rounded-lg bg-slate-100 px-4 text-sm font-bold text-slate-700" onClick={() => signOut()}>Cambiar servidor</button>
          </div>
        </div>
      </main>
    );
  }

  return (
    <CanchaTrackApp
      teams={data.teams}
      players={data.players}
      events={data.events}
      venues={venues}
      user={session.user}
      onLogout={() => signOut()}
      onCreateEvent={handleCreateEvent}
      onUpdateEvent={handleUpdateEvent}
      onRecordPayment={handleRecordPayment}
      onSetPlayerStatus={handleSetPlayerStatus}
      onLoadCallup={handleLoadCallup}
      onProposeCallup={handleProposeCallup}
      onConfirmCallup={handleConfirmCallup}
      onDownloadReport={handleDownloadReport}
      onLookupGuardian={handleLookupGuardian}
      onDigitizePlayer={handleDigitizePlayer}
      onReload={load}
    />
  );
}
