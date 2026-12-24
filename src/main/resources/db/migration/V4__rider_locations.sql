-- Unlogged: a crash of the database empties the table, and every rider is back with the next ping. See ADR-0006.
CREATE UNLOGGED TABLE rider_locations (
    rider_id    uuid             PRIMARY KEY REFERENCES riders (id),
    lat         double precision NOT NULL CHECK (lat BETWEEN -90 AND 90),
    lng         double precision NOT NULL CHECK (lng BETWEEN -180 AND 180),
    -- By the clock of the phone. Only orders the pings of one rider, never decides who is online.
    recorded_at timestamptz,
    received_at timestamptz      NOT NULL
-- Free space in each page and no index on the changing columns: a ping then changes no index. See BENCH-0001.
) WITH (fillfactor = 50);
