-- V23: entrenador titular por categoría.
-- Los jugadores digitalizados (asignación DIGITIZED) toman el entrenador de su categoría; al cambiarlo se actualizan.
-- Las asignaciones por comité o ascenso conservan el entrenador con que se decidieron.
ALTER TABLE categories ADD COLUMN head_coach_id uuid REFERENCES users (id);
CREATE INDEX ix_categories_head_coach ON categories (head_coach_id) WHERE head_coach_id IS NOT NULL;
