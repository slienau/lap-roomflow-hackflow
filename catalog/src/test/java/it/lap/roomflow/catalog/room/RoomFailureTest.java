package it.lap.roomflow.catalog.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import it.lap.roomflow.catalog.TestcontainersConfiguration;
import it.lap.roomflow.catalog.building.BuildingRepository;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** A concurrent request wins the race after our checks passed: the database constraint decides. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class RoomFailureTest {

    private final UUID buildingId = UUID.randomUUID();

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private RoomRepository rooms;

    @MockitoBean
    private BuildingRepository buildings;

    @Test
    void returnsConflictWhenSameNameIsCreatedConcurrently() {
        failInsertWith("duplicate key value violates unique constraint \"room_name_unique_in_building\"");

        assertThat(createRoom()).hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void returnsBadRequestWhenBuildingIsDeletedConcurrently() {
        failInsertWith("insert or update on table \"room\" violates foreign key constraint \"room_building_id_fkey\"");

        assertThat(createRoom()).hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson().extractingPath("$.errors[0].field").isEqualTo("buildingId");
    }

    @Test
    void returnsNotFoundWhenRoomIsDeletedDuringUpdate() {
        UUID roomId = UUID.randomUUID();
        given(rooms.findByIdForUpdate(roomId)).willReturn(
                Optional.of(new Room(roomId, buildingId, "A-101", 30, RoomType.LAB, List.of())));
        given(buildings.existsById(buildingId)).willReturn(true);
        given(rooms.saveAndFlush(any())).willThrow(
                new ObjectOptimisticLockingFailureException(Room.class, roomId));

        assertThat(mvc.put().uri("/rooms/{id}", roomId).contentType(MediaType.APPLICATION_JSON).content("""
                { "buildingId": "%s", "name": "A-102", "capacity": 30, "type": "LAB", "equipment": [] }"""
                .formatted(buildingId)))
                .hasStatus(HttpStatus.NOT_FOUND)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    private void failInsertWith(String databaseMessage) {
        given(buildings.existsById(buildingId)).willReturn(true);
        given(rooms.saveAndFlush(any())).willThrow(
                new DataIntegrityViolationException("could not execute statement", new SQLException(databaseMessage)));
    }

    private MvcTestResult createRoom() {
        return mvc.post().uri("/rooms").contentType(MediaType.APPLICATION_JSON).content("""
                { "buildingId": "%s", "name": "A-101", "capacity": 30, "type": "LAB", "equipment": [] }"""
                .formatted(buildingId))
                .exchange();
    }
}
