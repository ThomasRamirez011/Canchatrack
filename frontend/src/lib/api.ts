// Cliente del backend de CanchaTrack (Spring Boot). Se ejecuta en el navegador: el backend corre en el equipo de quien
// usa el prototipo (por defecto http://localhost:8080/api/v1), así que la llamada sale desde el navegador, no desde el servidor.

export const DEFAULT_API_URL = process.env.NEXT_PUBLIC_API_URL || "http://localhost:8080/api/v1";
export const CLUB_TIME_ZONE = "America/Bogota";

const URL_KEY = "canchatrack.apiUrl";
const SESSION_KEY = "canchatrack.session";

// ---------- tipos del backend (ver openapi/canchatrack-v1.yaml) ----------

export type ApiUser = { id: string; email: string; fullName: string; roles: string[] };

export type Session = {
  accessToken: string;
  refreshToken: string;
  expiresAt: number; // ms desde epoch
  user: ApiUser;
};

export type ApiTeam = {
  categoryId: string;
  name: string;
  headCoachId: string | null;
  headCoach: string | null;
  rosterSize: number;
  enabledCount: number;
  attendanceAverage: number;
  recentAttendance: { eventId: string; startAt: string; percentage: number }[];
  monthRevenue: number;
  debt: number;
  collectionRate: number;
  nextMatch: { eventId: string; startAt: string; opponent: string; venue: string } | null;
};

export type ApiPendingCharge = {
  chargeId: string;
  concept: string;
  feeName: string;
  period: string;
  dueDate: string;
  outstanding: number;
};

export type ApiPlayer = {
  playerId: string;
  categoryId: string;
  code: string;
  fullName: string;
  status: string;
  attendance: number;
  enabled: boolean;
  pendingCharge: ApiPendingCharge | null;
};

export type ApiEvent = {
  id: string;
  categoryId: string;
  eventType: "TRAINING" | "EVALUATION" | "FRIENDLY_MATCH" | "TOURNAMENT_MATCH";
  status: "CONFIRMED" | "CANCELLED" | "COMPLETED";
  startAt: string;
  endAt: string;
  venue: string;
  opponent: string | null;
};

export type ClubOverview = { generatedAt: string; teams: ApiTeam[]; players: ApiPlayer[]; events: ApiEvent[] };
export type Venue = { id: string; name: string; active: boolean };

export class ApiError extends Error {
  status: number;
  fieldErrors: Record<string, string>;
  constructor(message: string, status: number, fieldErrors: Record<string, string> = {}) {
    super(message);
    this.status = status;
    this.fieldErrors = fieldErrors;
  }
}

// ---------- almacenamiento (solo navegador) ----------

function read(key: string): string | null {
  try {
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

function write(key: string, value: string | null) {
  try {
    if (value === null) window.localStorage.removeItem(key);
    else window.localStorage.setItem(key, value);
  } catch {
    /* sin almacenamiento: la sesión vive solo en memoria */
  }
}

export function normalizeApiUrl(raw: string): string {
  const trimmed = raw.trim().replace(/\/+$/, "");
  return trimmed || DEFAULT_API_URL;
}

export function getApiUrl(): string {
  return normalizeApiUrl(read(URL_KEY) ?? DEFAULT_API_URL);
}

export function setApiUrl(url: string) {
  write(URL_KEY, normalizeApiUrl(url));
}

export function loadSession(): Session | null {
  const raw = read(SESSION_KEY);
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as Session;
    return parsed.accessToken && parsed.refreshToken && parsed.user ? parsed : null;
  } catch {
    return null;
  }
}

function saveSession(session: Session | null) {
  write(SESSION_KEY, session ? JSON.stringify(session) : null);
}

export function logout() {
  const session = loadSession();
  saveSession(null);
  if (session) {
    // Mejor esfuerzo: revoca el refresh token; si el servidor no responde, la sesión local ya se cerró.
    void fetch(`${getApiUrl()}/auth/logout`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ refreshToken: session.refreshToken }),
    }).catch(() => undefined);
  }
}

// ---------- peticiones ----------

type SessionBody = {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
  user: ApiUser;
};

function toSession(body: SessionBody): Session {
  return {
    accessToken: body.accessToken,
    refreshToken: body.refreshToken,
    expiresAt: Date.now() + body.expiresIn * 1000,
    user: body.user,
  };
}

async function parseError(response: Response): Promise<ApiError> {
  let detail = "";
  const fields: Record<string, string> = {};
  try {
    const problem = await response.json();
    detail = typeof problem?.detail === "string" ? problem.detail : "";
    if (Array.isArray(problem?.errors)) {
      for (const item of problem.errors) {
        if (item?.field && item?.message) fields[String(item.field)] = String(item.message);
      }
    }
  } catch {
    /* cuerpo no JSON */
  }
  const fallback: Record<number, string> = {
    401: "Credenciales inválidas o sesión vencida.",
    403: "Tu cuenta no tiene permiso para esta acción.",
    404: "No se encontró lo que buscabas.",
    409: "La acción choca con algo que ya existe (por ejemplo, un cruce de agenda).",
    422: "Revisa los datos enviados.",
    429: "Demasiados intentos. Espera un momento y vuelve a intentar.",
  };
  return new ApiError(detail || fallback[response.status] || `El servidor respondió ${response.status}.`, response.status, fields);
}

async function send(path: string, init: RequestInit, token?: string): Promise<Response> {
  const headers = new Headers(init.headers);
  if (init.body && !(init.body instanceof FormData)) headers.set("Content-Type", "application/json");
  if (!headers.has("Accept")) headers.set("Accept", "application/json");
  if (token) headers.set("Authorization", `Bearer ${token}`);
  try {
    return await fetch(`${getApiUrl()}${path}`, { ...init, headers });
  } catch {
    throw new ApiError(
      `No se pudo conectar con el servidor en ${getApiUrl()}. Verifica que el backend esté encendido y que uses Chrome o Edge.`,
      0,
    );
  }
}

export async function login(email: string, password: string): Promise<Session> {
  const response = await send("/auth/login", { method: "POST", body: JSON.stringify({ email: email.trim(), password }) });
  if (response.status === 202) {
    throw new ApiError("Esta cuenta exige segundo factor (MFA), que el prototipo no incluye. Usa una cuenta sin MFA.", 202);
  }
  if (!response.ok) throw await parseError(response);
  const session = toSession((await response.json()) as SessionBody);
  saveSession(session);
  return session;
}

let refreshing: Promise<Session | null> | null = null;

async function refresh(): Promise<Session | null> {
  const current = loadSession();
  if (!current) return null;
  // Un refresh token se usa una sola vez: las llamadas simultáneas comparten la misma renovación.
  refreshing ??= (async () => {
    const response = await send("/auth/refresh", { method: "POST", body: JSON.stringify({ refreshToken: current.refreshToken }) });
    if (!response.ok) {
      saveSession(null);
      return null;
    }
    const next = toSession((await response.json()) as SessionBody);
    saveSession(next);
    return next;
  })().finally(() => {
    refreshing = null;
  });
  return refreshing;
}

async function authedResponse(path: string, init: RequestInit = {}): Promise<Response> {
  let session = loadSession();
  if (!session) throw new ApiError("Inicia sesión para continuar.", 401);
  if (session.expiresAt - Date.now() < 15_000) {
    session = (await refresh()) ?? null;
    if (!session) throw new ApiError("Tu sesión venció. Inicia sesión de nuevo.", 401);
  }
  let response = await send(path, init, session.accessToken);
  if (response.status === 401) {
    const renewed = await refresh();
    if (!renewed) throw new ApiError("Tu sesión venció. Inicia sesión de nuevo.", 401);
    response = await send(path, init, renewed.accessToken);
  }
  if (!response.ok) throw await parseError(response);
  return response;
}

async function authed<T>(path: string, init: RequestInit = {}): Promise<T> {
  const response = await authedResponse(path, init);
  return response.status === 204 ? (undefined as T) : ((await response.json()) as T);
}

export function fetchOverview(): Promise<ClubOverview> {
  return authed<ClubOverview>("/dashboard/club");
}

export function fetchVenues(): Promise<Venue[]> {
  return authed<Venue[]>("/venues");
}

export type ScheduleEventInput = {
  eventType: "TRAINING" | "EVALUATION";
  categoryId: string;
  venueId: string;
  headCoachId: string;
  startAt: string; // ISO-8601 con zona
  endAt: string;
};

export function scheduleEvent(input: ScheduleEventInput): Promise<unknown> {
  return authed("/events", { method: "POST", body: JSON.stringify(input) });
}

export type ScheduleMatchInput = {
  categoryId: string;
  venueId: string;
  headCoachId: string;
  opponent: string;
  startAt: string; // ISO-8601 con zona
  endAt: string;
};

/** Programa un partido amistoso (sin torneo). Solo coordinación (RF-032). */
export function scheduleMatch(input: ScheduleMatchInput): Promise<unknown> {
  return authed("/matches", { method: "POST", body: JSON.stringify(input) });
}

export type RescheduleInput = { venueId: string; startAt: string; endAt: string };

/** Reprograma un entrenamiento o evaluación (avisa a acudientes y entrenador). Solo coordinación. */
export function rescheduleEvent(eventId: string, input: RescheduleInput): Promise<unknown> {
  return authed(`/events/${eventId}/reschedule`, { method: "POST", body: JSON.stringify(input) });
}

/** Reprograma un partido; el id es el del partido, no el de su evento. */
export function rescheduleMatch(matchId: string, input: RescheduleInput): Promise<unknown> {
  return authed(`/matches/${matchId}/reschedule`, { method: "POST", body: JSON.stringify(input) });
}

export function recordPayment(playerId: string, chargeId: string, amount: number): Promise<unknown> {
  return authed(`/players/${playerId}/payments`, {
    method: "POST",
    body: JSON.stringify({ chargeId, amount, method: "TRANSFER" }),
  });
}

// ---------- jugadores: deshabilitar y rehabilitar ----------

export type PlayerStatusChange = { playerId: string; previousStatus: string; status: string };

export function suspendPlayer(playerId: string, reason: string): Promise<PlayerStatusChange> {
  return authed(`/players/${playerId}/suspension`, { method: "POST", body: JSON.stringify({ reason }) });
}

export function reinstatePlayer(playerId: string, reason?: string): Promise<PlayerStatusChange> {
  return authed(`/players/${playerId}/reinstatement`, { method: "POST", body: JSON.stringify({ reason: reason || null }) });
}

// ---------- convocatoria del próximo partido ----------

export type CallupStatus = "PROPOSED" | "CONFIRMED" | "NOT_ELIGIBLE" | "REMOVED";
export type IneligibilityCause = "PLAYER_NOT_ACTIVE" | "MEDICAL_CERTIFICATE_INVALID" | "PARTICIPATION_AUTHORIZATION_INVALID" | "ARREARS_POLICY";

export type Callup = {
  playerId: string;
  playerCode: string;
  firstName: string;
  lastName: string;
  status: CallupStatus;
  ineligibilityCode: IneligibilityCause | null;
};

export type MatchDetail = {
  match: { id: string; eventId: string; opponent: string; startAt: string; venueName: string; status: string };
  callups: Callup[];
};

/** El tablero conoce el evento del partido; la convocatoria cuelga del partido, así que se busca por su evento. */
export async function fetchMatchByEvent(categoryId: string, eventId: string): Promise<MatchDetail | null> {
  const matches = await authed<{ id: string; eventId: string }[]>(`/matches?categoryId=${encodeURIComponent(categoryId)}`);
  const found = matches.find((match) => match.eventId === eventId);
  return found ? authed<MatchDetail>(`/matches/${found.id}`) : null;
}

export function proposeCallup(matchId: string, playerIds: string[]): Promise<unknown> {
  return authed(`/matches/${matchId}/callup`, { method: "POST", body: JSON.stringify({ playerIds }) });
}

export function confirmCallup(matchId: string): Promise<unknown> {
  return authed(`/matches/${matchId}/callup/confirm`, { method: "POST" });
}

// ---------- reportes descargables (CSV, abre en Excel) ----------

export function downloadCsv(path: string, fileName: string): Promise<void> {
  return downloadFile(path, fileName, "text/csv");
}

/** Descarga un archivo protegido (con el token de la sesión) y lo entrega al navegador. */
export async function downloadFile(path: string, fileName: string, accept = "*/*"): Promise<void> {
  const response = await authedResponse(path, { headers: { Accept: accept } });
  const blob = await response.blob();
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = fileName;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(url);
}

// ---------- digitalización de jugadores por la coordinación ----------

export type GuardianProfile = {
  id: string;
  userId: string;
  fullName: string;
  email: string;
  documentType: string;
  documentNumber: string;
  phone: string | null;
  emailVerified: boolean;
};

/** Busca un acudiente por documento exacto; `null` si no existe. */
export async function lookupGuardian(documentType: string, documentNumber: string): Promise<GuardianProfile | null> {
  const query = `documentType=${encodeURIComponent(documentType)}&documentNumber=${encodeURIComponent(documentNumber.trim())}`;
  try {
    return await authed<GuardianProfile>(`/guardians/lookup?${query}`);
  } catch (failure) {
    if (failure instanceof ApiError && failure.status === 404) return null;
    throw failure;
  }
}

export type NewGuardianInput = { email: string; fullName: string; documentType: string; documentNumber: string; phone?: string };

export function createAssistedGuardian(input: NewGuardianInput): Promise<GuardianProfile> {
  return authed<GuardianProfile>("/guardians/assisted", {
    method: "POST",
    body: JSON.stringify({ ...input, email: input.email.trim(), phone: input.phone?.trim() || null }),
  });
}

export type DigitizePlayerInput = {
  guardianId: string;
  categoryId: string;
  relationship?: string;
  player: { firstName: string; lastName: string; documentType: string; documentNumber: string; birthDate: string };
};

export type DigitizedPlayer = {
  playerId: string;
  playerCode: string;
  playerStatus: string;
  categoryId: string;
  categoryName: string;
};

/** Registra a un jugador ya inscrito de forma presencial: queda activo en su categoría (sin convocatoria ni comité). */
export function digitizePlayer(input: DigitizePlayerInput): Promise<DigitizedPlayer> {
  return authed<DigitizedPlayer>("/players/digitized", {
    method: "POST",
    body: JSON.stringify({ ...input, relationship: input.relationship?.trim() || null }),
  });
}

// ---------- jugadores: corregir y retirar ----------

export type PlayerProfile = {
  id: string;
  code: string;
  firstName: string;
  lastName: string;
  documentType: string;
  documentNumber: string;
  birthDate: string;
  status: string;
};

export function fetchPlayerProfile(playerId: string): Promise<PlayerProfile> {
  return authed<PlayerProfile>(`/players/${playerId}`);
}

export type UpdatePlayerInput = Omit<PlayerProfile, "id" | "code" | "status">;

export function updatePlayer(playerId: string, input: UpdatePlayerInput): Promise<PlayerProfile> {
  return authed<PlayerProfile>(`/players/${playerId}`, { method: "PATCH", body: JSON.stringify(input) });
}

export function withdrawPlayer(playerId: string, reason: string): Promise<PlayerStatusChange> {
  return authed(`/players/${playerId}/withdrawal`, { method: "POST", body: JSON.stringify({ reason }) });
}

// ---------- cuentas del personal y entrenador por categoría ----------

export type StaffRole = "COORDINATOR" | "COACH" | "EVALUATOR" | "COMMITTEE";

export type StaffAccount = {
  id: string;
  email: string;
  fullName: string;
  roles: StaffRole[];
  status: "ACTIVE" | "LOCKED" | "DISABLED";
  emailVerified: boolean;
  lastLoginAt: string | null;
};

export function fetchStaffAccounts(): Promise<StaffAccount[]> {
  return authed<StaffAccount[]>("/users");
}

export type NewStaffInput = { email: string; fullName: string; password: string; roles: StaffRole[] };

export function createStaffAccount(input: NewStaffInput): Promise<{ id: string }> {
  return authed("/users", { method: "POST", body: JSON.stringify({ ...input, email: input.email.trim(), fullName: input.fullName.trim() }) });
}

export function setStaffStatus(userId: string, status: "ACTIVE" | "DISABLED"): Promise<StaffAccount> {
  return authed(`/users/${userId}/status`, { method: "POST", body: JSON.stringify({ status }) });
}

export function assignCategoryCoach(categoryId: string, coachId: string | null): Promise<{ categoryId: string; headCoachId: string | null; playersUpdated: number }> {
  return authed(`/categories/${categoryId}/head-coach`, { method: "PUT", body: JSON.stringify({ coachId }) });
}

// ---------- primera contraseña de un acudiente (sin correo) ----------

export type SetupLink = { token: string; url: string | null; expiresAt: string };

/** Pide el enlace de primera contraseña de un acudiente que aún no activó su cuenta (solo coordinación). */
export function issueGuardianSetupLink(guardianId: string): Promise<SetupLink> {
  return authed<SetupLink>(`/guardians/${guardianId}/setup-link`, { method: "POST" });
}

/** Dirección de la pantalla donde el acudiente fija su contraseña (el front es estático: el token va en la consulta). */
export function buildPasswordSetupUrl(token: string): string {
  const base = process.env.NEXT_PUBLIC_BASE_PATH ?? "";
  return `${window.location.origin}${base}/reset-password/?token=${encodeURIComponent(token)}`;
}

/** Fija la contraseña con el token de un solo uso (no requiere sesión). */
export async function confirmPasswordReset(token: string, newPassword: string): Promise<void> {
  const response = await send("/auth/password-reset/confirm", { method: "POST", body: JSON.stringify({ token, newPassword }) });
  if (!response.ok) throw await parseError(response);
}

// ---------- temporadas, tarifas y cobro mensual (coordinación) ----------

export type Season = { id: string; name: string; startAt: string; endAt: string; status: "PLANNED" | "ACTIVE" | "CLOSED"; createdAt: string };

export function fetchSeasons(): Promise<Season[]> {
  return authed<Season[]>("/seasons");
}

export function createSeason(input: { name: string; startAt: string; endAt: string }): Promise<Season> {
  return authed<Season>("/seasons", { method: "POST", body: JSON.stringify(input) });
}

export function activateSeason(seasonId: string): Promise<Season> {
  return authed<Season>(`/seasons/${seasonId}/activate`, { method: "POST" });
}

export type FeeConcept = "ENROLLMENT" | "MONTHLY" | "OTHER";

export type Fee = {
  id: string;
  seasonId: string;
  concept: FeeConcept;
  name: string;
  amount: number;
  currency: string;
  validFrom: string;
  validTo: string | null;
  active: boolean;
};

export function fetchFees(seasonId: string): Promise<Fee[]> {
  return authed<Fee[]>(`/fees?seasonId=${encodeURIComponent(seasonId)}`);
}

export type NewFeeInput = { seasonId: string; concept: FeeConcept; name: string; amount: number; validFrom: string; validTo?: string };

export function createFee(input: NewFeeInput): Promise<Fee> {
  return authed<Fee>("/fees", { method: "POST", body: JSON.stringify({ ...input, name: input.name.trim(), validTo: input.validTo || null }) });
}

export type MonthlyBillingResult = { players: number; created: number };

export function generateMonthlyBilling(input: { feeId: string; period: string; dueDate: string }): Promise<MonthlyBillingResult> {
  return authed<MonthlyBillingResult>("/billing/monthly", { method: "POST", body: JSON.stringify(input) });
}

// --- Asistencia por sesión -------------------------------------------------------------------------------------------

export type AttendanceStatus = "PRESENT" | "LATE" | "EXCUSED" | "ABSENT";

export type RosterEntry = {
  playerId: string;
  code: string;
  firstName: string;
  lastName: string;
  status?: AttendanceStatus;
  excuseAccepted: boolean;
};

export type AttendanceSheet = { eventId: string; closed: boolean; closedAt?: string; entries: RosterEntry[] };

export type AttendanceMark = { playerId: string; status: AttendanceStatus; excuseAccepted?: boolean };

export type AttendanceSyncResult = {
  replayed: boolean;
  received: number;
  accepted: number;
  duplicates: number;
  rejected: number;
  rejections: { clientUuid?: string; playerId?: string; reason: string }[];
};

export type AttendanceCloseResult = { eventId: string; closedAt: string; autoAbsent: number; total: number };

function newUuid(): string {
  return globalThis.crypto.randomUUID();
}

export function fetchAttendance(eventId: string): Promise<AttendanceSheet> {
  return authed<AttendanceSheet>(`/events/${eventId}/attendance`);
}

/** Envía el lote con una Idempotency-Key propia: un reintento del mismo envío no duplica marcas. */
export function syncAttendance(eventId: string, marks: AttendanceMark[], idempotencyKey: string = newUuid()): Promise<AttendanceSyncResult> {
  const now = new Date().toISOString();
  const records = marks.map((mark) => ({
    clientUuid: newUuid(),
    playerId: mark.playerId,
    status: mark.status,
    excuseAccepted: mark.status === "EXCUSED" ? Boolean(mark.excuseAccepted) : false,
    clientRecordedAt: now,
  }));
  return authed<AttendanceSyncResult>(`/events/${eventId}/attendance`, {
    method: "POST",
    headers: { "Idempotency-Key": idempotencyKey },
    body: JSON.stringify({ records }),
  });
}

export function closeAttendance(eventId: string): Promise<AttendanceCloseResult> {
  return authed<AttendanceCloseResult>(`/events/${eventId}/attendance/close`, { method: "POST" });
}

export function correctAttendance(eventId: string, input: { playerId: string; status: AttendanceStatus; excuseAccepted: boolean; reason: string }): Promise<unknown> {
  return authed(`/events/${eventId}/attendance/corrections`, { method: "POST", body: JSON.stringify(input) });
}

// --- Documentos del jugador ----------------------------------------------------------------------------------------

export type DocumentStatus = "MISSING" | "VALID" | "EXPIRING_SOON" | "EXPIRED";

export type DocumentType = {
  id: string;
  code: string;
  name: string;
  mandatory: boolean;
  requiresExpiry: boolean;
  validityDays?: number | null;
  containsHealthData: boolean;
  maxSizeBytes?: number | null;
  allowedContentTypes: string[];
  active: boolean;
};

export type DocumentVersion = {
  id: string;
  playerId: string;
  documentTypeId: string;
  versionNumber: number;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  issuedOn?: string | null;
  expiresOn?: string | null;
  notes?: string | null;
  uploadedAt: string;
};

export type PlayerDocument = { type: DocumentType; current?: DocumentVersion | null; status: DocumentStatus; uploadAllowed: boolean };

export function fetchPlayerDocuments(playerId: string): Promise<PlayerDocument[]> {
  return authed<PlayerDocument[]>(`/players/${playerId}/documents`);
}

export function fetchDocumentVersions(playerId: string, typeId: string): Promise<DocumentVersion[]> {
  return authed<DocumentVersion[]>(`/players/${playerId}/document-types/${typeId}/versions`);
}

export type UploadDocumentInput = { documentTypeId: string; file: File; issuedOn?: string; expiresOn?: string; notes?: string };

export function uploadPlayerDocument(playerId: string, input: UploadDocumentInput): Promise<DocumentVersion> {
  const form = new FormData();
  form.set("file", input.file);
  form.set("documentTypeId", input.documentTypeId);
  if (input.issuedOn) form.set("issuedOn", input.issuedOn);
  if (input.expiresOn) form.set("expiresOn", input.expiresOn);
  if (input.notes?.trim()) form.set("notes", input.notes.trim());
  return authed<DocumentVersion>(`/players/${playerId}/documents`, { method: "POST", body: form });
}

export function downloadDocumentVersion(playerId: string, version: DocumentVersion): Promise<void> {
  return downloadFile(`/players/${playerId}/documents/versions/${version.id}/file`, version.fileName);
}

// --- Evaluaciones y ascensos ---------------------------------------------------------------------------------------

export type Verdict = "FAVORABLE" | "FOLLOW_UP_REQUIRED" | "UNFAVORABLE";

export type EvaluatorDecision = {
  id: string;
  roundId: string;
  evaluatorId: string;
  verdict: Verdict;
  justification?: string | null;
  actions?: string | null;
  periodStart: string;
  periodEnd: string;
  current: boolean;
  decidedAt: string;
};

export type EvaluationRound = {
  id: string;
  playerId: string;
  periodStart: string;
  periodEnd: string;
  dueAt?: string | null;
  status: "OPEN" | "CLOSED";
  result?: "APPROVED" | "FOLLOW_UP" | null;
  followUpPlan?: string | null;
  closedAt?: string | null;
  outcome?: "PENDING" | "FOLLOW_UP" | "APPROVED" | null;
  decisions?: EvaluatorDecision[];
};

export function fetchPlayerAssignment(playerId: string): Promise<{ evaluatorIds: string[]; categoryName: string; playerStatus: string }> {
  return authed(`/players/${playerId}/assignment`);
}

export function assignEvaluatorPanel(playerId: string, evaluatorIds: string[]): Promise<{ playerId: string; evaluatorIds: string[] }> {
  return authed(`/players/${playerId}/evaluator-panel`, { method: "PUT", body: JSON.stringify({ evaluatorIds }) });
}

export function fetchEvaluationRounds(playerId: string): Promise<EvaluationRound[]> {
  return authed<EvaluationRound[]>(`/players/${playerId}/evaluation-rounds`);
}

export function fetchEvaluationRound(roundId: string): Promise<EvaluationRound> {
  return authed<EvaluationRound>(`/evaluation-rounds/${roundId}`);
}

export function openEvaluationRound(playerId: string, input: { periodStart: string; periodEnd: string; dueAt: string }): Promise<EvaluationRound> {
  return authed<EvaluationRound>(`/players/${playerId}/evaluation-rounds`, { method: "POST", body: JSON.stringify(input) });
}

export function decideEvaluation(roundId: string, input: { verdict: Verdict; justification?: string; actions?: string }): Promise<EvaluatorDecision> {
  return authed<EvaluatorDecision>(`/evaluation-rounds/${roundId}/decision`, { method: "PUT", body: JSON.stringify(input) });
}

export function closeEvaluationRound(roundId: string, followUpPlan?: string): Promise<EvaluationRound> {
  return authed<EvaluationRound>(`/evaluation-rounds/${roundId}/close`, {
    method: "POST",
    body: JSON.stringify(followUpPlan?.trim() ? { followUpPlan: followUpPlan.trim() } : {}),
  });
}

export function promotePlayer(playerId: string, headCoachId: string, targetCategoryId?: string): Promise<{ categoryName: string }> {
  return authed(`/players/${playerId}/promotion`, { method: "POST", body: JSON.stringify({ headCoachId, ...(targetCategoryId ? { targetCategoryId } : {}) }) });
}

// --- Portal del acudiente ------------------------------------------------------------------------------------------

export type MyPlayer = { id: string; code: string; firstName: string; lastName: string; birthDate: string; status: string };

export type AccountCharge = {
  id: string;
  feeName: string;
  concept: string;
  period?: string | null;
  dueDate: string;
  netAmount: number;
  outstanding: number;
  status: "PENDING" | "PARTIAL" | "SETTLED" | "VOIDED";
};

export type AccountPayment = { id: string; amount: number; method: string; paidAt: string; voided: boolean };

export type PlayerAccount = { playerId: string; charged: number; paid: number; balance: number; charges: AccountCharge[]; payments: AccountPayment[] };

export type PlayerAttendanceSummary = {
  playerId: string;
  sessions: number;
  present: number;
  late: number;
  excused: number;
  acceptedExcuses: number;
  absent: number;
  percentage?: number | null;
};

export type PlayerMatch = {
  matchId: string;
  opponent: string;
  tournamentName?: string | null;
  startAt: string;
  matchStatus: "CONFIRMED" | "CANCELLED" | "COMPLETED";
  authorized: boolean;
  scoreFor?: number | null;
  scoreAgainst?: number | null;
};

/** Jugadores con vínculo vigente con quien consulta (acudiente); el servidor aplica el alcance. */
export async function fetchMyPlayers(): Promise<MyPlayer[]> {
  const page = await authed<{ items: MyPlayer[] }>("/players?size=50");
  return page.items;
}

export function fetchPlayerAccount(playerId: string): Promise<PlayerAccount> {
  return authed<PlayerAccount>(`/players/${playerId}/account`);
}

export function fetchPlayerAttendance(playerId: string): Promise<PlayerAttendanceSummary> {
  return authed<PlayerAttendanceSummary>(`/players/${playerId}/attendance`);
}

export function fetchPlayerMatches(playerId: string): Promise<PlayerMatch[]> {
  return authed<PlayerMatch[]>(`/players/${playerId}/matches`);
}
