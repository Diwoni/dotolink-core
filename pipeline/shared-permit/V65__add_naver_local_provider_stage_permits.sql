-- Naver local search joins the provider stages counted across Worker processes.
-- Its callers take one permit, make one exchange and give the permit back; no caller waits
-- for a permit while holding another one. Slot rows stay migration-owned (16 per stage).
ALTER TABLE pinpop.provider_stage_permits
    DROP CONSTRAINT provider_stage_permits_stage_check,
    ADD CONSTRAINT provider_stage_permits_stage_check CHECK (stage IN ('GEMINI', 'NAVER_LOCAL'));

INSERT INTO pinpop.provider_stage_permits (stage, slot)
SELECT 'NAVER_LOCAL', slot FROM generate_series(1, 16) AS slot;
