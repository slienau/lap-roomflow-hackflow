package it.lap.roomflow.analytics.occupancy;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Queries live room occupancy snapshots from the analytics read model.
 */
@Service
class LiveOccupancyService {

    private final OccupancyRepository repository;

    LiveOccupancyService(OccupancyRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    List<RoomOccupancyResponse> getLiveOccupancy(@Nullable UUID buildingId) {
        return repository.findLiveOccupancy(buildingId).stream()
                .map(row -> new RoomOccupancyResponse(
                        row.roomId(),
                        row.roomName(),
                        row.buildingId(),
                        row.capacity(),
                        row.peopleCount(),
                        row.capacity() > 0 ? (double) row.peopleCount() / row.capacity() : null,
                        row.readingAt()))
                .toList();
    }
}
