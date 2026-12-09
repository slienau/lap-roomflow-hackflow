package it.lap.roomflow.catalog.room;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RoomRepository extends JpaRepository<Room, UUID> {

    /** Every filter is optional: {@code null} means "don't filter on this" (docs/services/catalog.md#api). */
    @Query("""
            SELECT r FROM Room r
            WHERE (:buildingId IS NULL OR r.buildingId = :buildingId)
              AND (:minCapacity IS NULL OR r.capacity >= :minCapacity)
              AND (:type IS NULL OR r.type = :type)
            ORDER BY r.name""")
    List<Room> search(@Nullable UUID buildingId, @Nullable Integer minCapacity, @Nullable RoomType type);

    boolean existsByBuildingIdAndName(UUID buildingId, String name);

    boolean existsByBuildingIdAndNameAndIdNot(UUID buildingId, String name, UUID id);
}
