-- One account per customer, restaurant, rider or admin. The account ID is also the ID used in API paths.
CREATE TABLE accounts (
    id            uuid        PRIMARY KEY DEFAULT uuidv7(),
    role          text        NOT NULL CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')),
    username      text        UNIQUE CHECK (username ~ '^[a-z0-9._-]{3,64}$'),
    password_hash text,
    created_at    timestamptz NOT NULL DEFAULT now(),
    -- Accounts from the evaluation hook have neither, so nobody can log in to them with a password.
    CONSTRAINT credentials_complete CHECK ((username IS NULL) = (password_hash IS NULL))
);

CREATE TABLE riders (
    id       uuid PRIMARY KEY REFERENCES accounts (id),
    capacity int  NOT NULL CHECK (capacity BETWEEN 1 AND 10)
);

CREATE TABLE restaurants (
    id  uuid             PRIMARY KEY REFERENCES accounts (id),
    lat double precision NOT NULL CHECK (lat BETWEEN -90 AND 90),
    lng double precision NOT NULL CHECK (lng BETWEEN -180 AND 180)
);

CREATE TABLE customers (
    id  uuid             PRIMARY KEY REFERENCES accounts (id),
    lat double precision CHECK (lat BETWEEN -90 AND 90),
    lng double precision CHECK (lng BETWEEN -180 AND 180),
    CONSTRAINT position_complete CHECK ((lat IS NULL) = (lng IS NULL))
);
