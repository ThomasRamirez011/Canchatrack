"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  ApiError,
  assignCategoryCoach,
  createStaffAccount,
  fetchStaffAccounts,
  setStaffStatus,
  type StaffAccount,
  type StaffRole,
} from "@/lib/api";

const ROLE_LABEL: Record<StaffRole, string> = {
  COORDINATOR: "Coordinación",
  COACH: "Entrenador",
  EVALUATOR: "Evaluador",
  COMMITTEE: "Comité técnico",
};
const ROLES = Object.keys(ROLE_LABEL) as StaffRole[];

const initials = (name: string) => name.split(/\s+/).filter(Boolean).slice(0, 2).map((part) => part[0]?.toUpperCase()).join("") || "?";
const tones = ["blue", "green", "purple", "orange"] as const;

type Load = { phase: "loading" } | { phase: "failed"; error: string } | { phase: "ready"; accounts: StaffAccount[] };

function useStaff() {
  const [state, setState] = useState<Load>({ phase: "loading" });
  const reload = useCallback(async () => {
    try {
      setState({ phase: "ready", accounts: await fetchStaffAccounts() });
    } catch (failure) {
      setState({ phase: "failed", error: failure instanceof Error ? failure.message : "No fue posible cargar las cuentas." });
    }
  }, []);
  useEffect(() => {
    void reload();
  }, [reload]);
  return { state, reload };
}

const messageOf = (failure: unknown, fallback: string) => {
  if (failure instanceof ApiError) {
    const details = Object.values(failure.fieldErrors).filter(Boolean);
    return details.length > 0 ? details.join(" ") : failure.message;
  }
  return failure instanceof Error ? failure.message : fallback;
};

/** «Usuarios y permisos»: cuentas del personal con alta, habilitación y deshabilitación (solo coordinación). */
export function StaffPanel({ currentUserId, notify, onChanged }: { currentUserId: string; notify: (message: string) => void; onChanged: () => void }) {
  const { state, reload } = useStaff();
  const [formOpen, setFormOpen] = useState(false);
  const [form, setForm] = useState({ fullName: "", email: "", password: "", role: "COACH" as StaffRole });
  const [error, setError] = useState("");
  const [busy, setBusy] = useState("");

  const create = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setBusy("create");
    setError("");
    try {
      await createStaffAccount({ fullName: form.fullName, email: form.email, password: form.password, roles: [form.role] });
      notify(`Se creó la cuenta de ${form.fullName.trim()}. Compártele la contraseña inicial por un canal seguro.`);
      setForm({ fullName: "", email: "", password: "", role: "COACH" });
      setFormOpen(false);
      await reload();
      onChanged();
    } catch (failure) {
      setError(messageOf(failure, "No fue posible crear la cuenta."));
    } finally {
      setBusy("");
    }
  };

  const toggle = async (account: StaffAccount) => {
    const next = account.status === "DISABLED" ? "ACTIVE" : "DISABLED";
    setBusy(account.id);
    try {
      await setStaffStatus(account.id, next);
      notify(next === "ACTIVE" ? `${account.fullName} fue reactivado.` : `${account.fullName} fue desactivado y su sesión se cerró.`);
      await reload();
      onChanged();
    } catch (failure) {
      notify(messageOf(failure, "No fue posible cambiar el estado de la cuenta."));
    } finally {
      setBusy("");
    }
  };

  return <>
    <div className="panel-heading">
      <div><div className="section-title">Usuarios y permisos</div><div className="section-subtitle">Cuentas del personal que administran el club</div></div>
      <button type="button" className="button button-soft" onClick={() => { setFormOpen(!formOpen); setError(""); }}>{formOpen ? "Cancelar" : "Nuevo usuario"}</button>
    </div>
    {formOpen && (
      <form className="player-form event-form" onSubmit={create}>
        <label>Nombre completo<input value={form.fullName} maxLength={200} onChange={(event) => setForm({ ...form, fullName: event.target.value })} required /></label>
        <label>Correo<input type="email" value={form.email} maxLength={254} onChange={(event) => setForm({ ...form, email: event.target.value })} required /></label>
        <label>Rol
          <select value={form.role} onChange={(event) => setForm({ ...form, role: event.target.value as StaffRole })}>
            {ROLES.map((role) => <option key={role} value={role}>{ROLE_LABEL[role]}</option>)}
          </select>
        </label>
        <label>Contraseña inicial<input type="password" value={form.password} maxLength={128} autoComplete="new-password" onChange={(event) => setForm({ ...form, password: event.target.value })} required /></label>
        <p className="modal-note form-wide">Mínimo 6 caracteres con al menos una letra y un número. La persona puede cambiarla desde «Olvidé mi contraseña».</p>
        {error && <div className="form-error form-wide">{error}</div>}
        <div className="modal-actions form-wide"><button type="submit" className="button button-primary" disabled={busy === "create"}>{busy === "create" ? "Creando…" : "Crear cuenta"}</button></div>
      </form>
    )}
    {state.phase === "loading" && <p className="modal-note">Cargando cuentas…</p>}
    {state.phase === "failed" && <div className="form-error">{state.error}</div>}
    {state.phase === "ready" && (
      <div className="settings-list">
        {state.accounts.map((account, index) => {
          const disabled = account.status !== "ACTIVE";
          return <div className={`settings-row ${disabled ? "user-disabled" : ""}`} key={account.id}>
            <div className={`avatar avatar-${tones[index % tones.length]}`}>{initials(account.fullName)}</div>
            <div className="settings-copy"><strong>{account.fullName}{account.id === currentUserId ? " (tú)" : ""}</strong><span>{account.email}{disabled ? " · desactivada" : ""}</span></div>
            <span className="role-chip">{account.roles.map((role) => ROLE_LABEL[role] ?? role).join(", ")}</span>
            {account.id !== currentUserId && (
              <button type="button" className="button button-ghost" disabled={busy === account.id} onClick={() => void toggle(account)}>{account.status === "DISABLED" ? "Reactivar" : "Desactivar"}</button>
            )}
          </div>;
        })}
      </div>
    )}
  </>;
}

type CategoryRow = { id: string; label: string; total: number; coach: string; coachId: string | null };

/** «Categorías y equipos»: jugadores y entrenador titular de cada categoría, con selector de entrenador. */
export function CategoriesPanel({ categories, notify, onChanged }: { categories: CategoryRow[]; notify: (message: string) => void; onChanged: () => void }) {
  const { state } = useStaff();
  const [busy, setBusy] = useState("");
  const coaches = state.phase === "ready" ? state.accounts.filter((account) => account.status === "ACTIVE" && account.roles.includes("COACH")) : [];

  const change = async (category: CategoryRow, coachId: string) => {
    setBusy(category.id);
    try {
      const result = await assignCategoryCoach(category.id, coachId || null);
      notify(coachId
        ? `Entrenador asignado a ${category.label}${result.playersUpdated > 0 ? `; ${result.playersUpdated} jugador(es) quedaron a su cargo` : ""}.`
        : `${category.label} quedó sin entrenador.`);
      onChanged();
    } catch (failure) {
      notify(messageOf(failure, "No fue posible asignar el entrenador."));
    } finally {
      setBusy("");
    }
  };

  return <>
    <div className="panel-heading"><div><div className="section-title">Categorías y equipos</div><div className="section-subtitle">Cada categoría tiene un entrenador titular; sus jugadores quedan a su cargo</div></div></div>
    {state.phase === "failed" && <div className="form-error">{state.error}</div>}
    <div className="settings-list">
      {categories.map((category, index) => <div className="settings-row" key={category.id}>
        <div className={`category-mark ${index % 2 ? "category-green" : ""}`}>{category.label.slice(0, 2)}</div>
        <div className="settings-copy"><strong>{category.label}</strong><span>{category.total} jugador(es) · {category.coachId ? category.coach : "Entrenador por asignar"}</span></div>
        <select aria-label={`Entrenador de ${category.label}`} value={category.coachId ?? ""} disabled={busy === category.id || state.phase !== "ready"} onChange={(event) => void change(category, event.target.value)}>
          <option value="">Sin entrenador</option>
          {coaches.map((coach) => <option key={coach.id} value={coach.id}>{coach.fullName}</option>)}
          {category.coachId && !coaches.some((coach) => coach.id === category.coachId) && <option value={category.coachId}>{category.coach}</option>}
        </select>
      </div>)}
    </div>
  </>;
}
