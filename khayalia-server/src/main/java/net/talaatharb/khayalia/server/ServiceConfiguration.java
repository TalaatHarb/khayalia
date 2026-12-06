package net.talaatharb.khayalia.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.khayalia.application.AiAssistantService;
import net.talaatharb.khayalia.application.McpHubService;
import net.talaatharb.khayalia.application.MediaApplicationService;
import net.talaatharb.khayalia.application.StudioApplicationService;
import net.talaatharb.khayalia.media.audio.AudioMediaFacade;
import net.talaatharb.khayalia.media.image.ImageMediaFacade;
import net.talaatharb.khayalia.persistence.JdbcStudioRepository;
import net.talaatharb.khayalia.persistence.LocalMediaStorage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Slf4j
@Configuration(proxyBeanMethods = false)
public class ServiceConfiguration {

    @Bean
    LocalMediaStorage localMediaStorage(
            @Value("${khayalia.data-dir:${KHAYALIA_DATA_DIR:${user.home}/.khayalia}}") String dataDir) {
        return new LocalMediaStorage(Path.of(dataDir));
    }

    @Bean
    JdbcStudioRepository jdbcStudioRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        return new JdbcStudioRepository(jdbcTemplate, objectMapper);
    }

    @Bean
    ImageMediaFacade imageMediaFacade() {
        return new ImageMediaFacade();
    }

    @Bean
    AudioMediaFacade audioMediaFacade() {
        return new AudioMediaFacade();
    }

    @Bean
    StudioApplicationService studioApplicationService(JdbcStudioRepository repository,
                                                      LocalMediaStorage storage,
                                                      ImageMediaFacade imageFacade,
                                                      AudioMediaFacade audioFacade,
                                                      ObjectMapper mapper) {
        return new StudioApplicationService(repository, storage, imageFacade, audioFacade, mapper);
    }

    @Bean
    MediaApplicationService mediaApplicationService(JdbcStudioRepository repository,
                                                    StudioApplicationService studio,
                                                    ImageMediaFacade imageFacade,
                                                    AudioMediaFacade audioFacade) {
        return new MediaApplicationService(repository, studio, imageFacade, audioFacade);
    }

    @Bean(destroyMethod = "close")
    McpHubService mcpHubService(JdbcStudioRepository repository, ObjectMapper mapper,
                                StudioApplicationService studio) {
        return new McpHubService(repository, mapper, studio);
    }

    @Bean
    AiAssistantService aiAssistantService(JdbcStudioRepository repository,
                                          StudioApplicationService studio,
                                          ObjectMapper mapper) {
        return new AiAssistantService(repository, studio, mapper);
    }

    @Bean
    ApplicationRunner sampleProjectSeeder(StudioApplicationService studio,
                                          @Value("${khayalia.samples.seed:true}") boolean seed) {
        return args -> {
            if (seed && studio.listProjects().isEmpty()) {
                var sample = studio.createSampleProject();
                log.info("Seeded sample short-film project '{}' ({})", sample.title(), sample.id());
            }
        };
    }
}
