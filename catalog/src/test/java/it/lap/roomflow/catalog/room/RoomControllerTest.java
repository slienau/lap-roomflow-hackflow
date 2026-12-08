package it.lap.roomflow.catalog.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.catalog.TestcontainersConfiguration;
import java.io.UnsupportedEncodingException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class RoomControllerTest {

    @Autowired
    private MockMvcTester mvc;

    /** A fresh building per test: tests share one database, so filters are always narrowed to it. */
    private String buildingId;

    @BeforeEach
    void createBuilding() {
        buildingId = idOf(post("/buildings", """
                { "name": "Room Test Building", "address": "Via Roma 9" }"""));
    }

    @Test
    void createsReadsUpdatesAndDeletesRoom() {
        MvcTestResult created = post("/rooms", room("A-101", 120, "LECTURE", "[\"projector\", \"microphone\"]"));
        assertThat(created).hasStatus(HttpStatus.CREATED);
        String id = idOf(created);
        assertThat(created.getResponse().getHeader("Location")).endsWith("/rooms/" + id);
        assertThat(created).bodyJson().extractingPath("$.equipment").asArray()
                .containsExactly("projector", "microphone");

        assertThat(mvc.get().uri("/rooms/{id}", id)).hasStatusOk()
                .bodyJson().extractingPath("$.buildingId").isEqualTo(buildingId);

        assertThat(put("/rooms/" + id, room("A-102", 80, "MEETING", "[]"))).hasStatusOk()
                .bodyJson().extractingPath("$.name").isEqualTo("A-102");
        assertThat(mvc.get().uri("/rooms/{id}", id)).bodyJson().extractingPath("$.capacity").isEqualTo(80);

        assertThat(mvc.delete().uri("/rooms/{id}", id)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(mvc.get().uri("/rooms/{id}", id)).hasStatus(HttpStatus.NOT_FOUND)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void requiresEquipmentButAllowsEmptyList() {
        assertThat(post("/rooms", """
                { "buildingId": "%s", "name": "Bare", "capacity": 4, "type": "MEETING" }""".formatted(buildingId)))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson().extractingPath("$.errors[0].field").isEqualTo("equipment");
        assertThat(post("/rooms", room("Bare", 4, "MEETING", "[]"))).hasStatus(HttpStatus.CREATED)
                .bodyJson().extractingPath("$.equipment").asArray().isEmpty();
    }

    @Test
    void filtersAloneAndCombined() {
        post("/rooms", room("Hall", 150, "LECTURE", "[]"));
        post("/rooms", room("Lab 1", 30, "LAB", "[]"));
        post("/rooms", room("Lab 2", 20, "LAB", "[]"));
        post("/rooms", room("Meet", 8, "MEETING", "[]"));

        assertThat(names("/rooms?buildingId=" + buildingId)).containsExactly("Hall", "Lab 1", "Lab 2", "Meet");
        assertThat(names("/rooms?buildingId=" + buildingId + "&type=LAB")).containsExactly("Lab 1", "Lab 2");
        assertThat(names("/rooms?buildingId=" + buildingId + "&minCapacity=25")).containsExactly("Hall", "Lab 1");
        assertThat(names("/rooms?buildingId=" + buildingId + "&minCapacity=25&type=LAB")).containsExactly("Lab 1");
        assertThat(names("/rooms?buildingId=" + UUID.randomUUID())).isEmpty();
        assertThat(mvc.get().uri("/rooms?type=LAB")).hasStatusOk()
                .bodyJson().extractingPath("$[*].type").asArray().containsOnly("LAB");
        assertThat(mvc.get().uri("/rooms?minCapacity=100")).hasStatusOk()
                .bodyJson().extractingPath("$[*].name").asArray().contains("Hall").doesNotContain("Lab 1");
    }

    @Test
    void rejectsFilterOfWrongType() {
        assertThat(mvc.get().uri("/rooms?type=KITCHEN")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.get().uri("/rooms?minCapacity=ten")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.get().uri("/rooms?buildingId=nope")).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void listsEveryInvalidField() {
        MvcTestResult result = post("/rooms", """
                { "name": " ", "capacity": 1001, "type": "LAB", "equipment": ["ok", " "] }""");

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray()
                .containsExactlyInAnyOrder("buildingId", "name", "capacity", "equipment[1]");
    }

    @Test
    void rejectsCapacityBelowOne() {
        assertThat(post("/rooms", room("Tiny", 0, "MEETING", "[]"))).hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson().extractingPath("$.errors[0].field").isEqualTo("capacity");
    }

    @Test
    void rejectsFractionalCapacityInsteadOfRoundingIt() {
        assertThat(post("/rooms", """
                { "buildingId": "%s", "name": "Half", "capacity": 1.5, "type": "MEETING" }""".formatted(buildingId)))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson().extractingPath("$.errors[0].field").isEqualTo("capacity");
    }

    @Test
    void namesTheFieldWithAnUnknownRoomType() {
        assertThat(post("/rooms", room("Kitchen", 4, "KITCHEN", "[]"))).hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson().extractingPath("$.errors[0].field").isEqualTo("type");
    }

    @Test
    void rejectsUnknownBuildingWithBadRequest() {
        MvcTestResult result = post("/rooms", """
                { "buildingId": "%s", "name": "X", "capacity": 4, "type": "MEETING", "equipment": [] }"""
                .formatted(UUID.randomUUID()));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson().extractingPath("$.errors[0].field").isEqualTo("buildingId");
    }

    @Test
    void rejectsDuplicateNameInSameBuilding() {
        post("/rooms", room("A-101", 30, "LAB", "[]"));
        String other = idOf(post("/rooms", room("A-102", 30, "LAB", "[]")));

        assertThat(post("/rooms", room("A-101", 10, "MEETING", "[]"))).hasStatus(HttpStatus.CONFLICT)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(put("/rooms/" + other, room("A-101", 30, "LAB", "[]"))).hasStatus(HttpStatus.CONFLICT);
        // Keeping its own name on update is fine.
        assertThat(put("/rooms/" + other, room("A-102", 40, "LAB", "[]"))).hasStatusOk();
    }

    @Test
    void allowsSameNameInAnotherBuilding() {
        post("/rooms", room("A-101", 30, "LAB", "[]"));
        String otherBuilding = idOf(post("/buildings", """
                { "name": "Other Building", "address": "Via Roma 10" }"""));

        assertThat(post("/rooms", """
                { "buildingId": "%s", "name": "A-101", "capacity": 30, "type": "LAB", "equipment": [] }"""
                .formatted(otherBuilding)))
                .hasStatus(HttpStatus.CREATED);
    }

    @Test
    void returnsNotFoundForUnknownRoom() {
        UUID unknown = UUID.randomUUID();
        assertThat(put("/rooms/" + unknown, room("X", 4, "MEETING", "[]"))).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.delete().uri("/rooms/{id}", unknown)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void buildingCanBeDeletedOnceItsRoomsAreGone() {
        String roomId = idOf(post("/rooms", room("Only", 10, "MEETING", "[]")));
        assertThat(mvc.delete().uri("/buildings/{id}", buildingId)).hasStatus(HttpStatus.CONFLICT);

        mvc.delete().uri("/rooms/{id}", roomId).exchange();

        assertThat(mvc.delete().uri("/buildings/{id}", buildingId)).hasStatus(HttpStatus.NO_CONTENT);
    }

    @Test
    void documentsRoomEndpointsInOpenApi() {
        assertThat(mvc.get().uri("/v3/api-docs").exchange()).bodyText()
                .contains("/rooms/{id}", "minCapacity", "A-101 Lecture Hall", "LECTURE");
    }

    private String room(String name, int capacity, String type, String equipment) {
        return """
                { "buildingId": "%s", "name": "%s", "capacity": %d, "type": "%s", "equipment": %s }"""
                .formatted(buildingId, name, capacity, type, equipment);
    }

    private List<String> names(String uri) {
        MvcTestResult result = mvc.get().uri(uri).exchange();
        assertThat(result).hasStatusOk();
        try {
            return JsonPath.read(result.getResponse().getContentAsString(), "$[*].name");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private MvcTestResult post(String uri, String json) {
        return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private MvcTestResult put(String uri, String json) {
        return mvc.put().uri(uri).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private static String idOf(MvcTestResult result) {
        return result.getResponse().getHeader("Location").replaceAll(".*/", "");
    }
}
