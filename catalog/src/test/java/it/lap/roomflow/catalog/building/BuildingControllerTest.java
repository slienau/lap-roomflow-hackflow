package it.lap.roomflow.catalog.building;

import static org.assertj.core.api.Assertions.assertThat;

import it.lap.roomflow.catalog.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class BuildingControllerTest {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void createsReadsUpdatesAndDeletesBuilding() {
        MvcTestResult created = post("/buildings", """
                { "name": "Main Building", "address": "Via Roma 1" }""");
        assertThat(created).hasStatus(HttpStatus.CREATED);
        assertThat(created).headers().containsHeader("Location");
        String id = created.getResponse().getHeader("Location").replaceAll(".*/", "");
        assertThat(created).bodyJson().extractingPath("$.id").isEqualTo(id);

        assertThat(mvc.get().uri("/buildings/{id}", id)).hasStatusOk()
                .bodyJson().extractingPath("$.name").isEqualTo("Main Building");
        assertThat(mvc.get().uri("/buildings")).hasStatusOk()
                .bodyJson().extractingPath("$[*].id").asArray().contains(id);

        assertThat(mvc.put().uri("/buildings/{id}", id).contentType(MediaType.APPLICATION_JSON).content("""
                { "name": "Lab Building", "address": "Via Roma 2" }""")).hasStatusOk()
                .bodyJson().extractingPath("$.address").isEqualTo("Via Roma 2");

        assertThat(mvc.delete().uri("/buildings/{id}", id)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(mvc.get().uri("/buildings/{id}", id)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void locationPointsAtGatewayWhenCalledThroughIt() {
        MvcTestResult created = mvc.post().uri("/buildings").contentType(MediaType.APPLICATION_JSON)
                .header("X-Forwarded-Host", "localhost:8000")
                .header("X-Forwarded-Prefix", "/api")
                .content("""
                        { "name": "Gateway Building", "address": "Via Roma 4" }""")
                .exchange();

        assertThat(created.getResponse().getHeader("Location")).startsWith("http://localhost:8000/api/buildings/");
    }

    @Test
    void listsEveryInvalidFieldAsProblemDetails() {
        MvcTestResult result = post("/buildings", """
                { "name": "%s", "address": " " }""".formatted("x".repeat(101)));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray()
                .containsExactlyInAnyOrder("name", "address");
        assertThat(result).bodyJson().extractingPath("$.instance").isEqualTo("/buildings");
    }

    @Test
    void rejectsMalformedJson() {
        assertThat(post("/buildings", "{ not json")).hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void namesThePathInEveryProblemDetails() {
        assertThat(mvc.post().uri("/buildings").contentType(MediaType.TEXT_PLAIN).content("hi"))
                .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .bodyJson().extractingPath("$.instance").isEqualTo("/buildings");
        assertThat(mvc.get().uri("/buildings/not-a-uuid"))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .bodyJson().extractingPath("$.instance").isEqualTo("/buildings/not-a-uuid");
    }

    @Test
    void returnsNotFoundForUnknownBuilding() {
        UUID unknown = UUID.randomUUID();
        assertThat(mvc.get().uri("/buildings/{id}", unknown)).hasStatus(HttpStatus.NOT_FOUND)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson().extractingPath("$.instance").isEqualTo("/buildings/" + unknown);
        assertThat(mvc.put().uri("/buildings/{id}", unknown).contentType(MediaType.APPLICATION_JSON).content("""
                { "name": "A", "address": "B" }""")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.delete().uri("/buildings/{id}", unknown)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void rejectsDeletingBuildingThatStillHasRooms() {
        String id = post("/buildings", """
                { "name": "Busy Building", "address": "Via Roma 3" }""")
                .getResponse().getHeader("Location").replaceAll(".*/", "");
        // The rooms API arrives with #12; until then the room row is inserted directly.
        jdbc.sql("INSERT INTO room (id, building_id, name, capacity, type) VALUES (?, ?, 'A-101', 30, 'LAB')")
                .params(UUID.randomUUID(), UUID.fromString(id))
                .update();

        MvcTestResult result = mvc.delete().uri("/buildings/{id}", id).exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("BUILDING_NOT_EMPTY");
    }

    @Test
    void documentsBuildingEndpointsInOpenApi() {
        MvcTestResult result = mvc.get().uri("/v3/api-docs").exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyText().contains("/buildings/{id}", "BUILDING_NOT_EMPTY", "Main Building");
    }

    private MvcTestResult post(String uri, String json) {
        return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }
}
