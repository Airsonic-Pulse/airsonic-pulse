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

 Copyright 2023 (C) Y.Tory

 */
package org.airsonic.player.service;

import com.sun.net.httpserver.HttpServer;
import org.airsonic.player.domain.Version;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("EmbeddedTestCategory")
@ExtendWith(MockitoExtension.class)
public class VersionServiceTest {

    private MockedStatic<PropertiesLoaderUtils> propertiesLoaderUtilsMockedStatic;

    private final String VERSION = "10.6.2-SNAPSHOT";
    private final String COMMIT = "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0";
    private final String TIMESTAMP = "20230509140255";
    private final String NAME = "Airsonic Main";

    @BeforeEach
    public void setUp() throws Exception {
        propertiesLoaderUtilsMockedStatic = Mockito.mockStatic(PropertiesLoaderUtils.class);
        Properties properties = new Properties();
        properties.put("version", VERSION);
        properties.put("revision", COMMIT);
        properties.put("timestamp", TIMESTAMP);
        properties.put("name", NAME);
        properties.put("projectUrl", "https://github.com/Airsonic-Pulse/airsonic-pulse");
        propertiesLoaderUtilsMockedStatic.when(() -> PropertiesLoaderUtils.loadAllProperties("build.properties")).thenReturn(properties);
    }

    @AfterEach
    public void tearDown() throws Exception {
        propertiesLoaderUtilsMockedStatic.close();
    }

    @Test
    public void testGetVersion() throws Exception {
        VersionService versionService = new VersionService();
        Version version = versionService.getLocalVersion();
        assertNotNull(versionService.getLocalVersion());
        assertEquals(10, version.getMajor());
        assertEquals(6, version.getMinor());
    }

    @Test
    public void testGetLocalBuildDate() throws Exception {
        VersionService versionService = new VersionService();
        assertEquals(1683640975000L, versionService.getLocalBuildDate().toEpochMilli());
    }

    @Test
    public void testGetLocalBuildNumber() throws Exception {
        VersionService versionService = new VersionService();
        assertEquals(COMMIT, versionService.getLocalBuildNumber());
    }

    @Test
    public void testIsNewFinalVersionAvailable() throws Exception {
        VersionService versionService = new VersionService();
        versionService.setLatestFinalVersion(new Version("11.0.0"));
        assertTrue(versionService.isNewFinalVersionAvailable());
    }

    @Test
    public void testIsNewBetaVersionAvailable() throws Exception {
        VersionService versionService = new VersionService();
        versionService.setLatestBetaVersion(new Version("11.0.0-SNAPSHOT"));
        assertTrue(versionService.isNewBetaVersionAvailable());
    }

    @Test
    public void testGetDisplayVersion_snapshot() throws Exception {
        VersionService versionService = new VersionService();
        // Setup loads VERSION = "10.6.2-SNAPSHOT", TIMESTAMP = "20230509140255"
        assertEquals("10.6.2-SNAPSHOT.20230509140255", versionService.getDisplayVersion());
    }

    @Test
    public void testFormatDisplayVersion_snapshot() {
        assertEquals("13.1.0-SNAPSHOT.20260506131100",
                VersionService.formatDisplayVersion("13.1.0-SNAPSHOT", "20260506131100"));
    }

    @Test
    public void testFormatDisplayVersion_finalRelease() {
        assertEquals("13.0.0 (build 20260429190445)",
                VersionService.formatDisplayVersion("13.0.0", "20260429190445"));
    }

    @Test
    public void testFormatDisplayVersion_nullVersion() {
        assertEquals("", VersionService.formatDisplayVersion(null, "20260506131100"));
    }

    @Test
    public void testFormatDisplayVersion_nullTimestamp() {
        assertEquals("13.0.0", VersionService.formatDisplayVersion("13.0.0", null));
    }

    /**
     * The check for a newer release talks to GitHub through Apache HttpClient 5. This test
     * sends that same request to a server inside the test, so the client library and the
     * core library it is built on are really loaded and used together. The server compresses
     * its answer, as GitHub does: reading a compressed answer is where the two libraries last
     * failed to fit. A pair of versions that do not fit fails here, at build time, and not on
     * the About page of a running server.
     */
    @Test
    public void latestVersionCheck_readsTheReleaseListThroughTheHttpClient() throws Exception {
        String releases = """
                [
                  {"tag_name": "99.2.0-rc.1", "target_commitish": "main", "draft": false, "prerelease": true,
                   "html_url": "http://localhost/rc", "created_at": "2026-02-01T10:00:00Z",
                   "published_at": "2026-02-01T11:00:00Z", "assets": []},
                  {"tag_name": "99.1.0", "target_commitish": "main", "draft": false, "prerelease": false,
                   "html_url": "http://localhost/final", "created_at": "2026-01-01T10:00:00Z",
                   "published_at": "2026-01-01T11:00:00Z", "assets": []}
                ]""";
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/releases", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String acceptEncoding = String.valueOf(exchange.getRequestHeaders().getFirst("Accept-Encoding"));
            requests.add(query + " | " + exchange.getRequestHeaders().getFirst("User-Agent") + " | " + acceptEncoding);
            byte[] body = (query != null && query.endsWith("&page=1") ? releases : "[]").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            // GitHub compresses its answers when the client offers it, and the client does
            if (acceptEncoding.contains("gzip")) {
                ByteArrayOutputStream compressed = new ByteArrayOutputStream();
                try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
                    gzip.write(body);
                }
                body = compressed.toByteArray();
                exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            }
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            VersionService versionService = new VersionService();
            ReflectionTestUtils.setField(versionService, "versionUrl",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/releases");

            Version latestFinal = versionService.getLatestFinalVersion();
            Version latestBeta = versionService.getLatestBetaVersion();

            assertEquals(2, requests.size(), "requests received by the stub: " + requests);
            assertTrue(requests.get(0).startsWith("per_page=100&page=1 "), requests.get(0));
            assertTrue(requests.get(0).contains("Airsonic/"), "the user agent of the version check is missing: " + requests.get(0));
            assertTrue(requests.get(0).contains("gzip"), "the client did not offer compression, so that path was not used: " + requests.get(0));
            assertNotNull(latestFinal, "no final release was read from the stub");
            assertEquals(99, latestFinal.getMajor());
            assertEquals(1, latestFinal.getMinor());
            assertNotNull(latestBeta, "no release at all was read from the stub");
            assertEquals(2, latestBeta.getMinor());
        } finally {
            server.stop(0);
        }
    }
}
