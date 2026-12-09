package it.lap.roomflow.catalog.room;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "room")
public class Room {

    @Id
    private UUID id;

    // A plain id, not @ManyToOne: the room only needs to know which building it is in.
    @Column(name = "building_id")
    private UUID buildingId;

    private String name;

    private int capacity;

    @Enumerated(EnumType.STRING)
    private RoomType type;

    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<String> equipment = new ArrayList<>();

    protected Room() {
        // for JPA
    }

    public Room(UUID id, UUID buildingId, String name, int capacity, RoomType type, List<String> equipment) {
        this.id = id;
        update(buildingId, name, capacity, type, equipment);
    }

    public UUID getId() {
        return id;
    }

    public UUID getBuildingId() {
        return buildingId;
    }

    public String getName() {
        return name;
    }

    public int getCapacity() {
        return capacity;
    }

    public RoomType getType() {
        return type;
    }

    public List<String> getEquipment() {
        return List.copyOf(equipment);
    }

    void update(UUID buildingId, String name, int capacity, RoomType type, List<String> equipment) {
        this.buildingId = buildingId;
        this.name = name;
        this.capacity = capacity;
        this.type = type;
        this.equipment = new ArrayList<>(equipment);
    }
}
