-- Buildings and rooms (docs/services/catalog.md#data-model).
-- The room table is created here already, so deleting a building can check for rooms (409 BUILDING_NOT_EMPTY).
CREATE TABLE building (
    id      UUID PRIMARY KEY,
    name    VARCHAR(100) NOT NULL,
    address TEXT         NOT NULL
);

CREATE TABLE room (
    id          UUID PRIMARY KEY,
    building_id UUID         NOT NULL REFERENCES building (id),
    name        VARCHAR(100) NOT NULL,
    capacity    INTEGER      NOT NULL,
    type        VARCHAR(20)  NOT NULL,
    equipment   TEXT[]       NOT NULL DEFAULT '{}',
    CONSTRAINT room_name_unique_in_building UNIQUE (building_id, name)
);
