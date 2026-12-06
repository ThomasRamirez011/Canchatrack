"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import {
  assignEvaluatorPanel,
  closeEvaluationRound,
  decideEvaluation,
  fetchEvaluationRound,
  fetchEvaluationRounds,
  fetchPlayerAssignment,
  fetchStaffAccounts,
  openEvaluationRound,
  promotePlayer,
  type ApiUser,
  type EvaluationRound,
  type StaffAccount,
  type Verdict,
} from "@/lib/api";

const PANEL_ROLES = ["EVALUATOR", "COACH", "COMMITTEE"];
const VERDICT_LABEL: Record<Verdict, string> = {
  FAVORABLE: "Favorable",
  FOLLOW_UP_REQUIRED: "Requiere seguimiento",
  UNFAVORABLE: "Desfavorable",
};
const OUTCOME_LABEL: Record<string, string> = {
  PENDING: "Faltan conceptos vigentes",
  FOLLOW_UP: "Hay conceptos que piden seguimiento",
  APPROVED: "Unanimidad favorable: el ascenso puede aprobarse",
};
const RESULT_LABEL: Record<string, string> = { APPROVED: "Ascenso aprobado", FOLLOW_UP: "Con plan de seguimiento" };
const STATE_LABEL: Record<string, string> = {
  ACTIVE: "Activo",
  IN_EVALUATION: "En evaluación",
  PROMOTION_APPROVED: "Ascenso aprobado",
  SUSPENDED: "Deshabilitado",
};

const isoDate = (offsetDays: number) => {
  const date = new Date();
  date.setDate(date.getDate() + offsetDays);
  return new Intl.DateTimeFormat("sv-SE").format(date);
};

/**
 * Evaluación de un jugador: la coordinación fija el panel de tres evaluadores, abre la ronda, la cierra y ejecuta el
 * ascenso; cada evaluador del panel emite su propio concepto mientras la ronda esté abierta.
 */
export default function PlayerEvaluationModal({ player, user, onClose, onChanged }: {
  player: { id: string; name: string; number: string; state: string };
  user: ApiUser;
  onClose: () => void;
  onChanged: () => void;
}) {
  const isCoordinator = user.roles.includes("COORDINATOR");
  const [state, setState] = useState(player.state);
  const [rounds, setRounds] = useState<EvaluationRound[]>([]);
  const [openRound, setOpenRound] = useState<EvaluationRound | null>(null);
  const [staff, setStaff] = useState<StaffAccount[]>([]);
  const [panel, setPanel] = useState<string[]>(["", "", ""]);
  const [savedPanel, setSavedPanel] = useState<string[]>([]);
  const [loaded, setLoaded] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [period, setPeriod] = useState({ periodStart: isoDate(-30), periodEnd: isoDate(0), dueDate: isoDate(14) });
  const [verdict, setVerdict] = useState<Verdict>("FAVORABLE");
  const [justification, setJustification] = useState("");
  const [actions, setActions] = useState("");
  const [followUpPlan, setFollowUpPlan] = useState("");
  const [coachId, setCoachId] = useState("");

  const names = useMemo(() => new Map(staff.map((account) => [account.id, account.fullName])), [staff]);
  const candidates = staff.filter((account) => account.status === "ACTIVE" && account.roles.some((role) => PANEL_ROLES.includes(role)));
  const coaches = staff.filter((account) => account.status === "ACTIVE" && account.roles.includes("COACH"));

  const load = useCallback(async () => {
    const list = await fetchEvaluationRounds(player.id);
    setRounds(list);
    const open = list.find((round) => round.status === "OPEN");
    setOpenRound(open ? await fetchEvaluationRound(open.id) : null);
    if (isCoordinator) {
      const [accounts, assignment] = await Promise.all([fetchStaffAccounts(), fetchPlayerAssignment(player.id)]);
      setStaff(accounts);
      setSavedPanel(assignment.evaluatorIds);
      setPanel((current) => (current.every((id) => !id) ? [...assignment.evaluatorIds, "", "", ""].slice(0, 3) : current));
    }
  }, [player.id, isCoordinator]);

  useEffect(() => {
    let cancelled = false;
    load()
      .then(() => { if (!cancelled) setLoaded(true); })
      .catch((failure) => {
        if (!cancelled) {
          setError(failure instanceof Error ? failure.message : "No fue posible cargar la evaluación.");
          setLoaded(true);
        }
      });
    return () => { cancelled = true; };
  }, [load]);

  const run = async (action: () => Promise<string>) => {
    setBusy(true);
    setError("");
    setNotice("");
    try {
      const message = await action();
      await load();
      setNotice(message);
      onChanged();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "No fue posible completar la acción.");
    } finally {
      setBusy(false);
    }
  };

  const panelReady = savedPanel.length === 3;
  const panelValid = panel.every(Boolean) && new Set(panel).size === 3;
  const panelChanged = panel.slice().sort().join() !== savedPanel.slice().sort().join();

  const savePanel = () => run(async () => {
    await assignEvaluatorPanel(player.id, panel);
    return "El panel de evaluadores quedó asignado.";
  });

  const open = () => run(async () => {
    await openEvaluationRound(player.id, {
      periodStart: period.periodStart,
      periodEnd: period.periodEnd,
      dueAt: new Date(`${period.dueDate}T23:59:00`).toISOString(),
    });
    setState("IN_EVALUATION");
    return "La ronda de evaluación quedó abierta.";
  });

  const decide = () => run(async () => {
    if (!openRound) return "";
    await decideEvaluation(openRound.id, { verdict, justification: justification.trim() || undefined, actions: actions.trim() || undefined });
    return "Tu concepto quedó registrado; puedes ajustarlo mientras la ronda siga abierta.";
  });

  const close = () => run(async () => {
    if (!openRound) return "";
    const approved = openRound.outcome === "APPROVED";
    await closeEvaluationRound(openRound.id, approved ? undefined : followUpPlan);
    setState(approved ? "PROMOTION_APPROVED" : "ACTIVE");
    setFollowUpPlan("");
    return approved ? "Ronda cerrada: el ascenso quedó aprobado." : "Ronda cerrada con plan de seguimiento.";
  });

  const promote = () => run(async () => {
    const result = await promotePlayer(player.id, coachId || coaches[0]?.id || "");
    setState("ACTIVE");
    return `El jugador ascendió a ${result.categoryName}.`;
  });

  const myDecision = openRound?.decisions?.find((decision) => decision.evaluatorId === user.id);
  const needsReason = verdict !== "FAVORABLE";
  const closedRounds = rounds.filter((round) => round.status === "CLOSED");

  return (
    <div className="modal-layer" role="presentation" onMouseDown={(e) => { if (e.target === e.currentTarget && !busy) onClose(); }}>
      <section className="player-modal evaluation-modal" role="dialog" aria-modal="true" aria-labelledby="evaluation-title">
        <div className="modal-heading">
          <div>
            <div className="section-title" id="evaluation-title">Evaluación y ascenso</div>
            <div className="section-subtitle">{player.name} · Código {player.number} · {STATE_LABEL[state] ?? state}</div>
          </div>
          <button type="button" onClick={onClose} disabled={busy} aria-label="Cerrar">×</button>
        </div>
        <div className="evaluation-body">
          {!loaded && <p className="modal-note">Cargando la evaluación…</p>}

          {loaded && isCoordinator && (
            <div className="evaluation-block">
              <strong>Panel de evaluadores</strong>
              <p className="enroll-note">Tres personas distintas evalúan al jugador. Se fija una vez y se puede cambiar mientras no haya una ronda abierta.</p>
              <div className="evaluation-panel">
                {panel.map((value, index) => (
                  <select key={index} value={value} disabled={busy || state !== "ACTIVE"} aria-label={`Evaluador ${index + 1}`} onChange={(e) => setPanel((current) => current.map((item, i) => (i === index ? e.target.value : item)))}>
                    <option value="">Evaluador {index + 1}…</option>
                    {candidates.map((account) => <option key={account.id} value={account.id}>{account.fullName} ({account.roles.join(", ")})</option>)}
                  </select>
                ))}
              </div>
              {state === "ACTIVE" && (
                <div className="modal-actions">
                  {candidates.length < 3 && <span className="attendance-count">Faltan cuentas con rol de evaluador: créalas en Configuración → Personal.</span>}
                  <button type="button" className="button button-soft" disabled={busy || !panelValid || !panelChanged} onClick={savePanel}>{busy ? "Guardando…" : panelReady ? "Cambiar panel" : "Guardar panel"}</button>
                </div>
              )}
            </div>
          )}

          {loaded && isCoordinator && state === "ACTIVE" && !openRound && (
            <div className="evaluation-block">
              <strong>Abrir una ronda de evaluación</strong>
              {!panelReady ? <p className="enroll-note">Asigna primero el panel de tres evaluadores.</p> : (
                <div className="player-form event-form">
                  <label>Periodo desde<input type="date" value={period.periodStart} max={period.periodEnd} onChange={(e) => setPeriod((c) => ({ ...c, periodStart: e.target.value }))} /></label>
                  <label>Periodo hasta<input type="date" value={period.periodEnd} min={period.periodStart} onChange={(e) => setPeriod((c) => ({ ...c, periodEnd: e.target.value }))} /></label>
                  <label className="form-wide">Vencimiento de la ronda<input type="date" value={period.dueDate} min={isoDate(1)} onChange={(e) => setPeriod((c) => ({ ...c, dueDate: e.target.value }))} /></label>
                  <div className="modal-actions form-wide"><button type="button" className="button button-primary" disabled={busy || !period.periodStart || !period.periodEnd || !period.dueDate} onClick={open}>{busy ? "Abriendo…" : "Abrir ronda"}</button></div>
                </div>
              )}
            </div>
          )}

          {loaded && openRound && (
            <div className="evaluation-block">
              <strong>Ronda abierta · {openRound.periodStart} a {openRound.periodEnd}</strong>
              {openRound.dueAt && <span className="attendance-count">Vence el {new Date(openRound.dueAt).toLocaleDateString("es-CO")}</span>}
              {isCoordinator && openRound.outcome && <div className="attendance-notice">{OUTCOME_LABEL[openRound.outcome] ?? openRound.outcome}</div>}
              <div className="evaluation-decisions">
                {(openRound.decisions ?? []).length === 0 && <span className="enroll-note">Aún no hay conceptos registrados.</span>}
                {(openRound.decisions ?? []).map((decision) => (
                  <div className="evaluation-decision" key={decision.id}>
                    <span><strong>{names.get(decision.evaluatorId) ?? (decision.evaluatorId === user.id ? "Tu concepto" : "Evaluador")}</strong> · {VERDICT_LABEL[decision.verdict]}{decision.current ? "" : " (de un periodo anterior: no cuenta)"}</span>
                    {decision.justification && <span className="enroll-note">{decision.justification}</span>}
                  </div>
                ))}
              </div>

              {!isCoordinator && (
                <div className="player-form event-form">
                  <strong className="form-wide">{myDecision ? "Ajustar tu concepto" : "Emitir tu concepto"}</strong>
                  <label className="form-wide">Concepto
                    <select value={verdict} onChange={(e) => setVerdict(e.target.value as Verdict)}>
                      {(Object.keys(VERDICT_LABEL) as Verdict[]).map((value) => <option key={value} value={value}>{VERDICT_LABEL[value]}</option>)}
                    </select>
                  </label>
                  {needsReason && (
                    <>
                      <label className="form-wide">Justificación (obligatoria)<textarea rows={2} maxLength={2000} value={justification} onChange={(e) => setJustification(e.target.value)} /></label>
                      <label className="form-wide">Acciones a seguir (obligatorias)<textarea rows={2} maxLength={2000} value={actions} onChange={(e) => setActions(e.target.value)} /></label>
                    </>
                  )}
                  <div className="modal-actions form-wide"><button type="button" className="button button-primary" disabled={busy || (needsReason && (!justification.trim() || !actions.trim()))} onClick={decide}>{busy ? "Guardando…" : "Guardar concepto"}</button></div>
                </div>
              )}

              {isCoordinator && (
                <div className="player-form event-form">
                  {openRound.outcome !== "APPROVED" && (
                    <label className="form-wide">Plan de seguimiento (obligatorio si no hay unanimidad favorable)
                      <textarea rows={2} maxLength={2000} value={followUpPlan} onChange={(e) => setFollowUpPlan(e.target.value)} />
                    </label>
                  )}
                  <div className="modal-actions form-wide"><button type="button" className="button button-primary" disabled={busy || (openRound.outcome !== "APPROVED" && !followUpPlan.trim())} onClick={close}>{busy ? "Cerrando…" : "Cerrar ronda"}</button></div>
                </div>
              )}
            </div>
          )}

          {loaded && isCoordinator && state === "PROMOTION_APPROVED" && (
            <div className="evaluation-block">
              <strong>Ejecutar el ascenso</strong>
              <p className="enroll-note">El jugador pasa a la categoría siguiente de la actual (si tiene cupo). Elige el entrenador titular que lo recibe.</p>
              <div className="modal-actions">
                <select value={coachId || coaches[0]?.id || ""} onChange={(e) => setCoachId(e.target.value)} aria-label="Entrenador titular">
                  {coaches.map((account) => <option key={account.id} value={account.id}>{account.fullName}</option>)}
                </select>
                <button type="button" className="button button-primary" disabled={busy || coaches.length === 0} onClick={promote}>{busy ? "Ascendiendo…" : "Ascender de categoría"}</button>
              </div>
            </div>
          )}

          {loaded && closedRounds.length > 0 && (
            <div className="evaluation-block">
              <strong>Rondas anteriores</strong>
              {closedRounds.map((round) => (
                <div className="evaluation-decision" key={round.id}>
                  <span>{round.periodStart} a {round.periodEnd} · {RESULT_LABEL[round.result ?? ""] ?? round.result}</span>
                  {round.followUpPlan && <span className="enroll-note">Plan: {round.followUpPlan}</span>}
                </div>
              ))}
            </div>
          )}

          {error && <div className="form-error">{error}</div>}
          {notice && <div className="attendance-notice">{notice}</div>}
        </div>
        <div className="modal-actions"><button type="button" className="button button-soft" onClick={onClose} disabled={busy}>Cerrar</button></div>
      </section>
    </div>
  );
}
