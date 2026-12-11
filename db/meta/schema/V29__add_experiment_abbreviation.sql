-- Experiment abbreviation (MON-254)
-- optional, unique case-insensitively among the set ones, NULLs don't collide.
-- falls under the existing experiments policies, no RLS or grant change.

ALTER TABLE experiments ADD COLUMN abbreviation VARCHAR(20);

CREATE UNIQUE INDEX experiments_abbreviation_lower_idx ON experiments (lower(abbreviation));
