"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  ApiError,
  activateSeason,
  createFee,
  createSeason,
  fetchFees,
  fetchSeasons,
  generateMonthlyBilling,
  type Fee,
  type FeeConcept,
  type Season,
} from "@/lib/api";

const CONCEPT_LABEL: Record<FeeConcept, string> = { ENROLLMENT: "Matrícula", MONTHLY: "Mensualidad", OTHER: "Otro" };
const STATUS_LABEL: Record<Season["status"], string> = { PLANNED: "Planeada", ACTIVE: "Activa", CLOSED: "Cerrada" };
const COP = new Intl.NumberFormat("es-CO", { style: "currency", currency: "COP", maximumFractionDigits: 0 });

const today = () => new Date().toISOString().slice(0, 10);
const firstOfMonth = () => `${today().slice(0, 7)}-01`;

const messageOf = (failure: unknown, fallback: string) => {
  if (failure instanceof ApiError) {
    const details = Object.values(failure.fieldErrors).filter(Boolean);
    return details.length > 0 ? details.join(" ") : failure.message;
  }
  return failure instanceof Error ? failure.message : fallback;
};

/** Tarifas y cobro mensual: la coordinación define las tarifas de la temporada y genera los cargos del mes. */
export default function BillingPanel({ notify, onChanged }: { notify: (message: string) => void; onChanged: () => void }) {
  const [seasons, setSeasons] = useState<Season[] | null>(null);
  const [seasonId, setSeasonId] = useState("");
  const [fees, setFees] = useState<Fee[]>([]);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState("");
  const [seasonForm, setSeasonForm] = useState({ name: "", start: today(), end: "" });
  const [feeForm, setFeeForm] = useState({ concept: "MONTHLY" as FeeConcept, name: "", amount: "", validFrom: today(), validTo: "" });
  const [billing, setBilling] = useState({ feeId: "", period: firstOfMonth(), dueDate: "" });
  const [result, setResult] = useState("");

  const loadSeasons = useCallback(async () => {
    try {
      const list = await fetchSeasons();
      setSeasons(list);
      setSeasonId((current) => current || (list.find((s) => s.status === "ACTIVE") ?? list[0])?.id || "");
    } catch (failure) {
      setError(messageOf(failure, "No fue posible cargar las temporadas."));
    }
  }, []);

  const loadFees = useCallback(async (id: string) => {
    if (!id) return setFees([]);
    try {
      setFees(await fetchFees(id));
    } catch (failure) {
      setError(messageOf(failure, "No fue posible cargar las tarifas."));
    }
  }, []);

  useEffect(() => {
    void loadSeasons();
  }, [loadSeasons]);
  useEffect(() => {
    void loadFees(seasonId);
  }, [seasonId, loadFees]);

  const monthlyFees = fees.filter((fee) => fee.concept === "MONTHLY" && fee.active);
  const season = seasons?.find((item) => item.id === seasonId);

  const run = async (key: string, action: () => Promise<void>, fallback: string) => {
    setBusy(key);
    setError("");
    try {
      await action();
    } catch (failure) {
      setError(messageOf(failure, fallback));
    } finally {
      setBusy("");
    }
  };

  const submitSeason = (event: FormEvent) => {
    event.preventDefault();
    void run("season", async () => {
      const created = await createSeason({ name: seasonForm.name.trim(), startAt: `${seasonForm.start}T00:00:00-05:00`, endAt: `${seasonForm.end}T23:59:59-05:00` });
      setSeasonForm({ name: "", start: today(), end: "" });
      setSeasonId(created.id);
      await loadSeasons();
      notify(`Temporada «${created.name}» creada. Actívala para empezar a cobrar.`);
    }, "No fue posible crear la temporada.");
  };

  const activate = () => run("activate", async () => {
    await activateSeason(seasonId);
    await loadSeasons();
    notify("Temporada activada.");
  }, "No fue posible activar la temporada.");

  const submitFee = (event: FormEvent) => {
    event.preventDefault();
    void run("fee", async () => {
      await createFee({ seasonId, concept: feeForm.concept, name: feeForm.name, amount: Number(feeForm.amount), validFrom: feeForm.validFrom, validTo: feeForm.validTo || undefined });
      setFeeForm({ ...feeForm, name: "", amount: "" });
      await loadFees(seasonId);
      notify("Tarifa creada.");
    }, "No fue posible crear la tarifa.");
  };

  const submitBilling = (event: FormEvent) => {
    event.preventDefault();
    void run("billing", async () => {
      const outcome = await generateMonthlyBilling({ feeId: billing.feeId, period: billing.period, dueDate: billing.dueDate });
      const message = outcome.created === 0
        ? `No había cargos nuevos: los ${outcome.players} jugador(es) activos ya tenían el de ese mes.`
        : `Se generaron ${outcome.created} cargo(s) para ${outcome.players} jugador(es) activos.`;
      setResult(message);
      notify(message);
      onChanged();
    }, "No fue posible generar los cargos.");
  };

  if (seasons === null) return <div className="panel"><p className="modal-note">{error || "Cargando temporadas…"}</p></div>;

  return (
    <div className="panel billing-panel">
      <div className="panel-heading"><div><div className="section-title">Tarifas y cobro mensual</div><div className="section-subtitle">Define las tarifas de la temporada y genera los cargos del mes de los jugadores activos</div></div></div>
      {error && <div className="form-error">{error}</div>}

      {seasons.length === 0 ? (
        <form className="player-form event-form" onSubmit={submitSeason}>
          <p className="modal-note form-wide">Aún no hay temporadas. Crea la primera para poder definir tarifas.</p>
          <label className="form-wide">Nombre<input value={seasonForm.name} maxLength={100} placeholder="Temporada 2027" onChange={(e) => setSeasonForm({ ...seasonForm, name: e.target.value })} required /></label>
          <label>Inicio<input type="date" value={seasonForm.start} onChange={(e) => setSeasonForm({ ...seasonForm, start: e.target.value })} required /></label>
          <label>Fin<input type="date" value={seasonForm.end} onChange={(e) => setSeasonForm({ ...seasonForm, end: e.target.value })} required /></label>
          <div className="modal-actions form-wide"><button type="submit" className="button button-primary" disabled={busy === "season"}>{busy === "season" ? "Creando…" : "Crear temporada"}</button></div>
        </form>
      ) : <>
        <div className="billing-season">
          <label>Temporada
            <select value={seasonId} onChange={(e) => { setSeasonId(e.target.value); setBilling({ ...billing, feeId: "" }); setResult(""); }}>
              {seasons.map((item) => <option key={item.id} value={item.id}>{item.name} · {STATUS_LABEL[item.status]}</option>)}
            </select>
          </label>
          {season?.status === "PLANNED" && <button type="button" className="button button-soft" onClick={activate} disabled={busy === "activate"}>{busy === "activate" ? "Activando…" : "Activar temporada"}</button>}
        </div>

        <div className="section-subtitle billing-title">Tarifas</div>
        <div className="settings-list">
          {fees.length === 0 && <div className="agenda-empty">Esta temporada aún no tiene tarifas.</div>}
          {fees.map((fee) => <div className="settings-row" key={fee.id}>
            <div className="settings-copy"><strong>{fee.name}</strong><span>{CONCEPT_LABEL[fee.concept]} · desde {fee.validFrom}{fee.validTo ? ` hasta ${fee.validTo}` : ""}</span></div>
            <strong>{COP.format(fee.amount)}</strong>
            <span className={`status-chip ${fee.active ? "status-ok" : "status-warn"}`}>{fee.active ? "Vigente" : "Inactiva"}</span>
          </div>)}
        </div>
        <form className="player-form event-form" onSubmit={submitFee}>
          <label>Concepto
            <select value={feeForm.concept} onChange={(e) => setFeeForm({ ...feeForm, concept: e.target.value as FeeConcept })}>
              {(Object.keys(CONCEPT_LABEL) as FeeConcept[]).map((c) => <option key={c} value={c}>{CONCEPT_LABEL[c]}</option>)}
            </select>
          </label>
          <label>Nombre<input value={feeForm.name} maxLength={120} placeholder="Mensualidad 2027" onChange={(e) => setFeeForm({ ...feeForm, name: e.target.value })} required /></label>
          <label>Monto (COP)<input type="number" min="1" step="0.01" value={feeForm.amount} onChange={(e) => setFeeForm({ ...feeForm, amount: e.target.value })} required /></label>
          <label>Vigente desde<input type="date" value={feeForm.validFrom} onChange={(e) => setFeeForm({ ...feeForm, validFrom: e.target.value })} required /></label>
          <label>Hasta (opcional)<input type="date" value={feeForm.validTo} onChange={(e) => setFeeForm({ ...feeForm, validTo: e.target.value })} /></label>
          <div className="modal-actions"><button type="submit" className="button button-primary" disabled={busy === "fee"}>{busy === "fee" ? "Guardando…" : "Agregar tarifa"}</button></div>
        </form>

        <div className="section-subtitle billing-title">Generar cargos del mes</div>
        {monthlyFees.length === 0 ? <p className="modal-note">Crea una tarifa de tipo Mensualidad para poder generar los cargos.</p> : (
          <form className="player-form event-form" onSubmit={submitBilling}>
            <label>Tarifa
              <select value={billing.feeId} onChange={(e) => setBilling({ ...billing, feeId: e.target.value })} required>
                <option value="" disabled>Elige una tarifa</option>
                {monthlyFees.map((fee) => <option key={fee.id} value={fee.id}>{fee.name} · {COP.format(fee.amount)}</option>)}
              </select>
            </label>
            <label>Mes a cobrar<input type="month" value={billing.period.slice(0, 7)} onChange={(e) => setBilling({ ...billing, period: `${e.target.value}-01` })} required /></label>
            <label>Fecha límite de pago<input type="date" value={billing.dueDate} min={billing.period} onChange={(e) => setBilling({ ...billing, dueDate: e.target.value })} required /></label>
            <p className="modal-note form-wide">Se crea un cargo por jugador activo. Repetirlo no duplica: solo agrega los que falten.</p>
            {result && <div className="enroll-receipt form-wide" role="status"><strong>{result}</strong></div>}
            <div className="modal-actions form-wide"><button type="submit" className="button button-primary" disabled={busy === "billing" || !billing.feeId}>{busy === "billing" ? "Generando…" : "Generar cargos"}</button></div>
          </form>
        )}
      </>}
    </div>
  );
}
