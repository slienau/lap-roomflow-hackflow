package it.lap.roomflow.catalog.building;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "building")
public class Building {

    @Id
    private UUID id;

    private String name;

    private String address;

    protected Building() {
        // for JPA
    }

    public Building(UUID id, String name, String address) {
        this.id = id;
        this.name = name;
        this.address = address;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getAddress() {
        return address;
    }

    void update(String name, String address) {
        this.name = name;
        this.address = address;
    }
}
