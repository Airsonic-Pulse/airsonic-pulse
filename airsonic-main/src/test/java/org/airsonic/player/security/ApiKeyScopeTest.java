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
package org.airsonic.player.security;

import org.airsonic.player.repository.ApiKeyRepository;
import org.airsonic.player.service.ApiKeyService;
import org.airsonic.player.service.SettingsService;
import org.airsonic.player.spring.CacheConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * An API key is a credential for the REST API. On any other path the server takes no notice
 * of it: a request that carries one, valid or not, as a parameter or as a Bearer header, is
 * answered exactly like the same request without it.
 */
@SpringBootTest(properties = {
    "spring.messages.basename=org.airsonic.player.i18n.ResourceBundle",
    "spring.thymeleaf.servlet.produce-partial-output-while-processing=false"})
@AutoConfigureMockMvc
class ApiKeyScopeTest {

    private static final String ADMIN = "admin";
    private static final String INVENTED_KEY = "ap_invented_key_that_was_never_issued";

    @TempDir
    private static Path tempAirsonicHome;

    @BeforeAll
    static void beforeAll() {
        System.setProperty("airsonic.home", tempAirsonicHome.toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApiKeyService apiKeyService;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private SettingsService settingsService;

    @Autowired
    private javax.cache.CacheManager cacheManager;

    private String adminKey;
    private final List<Integer> createdKeyIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // a fresh install sends the admin from the home page to the getting started page
        this.settingsService.setGettingStartedEnabled(false);
        this.cacheManager.getCache(CacheConfiguration.API_KEY_GENERATION_CACHE).clear();
        ApiKeyService.GeneratedApiKey generated = this.apiKeyService.generate(ADMIN, "scope-test", null);
        this.adminKey = generated.rawKey();
        this.createdKeyIds.add(generated.persisted().getId());
    }

    @AfterEach
    void cleanUp() {
        // only the keys this class knows about; a key created through a page would stay and fail the count
        this.createdKeyIds.forEach(this.apiKeyRepository::deleteById);
        this.createdKeyIds.clear();
    }

    private static MockHttpServletRequestBuilder withKey(MockHttpServletRequestBuilder request, String key, boolean bearer) {
        return bearer ? request.header("Authorization", "Bearer " + key) : request.param("apiKey", key);
    }

    /** Everything a client can tell one answer from another by. */
    private String answerOf(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = this.mockMvc.perform(request).andReturn();
        String view = result.getModelAndView() == null ? "-" : String.valueOf(result.getModelAndView().getViewName());
        return "status " + result.getResponse().getStatus()
                + " | redirect " + result.getResponse().getRedirectedUrl()
                + " | view " + view
                + " | challenge " + result.getResponse().getHeader("WWW-Authenticate")
                + " | body " + result.getResponse().getContentAsString();
    }

    private void assertKeyIsIgnoredOn(String path, String key, boolean bearer) throws Exception {
        String withoutCredentials = answerOf(get(path));
        String withKey = answerOf(withKey(get(path), key, bearer));

        assertEquals(withoutCredentials, withKey, "the key changed the answer for " + path);
    }

    private void assertKeyPageAndGenerationIgnoreTheKey(boolean bearer) throws Exception {
        assertKeyIsIgnoredOn("/apikeySettings", this.adminKey, bearer);

        int before = this.apiKeyRepository.findByUsernameOrderByCreatedAsc(ADMIN).size();
        String withoutCredentials = answerOf(post("/apikeySettings/generate").with(csrf()).param("name", "minted"));
        String withKey = answerOf(withKey(post("/apikeySettings/generate").with(csrf()).param("name", "minted"),
                this.adminKey, bearer));

        assertEquals(before, this.apiKeyRepository.findByUsernameOrderByCreatedAsc(ADMIN).size(), "a key was created");
        assertEquals(withoutCredentials, withKey, "the key changed the answer for the key generation");
    }

    // ---- the key as a request parameter

    @Test
    void webPage_validKeyAsParameter_isAnsweredLikeNoCredentials() throws Exception {
        assertKeyIsIgnoredOn("/home", this.adminKey, false);
    }

    @Test
    void adminSettingsPage_adminKeyAsParameter_isAnsweredLikeNoCredentials() throws Exception {
        assertKeyIsIgnoredOn("/generalSettings", this.adminKey, false);
    }

    @Test
    void keySettingsPageAndGeneration_keyAsParameter_areAnsweredLikeNoCredentials() throws Exception {
        assertKeyPageAndGenerationIgnoreTheKey(false);
    }

    @Test
    void webPage_inventedKeyAsParameter_isAnsweredLikeNoCredentials() throws Exception {
        assertKeyIsIgnoredOn("/home", INVENTED_KEY, false);
    }

    // ---- the key as a Bearer header

    @Test
    void webPage_validKeyAsBearer_isAnsweredLikeNoCredentials() throws Exception {
        assertKeyIsIgnoredOn("/home", this.adminKey, true);
    }

    @Test
    void adminSettingsPage_adminKeyAsBearer_isAnsweredLikeNoCredentials() throws Exception {
        assertKeyIsIgnoredOn("/generalSettings", this.adminKey, true);
    }

    @Test
    void keySettingsPageAndGeneration_keyAsBearer_areAnsweredLikeNoCredentials() throws Exception {
        assertKeyPageAndGenerationIgnoreTheKey(true);
    }

    @Test
    void webPage_inventedKeyAsBearer_isAnsweredLikeNoCredentials() throws Exception {
        assertKeyIsIgnoredOn("/home", INVENTED_KEY, true);
    }

    // ---- unchanged: the REST API, and a browser login

    @Test
    void restPing_validKeyAsParameter_succeeds() throws Exception {
        this.mockMvc.perform(get("/rest/ping").param("v", "1.16.1").param("c", "test").param("f", "json")
                .param("apiKey", this.adminKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subsonic-response.status").value("ok"));
    }

    @Test
    void restPing_validKeyAsBearer_succeeds() throws Exception {
        this.mockMvc.perform(get("/rest/ping").param("v", "1.16.1").param("c", "test").param("f", "json")
                .header("Authorization", "Bearer " + this.adminKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subsonic-response.status").value("ok"));
    }

    @Test
    void restPing_inventedKey_gives44() throws Exception {
        this.mockMvc.perform(get("/rest/ping").param("v", "1.16.1").param("c", "test").param("f", "json")
                .param("apiKey", INVENTED_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subsonic-response.status").value("failed"))
                .andExpect(jsonPath("$.subsonic-response.error.code").value(44));
    }

    @Test
    void webPage_sessionLogin_stillRenders() throws Exception {
        MvcResult login = this.mockMvc.perform(formLogin("/login").userParameter("j_username")
                .passwordParam("j_password").user(ADMIN).password(ADMIN)).andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);
        assertNotNull(session, "the login created no session: " + login.getResponse().getStatus());

        MvcResult page = this.mockMvc.perform(get("/home").session(session)).andReturn();

        assertEquals(200, page.getResponse().getStatus());
        assertNotNull(page.getModelAndView());
        assertEquals("home", page.getModelAndView().getViewName());
    }
}
