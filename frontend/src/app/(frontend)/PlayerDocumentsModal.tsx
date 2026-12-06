"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  downloadDocumentVersion,
  fetchDocumentVersions,
  fetchPlayerDocuments,
  uploadPlayerDocument,
  type DocumentStatus,
  type DocumentVersion,
  type PlayerDocument,
} from "@/lib/api";

const STATUS_LABEL: Record<DocumentStatus, string> = {
  MISSING: "Sin cargar",
  VALID: "Vigente",
  EXPIRING_SOON: "Por vencer",
  EXPIRED: "Vencido",
};
const STATUS_CLASS: Record<DocumentStatus, string> = {
  MISSING: "doc-missing",
  VALID: "doc-valid",
  EXPIRING_SOON: "doc-soon",
  EXPIRED: "doc-expired",
};

const formatSize = (bytes: number) => (bytes >= 1_048_576 ? `${(bytes / 1_048_576).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`);
const TYPE_LABEL: Record<string, string> = { "application/pdf": "PDF", "image/png": "PNG", "image/jpeg": "JPEG" };

/** Documentos de un jugador: estado de cada tipo exigido, carga de versiones nuevas (inmutables) y descarga. */
export default function PlayerDocumentsModal({ player, onClose, onChanged }: {
  player: { id: string; name: string; number: string };
  onClose: () => void;
  onChanged: () => void;
}) {
  const [documents, setDocuments] = useState<PlayerDocument[] | null>(null);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [uploading, setUploading] = useState<PlayerDocument | null>(null);
  const [history, setHistory] = useState<{ typeName: string; versions: DocumentVersion[] } | null>(null);
  const [form, setForm] = useState<{ file: File | null; issuedOn: string; expiresOn: string; notes: string }>({ file: null, issuedOn: "", expiresOn: "", notes: "" });

  const load = useCallback(async () => {
    setDocuments(await fetchPlayerDocuments(player.id));
  }, [player.id]);

  useEffect(() => {
    let cancelled = false;
    fetchPlayerDocuments(player.id)
      .then((result) => { if (!cancelled) setDocuments(result); })
      .catch((failure) => { if (!cancelled) setError(failure instanceof Error ? failure.message : "No fue posible cargar los documentos."); });
    return () => { cancelled = true; };
  }, [player.id]);

  const guard = async (action: () => Promise<void>) => {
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

  const startUpload = (document: PlayerDocument) => {
    setUploading(document);
    setHistory(null);
    setForm({ file: null, issuedOn: "", expiresOn: "", notes: "" });
    setError("");
    setNotice("");
  };

  const submitUpload = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!uploading || !form.file) return;
    const file = form.file;
    void guard(async () => {
      const version = await uploadPlayerDocument(player.id, {
        documentTypeId: uploading.type.id,
        file,
        issuedOn: form.issuedOn || undefined,
        expiresOn: form.expiresOn || undefined,
        notes: form.notes,
      });
      setUploading(null);
      await load();
      onChanged();
      setNotice(`Se cargó la versión ${version.versionNumber} de «${uploading.type.name}».`);
    });
  };

  const showHistory = (document: PlayerDocument) =>
    guard(async () => {
      setUploading(null);
      setHistory({ typeName: document.type.name, versions: await fetchDocumentVersions(player.id, document.type.id) });
    });

  const download = (version: DocumentVersion) => guard(() => downloadDocumentVersion(player.id, version));

  const accept = uploading?.type.allowedContentTypes.join(",") ?? "";

  return (
    <div className="modal-layer" role="presentation" onMouseDown={(e) => { if (e.target === e.currentTarget && !busy) onClose(); }}>
      <section className="player-modal documents-modal" role="dialog" aria-modal="true" aria-labelledby="documents-title">
        <div className="modal-heading">
          <div>
            <div className="section-title" id="documents-title">Documentos del jugador</div>
            <div className="section-subtitle">{player.name} · Código {player.number}</div>
          </div>
          <button type="button" onClick={onClose} disabled={busy} aria-label="Cerrar">×</button>
        </div>
        <div className="documents-body">
          {!documents && !error && <p className="modal-note">Cargando documentos…</p>}
          {documents && documents.length === 0 && <p className="modal-note">El club no tiene tipos de documento activos.</p>}
          {documents && documents.length > 0 && (
            <div className="documents-list">
              {documents.map((document) => (
                <div className="documents-row" key={document.type.id}>
                  <div className="documents-copy">
                    <strong>{document.type.name}{document.type.mandatory ? "" : " (opcional)"}</strong>
                    <span>
                      {document.current
                        ? `Versión ${document.current.versionNumber} · ${document.current.fileName} · ${formatSize(document.current.sizeBytes)}${document.current.expiresOn ? ` · vence ${document.current.expiresOn}` : ""}`
                        : "Aún no hay un archivo cargado."}
                    </span>
                    {document.type.containsHealthData && <span className="documents-health">Contiene datos de salud: acceso restringido y auditado.</span>}
                  </div>
                  <span className={`status-chip ${STATUS_CLASS[document.status]}`}>{STATUS_LABEL[document.status]}</span>
                  <span className="row-actions">
                    {document.current && <Button2 disabled={busy} onClick={() => download(document.current!)}>Descargar</Button2>}
                    {document.current && <Button2 disabled={busy} onClick={() => showHistory(document)}>Historial</Button2>}
                    {document.uploadAllowed && <Button2 disabled={busy} onClick={() => startUpload(document)}>{document.current ? "Nueva versión" : "Cargar"}</Button2>}
                  </span>
                </div>
              ))}
            </div>
          )}

          {history && (
            <div className="documents-history">
              <strong>Historial · {history.typeName}</strong>
              {history.versions.length === 0 ? <span>Sin versiones.</span> : history.versions.map((version) => (
                <div className="documents-version" key={version.id}>
                  <span>v{version.versionNumber} · {version.fileName} · {formatSize(version.sizeBytes)} · {new Date(version.uploadedAt).toLocaleDateString("es-CO")}</span>
                  <Button2 disabled={busy} onClick={() => download(version)}>Descargar</Button2>
                </div>
              ))}
            </div>
          )}

          {uploading && (
            <form className="player-form event-form documents-upload" onSubmit={submitUpload}>
              <strong className="form-wide">{uploading.current ? "Nueva versión" : "Cargar"} · {uploading.type.name}</strong>
              <label className="form-wide">Archivo ({uploading.type.allowedContentTypes.map((t) => TYPE_LABEL[t] ?? t).join(", ")}{uploading.type.maxSizeBytes ? `, máx. ${formatSize(uploading.type.maxSizeBytes)}` : ""})
                <input type="file" accept={accept} required onChange={(e) => setForm((c) => ({ ...c, file: e.target.files?.[0] ?? null }))} />
              </label>
              <label>Fecha de emisión<input type="date" value={form.issuedOn} max={new Date().toISOString().slice(0, 10)} onChange={(e) => setForm((c) => ({ ...c, issuedOn: e.target.value }))} /></label>
              <label>Fecha de vencimiento{uploading.type.requiresExpiry && !uploading.type.validityDays ? " (obligatoria)" : ""}<input type="date" value={form.expiresOn} required={uploading.type.requiresExpiry && !uploading.type.validityDays} onChange={(e) => setForm((c) => ({ ...c, expiresOn: e.target.value }))} /></label>
              <label className="form-wide">Notas (opcional)<input value={form.notes} maxLength={500} onChange={(e) => setForm((c) => ({ ...c, notes: e.target.value }))} /></label>
              <div className="modal-actions form-wide">
                <button type="button" className="button button-soft" disabled={busy} onClick={() => setUploading(null)}>Cancelar</button>
                <button type="submit" className="button button-primary" disabled={busy || !form.file}>{busy ? "Cargando…" : "Cargar archivo"}</button>
              </div>
            </form>
          )}

          {error && <div className="form-error">{error}</div>}
          {notice && <div className="attendance-notice">{notice}</div>}
        </div>
        <div className="modal-actions"><button type="button" className="button button-soft" onClick={onClose} disabled={busy}>Cerrar</button></div>
      </section>
    </div>
  );
}

function Button2({ children, onClick, disabled }: { children: string; onClick: () => void; disabled?: boolean }) {
  return <button type="button" className="button button-ghost" disabled={disabled} onClick={onClick}>{children}</button>;
}
