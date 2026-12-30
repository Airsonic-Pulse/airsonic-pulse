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

import org.airsonic.player.service.SettingsService;
import org.airsonic.player.service.VersionService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The login page is open to everyone. It shows the version of the server only when an
 * administrator has switched that on in the general settings; on a server where nobody
 * touched the setting, the version is neither in the page nor in its model (#460).
 */
@SpringBootTest(properties = {
    "spring.messages.basename=org.airsonic.player.i18n.ResourceBundle",
    "spring.messages.fallback-to-system-locale=false"
})
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LoginPageVersionTest {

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
    private VersionService versionService;

    private String version() {
        String version = this.versionService.getDisplayVersion();
        assertNotNull(version);
        assertFalse(version.isBlank(), "the build has no version, so the check proves nothing");
        return version;
    }

    // runs first: nothing has written the setting yet, so this is the default
    @Test
    @Order(1)
    void defaultSettings_loginPageDoesNotContainTheVersion() throws Exception {
        String version = version();

        MvcResult result = this.mockMvc.perform(get("/login")).andReturn();
        String page = result.getResponse().getContentAsString();

        assertEquals(200, result.getResponse().getStatus());
        assertTrue(page.contains("name=\"j_username\""), "this is not the login page");
        assertFalse(page.contains(version), "the login page shows the version " + version);
        assertNotNull(result.getModelAndView());
        Map<?, ?> model = (Map<?, ?>) result.getModelAndView().getModel().get("model");
        assertFalse(model.containsValue(version), "the version is in the model of the login page");
        assertFalse(model.containsKey("displayVersion"), "the model of the login page has a version entry");
    }

    @Test
    @Order(2)
    void settingOn_loginPageContainsTheVersion() throws Exception {
        String version = version();
        this.settingsService.setShowVersionOnLogin(true);
        try {
            MvcResult result = this.mockMvc.perform(get("/login")).andReturn();
            String page = result.getResponse().getContentAsString();

            assertEquals(200, result.getResponse().getStatus());
            assertTrue(page.contains("<div class=\"detail\">" + version + "</div>"),
                    "the login page does not show the version " + version);
        } finally {
            this.settingsService.setShowVersionOnLogin(false);
        }
    }
}
