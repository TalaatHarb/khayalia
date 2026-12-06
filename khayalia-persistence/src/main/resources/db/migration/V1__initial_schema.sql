-- Khayalia Studio relational schema (portable between H2 and PostgreSQL)

CREATE TABLE studio_projects (
    id VARCHAR(36) PRIMARY KEY,
    title VARCHAR(255) NOT NULL,
    description TEXT NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    settings_json TEXT NOT NULL,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE story_bible_entries (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    category VARCHAR(40) NOT NULL,
    name VARCHAR(255) NOT NULL,
    summary TEXT NOT NULL,
    details TEXT NOT NULL,
    tags_json TEXT NOT NULL,
    attributes_json TEXT NOT NULL,
    primary_asset_version_id VARCHAR(36),
    version INT NOT NULL DEFAULT 1,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE screenplay_revisions (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    revision_number INT NOT NULL,
    title VARCHAR(255) NOT NULL,
    fountain_text TEXT NOT NULL,
    change_summary TEXT NOT NULL,
    author VARCHAR(120) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (project_id, revision_number)
);

CREATE TABLE studio_scenes (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    scene_number INT NOT NULL,
    heading VARCHAR(255) NOT NULL,
    location_name VARCHAR(255) NOT NULL,
    time_of_day VARCHAR(80) NOT NULL,
    synopsis TEXT NOT NULL,
    characters_json TEXT NOT NULL,
    props_json TEXT NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE studio_shots (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    scene_id VARCHAR(36) NOT NULL REFERENCES studio_scenes(id) ON DELETE CASCADE,
    shot_code VARCHAR(64) NOT NULL,
    order_index INT NOT NULL,
    title VARCHAR(255) NOT NULL,
    state VARCHAR(40) NOT NULL,
    brief_json TEXT NOT NULL,
    linked_asset_versions_json TEXT NOT NULL,
    approved_take_id VARCHAR(36),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE storyboard_panels (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    scene_id VARCHAR(36),
    shot_id VARCHAR(36),
    order_index INT NOT NULL,
    title VARCHAR(255) NOT NULL,
    visual_prompt TEXT NOT NULL,
    camera_notes TEXT NOT NULL,
    dialogue_notes TEXT NOT NULL,
    duration_seconds DOUBLE PRECISION NOT NULL,
    image_asset_version_id VARCHAR(36),
    version INT NOT NULL DEFAULT 1,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE studio_assets (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    category VARCHAR(40) NOT NULL,
    name VARCHAR(255) NOT NULL,
    description TEXT NOT NULL,
    tags_json TEXT NOT NULL,
    current_version_id VARCHAR(36),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE asset_versions (
    id VARCHAR(36) PRIMARY KEY,
    asset_id VARCHAR(36) NOT NULL REFERENCES studio_assets(id) ON DELETE CASCADE,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    version_number INT NOT NULL,
    label VARCHAR(255) NOT NULL,
    mime_type VARCHAR(120) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    storage_path TEXT NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    byte_size BIGINT NOT NULL,
    approval_status VARCHAR(32) NOT NULL,
    provenance_json TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (asset_id, version_number)
);

CREATE TABLE production_takes (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    shot_id VARCHAR(36) NOT NULL REFERENCES studio_shots(id) ON DELETE CASCADE,
    take_number INT NOT NULL,
    production_method VARCHAR(64) NOT NULL,
    label VARCHAR(255) NOT NULL,
    media_asset_version_id VARCHAR(36),
    duration_seconds DOUBLE PRECISION NOT NULL,
    approval_status VARCHAR(32) NOT NULL,
    provenance_json TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (shot_id, take_number)
);

CREATE TABLE studio_reviews (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    target_id VARCHAR(36) NOT NULL,
    target_type VARCHAR(40) NOT NULL,
    review_type VARCHAR(32) NOT NULL,
    reviewer VARCHAR(120) NOT NULL,
    decision VARCHAR(32) NOT NULL,
    summary TEXT NOT NULL,
    findings_json TEXT NOT NULL,
    confidence DOUBLE PRECISION,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE production_jobs (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36),
    target_artifact_id VARCHAR(36),
    task_type VARCHAR(64) NOT NULL,
    provider_id VARCHAR(120) NOT NULL,
    model_id VARCHAR(120) NOT NULL,
    status VARCHAR(32) NOT NULL,
    progress DOUBLE PRECISION NOT NULL,
    message TEXT NOT NULL,
    parameters_json TEXT NOT NULL,
    output_versions_json TEXT NOT NULL,
    error_code VARCHAR(80),
    error_details TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE,
    completed_at TIMESTAMP WITH TIME ZONE
);

CREATE TABLE studio_timelines (
    project_id VARCHAR(36) PRIMARY KEY REFERENCES studio_projects(id) ON DELETE CASCADE,
    version INT NOT NULL DEFAULT 1,
    clips_json TEXT NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE provider_configs (
    provider_id VARCHAR(120) PRIMARY KEY,
    display_name VARCHAR(255) NOT NULL,
    category VARCHAR(40) NOT NULL,
    locality VARCHAR(32) NOT NULL,
    endpoint_url TEXT NOT NULL,
    default_model VARCHAR(120) NOT NULL,
    api_key TEXT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    settings_json TEXT NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE mcp_servers (
    id VARCHAR(36) PRIMARY KEY,
    name VARCHAR(255) NOT NULL UNIQUE,
    transport_type VARCHAR(32) NOT NULL,
    endpoint_url TEXT NOT NULL,
    command TEXT NOT NULL,
    args_json TEXT NOT NULL,
    env_json TEXT NOT NULL,
    headers_json TEXT NOT NULL,
    bearer_token TEXT NOT NULL,
    auto_connect BOOLEAN NOT NULL DEFAULT FALSE,
    description TEXT NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE ai_proposals (
    id VARCHAR(36) PRIMARY KEY,
    project_id VARCHAR(36) NOT NULL REFERENCES studio_projects(id) ON DELETE CASCADE,
    proposal_type VARCHAR(64) NOT NULL,
    title VARCHAR(255) NOT NULL,
    summary TEXT NOT NULL,
    rationale TEXT NOT NULL,
    payload_json TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    provider_id VARCHAR(120) NOT NULL,
    model_id VARCHAR(120) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    decided_at TIMESTAMP WITH TIME ZONE
);
