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

import org.airsonic.player.domain.User;
import org.airsonic.player.service.SecurityService;
import org.airsonic.player.service.SettingsService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The About page shows the server log, the log file path and the server details to an
 * administrator only; for anyone else the log is not even read (#468).
 */
@SpringBootTest(properties = {
    // the test application.properties replaces the main one and leaves this out
    "spring.messages.basename=org.airsonic.player.i18n.ResourceBundle"})
@AutoConfigureMockMvc
class HelpControllerTest {

    private static final String NORMAL_USER = "aboutPageUser";
    private static final String LOG_MARKER = "about-page-log-marker-468";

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

    private Path logFile;

    @BeforeEach
    void setUp() throws Exception {
        if (this.securityService.getUserByName(NORMAL_USER) == null) {
            this.securityService.createUser(new User(NORMAL_USER, null), "secret", "created by a test");
        }
        this.logFile = Paths.get(this.settingsService.getLogFile());
        Files.createDirectories(this.logFile.getParent());
        Files.write(this.logFile, List.of("2026-01-01 00:00:00.000  INFO --- " + LOG_MARKER), Charset.defaultCharset());
    }

    @Test
    @WithMockUser(username = "admin", roles = {"USER", "ADMIN"})
    void administrator_seesLogLogPathAndServerDetails() throws Exception {
        MvcResult result = this.mockMvc.perform(get("/help")).andReturn();
        String page = result.getResponse().getContentAsString();

        assertEquals(200, result.getResponse().getStatus());
        assertTrue(page.contains("Commit:"), "the version line is missing");
        assertTrue(page.contains(LOG_MARKER), "the log entries are missing");
        assertTrue(page.contains(this.logFile.toString()), "the log file path is missing");
        assertTrue(page.contains(serverDetail()), "the server details are missing");
    }

    @Test
    @WithMockUser(username = NORMAL_USER, roles = {"USER"})
    void normalUser_seesNoLogNoLogPathAndNoServerDetails() throws Exception {
        MvcResult result = this.mockMvc.perform(get("/help")).andReturn();
        String page = result.getResponse().getContentAsString();

        assertEquals(200, result.getResponse().getStatus());
        assertTrue(page.contains("Commit:"), "the version line is missing");
        assertFalse(page.contains(LOG_MARKER), "log entries are shown to a normal user");
        assertFalse(page.contains(this.logFile.toString()), "the log file path is shown to a normal user");
        assertFalse(page.contains(this.logFile.getFileName().toString()), "the log file name is shown to a normal user");
        assertFalse(page.contains(serverDetail()), "the server details are shown to a normal user");

        assertNotNull(result.getModelAndView());
        Map<?, ?> model = (Map<?, ?>) result.getModelAndView().getModel().get("model");
        assertFalse(model.containsKey("logEntries"), "the log was read for a normal user");
        assertFalse(model.containsKey("logFile"), "the log file path is in the model of a normal user");
        assertFalse(model.containsKey("serverInfo"), "the server details are in the model of a normal user");
    }

    // the locale the application's own resolver would pick for the user; setting it on the
    // request is the resolver's documented shortcut
    private String aboutPageIn(Locale locale) throws Exception {
        MvcResult result = this.mockMvc.perform(get("/help").requestAttr("airsonic.locale", locale)).andReturn();
        assertEquals(200, result.getResponse().getStatus());
        return result.getResponse().getContentAsString();
    }

    @Test
    @WithMockUser(username = "admin", roles = {"USER", "ADMIN"})
    void english_showsTheProjectNameItsLinksAndTheContactText() throws Exception {
        String page = aboutPageIn(Locale.ENGLISH);

        assertTrue(page.contains("About Airsonic-Pulse"), "the title does not name Airsonic-Pulse");
        assertTrue(page.contains("href=\"https://github.com/Airsonic-Pulse/airsonic-pulse\""), "the GitHub link is missing");
        assertTrue(page.contains(">Airsonic-Pulse on GitHub</a>"), "the GitHub link text is missing");
        assertTrue(page.contains("href=\"https://github.com/Airsonic-Pulse/airsonic-pulse/discussions\""),
                "the discussions link is missing");
        assertTrue(page.contains(">Airsonic-Pulse discussions</a>"), "the discussions link text is missing");
        assertTrue(page.contains("Airsonic-Pulse is an open source project. You can find us on our"),
                "the contact sentence is missing");
        assertTrue(page.contains(">issue tracker on GitHub</a>"), "the issue tracker link text is missing");
        assertNoRetiredPlaces(page);
    }

    @Test
    @WithMockUser(username = "admin", roles = {"USER", "ADMIN"})
    void german_fallsBackToTheEnglishContactText() throws Exception {
        String page = aboutPageIn(Locale.GERMAN);

        assertTrue(page.contains("\u00DCber Airsonic-Pulse"), "the page is not in German, or the title does not name Airsonic-Pulse");
        assertTrue(page.contains("Airsonic-Pulse is an open source project. You can find us on our"),
                "the English contact sentence is missing");
        assertNoRetiredPlaces(page);
    }

    private static void assertNoRetiredPlaces(String page) {
        String lower = page.toLowerCase(Locale.ROOT);
        assertFalse(lower.contains("freenode"), "the page still points to Freenode");
        assertFalse(lower.contains("reddit"), "the page still points to Reddit");
        assertFalse(lower.contains("airsonic.github.io"), "the page still points to the old website");
    }

    private static String serverDetail() {
        return ", java " + System.getProperty("java.version");
    }
}
