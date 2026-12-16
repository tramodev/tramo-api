// Copyright (C) 2026 Ezequiel Martino
// SPDX-License-Identifier: AGPL-3.0-only
package com.tramo.backend.user;

import com.tramo.backend.AbstractIntegrationTest;
import com.tramo.backend.project.entity.Project;
import com.tramo.backend.user.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class NoteThemeTest extends AbstractIntegrationTest {

    private void setTheme(User user, String theme) throws Exception {
        mockMvc.perform(put("/user/preferences")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("noteTheme", theme))))
                .andExpect(status().isOk());
    }

    @Test
    void editorBootstrapReturnsTheRequestersTheme() throws Exception {
        User owner = createUser("themeowner");
        User member = createUser("thememember");
        Project project = createProject(owner, "Shared", "private");
        addViewer(project, member);
        setTheme(owner, "{\"preset\":\"dracula\"}");
        setTheme(member, "{\"preset\":\"paper\"}");

        mockMvc.perform(get("/api/project/" + pid(project) + "/editor").header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").value("{\"preset\":\"dracula\"}"));
        mockMvc.perform(get("/api/project/" + pid(project) + "/editor").header("Authorization", bearer(member)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").value("{\"preset\":\"paper\"}"));
    }

    @Test
    void editorBootstrapHasNoThemeUntilOneIsSet() throws Exception {
        User owner = createUser("themenone");
        Project project = createProject(owner, "Plain", "private");

        mockMvc.perform(get("/api/project/" + pid(project) + "/editor").header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").doesNotExist());
    }

    @Test
    void publishedProjectDoesNotExposeTheOwnersTheme() throws Exception {
        User owner = createUser("themepublic");
        Project project = createProject(owner, "Published", "published");
        setTheme(owner, "{\"preset\":\"nord\"}");

        mockMvc.perform(get("/api/public/project/" + pid(project)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").doesNotExist());
    }

    @Test
    void updatingOtherPreferencesKeepsTheTheme() throws Exception {
        User user = createUser("themekeep");
        setTheme(user, "{\"preset\":\"sepia\"}");

        mockMvc.perform(put("/user/preferences")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"editorTourSeen":true}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").value("{\"preset\":\"sepia\"}"));
    }
}
