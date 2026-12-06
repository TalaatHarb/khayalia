package net.talaatharb.khayalia.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import net.talaatharb.khayalia.domain.StudioDomainException;
import net.talaatharb.khayalia.dto.AiDtos.*;
import net.talaatharb.khayalia.dto.ApiDtos.*;
import net.talaatharb.khayalia.dto.McpDtos.*;
import net.talaatharb.khayalia.dto.MediaDtos.*;
import net.talaatharb.khayalia.dto.ProductionDtos.*;
import net.talaatharb.khayalia.dto.StoryDtos.*;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Spring JDBC repository storing Khayalia projects and artifacts in a portable H2/PostgreSQL schema.
 */
public class JdbcStudioRepository {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final TypeReference<List<UUID>> UUID_LIST = new TypeReference<>() {};
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> OBJECT_MAP = new TypeReference<>() {};
    private static final TypeReference<List<TimelineClipDto>> CLIP_LIST = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public JdbcStudioRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public List<ProjectSummary> listProjects() {
        return jdbc.query("""
                SELECT p.id, p.title, p.description, p.revision, p.settings_json, p.archived, p.created_at, p.updated_at,
                       (SELECT COUNT(*) FROM studio_scenes sc WHERE sc.project_id = p.id) AS scene_count,
                       (SELECT COUNT(*) FROM studio_shots sh WHERE sh.project_id = p.id) AS shot_count,
                       (SELECT COUNT(*) FROM studio_assets a WHERE a.project_id = p.id) AS asset_count
                FROM studio_projects p
                WHERE p.archived = FALSE
                ORDER BY p.updated_at DESC
                """, (rs, rowNum) -> new ProjectSummary(
                UUID.fromString(rs.getString("id")),
                rs.getString("title"),
                rs.getString("description"),
                rs.getLong("revision"),
                fromJson(rs.getString("settings_json"), ProjectSettings.class),
                rs.getInt("scene_count"),
                rs.getInt("shot_count"),
                rs.getInt("asset_count"),
                rs.getBoolean("archived"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at")
        ));
    }

    public Optional<ProjectSummary> findProjectHeader(UUID projectId) {
        var list = jdbc.query("""
                SELECT p.id, p.title, p.description, p.revision, p.settings_json, p.archived, p.created_at, p.updated_at,
                       (SELECT COUNT(*) FROM studio_scenes sc WHERE sc.project_id = p.id) AS scene_count,
                       (SELECT COUNT(*) FROM studio_shots sh WHERE sh.project_id = p.id) AS shot_count,
                       (SELECT COUNT(*) FROM studio_assets a WHERE a.project_id = p.id) AS asset_count
                FROM studio_projects p WHERE p.id = ?
                """, (rs, rowNum) -> new ProjectSummary(
                UUID.fromString(rs.getString("id")),
                rs.getString("title"),
                rs.getString("description"),
                rs.getLong("revision"),
                fromJson(rs.getString("settings_json"), ProjectSettings.class),
                rs.getInt("scene_count"),
                rs.getInt("shot_count"),
                rs.getInt("asset_count"),
                rs.getBoolean("archived"),
                toInstant(rs, "created_at"),
                toInstant(rs, "updated_at")
        ), projectId.toString());
        return list.stream().findFirst();
    }

    public UUID insertProject(String title, String description, ProjectSettings settings) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO studio_projects (id, title, description, revision, settings_json, archived, created_at, updated_at)
                VALUES (?, ?, ?, 1, ?, FALSE, ?, ?)
                """, id.toString(), title, nullToEmpty(description),
                toJson(settings == null ? ProjectSettings.defaults() : settings),
                Timestamp.from(now), Timestamp.from(now));
        return id;
    }

    public void updateProject(UUID projectId, String title, String description, ProjectSettings settings, long expectedRevision) {
        Instant now = Instant.now();
        int updated = jdbc.update("""
                UPDATE studio_projects
                SET title = ?, description = ?, settings_json = ?, revision = revision + 1, updated_at = ?
                WHERE id = ? AND revision = ?
                """, title, nullToEmpty(description),
                toJson(settings == null ? ProjectSettings.defaults() : settings),
                Timestamp.from(now), projectId.toString(), expectedRevision);
        if (updated == 0) {
            if (findProjectHeader(projectId).isEmpty()) {
                throw StudioDomainException.notFound("PROJECT_NOT_FOUND", "Project not found: " + projectId);
            }
            throw StudioDomainException.conflict("REVISION_CONFLICT",
                    "Project revision mismatch (expected " + expectedRevision + "). Reload and retry.");
        }
    }

    public void touchProject(UUID projectId) {
        jdbc.update("UPDATE studio_projects SET revision = revision + 1, updated_at = ? WHERE id = ?",
                Timestamp.from(Instant.now()), projectId.toString());
    }

    public void archiveProject(UUID projectId) {
        int updated = jdbc.update("UPDATE studio_projects SET archived = TRUE, updated_at = ? WHERE id = ?",
                Timestamp.from(Instant.now()), projectId.toString());
        if (updated == 0) {
            throw StudioDomainException.notFound("PROJECT_NOT_FOUND", "Project not found: " + projectId);
        }
    }

    public List<StoryBibleEntryDto> listStoryBible(UUID projectId) {
        return jdbc.query("SELECT * FROM story_bible_entries WHERE project_id = ? ORDER BY category, name",
                (rs, i) -> mapStoryBible(rs), projectId.toString());
    }

    public StoryBibleEntryDto insertStoryBibleEntry(UUID projectId, CreateStoryBibleEntryRequest req) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO story_bible_entries
                  (id, project_id, category, name, summary, details, tags_json, attributes_json, primary_asset_version_id, version, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
                """, id.toString(), projectId.toString(), req.category().name(), req.name(),
                nullToEmpty(req.summary()), nullToEmpty(req.details()),
                toJson(req.tags() == null ? List.of() : req.tags()),
                toJson(req.attributes() == null ? Map.of() : req.attributes()),
                uuidStr(req.primaryAssetVersionId()), Timestamp.from(now));
        touchProject(projectId);
        return findStoryBibleEntry(id).orElseThrow();
    }

    public StoryBibleEntryDto updateStoryBibleEntry(UUID projectId, UUID entryId, CreateStoryBibleEntryRequest req) {
        Instant now = Instant.now();
        int updated = jdbc.update("""
                UPDATE story_bible_entries
                SET category = ?, name = ?, summary = ?, details = ?, tags_json = ?, attributes_json = ?,
                    primary_asset_version_id = ?, version = version + 1, updated_at = ?
                WHERE id = ? AND project_id = ?
                """, req.category().name(), req.name(), nullToEmpty(req.summary()), nullToEmpty(req.details()),
                toJson(req.tags() == null ? List.of() : req.tags()),
                toJson(req.attributes() == null ? Map.of() : req.attributes()),
                uuidStr(req.primaryAssetVersionId()), Timestamp.from(now), entryId.toString(), projectId.toString());
        if (updated == 0) {
            throw StudioDomainException.notFound("STORY_BIBLE_NOT_FOUND", "Story Bible entry not found: " + entryId);
        }
        touchProject(projectId);
        return findStoryBibleEntry(entryId).orElseThrow();
    }

    public void deleteStoryBibleEntry(UUID projectId, UUID entryId) {
        jdbc.update("DELETE FROM story_bible_entries WHERE id = ? AND project_id = ?", entryId.toString(), projectId.toString());
        touchProject(projectId);
    }

    private Optional<StoryBibleEntryDto> findStoryBibleEntry(UUID id) {
        return jdbc.query("SELECT * FROM story_bible_entries WHERE id = ?", (rs, i) -> mapStoryBible(rs), id.toString())
                .stream().findFirst();
    }

    private StoryBibleEntryDto mapStoryBible(ResultSet rs) throws SQLException {
        return new StoryBibleEntryDto(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("project_id")),
                StoryBibleCategory.valueOf(rs.getString("category")),
                rs.getString("name"),
                rs.getString("summary"),
                rs.getString("details"),
                fromJson(rs.getString("tags_json"), STRING_LIST),
                fromJson(rs.getString("attributes_json"), STRING_MAP),
                parseUuid(rs.getString("primary_asset_version_id")),
                rs.getInt("version"),
                toInstant(rs, "updated_at")
        );
    }

    public ScreenplayDto getScreenplay(UUID projectId) {
        var revisions = jdbc.query("""
                SELECT * FROM screenplay_revisions WHERE project_id = ? ORDER BY revision_number DESC
                """, (rs, i) -> new ScreenplayRevisionDto(
                UUID.fromString(rs.getString("id")),
                rs.getInt("revision_number"),
                rs.getString("title"),
                rs.getString("fountain_text"),
                rs.getString("change_summary"),
                rs.getString("author"),
                ApprovalStatus.valueOf(rs.getString("status")),
                toInstant(rs, "created_at")
        ), projectId.toString());
        if (revisions.isEmpty()) {
            return new ScreenplayDto(projectId, 0, "Untitled Screenplay", "", ApprovalStatus.DRAFT, List.of(), Instant.now());
        }
        var latest = revisions.get(0);
        return new ScreenplayDto(projectId, latest.revisionNumber(), latest.title(), latest.fountainText(),
                latest.status(), revisions, latest.createdAt());
    }

    public ScreenplayDto insertScreenplayRevision(UUID projectId, String title, String fountainText,
                                                  String changeSummary, String author, ApprovalStatus status) {
        Integer maxRev = jdbc.queryForObject(
                "SELECT COALESCE(MAX(revision_number), 0) FROM screenplay_revisions WHERE project_id = ?",
                Integer.class, projectId.toString());
        int nextRev = (maxRev == null ? 0 : maxRev) + 1;
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO screenplay_revisions
                  (id, project_id, revision_number, title, fountain_text, change_summary, author, status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID().toString(), projectId.toString(), nextRev, title, fountainText,
                nullToEmpty(changeSummary), author, status.name(), Timestamp.from(now));
        touchProject(projectId);
        return getScreenplay(projectId);
    }

    public List<SceneDto> listScenes(UUID projectId) {
        return jdbc.query("SELECT * FROM studio_scenes WHERE project_id = ? ORDER BY scene_number",
                (rs, i) -> mapScene(rs), projectId.toString());
    }

    public SceneDto insertScene(UUID projectId, CreateSceneRequest req) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO studio_scenes
                  (id, project_id, scene_number, heading, location_name, time_of_day, synopsis, characters_json, props_json, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id.toString(), projectId.toString(), req.sceneNumber(), req.heading(),
                nullToEmpty(req.locationName()), nullToEmpty(req.timeOfDay()), nullToEmpty(req.synopsis()),
                toJson(req.characterNames() == null ? List.of() : req.characterNames()),
                toJson(req.propNames() == null ? List.of() : req.propNames()), Timestamp.from(now));
        touchProject(projectId);
        return jdbc.queryForObject("SELECT * FROM studio_scenes WHERE id = ?", (rs, i) -> mapScene(rs), id.toString());
    }

    public void deleteScene(UUID projectId, UUID sceneId) {
        jdbc.update("DELETE FROM studio_scenes WHERE id = ? AND project_id = ?", sceneId.toString(), projectId.toString());
        touchProject(projectId);
    }

    private SceneDto mapScene(ResultSet rs) throws SQLException {
        return new SceneDto(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("project_id")),
                rs.getInt("scene_number"),
                rs.getString("heading"),
                rs.getString("location_name"),
                rs.getString("time_of_day"),
                rs.getString("synopsis"),
                fromJson(rs.getString("characters_json"), STRING_LIST),
                fromJson(rs.getString("props_json"), STRING_LIST),
                toInstant(rs, "updated_at")
        );
    }

    public List<ShotDto> listShots(UUID projectId) {
        return jdbc.query("SELECT * FROM studio_shots WHERE project_id = ? ORDER BY order_index, shot_code",
                (rs, i) -> mapShot(rs), projectId.toString());
    }

    public Optional<ShotDto> findShot(UUID projectId, UUID shotId) {
        return jdbc.query("SELECT * FROM studio_shots WHERE id = ? AND project_id = ?",
                (rs, i) -> mapShot(rs), shotId.toString(), projectId.toString()).stream().findFirst();
    }

    public ShotDto insertShot(UUID projectId, CreateShotRequest req) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        ShotBriefDto brief = req.brief() != null ? req.brief()
                : new ShotBriefDto("", "Medium", "Eye-level", "Static", 4.0, "16:9", List.of(), "", List.of("IMAGE_GEN"));
        jdbc.update("""
                INSERT INTO studio_shots
                  (id, project_id, scene_id, shot_code, order_index, title, state, brief_json, linked_asset_versions_json, approved_take_id, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?)
                """, id.toString(), projectId.toString(), req.sceneId().toString(), req.shotCode(), req.orderIndex(),
                req.title(), ShotState.DRAFT.name(), toJson(brief),
                toJson(req.linkedAssetVersionIds() == null ? List.of() : req.linkedAssetVersionIds()),
                Timestamp.from(now));
        touchProject(projectId);
        return findShot(projectId, id).orElseThrow();
    }

    public ShotDto updateShot(UUID projectId, UUID shotId, ShotDto updated) {
        Instant now = Instant.now();
        jdbc.update("""
                UPDATE studio_shots
                SET title = ?, order_index = ?, state = ?, brief_json = ?, linked_asset_versions_json = ?,
                    approved_take_id = ?, updated_at = ?
                WHERE id = ? AND project_id = ?
                """, updated.title(), updated.orderIndex(), updated.state().name(), toJson(updated.brief()),
                toJson(updated.linkedAssetVersionIds() == null ? List.of() : updated.linkedAssetVersionIds()),
                uuidStr(updated.approvedTakeId()), Timestamp.from(now), shotId.toString(), projectId.toString());
        touchProject(projectId);
        return findShot(projectId, shotId).orElseThrow();
    }

    private ShotDto mapShot(ResultSet rs) throws SQLException {
        return new ShotDto(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("project_id")),
                UUID.fromString(rs.getString("scene_id")),
                rs.getString("shot_code"),
                rs.getInt("order_index"),
                rs.getString("title"),
                ShotState.valueOf(rs.getString("state")),
                fromJson(rs.getString("brief_json"), ShotBriefDto.class),
                fromJson(rs.getString("linked_asset_versions_json"), UUID_LIST),
                parseUuid(rs.getString("approved_take_id")),
                toInstant(rs, "updated_at")
        );
    }

    public List<StoryboardPanelDto> listStoryboardPanels(UUID projectId) {
        return jdbc.query("SELECT * FROM storyboard_panels WHERE project_id = ? ORDER BY order_index",
                (rs, i) -> mapPanel(rs), projectId.toString());
    }

    public StoryboardPanelDto insertStoryboardPanel(UUID projectId, CreateStoryboardPanelRequest req) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        double dur = req.durationSeconds() > 0 ? req.durationSeconds() : 3.0;
        jdbc.update("""
                INSERT INTO storyboard_panels
                  (id, project_id, scene_id, shot_id, order_index, title, visual_prompt, camera_notes, dialogue_notes, duration_seconds, image_asset_version_id, version, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
                """, id.toString(), projectId.toString(), uuidStr(req.sceneId()), uuidStr(req.shotId()),
                req.orderIndex(), req.title(), nullToEmpty(req.visualPrompt()), nullToEmpty(req.cameraNotes()),
                nullToEmpty(req.dialogueNotes()), dur, uuidStr(req.imageAssetVersionId()), Timestamp.from(now));
        touchProject(projectId);
        return jdbc.queryForObject("SELECT * FROM storyboard_panels WHERE id = ?", (rs, i) -> mapPanel(rs), id.toString());
    }

    public void updateStoryboardPanelImage(UUID projectId, UUID panelId, UUID imageAssetVersionId) {
        jdbc.update("""
                UPDATE storyboard_panels
                SET image_asset_version_id = ?, version = version + 1, updated_at = ?
                WHERE id = ? AND project_id = ?
                """, uuidStr(imageAssetVersionId), Timestamp.from(Instant.now()), panelId.toString(), projectId.toString());
        touchProject(projectId);
    }

    public List<StoryboardPanelDto> reorderStoryboardPanels(UUID projectId, List<UUID> orderedIds) {
        Instant now = Instant.now();
        for (int i = 0; i < orderedIds.size(); i++) {
            jdbc.update("UPDATE storyboard_panels SET order_index = ?, updated_at = ? WHERE id = ? AND project_id = ?",
                    i + 1, Timestamp.from(now), orderedIds.get(i).toString(), projectId.toString());
        }
        touchProject(projectId);
        return listStoryboardPanels(projectId);
    }

    private StoryboardPanelDto mapPanel(ResultSet rs) throws SQLException {
        return new StoryboardPanelDto(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("project_id")),
                parseUuid(rs.getString("scene_id")),
                parseUuid(rs.getString("shot_id")),
                rs.getInt("order_index"),
                rs.getString("title"),
                rs.getString("visual_prompt"),
                rs.getString("camera_notes"),
                rs.getString("dialogue_notes"),
                rs.getDouble("duration_seconds"),
                parseUuid(rs.getString("image_asset_version_id")),
                rs.getInt("version"),
                toInstant(rs, "updated_at")
        );
    }

    public List<AssetDto> listAssets(UUID projectId) {
        var versionsByAsset = new LinkedHashMap<UUID, List<AssetVersionDto>>();
        jdbc.query("SELECT * FROM asset_versions WHERE project_id = ? ORDER BY version_number DESC", (rs, i) -> {
            var v = mapAssetVersion(rs);
            versionsByAsset.computeIfAbsent(v.assetId(), k -> new ArrayList<>()).add(v);
            return v;
        }, projectId.toString());
        return jdbc.query("SELECT * FROM studio_assets WHERE project_id = ? ORDER BY category, name", (rs, i) -> {
            UUID id = UUID.fromString(rs.getString("id"));
            return new AssetDto(
                    id,
                    UUID.fromString(rs.getString("project_id")),
                    AssetCategory.valueOf(rs.getString("category")),
                    rs.getString("name"),
                    rs.getString("description"),
                    fromJson(rs.getString("tags_json"), STRING_LIST),
                    parseUuid(rs.getString("current_version_id")),
                    versionsByAsset.getOrDefault(id, List.of()),
                    toInstant(rs, "updated_at")
            );
        }, projectId.toString());
    }

    public Optional<AssetDto> findAssetByName(UUID projectId, String name) {
        return listAssets(projectId).stream().filter(a -> a.name().equalsIgnoreCase(name)).findFirst();
    }

    public AssetDto insertAsset(UUID projectId, CreateAssetRequest req) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO studio_assets (id, project_id, category, name, description, tags_json, current_version_id, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, NULL, ?)
                """, id.toString(), projectId.toString(), req.category().name(), req.name(),
                nullToEmpty(req.description()), toJson(req.tags() == null ? List.of() : req.tags()), Timestamp.from(now));
        touchProject(projectId);
        return listAssets(projectId).stream().filter(a -> a.id().equals(id)).findFirst().orElseThrow();
    }

    public int nextAssetVersionNumber(UUID assetId) {
        Integer max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(version_number), 0) FROM asset_versions WHERE asset_id = ?",
                Integer.class, assetId.toString());
        return (max == null ? 0 : max) + 1;
    }

    public AssetVersionDto insertAssetVersion(UUID projectId, UUID assetId, int versionNumber, String label,
                                              String mimeType, String fileName, String storagePath, String sha256,
                                              long byteSize, ProvenanceDto provenance) {
        UUID versionId = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO asset_versions
                  (id, asset_id, project_id, version_number, label, mime_type, file_name, storage_path, sha256, byte_size, approval_status, provenance_json, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, versionId.toString(), assetId.toString(), projectId.toString(), versionNumber,
                label == null || label.isBlank() ? "v" + versionNumber : label,
                mimeType, fileName, storagePath, sha256, byteSize, ApprovalStatus.DRAFT.name(),
                provenance == null ? null : toJson(provenance), Timestamp.from(now));
        jdbc.update("UPDATE studio_assets SET current_version_id = ?, updated_at = ? WHERE id = ?",
                versionId.toString(), Timestamp.from(now), assetId.toString());
        touchProject(projectId);
        return findAssetVersion(versionId).orElseThrow();
    }

    public Optional<AssetVersionDto> findAssetVersion(UUID versionId) {
        return jdbc.query("SELECT * FROM asset_versions WHERE id = ?", (rs, i) -> mapAssetVersion(rs),
                versionId.toString()).stream().findFirst();
    }

    public AssetVersionDto updateAssetVersionApproval(UUID versionId, ApprovalStatus status) {
        jdbc.update("UPDATE asset_versions SET approval_status = ? WHERE id = ?", status.name(), versionId.toString());
        return findAssetVersion(versionId).orElseThrow();
    }

    private AssetVersionDto mapAssetVersion(ResultSet rs) throws SQLException {
        String provJson = rs.getString("provenance_json");
        return new AssetVersionDto(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("asset_id")),
                rs.getInt("version_number"),
                rs.getString("label"),
                rs.getString("mime_type"),
                rs.getString("file_name"),
                rs.getString("storage_path"),
                rs.getString("sha256"),
                rs.getLong("byte_size"),
                ApprovalStatus.valueOf(rs.getString("approval_status")),
                provJson == null || provJson.isBlank() ? null : fromJson(provJson, ProvenanceDto.class),
                toInstant(rs, "created_at")
        );
    }

    public List<TakeDto> listTakes(UUID projectId) {
        var reviewsByTarget = new LinkedHashMap<UUID, List<ReviewDto>>();
        jdbc.query("SELECT * FROM studio_reviews WHERE project_id = ? ORDER BY created_at DESC", (rs, i) -> {
            var r = mapReview(rs);
            reviewsByTarget.computeIfAbsent(r.targetId(), k -> new ArrayList<>()).add(r);
            return r;
        }, projectId.toString());
        return jdbc.query("SELECT * FROM production_takes WHERE project_id = ? ORDER BY created_at DESC", (rs, i) -> {
            UUID id = UUID.fromString(rs.getString("id"));
            String provJson = rs.getString("provenance_json");
            return new TakeDto(
                    id,
                    UUID.fromString(rs.getString("project_id")),
                    UUID.fromString(rs.getString("shot_id")),
                    rs.getInt("take_number"),
                    rs.getString("production_method"),
                    rs.getString("label"),
                    parseUuid(rs.getString("media_asset_version_id")),
                    rs.getDouble("duration_seconds"),
                    ApprovalStatus.valueOf(rs.getString("approval_status")),
                    provJson == null || provJson.isBlank() ? null : fromJson(provJson, ProvenanceDto.class),
                    reviewsByTarget.getOrDefault(id, List.of()),
                    toInstant(rs, "created_at")
            );
        }, projectId.toString());
    }

    public Optional<TakeDto> findTake(UUID projectId, UUID takeId) {
        return listTakes(projectId).stream().filter(t -> t.id().equals(takeId)).findFirst();
    }

    public TakeDto insertTake(UUID projectId, CreateTakeRequest req, ProvenanceDto cleanProv) {
        Integer max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(take_number), 0) FROM production_takes WHERE shot_id = ?",
                Integer.class, req.shotId().toString());
        int takeNum = (max == null ? 0 : max) + 1;
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO production_takes
                  (id, project_id, shot_id, take_number, production_method, label, media_asset_version_id, duration_seconds, approval_status, provenance_json, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id.toString(), projectId.toString(), req.shotId().toString(), takeNum,
                req.productionMethod(), req.label() == null || req.label().isBlank() ? "Take " + takeNum : req.label(),
                uuidStr(req.mediaAssetVersionId()), req.durationSeconds() > 0 ? req.durationSeconds() : 4.0,
                ApprovalStatus.REVIEW.name(), cleanProv == null ? null : toJson(cleanProv), Timestamp.from(now));
        touchProject(projectId);
        return findTake(projectId, id).orElseThrow();
    }

    public TakeDto updateTakeApproval(UUID projectId, UUID takeId, ApprovalStatus status) {
        jdbc.update("UPDATE production_takes SET approval_status = ? WHERE id = ? AND project_id = ?",
                status.name(), takeId.toString(), projectId.toString());
        touchProject(projectId);
        return findTake(projectId, takeId).orElseThrow();
    }

    public ReviewDto insertReview(UUID projectId, CreateReviewRequest req, String reviewer) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO studio_reviews
                  (id, project_id, target_id, target_type, review_type, reviewer, decision, summary, findings_json, confidence, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id.toString(), projectId.toString(), req.targetId().toString(), req.targetType(),
                req.reviewType().name(), reviewer, req.decision(), req.summary(),
                toJson(req.findings() == null ? List.of() : req.findings()), req.confidence(), Timestamp.from(now));
        return jdbc.queryForObject("SELECT * FROM studio_reviews WHERE id = ?", (rs, i) -> mapReview(rs), id.toString());
    }

    private ReviewDto mapReview(ResultSet rs) throws SQLException {
        Object confObj = rs.getObject("confidence");
        Double conf = confObj == null ? null : ((Number) confObj).doubleValue();
        return new ReviewDto(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("project_id")),
                UUID.fromString(rs.getString("target_id")),
                rs.getString("target_type"),
                ReviewType.valueOf(rs.getString("review_type")),
                rs.getString("reviewer"),
                rs.getString("decision"),
                rs.getString("summary"),
                fromJson(rs.getString("findings_json"), STRING_LIST),
                conf,
                toInstant(rs, "created_at")
        );
    }

    public ProductionJobDto insertJob(UUID projectId, UUID targetArtifactId, String taskType, String providerId,
                                      String modelId, Map<String, Object> parameters) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO production_jobs
                  (id, project_id, target_artifact_id, task_type, provider_id, model_id, status, progress, message, parameters_json, output_versions_json, created_at, started_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 0.1, 'Running', ?, '[]', ?, ?)
                """, id.toString(), uuidStr(projectId), uuidStr(targetArtifactId), taskType, providerId, modelId,
                JobStatus.RUNNING.name(), toJson(parameters == null ? Map.of() : parameters),
                Timestamp.from(now), Timestamp.from(now));
        return findJob(id).orElseThrow();
    }

    public void completeJob(UUID jobId, List<UUID> outputVersionIds, String message) {
        jdbc.update("""
                UPDATE production_jobs
                SET status = ?, progress = 1.0, message = ?, output_versions_json = ?, completed_at = ?
                WHERE id = ?
                """, JobStatus.COMPLETED.name(), nullToEmpty(message),
                toJson(outputVersionIds == null ? List.of() : outputVersionIds),
                Timestamp.from(Instant.now()), jobId.toString());
    }

    public void failJob(UUID jobId, String errorCode, String errorDetails) {
        jdbc.update("""
                UPDATE production_jobs
                SET status = ?, error_code = ?, error_details = ?, completed_at = ?
                WHERE id = ?
                """, JobStatus.FAILED.name(), errorCode, nullToEmpty(errorDetails),
                Timestamp.from(Instant.now()), jobId.toString());
    }

    public List<ProductionJobDto> listJobs(UUID projectId) {
        return jdbc.query("SELECT * FROM production_jobs WHERE project_id = ? ORDER BY created_at DESC",
                (rs, i) -> mapJob(rs), projectId.toString());
    }

    private Optional<ProductionJobDto> findJob(UUID jobId) {
        return jdbc.query("SELECT * FROM production_jobs WHERE id = ?", (rs, i) -> mapJob(rs), jobId.toString())
                .stream().findFirst();
    }

    private ProductionJobDto mapJob(ResultSet rs) throws SQLException {
        return new ProductionJobDto(
                UUID.fromString(rs.getString("id")),
                parseUuid(rs.getString("project_id")),
                parseUuid(rs.getString("target_artifact_id")),
                rs.getString("task_type"),
                rs.getString("provider_id"),
                rs.getString("model_id"),
                JobStatus.valueOf(rs.getString("status")),
                rs.getDouble("progress"),
                rs.getString("message"),
                fromJson(rs.getString("parameters_json"), OBJECT_MAP),
                fromJson(rs.getString("output_versions_json"), UUID_LIST),
                rs.getString("error_code"),
                rs.getString("error_details"),
                toInstant(rs, "created_at"),
                toInstant(rs, "started_at"),
                toInstant(rs, "completed_at")
        );
    }

    public TimelineDto getTimeline(UUID projectId) {
        var rows = jdbc.query("SELECT * FROM studio_timelines WHERE project_id = ?", (rs, i) -> {
            List<TimelineClipDto> clips = fromJson(rs.getString("clips_json"), CLIP_LIST);
            return buildTimeline(projectId, rs.getInt("version"), clips, toInstant(rs, "updated_at"));
        }, projectId.toString());
        return rows.stream().findFirst()
                .orElseGet(() -> buildTimeline(projectId, 0, List.of(), Instant.now()));
    }

    public TimelineDto saveTimeline(UUID projectId, List<TimelineClipDto> clips) {
        Instant now = Instant.now();
        List<TimelineClipDto> normalized = new ArrayList<>();
        for (int i = 0; i < clips.size(); i++) {
            var c = clips.get(i);
            normalized.add(new TimelineClipDto(
                    c.id() != null ? c.id() : UUID.randomUUID(),
                    c.trackName() == null || c.trackName().isBlank() ? "V1" : c.trackName(),
                    c.trackType() == null || c.trackType().isBlank() ? "VIDEO" : c.trackType(),
                    i + 1,
                    c.sourceTakeId(),
                    c.sourceAssetVersionId(),
                    c.label(),
                    Math.max(0.0, c.startSeconds()),
                    Math.max(0.5, c.durationSeconds()),
                    c.subtitleText()
            ));
        }
        int updated = jdbc.update("""
                UPDATE studio_timelines SET version = version + 1, clips_json = ?, updated_at = ?
                WHERE project_id = ?
                """, toJson(normalized), Timestamp.from(now), projectId.toString());
        if (updated == 0) {
            jdbc.update("INSERT INTO studio_timelines (project_id, version, clips_json, updated_at) VALUES (?, 1, ?, ?)",
                    projectId.toString(), toJson(normalized), Timestamp.from(now));
        }
        touchProject(projectId);
        return getTimeline(projectId);
    }

    private TimelineDto buildTimeline(UUID projectId, int version, List<TimelineClipDto> clips, Instant updatedAt) {
        Map<String, List<TimelineClipDto>> byTrack = new LinkedHashMap<>();
        Map<String, String> trackTypes = new LinkedHashMap<>();
        double maxEnd = 0.0;
        for (var c : clips) {
            byTrack.computeIfAbsent(c.trackName(), k -> new ArrayList<>()).add(c);
            trackTypes.putIfAbsent(c.trackName(), c.trackType());
            maxEnd = Math.max(maxEnd, c.startSeconds() + c.durationSeconds());
        }
        List<TimelineTrackDto> tracks = new ArrayList<>();
        for (var e : byTrack.entrySet()) {
            tracks.add(new TimelineTrackDto(e.getKey(), trackTypes.get(e.getKey()), e.getValue()));
        }
        return new TimelineDto(projectId, version, maxEnd, tracks, updatedAt);
    }

    public record StoredProviderConfig(ProviderConfigDto dto, String apiKey) {}

    public List<StoredProviderConfig> listProviderConfigs() {
        return jdbc.query("SELECT * FROM provider_configs ORDER BY category, provider_id", (rs, i) -> {
            String key = rs.getString("api_key");
            var dto = new ProviderConfigDto(
                    rs.getString("provider_id"),
                    rs.getString("display_name"),
                    rs.getString("category"),
                    rs.getString("locality"),
                    rs.getString("endpoint_url"),
                    rs.getString("default_model"),
                    key != null && !key.isBlank(),
                    rs.getBoolean("enabled"),
                    fromJson(rs.getString("settings_json"), STRING_MAP)
            );
            return new StoredProviderConfig(dto, key == null ? "" : key);
        });
    }

    public Optional<StoredProviderConfig> findProviderConfig(String providerId) {
        return listProviderConfigs().stream()
                .filter(p -> p.dto().providerId().equals(providerId)).findFirst();
    }

    public ProviderConfigDto upsertProviderConfig(SaveProviderConfigRequest req) {
        var existing = findProviderConfig(req.providerId());
        String effectiveKey = (req.apiKey() != null && !req.apiKey().isBlank())
                ? req.apiKey()
                : existing.map(StoredProviderConfig::apiKey).orElse("");
        Instant now = Instant.now();
        int updated = jdbc.update("""
                UPDATE provider_configs
                SET display_name = ?, category = ?, locality = ?, endpoint_url = ?, default_model = ?,
                    api_key = ?, enabled = ?, settings_json = ?, updated_at = ?
                WHERE provider_id = ?
                """, req.displayName() == null || req.displayName().isBlank() ? req.providerId() : req.displayName(),
                req.category(), req.locality(), nullToEmpty(req.endpointUrl()), nullToEmpty(req.defaultModel()),
                effectiveKey, req.enabled(), toJson(req.settings() == null ? Map.of() : req.settings()),
                Timestamp.from(now), req.providerId());
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO provider_configs
                      (provider_id, display_name, category, locality, endpoint_url, default_model, api_key, enabled, settings_json, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, req.providerId(),
                    req.displayName() == null || req.displayName().isBlank() ? req.providerId() : req.displayName(),
                    req.category(), req.locality(), nullToEmpty(req.endpointUrl()), nullToEmpty(req.defaultModel()),
                    effectiveKey, req.enabled(), toJson(req.settings() == null ? Map.of() : req.settings()),
                    Timestamp.from(now));
        }
        return findProviderConfig(req.providerId()).orElseThrow().dto();
    }

    public record StoredMcpServer(McpServerConfigDto dto, String bearerToken) {}

    public List<StoredMcpServer> listMcpServers() {
        return jdbc.query("SELECT * FROM mcp_servers ORDER BY name", (rs, i) -> {
            String token = rs.getString("bearer_token");
            var dto = new McpServerConfigDto(
                    UUID.fromString(rs.getString("id")),
                    rs.getString("name"),
                    McpTransportType.valueOf(rs.getString("transport_type")),
                    rs.getString("endpoint_url"),
                    rs.getString("command"),
                    fromJson(rs.getString("args_json"), STRING_LIST),
                    fromJson(rs.getString("env_json"), STRING_MAP),
                    fromJson(rs.getString("headers_json"), STRING_MAP),
                    token != null && !token.isBlank(),
                    rs.getBoolean("auto_connect"),
                    rs.getString("description")
            );
            return new StoredMcpServer(dto, token == null ? "" : token);
        });
    }

    public Optional<StoredMcpServer> findMcpServer(UUID serverId) {
        return listMcpServers().stream().filter(s -> s.dto().id().equals(serverId)).findFirst();
    }

    public McpServerConfigDto upsertMcpServer(SaveMcpServerRequest req) {
        Instant now = Instant.now();
        var byName = listMcpServers().stream().filter(s -> s.dto().name().equalsIgnoreCase(req.name())).findFirst();
        UUID id = byName.map(s -> s.dto().id()).orElseGet(UUID::randomUUID);
        String effectiveToken = (req.bearerToken() != null && !req.bearerToken().isBlank())
                ? req.bearerToken()
                : byName.map(StoredMcpServer::bearerToken).orElse("");
        if (byName.isPresent()) {
            jdbc.update("""
                    UPDATE mcp_servers
                    SET transport_type = ?, endpoint_url = ?, command = ?, args_json = ?, env_json = ?,
                        headers_json = ?, bearer_token = ?, auto_connect = ?, description = ?, updated_at = ?
                    WHERE id = ?
                    """, req.transportType().name(), nullToEmpty(req.endpointUrl()), nullToEmpty(req.command()),
                    toJson(req.args() == null ? List.of() : req.args()),
                    toJson(req.env() == null ? Map.of() : req.env()),
                    toJson(req.headers() == null ? Map.of() : req.headers()),
                    effectiveToken, req.autoConnect(), nullToEmpty(req.description()), Timestamp.from(now),
                    id.toString());
        } else {
            jdbc.update("""
                    INSERT INTO mcp_servers
                      (id, name, transport_type, endpoint_url, command, args_json, env_json, headers_json, bearer_token, auto_connect, description, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, id.toString(), req.name(), req.transportType().name(), nullToEmpty(req.endpointUrl()),
                    nullToEmpty(req.command()), toJson(req.args() == null ? List.of() : req.args()),
                    toJson(req.env() == null ? Map.of() : req.env()),
                    toJson(req.headers() == null ? Map.of() : req.headers()),
                    effectiveToken, req.autoConnect(), nullToEmpty(req.description()), Timestamp.from(now));
        }
        return findMcpServer(id).orElseThrow().dto();
    }

    public void deleteMcpServer(UUID serverId) {
        jdbc.update("DELETE FROM mcp_servers WHERE id = ?", serverId.toString());
    }

    public AiProposalDto insertProposal(UUID projectId, AiProposalType type, String title, String summary,
                                        String rationale, Map<String, Object> payload, String providerId, String modelId) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO ai_proposals
                  (id, project_id, proposal_type, title, summary, rationale, payload_json, status, provider_id, model_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?)
                """, id.toString(), projectId.toString(), type.name(), title, nullToEmpty(summary),
                nullToEmpty(rationale), toJson(payload == null ? Map.of() : payload),
                providerId, modelId, Timestamp.from(now));
        return findProposal(projectId, id).orElseThrow();
    }

    public List<AiProposalDto> listProposals(UUID projectId) {
        return jdbc.query("SELECT * FROM ai_proposals WHERE project_id = ? ORDER BY created_at DESC",
                (rs, i) -> mapProposal(rs), projectId.toString());
    }

    public Optional<AiProposalDto> findProposal(UUID projectId, UUID proposalId) {
        return jdbc.query("SELECT * FROM ai_proposals WHERE id = ? AND project_id = ?",
                (rs, i) -> mapProposal(rs), proposalId.toString(), projectId.toString()).stream().findFirst();
    }

    public AiProposalDto updateProposalStatus(UUID projectId, UUID proposalId, String status) {
        jdbc.update("UPDATE ai_proposals SET status = ?, decided_at = ? WHERE id = ? AND project_id = ?",
                status, Timestamp.from(Instant.now()), proposalId.toString(), projectId.toString());
        return findProposal(projectId, proposalId).orElseThrow();
    }

    private AiProposalDto mapProposal(ResultSet rs) throws SQLException {
        return new AiProposalDto(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("project_id")),
                AiProposalType.valueOf(rs.getString("proposal_type")),
                rs.getString("title"),
                rs.getString("summary"),
                rs.getString("rationale"),
                fromJson(rs.getString("payload_json"), OBJECT_MAP),
                rs.getString("status"),
                rs.getString("provider_id"),
                rs.getString("model_id"),
                toInstant(rs, "created_at"),
                toInstant(rs, "decided_at")
        );
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON serialization failed", e);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON deserialization failed for " + type.getSimpleName(), e);
        }
    }

    private <T> T fromJson(String json, TypeReference<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON deserialization failed", e);
        }
    }

    private static Instant toInstant(ResultSet rs, String col) throws SQLException {
        Timestamp ts = rs.getTimestamp(col);
        return ts == null ? null : ts.toInstant();
    }

    private static UUID parseUuid(String s) {
        return (s == null || s.isBlank()) ? null : UUID.fromString(s);
    }

    private static String uuidStr(UUID id) {
        return id == null ? null : id.toString();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
