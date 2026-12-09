package it.lap.roomflow.catalog.building;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BuildingRepository extends JpaRepository<Building, UUID> {

    // Native query: the Room entity arrives with the rooms CRUD (#12), the table already exists (V2).
    @Query(value = "SELECT EXISTS (SELECT 1 FROM room WHERE building_id = :buildingId)", nativeQuery = true)
    boolean hasRooms(UUID buildingId);
}
