package net.talaatharb.khayalia.persistence;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import net.talaatharb.khayalia.domain.StudioDomainException;
import net.talaatharb.khayalia.dto.ApiDtos.ProjectSettings;
import net.talaatharb.khayalia.dto.StoryDtos.CreateStoryBibleEntryRequest;
import net.talaatharb.khayalia.dto.StoryDtos.StoryBibleCategory;
import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class JdbcStudioRepositoryTest {
    private JdbcStudioRepository repo;

    @BeforeEach
    void setup() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:khayalia_test_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        repo = new JdbcStudioRepository(new JdbcTemplate((DataSource) ds), mapper);
    }

    @Test
    void createsUpdatesAndEnforcesRevisionConflict() {
        var id = repo.insertProject("Desert Lantern", "Short film", ProjectSettings.defaults());
        var header = repo.findProjectHeader(id).orElseThrow();
        assertEquals(1L, header.revision());

        repo.updateProject(id, "Desert Lantern II", "Revised", ProjectSettings.defaults(), 1L);
        assertEquals(2L, repo.findProjectHeader(id).orElseThrow().revision());

        var ex = assertThrows(StudioDomainException.class,
                () -> repo.updateProject(id, "Stale", "Stale", ProjectSettings.defaults(), 1L));
        assertEquals("REVISION_CONFLICT", ex.code());
    }

    @Test
    void persistsStoryBibleAndScreenplayRevisions() {
        var id = repo.insertProject("Moonlight", "Animatic", ProjectSettings.defaults());
        var entry = repo.insertStoryBibleEntry(id, new CreateStoryBibleEntryRequest(
                StoryBibleCategory.CHARACTER, "Nadia", "Astronomer", "Curious and brave",
                List.of("lead"), Map.of("costume", "navy-cloak"), null));
        assertEquals("Nadia", entry.name());
        assertEquals(1, repo.listStoryBible(id).size());

        var sp = repo.insertScreenplayRevision(id, "Moonlight", "INT. OBSERVATORY - NIGHT\nNADIA looks up.",
                "Initial draft", "owner", net.talaatharb.khayalia.dto.ProductionDtos.ApprovalStatus.DRAFT);
        assertEquals(1, sp.currentRevision());
        assertEquals(1, sp.revisions().size());
    }
}
