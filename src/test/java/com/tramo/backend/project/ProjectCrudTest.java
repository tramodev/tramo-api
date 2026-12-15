// Copyright (C) 2026 Ezequiel Martino
// SPDX-License-Identifier: AGPL-3.0-only
package com.tramo.backend.project;

import com.tramo.backend.AbstractIntegrationTest;
import com.tramo.backend.project.entity.Project;
import com.tramo.backend.project.repository.ProjectBookmarkRepository;
import com.tramo.backend.project.repository.ProjectVoteRepository;
import com.tramo.backend.user.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProjectCrudTest extends AbstractIntegrationTest {

    @Autowired
    ProjectVoteRepository projectVoteRepository;

    @Autowired
    ProjectBookmarkRepository projectBookmarkRepository;

    @ParameterizedTest
    @ValueSource(strings = {"title", "description"})
    void oversizedMetadataIsRejectedWithoutBreakingVersions(String field) throws Exception {
        User owner = createUser("metadatalimit");
        Project project = createProject(owner, "Original", "private", "Description", null);
        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"" + field + "\":\"" + "x".repeat(256) + "\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/project/" + pid(project)).header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Original"))
                .andExpect(jsonPath("$.description").value("Description"));
        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"" + field + "\":\"" + "x".repeat(255) + "\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/project/" + pid(project) + "/history")
                        .header("Authorization", bearer(owner))
                        .header("X-Project-Epoch", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"After rejected edit\"}"))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"%", "_", "a%b", "a_b", "a!b"})
    void exploreSearchTreatsWildcardsAsLiteralText(String query) throws Exception {
        User owner = createUser("literalquery");
        for (String title : java.util.List.of("Literal " + query, "Unrelated project")) {
            Project project = createProject(owner, title, "private", "Description", null);
            mockMvc.perform(post("/api/project/" + pid(project) + "/publish")
                            .header("Authorization", bearer(owner)))
                    .andExpect(status().isOk());
        }
        for (String sort : java.util.List.of("recent", "hot")) {
            mockMvc.perform(get("/api/public/explore").param("q", query).param("sort", sort))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.feed.length()").value(1))
                    .andExpect(jsonPath("$.feed[0].title").value("Literal " + query));
        }
    }

    @Test
    void repeatedPublishingAndProfileLoadsDoNotRepeatBadgeNotifications() throws Exception {
        User owner = createUser("badgeonce");
        Project project = createProject(owner, "Badge project", "private", "Description", null);
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/project/" + pid(project) + "/publish")
                            .header("Authorization", bearer(owner)))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/profile/stats").header("Authorization", bearer(owner)))
                    .andExpect(status().isOk());
        }
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM notification WHERE recipient_id = ? AND badge_code = 'first_publish'",
                Long.class, owner.getId())).isEqualTo(1L);
    }

    @Test
    void createRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/project")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Anon project"}"""))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void createRequiresTitle() throws Exception {
        User owner = createUser("maker");
        mockMvc.perform(post("/api/project")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"  "}"""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createRejectsPublishedVisibility() throws Exception {
        User owner = createUser("makerpub");
        mockMvc.perform(post("/api/project")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Insta","visibility":"published"}"""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createRejectsInvalidVisibility() throws Exception {
        User owner = createUser("maker2");
        mockMvc.perform(post("/api/project")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Valid","visibility":"everyone"}"""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createNormalizesTags() throws Exception {
        User owner = createUser("tagger");
        mockMvc.perform(post("/api/project")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Tagged","tags":["Java", " SQL ", "java", " "]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tags", containsInAnyOrder("java", "sql")));
    }

    @Test
    void getAllReturnsOnlyOwnProjects() throws Exception {
        User owner = createUser("mine");
        User other = createUser("theirs");
        createProject(owner, "Mine A", "private");
        createProject(owner, "Mine B", "published");
        createProject(other, "Not mine", "published");

        mockMvc.perform(get("/api/project").header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void getByIdReturnsOwnProject() throws Exception {
        User owner = createUser("reader");
        Project project = createProject(owner, "Readable", "private", "desc", "tag1");

        mockMvc.perform(get("/api/project/" + pid(project)).header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Readable"))
                .andExpect(jsonPath("$.description").value("desc"))
                .andExpect(jsonPath("$.visibility").value("private"));
    }

    @Test
    void getByIdRejectsOthersProject() throws Exception {
        User owner = createUser("owner1");
        User intruder = createUser("intruder1");
        Project project = createProject(owner, "Secret", "private");

        mockMvc.perform(get("/api/project/" + pid(project)).header("Authorization", bearer(intruder)))
                .andExpect(status().isNotFound());
    }

    @Test
    void getByIdUnknownProjectIs404() throws Exception {
        User user = createUser("seeker");
        mockMvc.perform(get("/api/project/999999").header("Authorization", bearer(user)))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateChangesOnlyProvidedFields() throws Exception {
        User owner = createUser("editor");
        Project project = createProject(owner, "Original", "private", "old desc", null);

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"new desc"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Original"))
                .andExpect(jsonPath("$.description").value("new desc"));
    }

    @Test
    void graphColorsSurviveReloadAndOtherUpdates() throws Exception {
        User owner = createUser("graphcolorsowner");
        Project project = createProject(owner, "Graph colors", "private");
        String colors = "{\"items\":{\"1\":\"blue\"},\"trails\":{\"2\":\"red\"}}";

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new tools.jackson.databind.ObjectMapper().writeValueAsString(java.util.Map.of("graphColors", colors))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.graphColors").value(colors));

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Renamed\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/project/" + pid(project)).header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.graphColors").value(colors));
    }

    @Test
    void noteThemeSurvivesReloadAndRejectsOversizedValues() throws Exception {
        User owner = createUser("notethemeowner");
        Project project = createProject(owner, "Note theme", "private");
        String theme = "{\"preset\":\"paper\",\"size\":17}";

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new tools.jackson.databind.ObjectMapper().writeValueAsString(java.util.Map.of("noteTheme", theme))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").value(theme));

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new tools.jackson.databind.ObjectMapper().writeValueAsString(java.util.Map.of("noteTheme", "x".repeat(2049)))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/project/" + pid(project)).header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteTheme").value(theme));
    }

    @Test
    void updateIgnoresBlankTitle() throws Exception {
        User owner = createUser("editor2");
        Project project = createProject(owner, "Keep me", "private");

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"   "}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Keep me"));
    }

    @Test
    void updateRejectsOthersProject() throws Exception {
        User owner = createUser("owner2");
        User intruder = createUser("intruder2");
        Project project = createProject(owner, "Untouchable", "private");

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(intruder))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Hacked"}"""))
                .andExpect(status().isNotFound());

        assertThat(projectRepository.findById(project.getId()).orElseThrow().getTitle())
                .isEqualTo("Untouchable");
    }

    @Test
    void publishMakesProjectVisibleInExplore() throws Exception {
        User owner = createUser("publisher");
        Project project = createProject(owner, "Going public", "private", "A description", null);

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"visibility":"published"}"""))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/public/explore"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feed[0].title").value("Going public"));
    }

    @Test
    void followingSortOnlyShowsFollowedAuthorsProjects() throws Exception {
        User me = createUser("followsortme");
        User followed = createUser("followsortfollowed");
        User stranger = createUser("followsortstranger");

        mockMvc.perform(post("/api/users/followsortfollowed/follow").header("Authorization", bearer(me)))
                .andExpect(status().isOk());

        createProject(followed, "From someone I follow", "published", "A description", null);
        createProject(stranger, "From a stranger", "published", "A description", null);

        mockMvc.perform(get("/api/public/explore?sort=following").header("Authorization", bearer(me)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feed.length()").value(1))
                .andExpect(jsonPath("$.feed[0].title").value("From someone I follow"));

        mockMvc.perform(get("/api/public/explore?sort=following").header("Authorization", bearer(stranger)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feed.length()").value(0));

        mockMvc.perform(get("/api/public/explore?sort=following"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feed.length()").value(0));
    }

    @Test
    void exploreSearchIgnoresTermsShorterThanThreeChars() throws Exception {
        User owner = createUser("shortsearchowner");
        for (String title : java.util.List.of("Zebra crossing", "Another thing entirely")) {
            Project project = createProject(owner, title, "private", "A description", null);
            mockMvc.perform(post("/api/project/" + pid(project) + "/publish").header("Authorization", bearer(owner)))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(get("/api/public/explore?q=z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feed.length()").value(2));

        mockMvc.perform(get("/api/public/explore?q=ze"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feed.length()").value(2));

        mockMvc.perform(get("/api/public/explore?q=zeb"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feed.length()").value(1))
                .andExpect(jsonPath("$.feed[0].title").value("Zebra crossing"));
    }

    @Test
    void deleteRemovesProjectWithTrailsItemsVotesAndBookmarks() throws Exception {
        User owner = createUser("demolisher");
        User fan = createUser("fan");
        Project project = createProject(owner, "Doomed", "published");
        long trailId = postForId(owner, "/api/project/" + pid(project) + "/trail", """
                {"title":"Doomed trail"}""");
        long itemId = postForId(owner, "/api/trail/" + trailId + "/item", """
                {"title":"Doomed item"}""");

        mockMvc.perform(post("/api/project/" + pid(project) + "/vote").header("Authorization", bearer(fan)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/project/" + pid(project) + "/bookmark").header("Authorization", bearer(fan)))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/project/" + pid(project)).header("Authorization", bearer(owner)))
                .andExpect(status().isNoContent());

        assertThat(projectRepository.findById(project.getId())).isEmpty();
        assertThat(projectVoteRepository.count()).isZero();
        assertThat(projectBookmarkRepository.count()).isZero();
        mockMvc.perform(get("/api/item/" + itemId + "/content").header("Authorization", bearer(owner)))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteKeepsForksButClearsForkReference() throws Exception {
        User owner = createUser("origin");
        User forker = createUser("forker0");
        Project source = createProject(owner, "Forkable", "published");

        String forkId = postForProjectId(forker, "/api/project/" + pid(source) + "/fork", "");

        mockMvc.perform(delete("/api/project/" + pid(source)).header("Authorization", bearer(owner)))
                .andExpect(status().isNoContent());

        Project fork = projectRepository.findById(projectIdCodec.decode(forkId)).orElseThrow();
        assertThat(fork.getForkedFrom()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deletePreservesNotesOwnedByAnotherProjectWithLegacyMemberships(boolean hasOtherMembership) throws Exception {
        User owner = createUser("legacycrossproject");
        Project source = createProject(owner, "Keep source", "private");
        Project target = createProject(owner, "Delete target", "private");
        long itemId = postForId(owner, "/api/project/" + pid(source) + "/item", "{\"title\":\"Keep note\"}");
        mockMvc.perform(put("/api/item/" + itemId + "/content").header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(contentRequest(lexicalText("Keep this content"))))
                .andExpect(status().isNoContent());
        if (hasOtherMembership) {
            long sourceTrail = postForId(owner, "/api/project/" + pid(source) + "/trail", "{\"title\":\"Keep trail\"}");
            mockMvc.perform(post("/api/trail/" + sourceTrail + "/item/" + itemId).header("Authorization", bearer(owner)))
                    .andExpect(status().isNoContent());
        }
        for (int index = 0; index < 2; index++) {
            long trailId = postForId(owner, "/api/project/" + pid(target) + "/trail", "{\"title\":\"Legacy trail\"}");
            jdbcTemplate.update("INSERT INTO trail_item (id, trail_id, item_id, order_index) "
                    + "VALUES (nextval('trail_item_seq'), ?, ?, 0)", trailId, itemId);
        }

        mockMvc.perform(delete("/api/project/" + pid(target)).header("Authorization", bearer(owner)))
                .andExpect(status().isNoContent());

        assertThat(projectRepository.findById(target.getId())).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT project_id FROM item WHERE id = ?", Long.class, itemId)).isEqualTo(source.getId());
        mockMvc.perform(get("/api/item/" + itemId + "/content").header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(lexicalText("Keep this content")));
        if (!hasOtherMembership) {
            assertThat(jdbcTemplate.queryForObject("SELECT unfiled FROM item WHERE id = ?", Boolean.class, itemId)).isTrue();
        }
    }

    @Test
    void deleteRejectsOthersProject() throws Exception {
        User owner = createUser("owner3");
        User intruder = createUser("intruder3");
        Project project = createProject(owner, "Protected", "private");

        mockMvc.perform(delete("/api/project/" + pid(project)).header("Authorization", bearer(intruder)))
                .andExpect(status().isNotFound());

        assertThat(projectRepository.findById(project.getId())).isPresent();
    }

    @Test
    void publicTagsReturnsHotTopics() throws Exception {
        User author = createUser("tagauthor");
        
        
        postForProjectId(author, "/api/project", """
                {"title":"Tagged 1","tags":["popular"]}""");
        postForProjectId(author, "/api/project", """
                {"title":"Tagged 2","tags":["popular"]}""");
        postForProjectId(author, "/api/project", """
                {"title":"Tagged 3","tags":["popular"]}""");

        mockMvc.perform(get("/api/public/tags"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tag").value("popular"));
    }

    @Test
    void followTogglesOnAndOff() throws Exception {
        User follower = createUser("followerx");
        createUser("followedx");

        mockMvc.perform(post("/api/users/followedx/follow").header("Authorization", bearer(follower)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.following").value(true));

        mockMvc.perform(post("/api/users/followedx/follow").header("Authorization", bearer(follower)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.following").value(false));
    }

    @Test
    void followersAndFollowingListsArePaginatedAndReflectRequesterState() throws Exception {
        User alice = createUser("flalice");
        User bob = createUser("flbob");
        User carol = createUser("flcarol");

        mockMvc.perform(post("/api/users/flalice/follow").header("Authorization", bearer(bob)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/users/flalice/follow").header("Authorization", bearer(carol)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/users/flbob/follow").header("Authorization", bearer(alice)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/public/users/flalice/followers?page=0&size=1").header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.hasMore").value(true));

        mockMvc.perform(get("/api/public/users/flalice/followers?page=1&size=1").header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.hasMore").value(false));

        mockMvc.perform(get("/api/public/users/flalice/following").header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].username").value("flbob"));

        mockMvc.perform(get("/api/public/users/flbob/following").header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].username").value("flalice"));

        mockMvc.perform(get("/api/public/users/flalice/followers").header("Authorization", bearer(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.username == 'flcarol')].followingByRequester").value(org.hamcrest.Matchers.contains(false)));
    }

    @Test
    void publicProfilePublishedListIsPaginated() throws Exception {
        User author = createUser("pubpubauthor");
        for (int i = 0; i < 3; i++) {
            createProject(author, "Public Pub " + i, "published");
        }

        mockMvc.perform(get("/api/public/users/pubpubauthor/published?page=0&size=2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.hasMore").value(true));

        mockMvc.perform(get("/api/public/users/pubpubauthor/published?page=1&size=2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    void publishingWithoutDescriptionIsRejected() throws Exception {
        User owner = createUser("nodescowner");
        Project project = createProject(owner, "No description yet", "private");

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"visibility":"published"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PROJECT_DESCRIPTION_REQUIRED"))
                .andExpect(jsonPath("$.message").value("Add a description before publishing"));

        mockMvc.perform(post("/api/project/" + pid(project) + "/publish").header("Authorization", bearer(owner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PROJECT_DESCRIPTION_REQUIRED"))
                .andExpect(jsonPath("$.message").value("Add a description before publishing"));

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"A real description now"}"""))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"visibility":"published"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visibility").value("published"));
    }

    @Test
    void thumbnailOnlyUpdateDoesNotBumpModifiedDate() throws Exception {
        User owner = createUser("thumbnailupdater");
        confirmPublicUpload(owner, "https://test-bucket.example.com/thumbnail/" + owner.getId() + "/a.png");
        Project project = createProject(owner, "ThumbnailProject", "private");
        java.util.Date staleDate = new java.util.Date(System.currentTimeMillis() - 60_000);
        project.setModifiedDate(staleDate);
        projectRepository.save(project);

        mockMvc.perform(put("/api/project/" + pid(project) + "/thumbnail")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"DEDICATED","imageUrl":"https://test-bucket.example.com/thumbnail/%d/a.png"}""".formatted(owner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.thumbnailImageUrl").value("https://test-bucket.example.com/thumbnail/" + owner.getId() + "/a.png"));

        assertThat(projectRepository.findById(project.getId()).orElseThrow().getModifiedDate().getTime())
                .isEqualTo(staleDate.getTime());

        mockMvc.perform(put("/api/project/" + pid(project))
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Renamed"}"""))
                .andExpect(status().isOk());

        assertThat(projectRepository.findById(project.getId()).orElseThrow().getModifiedDate())
                .isAfter(staleDate);
    }

    @Test
    void updateProfileChangesBioAndImage() throws Exception {
        User user = createUser("profileupdater");
        String imageUrl = "https://test-bucket.example.com/avatar/" + user.getId() + "/a.png";
        confirmPublicUpload(user, imageUrl);

        mockMvc.perform(put("/api/profile/me")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"bio":"New bio","imageUrl":"%s"}""".formatted(imageUrl)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bio").value("New bio"));
    }

    @Test
    void setThumbnailToGraphUsesAllTrails() throws Exception {
        User owner = createUser("thumbowner2");
        Project project = createProject(owner, "Graphed", "private", "A description", null);
        long firstTrail = postForId(owner, "/api/project/" + pid(project) + "/trail", """
                {"title":"First"}""");
        long secondTrail = postForId(owner, "/api/project/" + pid(project) + "/trail", """
                {"title":"Second"}""");
        long shared = postForId(owner, "/api/trail/" + firstTrail + "/item", """
                {"title":"Shared"}""");
        long second = postForId(owner, "/api/trail/" + secondTrail + "/item", """
                {"title":"Second note"}""");
        mockMvc.perform(post("/api/trail/" + secondTrail + "/item/" + shared)
                        .header("Authorization", bearer(owner)))
                .andExpect(status().isNoContent());

        mockMvc.perform(put("/api/project/" + pid(project) + "/thumbnail")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"GRAPH\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.thumbnailGraph.trails[0].id").value(String.valueOf(firstTrail)))
                .andExpect(jsonPath("$.thumbnailGraph.trails[1].id").value(String.valueOf(secondTrail)))
                .andExpect(jsonPath("$.thumbnailGraph.trails[1].itemIds", containsInAnyOrder(String.valueOf(shared), String.valueOf(second))))
                .andExpect(jsonPath("$.thumbnailGraph.items.length()").value(2));
    }

    @Test
    void setThumbnailToGraphRequiresATrail() throws Exception {
        User owner = createUser("thumbowner3");
        Project project = createProject(owner, "NoTrail", "private", "A description", null);

        mockMvc.perform(put("/api/project/" + pid(project) + "/thumbnail")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"GRAPH"}"""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void setThumbnailToImageRequiresAnImageUrl() throws Exception {
        User owner = createUser("thumbowner4");
        Project project = createProject(owner, "NoImage", "private", "A description", null);

        mockMvc.perform(put("/api/project/" + pid(project) + "/thumbnail")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"DEDICATED","imageUrl":"  "}"""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void setThumbnailToDedicatedImageThenNoneClearsIt() throws Exception {
        User owner = createUser("thumbowner5");
        Project project = createProject(owner, "Imaged", "private", "A description", null);
        String url = "https://test-bucket.example.com/thumbnail/" + owner.getId() + "/hash.jpg";
        confirmPublicUpload(owner, url);

        mockMvc.perform(put("/api/project/" + pid(project) + "/thumbnail")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"DEDICATED\",\"imageUrl\":\"" + url + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.thumbnailImageUrl").value(url));

        mockMvc.perform(put("/api/project/" + pid(project) + "/thumbnail")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"NONE"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.thumbnailImageUrl").value(nullValue()));
    }

    @Test
    void setThumbnailRejectsAnUnknownType() throws Exception {
        User owner = createUser("thumbowner6");
        Project project = createProject(owner, "Bad", "private", "A description", null);

        mockMvc.perform(put("/api/project/" + pid(project) + "/thumbnail")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"BANANA"}"""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void setThumbnailRequiresOwnership() throws Exception {
        User owner = createUser("thumbowner7");
        User other = createUser("thumbother7");
        Project project = createProject(owner, "Guarded", "private", "A description", null);

        mockMvc.perform(put("/api/project/" + pid(project) + "/thumbnail")
                        .header("Authorization", bearer(other))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"NONE"}"""))
                .andExpect(status().isNotFound());
    }

    @Test
    void listProjectImagesReturnsImagesReferencedByItems() throws Exception {
        User owner = createUser("imglistowner");
        Project project = createProject(owner, "WithImages", "private", "A description", null);
        long trailId = postForId(owner, "/api/project/" + pid(project) + "/trail", """
                {"title":"T"}""");
        long itemId = postForId(owner, "/api/trail/" + trailId + "/item", """
                {"title":"Illustrated"}""");
        String url = "https://test-bucket.example.com/editor-image/999999/deadbeefcafefeed.jpg";
        mockMvc.perform(put("/api/item/" + itemId + "/content")
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(contentRequest(lexicalText("see " + url + " here"))))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/project/" + pid(project) + "/images").header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].url").value(url))
                .andExpect(jsonPath("$[0].itemTitle").value("Illustrated"));
    }

    @Test
    void listProjectImagesIsEmptyWithoutImages() throws Exception {
        User owner = createUser("imglistempty");
        Project project = createProject(owner, "NoImages", "private", "A description", null);

        mockMvc.perform(get("/api/project/" + pid(project) + "/images").header("Authorization", bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void listProjectImagesRequiresOwnership() throws Exception {
        User owner = createUser("imglistowner2");
        User other = createUser("imglistother2");
        Project project = createProject(owner, "Guarded", "private", "A description", null);

        mockMvc.perform(get("/api/project/" + pid(project) + "/images").header("Authorization", bearer(other)))
                .andExpect(status().isNotFound());
    }
}
