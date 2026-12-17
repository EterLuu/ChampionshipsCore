package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.core.config.ConfigOption;

/** Message fields owned by the BuildMart domain; persisted by MessageConfig. */
public final class BuildMartMessages {
    private BuildMartMessages() {}

    @ConfigOption(path = "studio.games.BuildMart.blueprint.stars-range")
    public static String BUILD_MART_BLUEPRINT_STARS_RANGE;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.selection-read-failed")
    public static String BUILD_MART_BLUEPRINT_SELECTION_READ_FAILED;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.height-limit")
    public static String BUILD_MART_BLUEPRINT_HEIGHT_LIMIT;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.footprint-limit")
    public static String BUILD_MART_BLUEPRINT_FOOTPRINT_LIMIT;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.block-limit")
    public static String BUILD_MART_BLUEPRINT_BLOCK_LIMIT;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.empty-selection")
    public static String BUILD_MART_BLUEPRINT_EMPTY_SELECTION;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.save-failed")
    public static String BUILD_MART_BLUEPRINT_SAVE_FAILED;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.exported-auto")
    public static String BUILD_MART_BLUEPRINT_EXPORTED_AUTO;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.exported-manual")
    public static String BUILD_MART_BLUEPRINT_EXPORTED_MANUAL;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.override-not-suggested")
    public static String BUILD_MART_BLUEPRINT_OVERRIDE_NOT_SUGGESTED;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.map-missing")
    public static String BUILD_MART_BLUEPRINT_MAP_MISSING;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.missing")
    public static String BUILD_MART_BLUEPRINT_MISSING;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.page-out-of-range")
    public static String BUILD_MART_BLUEPRINT_PAGE_OUT_OF_RANGE;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.stars-same")
    public static String BUILD_MART_BLUEPRINT_STARS_SAME;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.stars-changed")
    public static String BUILD_MART_BLUEPRINT_STARS_CHANGED;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.audit-header")
    public static String BUILD_MART_BLUEPRINT_AUDIT_HEADER;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.audit-summary")
    public static String BUILD_MART_BLUEPRINT_AUDIT_SUMMARY;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.audit-row")
    public static String BUILD_MART_BLUEPRINT_AUDIT_ROW;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.audit-title")
    public static String BUILD_MART_BLUEPRINT_AUDIT_TITLE;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.audit-structure")
    public static String BUILD_MART_BLUEPRINT_AUDIT_STRUCTURE;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.audit-state")
    public static String BUILD_MART_BLUEPRINT_AUDIT_STATE;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.coverage-no-map")
    public static String BUILD_MART_BLUEPRINT_COVERAGE_NO_MAP;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.coverage-no-zones")
    public static String BUILD_MART_BLUEPRINT_COVERAGE_NO_ZONES;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.audit-materials")
    public static String BUILD_MART_BLUEPRINT_AUDIT_MATERIALS;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.coverage-full")
    public static String BUILD_MART_BLUEPRINT_COVERAGE_FULL;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.coverage-uncovered")
    public static String BUILD_MART_BLUEPRINT_COVERAGE_UNCOVERED;

    @ConfigOption(path = "studio.games.BuildMart.blueprint.audit-warning")
    public static String BUILD_MART_BLUEPRINT_AUDIT_WARNING;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.invalid-name")
    public static String BUILD_MART_EDITOR_INVALID_NAME;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.finish-first")
    public static String BUILD_MART_EDITOR_FINISH_FIRST;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.setup-missing")
    public static String BUILD_MART_EDITOR_SETUP_MISSING;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.conflict")
    public static String BUILD_MART_EDITOR_CONFLICT;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.started")
    public static String BUILD_MART_EDITOR_STARTED;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.busy")
    public static String BUILD_MART_EDITOR_BUSY;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.unsupported")
    public static String BUILD_MART_EDITOR_UNSUPPORTED;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.reviewing")
    public static String BUILD_MART_EDITOR_REVIEWING;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.manifest-missing")
    public static String BUILD_MART_EDITOR_MANIFEST_MISSING;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.materials-rejected")
    public static String BUILD_MART_EDITOR_MATERIALS_REJECTED;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.invisible-warning")
    public static String BUILD_MART_EDITOR_INVISIBLE_WARNING;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.saved")
    public static String BUILD_MART_EDITOR_SAVED;

    @ConfigOption(path = "studio.games.BuildMart.blueprint-editor.cancelled")
    public static String BUILD_MART_EDITOR_CANCELLED;

    @ConfigOption(path = "games.BuildMart.start-preparation", nullable = true)
    public static String BUILD_MART_START_PREPARATION;

    @ConfigOption(path = "games.BuildMart.start-preparation-title", nullable = true)
    public static String BUILD_MART_START_PREPARATION_TITLE;

    @ConfigOption(path = "games.BuildMart.game-start-title", nullable = true)
    public static String BUILD_MART_GAME_START_TITLE;

    @ConfigOption(path = "games.BuildMart.game-start-subtitle", nullable = true)
    public static String BUILD_MART_GAME_START_SUBTITLE;

    @ConfigOption(path = "games.BuildMart.game-end-title", nullable = true)
    public static String BUILD_MART_GAME_END_TITLE;

    @ConfigOption(path = "games.BuildMart.game-end-subtitle", nullable = true)
    public static String BUILD_MART_GAME_END_SUBTITLE;

    @ConfigOption(path = "games.BuildMart.bossbar.title", nullable = true)
    public static String BUILD_MART_BOSSBAR_TITLE;

    @ConfigOption(path = "games.BuildMart.bossbar.golden-none", nullable = true)
    public static String BUILD_MART_BOSSBAR_GOLDEN_NONE;

    @ConfigOption(path = "games.BuildMart.bossbar.golden-active", nullable = true)
    public static String BUILD_MART_BOSSBAR_GOLDEN_ACTIVE;

    @ConfigOption(path = "games.BuildMart.build-completed", nullable = true)
    public static String BUILD_MART_BUILD_COMPLETED;

    @ConfigOption(path = "games.BuildMart.golden-build-completed", nullable = true)
    public static String BUILD_MART_GOLDEN_BUILD_COMPLETED;

    @ConfigOption(path = "games.BuildMart.golden-refreshed", nullable = true)
    public static String BUILD_MART_GOLDEN_REFRESHED;

    @ConfigOption(path = "games.BuildMart.golden-expired", nullable = true)
    public static String BUILD_MART_GOLDEN_EXPIRED;

    @ConfigOption(path = "games.BuildMart.submit-differences")
    public static String BUILD_MART_SUBMIT_DIFFERENCES;

    @ConfigOption(path = "games.BuildMart.submit-incomplete", nullable = true)
    public static String BUILD_MART_SUBMIT_INCOMPLETE;

    @ConfigOption(path = "games.BuildMart.submit-locked", nullable = true)
    public static String BUILD_MART_SUBMIT_LOCKED;

    @ConfigOption(path = "games.BuildMart.golden-submit-failed", nullable = true)
    public static String BUILD_MART_GOLDEN_SUBMIT_FAILED;

    @ConfigOption(path = "games.BuildMart.golden-submit-confirm", nullable = true)
    public static String BUILD_MART_GOLDEN_SUBMIT_CONFIRM;

    @ConfigOption(path = "games.BuildMart.blueprint-auto-refreshed", nullable = true)
    public static String BUILD_MART_BLUEPRINT_AUTO_REFRESHED;

    @ConfigOption(path = "games.BuildMart.award-entrepreneur", nullable = true)
    public static String BUILD_MART_AWARD_ENTREPRENEUR;

    @ConfigOption(path = "games.BuildMart.award-chef", nullable = true)
    public static String BUILD_MART_AWARD_CHEF;

    @ConfigOption(path = "games.BuildMart.award-quality", nullable = true)
    public static String BUILD_MART_AWARD_QUALITY;
}
