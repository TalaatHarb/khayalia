package net.talaatharb.khayalia.desktop;

import net.talaatharb.khayalia.dto.ApiDtos.ProjectDetail;

/**
 * Contract implemented by every vertical-tab FXML controller in Khayalia Desktop.
 */
public interface StudioTabController {
    void bindContext(StudioContext context);

    default void onProjectLoaded(ProjectDetail project) {
    }

    default void onTabActivated() {
    }
}
