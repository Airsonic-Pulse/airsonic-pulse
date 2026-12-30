/*
 This file is part of Airsonic.

 Airsonic is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 Airsonic is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with Airsonic.  If not, see <http://www.gnu.org/licenses/>.

 Copyright 2026 (C) Airsonic Authors
 */
package org.airsonic.player.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.airsonic.player.domain.MediaFile;
import org.airsonic.player.domain.MusicFolder;
import org.airsonic.player.service.MediaFileService;
import org.airsonic.player.service.MediaFolderService;
import org.airsonic.player.util.FixtureTableGuardExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Requests that used to fail inside the server (#467): three pages called without the
 * parameter they need, the More page for a user without a music folder, and a stream
 * request for a folder. Each now gets a proper answer, and nothing is logged as an error.
 */
@SpringBootTest(properties = {
    "spring.messages.basename=org.airsonic.player.i18n.ResourceBundle",
    "spring.thymeleaf.servlet.produce-partial-output-while-processing=false"})
@AutoConfigureMockMvc
@ExtendWith(FixtureTableGuardExtension.class)
class HandlersMissingInputTest {

    private static final String ADMIN = "admin";
    private static final int UNKNOWN_ID = 987654;

    @TempDir
    private static Path tempAirsonicHome;

    @TempDir
    private static Path musicRoot;

    @BeforeAll
    static void beforeAll() {
        System.setProperty("airsonic.home", tempAirsonicHome.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MediaFolderService mediaFolderService;

    @Autowired
    private MediaFileService mediaFileService;

    private final List<Integer> createdFolderIds = new ArrayList<>();

    @AfterEach
    void removeFolders() {
        if (this.createdFolderIds.isEmpty()) {
            return;
        }
        // A folder that holds media rows is only marked as deleted, and its rows as not
        // present; expunge then removes both for good. Without it they stay in the database,
        // which every class shares when the suite runs against an external database.
        this.createdFolderIds.forEach(this.mediaFolderService::deleteMusicFolder);
        this.mediaFolderService.expunge();
        this.createdFolderIds.clear();
    }

    /** A music folder on disk with one album folder in it, visible to the admin. */
    private MusicFolder createMusicFolder() throws Exception {
        Path root = Files.createTempDirectory(musicRoot, "music");
        Files.createDirectories(root.resolve("Album"));
        Files.write(root.resolve("Album").resolve("track.mp3"), new byte[] {0});
        MusicFolder folder = new MusicFolder(root, "issue-467", MusicFolder.Type.MEDIA, true, Instant.now());
        this.mediaFolderService.createMusicFolder(folder);
        assertNotNull(folder.getId());
        this.createdFolderIds.add(folder.getId());
        return folder;
    }

    private static Map<?, ?> modelOf(MvcResult result) {
        assertNotNull(result.getModelAndView(), "no view was rendered, status " + result.getResponse().getStatus());
        return result.getModelAndView().getModel();
    }

    // ---- /coverArtJsp

    @Test
    @WithMockUser(username = ADMIN, roles = {"USER", "ADMIN"})
    void coverArtJsp_withoutSize_answers400() throws Exception {
        assertEquals(400, this.mockMvc.perform(get("/coverArtJsp")).andReturn().getResponse().getStatus());
    }

    @Test
    @WithMockUser(username = ADMIN, roles = {"USER", "ADMIN"})
    void coverArtJsp_unparsableSize_answers400() throws Exception {
        assertEquals(400, this.mockMvc.perform(get("/coverArtJsp").param("coverArtSize", "large"))
                .andReturn().getResponse().getStatus());
    }

    @Test
    @WithMockUser(username = ADMIN, roles = {"USER", "ADMIN"})
    void coverArtJsp_withSize_rendersAsBefore() throws Exception {
        MvcResult result = this.mockMvc.perform(get("/coverArtJsp").param("coverArtSize", "160").param("albumId", "5")
                .param("showZoom", "true")).andReturn();

        assertEquals(200, result.getResponse().getStatus());
        assertEquals("coverArt", result.getModelAndView().getViewName());
        assertEquals(160, modelOf(result).get("coverArtSize"));
        assertEquals("5", modelOf(result).get("albumId"));
        assertEquals(true, modelOf(result).get("showZoom"));
        assertEquals(false, modelOf(result).get("showLink"));
    }

    // ---- /ratingJsp

    @Test
    @WithMockUser(username = ADMIN, roles = {"USER", "ADMIN"})
    void ratingJsp_withoutRating_answers400() throws Exception {
        assertEquals(400, this.mockMvc.perform(get("/ratingJsp")).andReturn().getResponse().getStatus());
    }

    @Test
    @WithMockUser(username = ADMIN, roles = {"USER", "ADMIN"})
    void ratingJsp_unparsableRating_answers400() throws Exception {
        assertEquals(400, this.mockMvc.perform(get("/ratingJsp").param("rating", "3.5"))
                .andReturn().getResponse().getStatus());
    }

    @Test
    @WithMockUser(username = ADMIN, roles = {"USER", "ADMIN"})
    void ratingJsp_withRating_rendersAsBefore() throws Exception {
        MvcResult result = this.mockMvc.perform(get("/ratingJsp").param("rating", "4").param("readOnly", "true")
                .param("id", "7")).andReturn();

        assertEquals(200, result.getResponse().getStatus());
        assertEquals("rating", result.getModelAndView().getViewName());
        assertEquals(4, modelOf(result).get("rating"));
        assertEquals(true, modelOf(result).get("readOnly"));
        assertEquals("7", modelOf(result).get("id"));
    }

    // ---- /sonoslink (open without login: a Sonos app sends the user here with a link code)

    @Test
    void sonoslink_withoutLinkCode_answers400() throws Exception {
        assertEquals(400, this.mockMvc.perform(get("/sonoslink")).andReturn().getResponse().getStatus());
    }

    @Test
    void sonoslinkPost_withoutLinkCode_answers400() throws Exception {
        assertEquals(400, this.mockMvc.perform(post("/sonoslink").with(csrf()).param("j_username", ADMIN)
                .param("j_password", "x")).andReturn().getResponse().getStatus());
    }

    @Test
    void sonoslink_unknownLinkCode_rendersTheFailurePageAsBefore() throws Exception {
        MvcResult result = this.mockMvc.perform(get("/sonoslink").param("linkCode", "no-such-code")).andReturn();

        assertEquals(200, result.getResponse().getStatus());
        assertEquals("sonosLinkFailure", result.getModelAndView().getViewName());
        Map<?, ?> model = (Map<?, ?>) modelOf(result).get("model");
        assertEquals("no-such-code", model.get("linkCode"));
        assertEquals("sonos.linkcode.notfound", model.get("errorCode"));
    }

    // ---- /more

    @Test
    @WithMockUser(username = ADMIN, roles = {"USER", "ADMIN", "UPLOAD"})
    void more_userWithoutMusicFolder_rendersWithoutADefaultUploadFolder() throws Exception {
        assertTrue(this.mediaFolderService.getMusicFoldersForUser(ADMIN).isEmpty(), "the user has a music folder");

        MvcResult result = this.mockMvc.perform(get("/more")).andReturn();

        assertEquals(200, result.getResponse().getStatus());
        Map<?, ?> model = (Map<?, ?>) modelOf(result).get("model");
        assertEquals("", model.get("uploadDirectory"));
        assertTrue(result.getResponse().getContentAsString().contains("id=\"dir\" name=\"dir\" size=\"37\" value=\"\""),
                "the upload target field is missing or not empty");
    }

    @Test
    @WithMockUser(username = ADMIN, roles = {"USER", "ADMIN", "UPLOAD"})
    void more_userWithMusicFolder_rendersWithTheDefaultUploadFolderAsBefore() throws Exception {
        MusicFolder folder = createMusicFolder();

        MvcResult result = this.mockMvc.perform(get("/more")).andReturn();

        assertEquals(200, result.getResponse().getStatus());
        Map<?, ?> model = (Map<?, ?>) modelOf(result).get("model");
        assertEquals(folder.getPath().toString() + "/Incoming", model.get("uploadDirectory"));
    }

    // ---- stream with the id of a folder

    /** Status, error message, content type and body of one stream request, with every ERROR line it logged. */
    private String answerOf(String path, Integer id, String format, boolean restCredentials) throws Exception {
        ch.qos.logback.classic.Logger root = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            var request = get(path).param("id", String.valueOf(id));
            if (restCredentials) {
                request = request.param("u", ADMIN).param("p", ADMIN).param("v", "1.16.1").param("c", "test");
            }
            if (format != null) {
                request = request.param("f", format);
            }
            MockHttpServletResponse response = this.mockMvc.perform(request).andReturn().getResponse();
            List<String> errors = appender.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.ERROR))
                    .map(ILoggingEvent::getFormattedMessage).toList();
            return "status " + response.getStatus() + " | message " + response.getErrorMessage() + " | type "
                    + response.getContentType() + " | body " + response.getContentAsString() + " | errors logged " + errors;
        } finally {
            root.detachAppender(appender);
        }
    }

    private int folderId() throws Exception {
        MusicFolder folder = createMusicFolder();
        MediaFile album = this.mediaFileService.getMediaFile(Path.of("Album"), folder);
        assertNotNull(album, "the album folder was not found");
        assertTrue(album.isDirectory());
        return album.getId();
    }

    /** Both answers must be the same and log no error; returns the answer for the unknown id. */
    private String answerForUnknownAndFolderId(String path, String format, boolean restCredentials) throws Exception {
        String unknown = answerOf(path, UNKNOWN_ID, format, restCredentials);
        String folder = answerOf(path, folderId(), format, restCredentials);

        assertTrue(unknown.endsWith("errors logged []"), unknown);
        assertEquals(unknown, folder);
        return unknown;
    }

    // the REST API answers "not found" the way the protocol describes: an error response
    // with code 70, in the format the client asked for
    @Test
    void restStream_unknownAndFolderId_answerSubsonicError70_xml() throws Exception {
        String answer = answerForUnknownAndFolderId("/rest/stream", null, true);

        assertTrue(answer.startsWith("status 200 | message null | type text/xml"), answer);
        assertTrue(answer.contains("status=\"failed\""), answer);
        assertTrue(answer.contains("<error code=\"70\" message=\"Requested data was not found.\"/>"), answer);
    }

    @Test
    void restStream_unknownAndFolderId_answerSubsonicError70_json() throws Exception {
        String answer = answerForUnknownAndFolderId("/rest/stream", "json", true);

        assertTrue(answer.startsWith("status 200 | message null | type application/json"), answer);
        assertTrue(answer.contains("\"status\" : \"failed\""), answer);
        assertTrue(answer.contains("\"code\" : 70"), answer);
        assertTrue(answer.contains("\"message\" : \"Requested data was not found.\""), answer);
    }

    // the web player and other callers outside the REST API keep the plain 404
    @Test
    @WithMockUser(username = ADMIN, roles = {"USER", "ADMIN", "STREAM"})
    void stream_unknownAndFolderId_answer404() throws Exception {
        String answer = answerForUnknownAndFolderId("/stream", null, false);

        assertTrue(answer.startsWith("status 404 | message Media not found"), answer);
    }
}
