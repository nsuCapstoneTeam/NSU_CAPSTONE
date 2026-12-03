SET LOCAL lock_timeout = '3s';

ALTER TABLE event_partner_profiles
    DROP CONSTRAINT ck_event_partner_profiles_region_codes,
    ADD CONSTRAINT ck_event_partner_profiles_region_codes CHECK (
        CASE
            WHEN COALESCE(array_ndims(region_codes), 1) = 1 THEN
                COALESCE(array_lower(region_codes, 1), 1) = 1
                AND cardinality(region_codes) <= 3
                AND array_position(region_codes, NULL) IS NULL
                AND array_to_string(region_codes, ',') ~ '^(([0-9]{2}|[0-9]{5})(,([0-9]{2}|[0-9]{5}))*)?$'
                AND cardinality(string_to_array(array_to_string(region_codes, ','), ','))
                    = cardinality(region_codes)
            ELSE FALSE
        END
    ),
    ADD CONSTRAINT ck_event_partner_profiles_event_types_distinct CHECK (
        COALESCE(array_lower(event_types, 1), 1) = 1
        AND (cardinality(event_types) < 2 OR event_types[1] <> event_types[2])
        AND (cardinality(event_types) < 3 OR (event_types[1] <> event_types[3]
                                               AND event_types[2] <> event_types[3]))
    );
