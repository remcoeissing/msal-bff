CREATE TABLE IF NOT EXISTS rides (
    id BIGSERIAL PRIMARY KEY,
    name TEXT NOT NULL,
    description TEXT NULL,
    status TEXT NULL,
    min_height_cm INTEGER NULL,
    CONSTRAINT rides_name_unique UNIQUE (name)
);
