// Copyright (C) 2026 Ezequiel Martino
// SPDX-License-Identifier: AGPL-3.0-only
package com.tramo.backend.project;

import com.tramo.backend.AbstractIntegrationTest;
import com.tramo.backend.project.entity.Project;
import com.tramo.backend.project.service.ProjectPublishService;
import com.tramo.backend.user.entity.User;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;




class PublicSnapshotSourcingTest extends AbstractIntegrationTest {

    @Autowired
    private ProjectPublishService publishService;

    private void setVisibility(User owner, Project project, String visibility) throws Exception {
        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visibility\":\"" + visibility + "\"}"))
                .andExpect(status().isOk());
    }

    private void renameProject(User owner, Project project, String newTitle) throws Exception {
        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + newTitle + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void publicProjectPageShowsFrozenContentAfterLiveEdit() throws Exception {
        User owner = createUser("snapsrcowner1");
        Project project = createProject(owner, "Original Title", "private", "Original description", "tag");
        setVisibility(owner, project, "published");

        renameProject(owner, project, "Edited Title Live");

        mockMvc.perform(get("/api/public/project/" + pid(project)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Original Title"));
    }

    private void setNoteTheme(User owner, Project project, String theme) throws Exception {
        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new tools.jackson.databind.ObjectMapper().writeValueAsString(java.util.Map.of("noteTheme", theme))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").value(theme));
    }

    @Test
    void publicProjectPageShowsNoteThemeFromLastPublish() throws Exception {
        User owner = createUser("snapsrctheme");
        Project project = createProject(owner, "Themed", "private", "Description", "tag");
        setNoteTheme(owner, project, "{\"preset\":\"paper\"}");
        setVisibility(owner, project, "published");

        setNoteTheme(owner, project, "{\"preset\":\"nord\"}");
        mockMvc.perform(get("/api/public/project/" + pid(project)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").value("{\"preset\":\"paper\"}"));

        mockMvc.perform(post("/api/project/" + pid(project) + "/publish").header("Authorization", bearer(owner)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/public/project/" + pid(project)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").value("{\"preset\":\"nord\"}"));
    }

    @Test
    void exploreFeedShowsFrozenContentAfterLiveEdit() throws Exception {
        User owner = createUser("snapsrcowner2");
        Project project = createProject(owner, "Explore Original", "private", "Original description", "tag");
        setVisibility(owner, project, "published");

        renameProject(owner, project, "Explore Edited Live");

        mockMvc.perform(get("/api/public/explore"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feed[?(@.title=='Explore Original')]").exists())
                .andExpect(jsonPath("$.feed[?(@.title=='Explore Edited Live')]").doesNotExist());
    }

    @Test
    void legacyPublishedProjectWithoutSnapshotDoesNotExposeLiveData() throws Exception {
        User owner = createUser("snapsrcowner4");
        User forker = createUser("snapsrcforker4");
        
        
        Project project = createProject(owner, "Legacy Published", "published", "Legacy description", "tag");
        jdbcTemplate.update("delete from project_snapshot where project_id = ?", project.getId());

        renameProject(owner, project, "Legacy Edited After Backfill");

        mockMvc.perform(get("/api/public/project/" + pid(project)))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/project/" + pid(project) + "/fork").header("Authorization", bearer(forker)))
                .andExpect(status().isNotFound());
        org.assertj.core.api.Assertions.assertThat(mockMvc.perform(get("/api/public/explore"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .doesNotContain("Legacy Edited After Backfill");
        org.assertj.core.api.Assertions.assertThat(mockMvc.perform(get("/api/public/users/snapsrcowner4/published"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .doesNotContain("Legacy Edited After Backfill");
    }

    private long publishAndCaptureSnapshotId(User owner, Project project) throws Exception {
        setVisibility(owner, project, "published");
        String versionsJson = mockMvc.perform(get("/api/project/" + pid(project) + "/versions")
                        .header("Authorization", bearer(owner)))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(versionsJson, "$[0].id")).longValue();
    }

    @Test
    void publicVersionHiddenAfterUnpublishToPrivate() throws Exception {
        User owner = createUser("snapsrcowner5");
        User otherUser = createUser("snapsrcowner5other");
        Project project = createProject(owner, "Will Be Unpublished", "private", "Original description", "tag");
        long snapshotId = publishAndCaptureSnapshotId(owner, project);

        setVisibility(owner, project, "private");

        mockMvc.perform(get("/api/public/project/" + pid(project) + "/versions/" + snapshotId))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/public/project/" + pid(project) + "/versions/" + snapshotId)
                        .header("Authorization", bearer(otherUser)))
                .andExpect(status().isNotFound());
    }

    @Test
    void publicVersionReadableWhilePublished() throws Exception {
        User owner = createUser("snapsrcowner7");
        Project project = createProject(owner, "Stays Published", "private", "Original description", "tag");
        long snapshotId = publishAndCaptureSnapshotId(owner, project);

        mockMvc.perform(get("/api/public/project/" + pid(project) + "/versions/" + snapshotId))
                .andExpect(status().isOk());
    }
}
