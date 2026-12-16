-- Cross-process provider stage permits: slot identity and lease metadata only.
-- No URL, caption, model response, user or Job data is stored here.
-- The slot rows are created once by this migration. The runtime role can only take or
-- return a slot (three lease columns); it can never add slots, so the migration's
-- 16 rows per stage are the hard upper bound for any configured capacity.
-- Only stages that one request holds alone are listed. Kakao and the Naver discovery stages
-- let a request hold two permits at once; sharing those needs both slots taken together.
-- A lease is not renewed. leased_until is the latest moment the holder's provider call
-- may still be running (request deadline plus a grace), judged only by the database clock.
CREATE TABLE pinpop.provider_stage_permits (
    stage text NOT NULL,
    slot smallint NOT NULL,
    holder uuid,
    leased_until timestamptz,
    acquired_at timestamptz,
    CONSTRAINT provider_stage_permits_pk PRIMARY KEY (stage, slot),
    CONSTRAINT provider_stage_permits_stage_check CHECK (stage IN ('GEMINI')),
    CONSTRAINT provider_stage_permits_slot_check CHECK (slot BETWEEN 1 AND 16),
    CONSTRAINT provider_stage_permits_lease_shape_check CHECK (
        (holder IS NULL AND leased_until IS NULL AND acquired_at IS NULL)
        OR (holder IS NOT NULL AND leased_until IS NOT NULL AND acquired_at IS NOT NULL))
) WITH (fillfactor = 50);
COMMENT ON TABLE pinpop.provider_stage_permits IS 'One row per provider stage slot. A slot is free when holder is null or leased_until has passed on the database clock.';

INSERT INTO pinpop.provider_stage_permits (stage, slot)
SELECT 'GEMINI', slot FROM generate_series(1, 16) AS slot;
