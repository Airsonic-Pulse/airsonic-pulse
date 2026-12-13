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

import org.airsonic.player.domain.MediaFile;
import org.airsonic.player.service.MediaFileService;
import org.airsonic.player.service.SettingsService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import jakarta.servlet.RequestDispatcher;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Renders the home page and the error page through the real template engine. A controller
 * test that stops at the view name does not notice an expression the engine refuses to
 * evaluate; these two pages did exactly that after a Thymeleaf update, which forbids bean
 * references in fragment parameters and in th:href.
 */
@SpringBootTest(properties = {
    // the test application.properties replaces the main one and leaves these out
    "spring.messages.basename=org.airsonic.player.i18n.ResourceBundle",
    "spring.thymeleaf.servlet.produce-partial-output-while-processing=false"})
@AutoConfigureMockMvc
class TemplateRenderTest {

    @TempDir
    private static Path tempAirsonicHome;

    @BeforeAll
    static void beforeAll() {
        System.setProperty("airsonic.home", tempAirsonicHome.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SettingsService settingsService;

    @MockitoSpyBean
    private MediaFileService mediaFileService;

    @Test
    @WithMockUser(username = "admin", roles = {"USER", "ADMIN"})
    void homePageRendersWithAnAlbum() throws Exception {
        // a fresh install sends the admin to the getting started page instead
        this.settingsService.setGettingStartedEnabled(false);

        // the album tiles are the part of the page that calls back into a service
        MediaFile album = new MediaFile();
        album.setId(1);
        album.setArtist("Render Artist");
        album.setAlbumName("Render Album");
        album.setCreated(Instant.parse("2026-01-02T03:04:05Z"));
        doReturn(List.of(album)).when(this.mediaFileService).getNewestAlbums(anyInt(), anyInt(), any());

        MvcResult result = this.mockMvc.perform(get("/home").param("listType", "newest")).andReturn();

        assertNotNull(result.getModelAndView());
        assertEquals("home", result.getModelAndView().getViewName());
        assertTrue(result.getResponse().getStatus() < 500, "status " + result.getResponse().getStatus());
        assertTrue(result.getResponse().getContentAsString().contains("Render Album"),
                "the album tile was not rendered");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"USER", "ADMIN"})
    void errorPageRenders() throws Exception {
        // what the container hands to /error for a missing page, asked for by a browser
        MvcResult result = this.mockMvc
                .perform(get("/error").accept(MediaType.TEXT_HTML)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404))
                .andReturn();

        assertNotNull(result.getModelAndView());
        assertEquals("error", result.getModelAndView().getViewName());
        assertTrue(result.getResponse().getStatus() < 500, "status " + result.getResponse().getStatus());
        assertTrue(result.getResponse().getContentAsString().contains("Operating system"),
                "the error page was not rendered to the end");
    }
}
