-- Kakao place lookups join the provider stages counted across Worker processes.
-- One request looks places up on two lanes at most, each lane on its own dispatcher thread:
-- it takes one permit, makes one exchange and gives the permit back, never waiting for a
-- permit while holding one. Slot rows stay migration-owned (16 per stage).
ALTER TABLE pinpop.provider_stage_permits
    DROP CONSTRAINT provider_stage_permits_stage_check,
    ADD CONSTRAINT provider_stage_permits_stage_check CHECK (stage IN ('GEMINI', 'NAVER_LOCAL', 'KAKAO'));

INSERT INTO pinpop.provider_stage_permits (stage, slot)
SELECT 'KAKAO', slot FROM generate_series(1, 16) AS slot;
