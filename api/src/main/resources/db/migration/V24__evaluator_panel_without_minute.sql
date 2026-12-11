-- V24: el panel de evaluadores también lo asigna la coordinación para jugadores digitalizados (sin acta del comité).
-- Las asignaciones hechas por el comité conservan su acta; las de la coordinación quedan sin acta (minute_id nulo)
-- y se distinguen por created_by y por la auditoría EVALUATOR_PANEL_ASSIGNED.
ALTER TABLE evaluator_assignments
    ALTER COLUMN minute_id DROP NOT NULL;
