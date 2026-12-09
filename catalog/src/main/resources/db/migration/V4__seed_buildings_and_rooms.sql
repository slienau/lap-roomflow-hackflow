-- Seed data (docs/services/catalog.md#seed-data): 2 buildings and 12 rooms with fixed UUIDs, plus one ROOM_CREATED
-- outbox row per room, so consumers learn the seed rooms like any other room (docs/events.md#producer-rules, rule 4).
-- Flyway runs this once per database, so a restart neither duplicates the rows nor publishes the events again.
-- Room 101 matches contracts/events/room-created.json.

INSERT INTO building (id, name, address) VALUES
    ('00000000-0000-4000-a000-0000000000b1', 'Main Building', 'Piazzale Aldo Moro 5, 00185 Roma'),
    ('00000000-0000-4000-a000-0000000000b2', 'Lab Building', 'Via Eudossiana 18, 00184 Roma');

INSERT INTO room (id, building_id, name, capacity, type, equipment) VALUES
    -- 2 lecture halls
    ('00000000-0000-4000-a000-000000000101', '00000000-0000-4000-a000-0000000000b1', 'A-101 Lecture Hall',
        120, 'LECTURE', '{projector,microphone,whiteboard}'),
    ('00000000-0000-4000-a000-000000000102', '00000000-0000-4000-a000-0000000000b1', 'A-102 Lecture Hall',
        80, 'LECTURE', '{projector,whiteboard}'),
    -- 4 labs
    ('00000000-0000-4000-a000-000000000103', '00000000-0000-4000-a000-0000000000b2', 'B-101 Computer Lab',
        30, 'LAB', '{computers,projector}'),
    ('00000000-0000-4000-a000-000000000104', '00000000-0000-4000-a000-0000000000b2', 'B-102 Electronics Lab',
        24, 'LAB', '{oscilloscopes,"soldering stations"}'),
    ('00000000-0000-4000-a000-000000000105', '00000000-0000-4000-a000-0000000000b2', 'B-103 Chemistry Lab',
        20, 'LAB', '{"fume hoods","safety shower"}'),
    ('00000000-0000-4000-a000-000000000106', '00000000-0000-4000-a000-0000000000b2', 'B-104 Robotics Lab',
        25, 'LAB', '{"robot arms","3d printer"}'),
    -- 6 meeting rooms
    ('00000000-0000-4000-a000-000000000107', '00000000-0000-4000-a000-0000000000b1', 'A-201 Meeting Room',
        4, 'MEETING', '{screen}'),
    ('00000000-0000-4000-a000-000000000108', '00000000-0000-4000-a000-0000000000b1', 'A-202 Meeting Room',
        6, 'MEETING', '{screen,whiteboard}'),
    ('00000000-0000-4000-a000-000000000109', '00000000-0000-4000-a000-0000000000b1', 'A-203 Seminar Room',
        12, 'MEETING', '{projector,whiteboard}'),
    ('00000000-0000-4000-a000-000000000110', '00000000-0000-4000-a000-0000000000b2', 'B-201 Meeting Room',
        8, 'MEETING', '{screen}'),
    ('00000000-0000-4000-a000-000000000111', '00000000-0000-4000-a000-0000000000b2', 'B-202 Meeting Room',
        10, 'MEETING', '{"video conferencing",whiteboard}'),
    ('00000000-0000-4000-a000-000000000112', '00000000-0000-4000-a000-0000000000b2', 'B-203 Focus Room',
        4, 'MEETING', '{}');

-- One ROOM_CREATED per seed room, in room order, shaped like RoomEvent (envelope + full room snapshot).
INSERT INTO outbox (event_id, event_type, topic, event_key, payload, created_at)
SELECT e.event_id, 'ROOM_CREATED', 'catalog.rooms', r.id::text,
       json_build_object(
           'eventId', e.event_id,
           'eventType', 'ROOM_CREATED',
           'timestamp', to_char(now() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
           'room', json_build_object(
               'id', r.id,
               'buildingId', r.building_id,
               'name', r.name,
               'capacity', r.capacity,
               'type', r.type,
               'equipment', to_json(r.equipment)))::text,
       now()
FROM room r
CROSS JOIN LATERAL (SELECT gen_random_uuid() AS event_id) e
WHERE r.id BETWEEN '00000000-0000-4000-a000-000000000101' AND '00000000-0000-4000-a000-000000000112'
ORDER BY r.id;
