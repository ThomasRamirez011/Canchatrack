-- V22: digitalización de jugadores ya inscritos de forma presencial.
-- La coordinación los registra directamente en su categoría, sin convocatoria ni acta del comité:
--   * nuevo tipo de asignación 'DIGITIZED' (sin acta ni ronda de ascenso);
--   * el entrenador titular pasa a ser opcional (se asigna cuando existan cuentas de entrenador).
-- Cambio compatible: no toca filas existentes.

ALTER TABLE category_assignments ALTER COLUMN head_coach_id DROP NOT NULL;

ALTER TABLE category_assignments DROP CONSTRAINT ck_category_assignments_kind;
ALTER TABLE category_assignments
    ADD CONSTRAINT ck_category_assignments_kind CHECK (
        (kind = 'COMMITTEE' AND minute_id IS NOT NULL AND head_coach_id IS NOT NULL) OR
        (kind = 'PROMOTION' AND promotion_round_id IS NOT NULL AND head_coach_id IS NOT NULL) OR
        (kind = 'DIGITIZED' AND minute_id IS NULL AND promotion_round_id IS NULL));
