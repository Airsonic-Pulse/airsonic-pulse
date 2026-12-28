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

import org.airsonic.player.domain.MediaFile;
import org.airsonic.player.domain.MusicFolder;
import org.airsonic.player.domain.User;
import org.airsonic.player.service.JWTSecurityService;
import org.airsonic.player.service.MediaFileService;
import org.airsonic.player.service.PlayerService;
import org.airsonic.player.service.SecurityService;
import org.airsonic.player.util.FixtureTableGuardExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Links under /ext through the real security chain: a link serves what it was issued for and
 * nothing else. Two files of different length stand behind the ids 1 and 2, so a response
 * shows which file was served. Nothing here is transcoded.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(FixtureTableGuardExtension.class)
class ExtLinkValidationTest {

    @TempDir
    private static Path tempAirsonicHome;

    @BeforeAll
    static void beforeAll() {
        System.setProperty("airsonic.home", tempAirsonicHome.toString());
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JWTSecurityService jwtSecurityService;
    @Autowired
    private SecurityService securityService;
    @Autowired
    private PlayerService playerService;
    @MockitoSpyBean
    private MediaFileService mediaFileService;

    private long sizeOfFileOne;
    private long sizeOfFileTwo;
    private int player;
    private boolean guestUserExistedBefore;
    private boolean guestPlayerExistedBefore;

    @BeforeEach
    void setUp() throws Exception {
        Path medias = Paths.get("src/test/resources/MEDIAS").toAbsolutePath();
        MusicFolder folder = new MusicFolder(4711, medias, "links", MusicFolder.Type.MEDIA, true, Instant.now());
        Path one = medias.resolve("piano.mp3");
        Path two;
        try (Stream<Path> files = Files.walk(medias)) {
            two = files.filter(p -> p.toString().endsWith(".mp3") && !p.equals(one) && p.toFile().length() != one.toFile().length())
                    .sorted().findFirst().orElseThrow();
        }
        this.sizeOfFileOne = Files.size(one);
        this.sizeOfFileTwo = Files.size(two);
        doReturn(media(1, folder, medias.relativize(one).toString(), this.sizeOfFileOne, MediaFile.MediaType.MUSIC))
                .when(this.mediaFileService).getMediaFile(1);
        doReturn(media(2, folder, medias.relativize(two).toString(), this.sizeOfFileTwo, MediaFile.MediaType.MUSIC))
                .when(this.mediaFileService).getMediaFile(2);
        doReturn(media(3, folder, medias.relativize(two).toString(), this.sizeOfFileTwo, MediaFile.MediaType.VIDEO))
                .when(this.mediaFileService).getMediaFile(3);
        doReturn(media(4, folder, medias.relativize(one).toString(), this.sizeOfFileOne, MediaFile.MediaType.VIDEO))
                .when(this.mediaFileService).getMediaFile(4);

        // remember what is already there: the class removes only what it creates itself
        this.guestUserExistedBefore = this.securityService.getUserByName(User.USERNAME_GUEST) != null;
        this.guestPlayerExistedBefore = !this.playerService.getPlayersForUserAndClientId(User.USERNAME_GUEST, null).isEmpty();
        this.securityService.createGuestUserIfNotExists();
        this.player = this.playerService.getGuestPlayer("127.0.0.1").getId();
    }

    @AfterEach
    void removeWhatThisTestCreated() {
        if (!this.guestPlayerExistedBefore) {
            this.playerService.removePlayerById(this.player);
        }
        if (!this.guestUserExistedBefore) {
            this.securityService.deleteUser(User.USERNAME_GUEST, User.USERNAME_ADMIN);
        }
    }

    private static MediaFile media(int id, MusicFolder folder, String path, long size, MediaFile.MediaType type) {
        MediaFile file = new MediaFile();
        file.setId(id);
        file.setFolder(folder);
        file.setPath(path);
        file.setFormat("mp3");
        file.setFileSize(size);
        file.setMediaType(type);
        file.setTitle("file " + id);
        file.setDuration(100.0);
        file.setWidth(640);
        file.setHeight(480);
        file.setChanged(Instant.parse("2026-01-01T00:00:00Z"));
        file.setCreated(Instant.parse("2026-01-01T00:00:00Z"));
        file.setLastScanned(Instant.parse("2026-01-01T00:00:00Z"));
        file.setPresent(true);
        return file;
    }

    /** The token of a link issued for the given path and query, as the share page issues it. */
    private String tokenFor(String user, String pathAndQuery) {
        return UriComponentsBuilder.fromUriString(this.jwtSecurityService.addJWTToken(user, pathAndQuery)).build()
                .getQueryParams().getFirst(JWTSecurityService.JWT_PARAM_NAME);
    }

    private MvcResult request(String url) throws Exception {
        MvcResult result = this.mvc.perform(get(url)).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = this.mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result;
    }

    /** Refused the way the chain has always refused a link that does not fit: sent to the login page, nothing looked up. */
    private void assertRefused(String url) throws Exception {
        Mockito.clearInvocations(this.mediaFileService);
        MvcResult result = request(url);

        assertEquals(302, result.getResponse().getStatus(), "not refused: " + url.replaceAll("jwt=[^&]+", "jwt=..."));
        assertEquals("/login?error", result.getResponse().getRedirectedUrl());
        List<String> lookups = Mockito.mockingDetails(this.mediaFileService).getInvocations().stream()
                .filter(i -> "getMediaFile".equals(i.getMethod().getName())).map(Object::toString).toList();
        assertTrue(lookups.isEmpty(), "a media file was looked up for a refused request: " + lookups);
    }

    @Test
    void streamLink_servesItsOwnFileAndNoOther() throws Exception {
        String stream = "ext/stream?id=1&player=" + this.player + "&format=raw";
        String token = tokenFor(User.USERNAME_GUEST, stream);

        MvcResult own = request("/" + stream + "&jwt=" + token);
        assertEquals(200, own.getResponse().getStatus());
        assertEquals(this.sizeOfFileOne, own.getResponse().getContentAsByteArray().length);

        assertRefused("/ext/stream?id=2&player=" + this.player + "&format=raw&jwt=" + token);
        assertRefused("/" + stream + "&path=anything.mp3&jwt=" + token);
        assertRefused("/" + stream + "&playlist=1&jwt=" + token);
        assertRefused("/ext/stream?id=2&player=" + this.player + "&jwt=" + token);
    }

    @Test
    void coverArtLink_servesItsOwnIdAtAnySizeAndNoOtherId() throws Exception {
        String token = tokenFor(User.USERNAME_GUEST, "ext/coverArt.view?id=1&size=500");

        assertEquals(200, request("/ext/coverArt.view?id=1&size=500&jwt=" + token).getResponse().getStatus());
        assertEquals(200, request("/ext/coverArt.view?id=1&size=180&jwt=" + token).getResponse().getStatus());

        assertRefused("/ext/coverArt.view?id=2&size=500&jwt=" + token);
        assertRefused("/ext/coverArt.view?id=2&size=180&jwt=" + token);
    }

    @Test
    void captionsListLink_servesItsOwnIdAndNoOther() throws Exception {
        String token = tokenFor(User.USERNAME_GUEST, "ext/captions/list?id=4");

        assertEquals(200, request("/ext/captions/list?id=4&jwt=" + token).getResponse().getStatus());

        assertRefused("/ext/captions/list?id=3&jwt=" + token);
    }

    // only the playlist is requested; a segment would start a transcoder
    @Test
    void hlsPlaylistLink_servesItsOwnIdAndNoOther() throws Exception {
        String playlist = "ext/hls/hls.m3u8?id=4&player=" + this.player + "&maxBitRate=1000";
        String token = tokenFor(User.USERNAME_GUEST, playlist);

        MvcResult own = request("/" + playlist + "&jwt=" + token);
        assertEquals(200, own.getResponse().getStatus());
        assertTrue(own.getResponse().getContentAsString().startsWith("#EXTM3U"));

        assertRefused("/ext/hls/hls.m3u8?id=3&player=" + this.player + "&maxBitRate=1000&jwt=" + token);
    }

    @Test
    void linkOfAnotherKindOrNoLink_isRefused() throws Exception {
        String streamToken = tokenFor(User.USERNAME_GUEST, "ext/stream?id=1&player=" + this.player + "&format=raw");
        String shareToken = tokenFor(User.USERNAME_ANONYMOUS, "ext/share/AAAAA");

        assertRefused("/ext/coverArt.view?id=1&size=500&jwt=" + streamToken);
        assertRefused("/ext/share/BBBBB?jwt=" + shareToken);
        assertEquals(403, request("/ext/stream?id=1&player=" + this.player + "&format=raw").getResponse().getStatus());
        assertEquals(403, request("/ext/share/AAAAA").getResponse().getStatus());
    }

    // the query string reaches the comparison as the client sent it
    @Test
    void malformedEncoding_isRefusedLikeAnyOtherMismatch() throws Exception {
        String stream = "ext/stream?id=1&player=" + this.player + "&format=raw";
        String token = tokenFor(User.USERNAME_GUEST, stream);
        String malformed = "id=%zz&player=" + this.player + "&format=raw&jwt=" + token;

        Mockito.clearInvocations(this.mediaFileService);
        MvcResult result = this.mvc.perform(get("/ext/stream").param("jwt", token).with(request -> {
            request.setQueryString(malformed);
            return request;
        })).andReturn();

        assertEquals(302, result.getResponse().getStatus());
        assertEquals("/login?error", result.getResponse().getRedirectedUrl());
        assertTrue(Mockito.mockingDetails(this.mediaFileService).getInvocations().stream()
                .noneMatch(i -> "getMediaFile".equals(i.getMethod().getName())), "a media file was looked up");
    }
}
