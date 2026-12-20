-- Work sync migration for an existing qingxiu_dna database.
-- A work may be a multi-motif composition with no single base pattern.
ALTER TABLE design_work MODIFY pattern_id BIGINT UNSIGNED NULL;
