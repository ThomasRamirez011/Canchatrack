"use client";

import { useEffect, useState, type FormEvent } from "react";
import { ApiError, confirmPasswordReset, getApiUrl, setApiUrl } from "@/lib/api";

/** Pantalla donde el acudiente fija su contraseña con el enlace de un solo uso que le entregó el club. */
export default function ResetPasswordPage() {
  const [token, setToken] = useState<string | null>(null);
  const [password, setPassword] = useState("");
  const [confirm, setConfirm] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);

  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    setToken(params.get("token") ?? "");
    const server = params.get("api");
    if (server) setApiUrl(server);
  }, []);

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError("");
    if (password !== confirm) return setError("Las contraseñas no coinciden.");
    setBusy(true);
    try {
      await confirmPasswordReset(token ?? "", password);
      setDone(true);
    } catch (failure) {
      const details = failure instanceof ApiError ? Object.values(failure.fieldErrors).filter(Boolean) : [];
      setError(details.length > 0 ? details.join(" ") : failure instanceof Error ? failure.message : "No fue posible fijar la contraseña.");
    } finally {
      setBusy(false);
    }
  };

  const field = "min-h-11 rounded-lg border border-slate-200 bg-white px-3 text-sm text-slate-900 outline-none focus:border-blue-600 focus:ring-4 focus:ring-blue-100";
  const home = `${process.env.NEXT_PUBLIC_BASE_PATH ?? ""}/`;

  return (
    <main className="grid min-h-screen place-items-center bg-slate-100 px-4 py-10">
      <div className="w-full max-w-sm rounded-2xl bg-white p-8 shadow-xl shadow-slate-900/5">
        <div className="mb-6 text-2xl font-bold text-slate-900">
          Cancha<span className="text-blue-600">Track</span>
        </div>
        {token === null ? null : !token ? (
          <>
            <h1 className="text-lg font-semibold text-slate-900">Enlace no válido</h1>
            <p className="mt-1 text-sm text-slate-500">Falta el código del enlace. Pide a la coordinación del club que te entregue uno nuevo.</p>
          </>
        ) : done ? (
          <>
            <h1 className="text-lg font-semibold text-slate-900">Contraseña guardada</h1>
            <p className="mb-6 mt-1 text-sm text-slate-500">Ya puedes iniciar sesión con tu correo y tu nueva contraseña.</p>
            <a href={home} className="grid min-h-11 w-full place-items-center rounded-lg bg-blue-600 text-sm font-bold text-white hover:bg-blue-700">Ir a iniciar sesión</a>
          </>
        ) : (
          <form onSubmit={submit}>
            <h1 className="text-lg font-semibold text-slate-900">Crea tu contraseña</h1>
            <p className="mb-6 mt-1 text-sm text-slate-500">Mínimo 6 caracteres, con al menos una letra y un número. El enlace sirve una sola vez.</p>
            <label className="mb-4 flex flex-col gap-1.5 text-xs font-semibold text-slate-600">
              Nueva contraseña
              <input className={field} type="password" autoComplete="new-password" required autoFocus maxLength={128} value={password} onChange={(e) => setPassword(e.target.value)} />
            </label>
            <label className="mb-4 flex flex-col gap-1.5 text-xs font-semibold text-slate-600">
              Repite la contraseña
              <input className={field} type="password" autoComplete="new-password" required maxLength={128} value={confirm} onChange={(e) => setConfirm(e.target.value)} />
            </label>
            {error && <div role="alert" className="mb-4 rounded-lg bg-orange-50 px-3 py-2 text-xs font-medium text-orange-700">{error}</div>}
            <button type="submit" disabled={busy} className="min-h-11 w-full rounded-lg bg-blue-600 text-sm font-bold text-white transition hover:bg-blue-700 disabled:opacity-60">{busy ? "Guardando…" : "Guardar contraseña"}</button>
            <p className="mt-4 text-xs text-slate-400">Servidor: {getApiUrl()}</p>
          </form>
        )}
      </div>
    </main>
  );
}
