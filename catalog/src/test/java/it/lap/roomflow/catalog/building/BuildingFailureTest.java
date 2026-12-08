package it.lap.roomflow.catalog.building;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;

import it.lap.roomflow.catalog.TestcontainersConfiguration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Failures that are hard to provoke with a real database: a concurrent room insert and an outage. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class BuildingFailureTest {

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private BuildingRepository buildings;

    @Test
    void returnsBuildingNotEmptyWhenRoomIsCreatedDuringDelete() {
        UUID id = UUID.randomUUID();
        given(buildings.findById(id)).willReturn(Optional.of(new Building(id, "Main Building", "Via Roma 1")));
        given(buildings.hasRooms(id)).willReturn(false);
        willThrow(new DataIntegrityViolationException("room_building_id_fkey")).given(buildings).flush();

        assertThat(mvc.delete().uri("/buildings/{id}", id)).hasStatus(HttpStatus.CONFLICT)
                .bodyJson().extractingPath("$.code").isEqualTo("BUILDING_NOT_EMPTY");
    }

    @Test
    void returnsProblemDetailsWithoutInternalsForUnexpectedErrors() {
        given(buildings.findAll()).willThrow(new IllegalStateException("connection refused to catalog-db"));

        assertThat(mvc.get().uri("/buildings")).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson().extractingPath("$.detail").isEqualTo("Unexpected error");
    }
}
