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
import org.airsonic.player.domain.User;
import org.airsonic.player.service.MediaFileService;
import org.airsonic.player.service.SecurityService;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    "spring.thymeleaf.servlet.produce-partial-output-while-processing=false",
    // the error page must not print a stack trace even when the container supplies one
    "server.error.include-stacktrace=always"})
@AutoConfigureMockMvc
class TemplateRenderTest {

    private static final String NORMAL_USER = "errorPageUser";
    private static final String TRACE_MARKER = "error-page-trace-marker-461";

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

    @Autowired
    private SecurityService securityService;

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
    void errorPage_administrator_seesSystemRowsAndNoStackTrace() throws Exception {
        String page = renderErrorPage();

        assertTrue(page.contains("Java version"), "the Java row is missing");
        assertTrue(page.contains("Operating system"), "the operating system row is missing");
        assertTrue(page.contains("Memory"), "the memory row is missing");
        assertNoStackTrace(page);
    }

    @Test
    @WithMockUser(username = NORMAL_USER, roles = {"USER"})
    void errorPage_normalUser_seesNoSystemRowsAndNoStackTrace() throws Exception {
        if (this.securityService.getUserByName(NORMAL_USER) == null) {
            this.securityService.createUser(new User(NORMAL_USER, null), "secret", "created by a test");
        }

        String page = renderErrorPage();

        assertNoSystemRows(page);
        assertNoStackTrace(page);
    }

    @Test
    void errorPage_withoutLogin_showsNoSystemRowsAndNoStackTrace() throws Exception {
        String page = renderErrorPage();

        assertNoSystemRows(page);
        assertNoStackTrace(page);
    }

    // a request the server refuses is not a fault of the server: no "internal error", no
    // invitation to report it
    @Test
    void errorPage_requestError_saysTheRequestCouldNotBeProcessed() throws Exception {
        String page = renderErrorPage(400);

        assertFalse(page.contains("encountered an internal error"), "a 400 is presented as an internal error");
        assertFalse(page.contains("GitHub Issue"), "a 400 invites a report");
        assertTrue(page.contains("could not process this request"), "the sentence for a request error is missing");
    }

    @Test
    void errorPage_serverError_saysInternalErrorAndInvitesAReport() throws Exception {
        String page = renderErrorPage(500);

        assertTrue(page.contains("encountered an internal error"), "the internal error sentence is missing");
        assertTrue(page.contains("GitHub Issue"), "the link to the issue tracker is missing");
        assertFalse(page.contains("could not process this request"), "a 500 is presented as a request error");
    }

    // every page takes its tab title from the shared head fragment
    @Test
    void pageTitleIsTheProductName() throws Exception {
        MvcResult result = this.mockMvc.perform(get("/login")).andReturn();
        String page = result.getResponse().getContentAsString();

        assertEquals(200, result.getResponse().getStatus());
        assertTrue(page.contains("<title>Airsonic-Pulse</title>"), "the tab title is not Airsonic-Pulse");
        assertTrue(page.contains("content=\"Airsonic-Pulse: "), "the page description does not start with Airsonic-Pulse");
    }

    /** What the container hands to /error after a failed request, asked for by a browser. */
    private String renderErrorPage() throws Exception {
        return renderErrorPage(404);
    }

    private String renderErrorPage(int status) throws Exception {
        MvcResult result = this.mockMvc
                .perform(get("/error").accept(MediaType.TEXT_HTML)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, status)
                        .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException(TRACE_MARKER)))
                .andReturn();

        assertNotNull(result.getModelAndView());
        assertEquals("error", result.getModelAndView().getViewName());
        assertEquals(status, result.getResponse().getStatus());
        String page = result.getResponse().getContentAsString();
        assertTrue(page.contains("</html>"), "the error page was not rendered to the end");
        return page;
    }

    private static void assertNoSystemRows(String page) {
        assertFalse(page.contains("Java version"), "the Java row is shown");
        assertFalse(page.contains(System.getProperty("java.version")), "the Java version is shown");
        assertFalse(page.contains("Operating system"), "the operating system row is shown");
        assertFalse(page.contains(System.getProperty("os.name")), "the operating system name is shown");
        assertFalse(page.contains("Memory"), "the memory row is shown");
    }

    private static void assertNoStackTrace(String page) {
        assertFalse(page.contains("Stack trace"), "the stack trace row is shown");
        assertFalse(page.contains(TRACE_MARKER), "the exception message is shown");
        assertFalse(page.contains("IllegalStateException"), "the exception class is shown");
    }
}
