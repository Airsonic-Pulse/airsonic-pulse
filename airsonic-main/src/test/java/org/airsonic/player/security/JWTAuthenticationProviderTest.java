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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.airsonic.player.service.JWTSecurityService;
import org.airsonic.player.service.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The token of a share, stream or cover art link gives access to what it was issued for. The
 * provider compares the requested URL, which carries the token, with the one in the token;
 * neither its log lines nor its rejection message may repeat the token (#461).
 */
class JWTAuthenticationProviderTest {

    private static final String ISSUED_FOR = "ext/stream?id=1";

    private String token;
    private JWTSecurityService jwtService;
    private JWTAuthenticationProvider provider;

    private ch.qos.logback.classic.Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private Level previousLevel;

    @BeforeEach
    void setUp() {
        String key = JWTSecurityService.generateKey();
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getJWTKey()).thenReturn(key);
        this.jwtService = new JWTSecurityService(settingsService);
        this.token = this.jwtService
                .addJWTToken("someone", UriComponentsBuilder.fromUriString(ISSUED_FOR))
                .build().getQueryParams().getFirst(JWTSecurityService.JWT_PARAM_NAME);
        assertNotNull(this.token);
        this.provider = new JWTAuthenticationProvider(key);

        this.logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(JWTAuthenticationProvider.class);
        this.previousLevel = this.logger.getLevel();
        // the lines in question are written at DEBUG
        this.logger.setLevel(Level.DEBUG);
        this.appender = new ListAppender<>();
        this.appender.start();
        this.logger.addAppender(this.appender);
    }

    @AfterEach
    void tearDown() {
        this.logger.detachAppender(this.appender);
        this.logger.setLevel(this.previousLevel);
    }

    private void assertTokenNotLogged() {
        assertFalse(this.appender.list.isEmpty(), "nothing was logged, so the check proves nothing");
        for (ILoggingEvent event : this.appender.list) {
            assertFalse(event.getFormattedMessage().contains(this.token),
                    "the token is in a log line: " + event.getFormattedMessage());
        }
    }

    @Test
    void validRequest_authenticatesAndDoesNotLogTheToken() {
        Authentication result = this.provider.authenticate(
                new JWTAuthenticationToken(null, this.token, ISSUED_FOR + "&jwt=" + this.token));

        assertNotNull(result);
        assertTrue(result.isAuthenticated());
        assertTokenNotLogged();
    }

    @Test
    void requestForAnotherPath_isRejectedWithoutLoggingTheToken() {
        InsufficientAuthenticationException rejected = assertThrows(InsufficientAuthenticationException.class,
            () -> this.provider.authenticate(
                    new JWTAuthenticationToken(null, this.token, "ext/coverArt?id=1&jwt=" + this.token)));

        assertFalse(rejected.getMessage().contains(this.token), "the token is in the message: " + rejected.getMessage());
        assertTokenNotLogged();
    }

    // ---- what a link may be used for: the path and the parameters it was issued with

    private String issue(String pathAndQuery) {
        String issued = this.jwtService.addJWTToken("someone", UriComponentsBuilder.fromUriString(pathAndQuery))
                .build().getQueryParams().getFirst(JWTSecurityService.JWT_PARAM_NAME);
        assertNotNull(issued);
        return issued;
    }

    /** The request as a client sends it: the given path and query with the token appended. */
    private Authentication use(String issuedFor, String requested) {
        String issued = issue(issuedFor);
        return this.provider.authenticate(new JWTAuthenticationToken(null, issued,
                requested + (requested.contains("?") ? "&" : "?") + "jwt=" + issued));
    }

    private void assertAccepted(String issuedFor, String requested) {
        Authentication result = use(issuedFor, requested);
        assertNotNull(result, "refused: issued for " + issuedFor + ", requested " + requested);
        assertTrue(result.isAuthenticated(), "refused: issued for " + issuedFor + ", requested " + requested);
    }

    private void assertRefused(String issuedFor, String requested) {
        assertThrows(InsufficientAuthenticationException.class, () -> use(issuedFor, requested),
                "accepted: issued for " + issuedFor + ", requested " + requested);
    }

    @Test
    void everyIssuedLinkShape_isAcceptedExactlyAsIssued() {
        for (String link : List.of(
                "ext/share/AbCdE",
                "ext/stream?id=1&player=2&format=raw",
                "ext/hls/hls.m3u8?id=1&player=2&maxBitRate=200&maxBitRate=300&maxBitRate=1000&maxBitRate=5000",
                "ext/captions/list?id=1",
                "ext/coverArt.view?id=1&size=500",
                "ext/hls/hls.m3u8?id=1&player=2&maxBitRate=1000@640x480",
                "ext/hls/segment/segment.ts?id=1&hls=true&segmentIndex=3&player=2&duration=10&maxBitRate=1000&size=640x480",
                "ext/captions?id=1&captionId=embedded0",
                "ext/stream?player=2&id=1&suffix=.mp3",
                "ext/stream?player=2",
                "ext/stream?player=2&suffix=.mp3",
                "ext/coverArt.view?id=1",
                "ext/hls/hls.m3u8?id=1&player=2",
                "ext/stream?player=2&id=1",
                "ext/stream?id=1&player=2",
                "ext/coverArt.view?id=al-7&size=600",
                "ext/coverArt.view?id=ar-7&size=300")) {
            assertAccepted(link, link);
        }
    }

    // the web service token is issued for, and later presented with, the path of the SOAP
    // request itself, which has no query string; it is not passed as a jwt parameter
    @Test
    void sonosWebServiceToken_isAcceptedForTheSamePath() {
        String issued = issue("ws/Sonos?null");

        Authentication result = this.provider.authenticate(new JWTAuthenticationToken(null, issued, "ws/Sonos?null"));

        assertNotNull(result);
        assertTrue(result.isAuthenticated());
    }

    @Test
    void coverArtSize_mayDifferOrBeAdded() {
        assertAccepted("ext/coverArt.view?id=1&size=500", "ext/coverArt.view?id=1&size=180");
        assertAccepted("ext/coverArt.view?id=1", "ext/coverArt.view?id=1&size=300");
        assertAccepted("ext/coverArt?id=1&size=500", "ext/coverArt?id=1&size=1000");
    }

    @Test
    void requestOnlyModifier_isAccepted() {
        assertAccepted("ext/stream?id=1&player=2", "ext/stream?id=1&player=2&timeOffset=30");
        assertAccepted("ext/stream?id=1&player=2", "ext/stream?id=1&player=2&maxBitRate=128&format=mp3");
    }

    @Test
    void encodedValue_isComparedDecoded() {
        assertAccepted("ext/hls/hls.m3u8?id=1&player=2&maxBitRate=1000@640x480",
                "ext/hls/hls.m3u8?id=1&player=2&maxBitRate=1000%40640x480");
        assertAccepted("ext/captions?id=1&captionId=my caption", "ext/captions?id=1&captionId=my%20caption");
    }

    @Test
    void linkForOneId_isRefusedForAnotherId() {
        assertRefused("ext/stream?id=1&player=2&format=raw", "ext/stream?id=2&player=2&format=raw");
        assertRefused("ext/coverArt.view?id=1&size=500", "ext/coverArt.view?id=2&size=500");
        assertRefused("ext/captions?id=1&captionId=embedded0", "ext/captions?id=2&captionId=embedded0");
        assertRefused("ext/captions/list?id=1", "ext/captions/list?id=2");
        assertRefused("ext/hls/hls.m3u8?id=1&player=2&maxBitRate=1000", "ext/hls/hls.m3u8?id=2&player=2&maxBitRate=1000");
        assertRefused("ext/hls/segment/segment.ts?id=1&hls=true&segmentIndex=3&player=2&duration=10&maxBitRate=1000&size=640x480",
                "ext/hls/segment/segment.ts?id=2&hls=true&segmentIndex=3&player=2&duration=10&maxBitRate=1000&size=640x480");
    }

    @Test
    void addedPathOrPlaylist_isRefused() {
        assertRefused("ext/stream?id=1&player=2&format=raw", "ext/stream?id=1&player=2&format=raw&path=some/file.mp3");
        assertRefused("ext/stream?id=1&player=2&format=raw", "ext/stream?id=1&player=2&format=raw&playlist=4");
    }

    @Test
    void parameterOfTheLinkLeftOut_isRefused() {
        assertRefused("ext/stream?id=1&player=2", "ext/stream?player=2");
        assertRefused("ext/captions?id=1&captionId=embedded0", "ext/captions?id=1");
    }

    @Test
    void modifierOfTheLinkLeftOutOrChanged_isRefused() {
        assertRefused("ext/stream?id=1&player=2&format=raw", "ext/stream?id=1&player=2");
        assertRefused("ext/stream?id=1&player=2&format=raw", "ext/stream?id=1&player=2&format=mp3");
    }

    // the server-side playlist link names a player and no file: it plays that player's queue
    @Test
    void linkWithoutAnId_refusesAnAddedIdPathOrPlaylist() {
        assertRefused("ext/stream?player=2", "ext/stream?player=2&id=1");
        assertRefused("ext/stream?player=2&suffix=.mp3", "ext/stream?player=2&suffix=.mp3&path=some/file.mp3");
        assertRefused("ext/stream?player=2", "ext/stream?player=2&playlist=4");
        assertRefused("ext/coverArt.view?id=1", "ext/coverArt.view?id=1&player=2");
        assertRefused("ext/captions/list?id=1", "ext/captions/list?id=1&captionId=embedded0");
    }

    @Test
    void coverArtWithAnotherSizeAndAnotherId_isRefused() {
        assertRefused("ext/coverArt.view?id=1&size=500", "ext/coverArt.view?id=2&size=180");
        // outside cover art the size of the link counts
        assertRefused("ext/hls/segment/segment.ts?id=1&hls=true&segmentIndex=3&player=2&duration=10&maxBitRate=1000&size=640x480",
                "ext/hls/segment/segment.ts?id=1&hls=true&segmentIndex=3&player=2&duration=10&maxBitRate=1000&size=1920x1080");
    }

    @Test
    void unknownExtraParameter_isRefused() {
        assertRefused("ext/stream?id=1&player=2", "ext/stream?id=1&player=2&anything=1");
        assertRefused("ext/coverArt.view?id=1&size=500", "ext/coverArt.view?id=1&size=500&ID=2");
    }

    @Test
    void repeatedParameter_isComparedAsAWholeList() {
        assertRefused("ext/hls/hls.m3u8?id=1&player=2&maxBitRate=200&maxBitRate=300",
                "ext/hls/hls.m3u8?id=1&player=2&maxBitRate=200&maxBitRate=5000");
        assertRefused("ext/hls/hls.m3u8?id=1&player=2&maxBitRate=200&maxBitRate=300",
                "ext/hls/hls.m3u8?id=1&player=2&maxBitRate=200");
        assertRefused("ext/stream?id=1&player=2", "ext/stream?id=1&id=2&player=2");
    }

    // a value that cannot be decoded is simply not the value of the link: refused like any
    // other mismatch, without a warning and a stack trace in the log for each such request
    @Test
    void malformedEncoding_isRefusedWithoutAnError() {
        assertRefused("ext/stream?id=1&player=2", "ext/stream?id=%zz&player=2");
        assertRefused("ext/stream?id=1&player=2", "ext/stream?id=1&player=2&format=%");
        assertRefused("ext/stream?id=1&player=2", "ext/stream?id=1&player=2&%zz=1");

        for (ILoggingEvent event : this.appender.list) {
            assertFalse(event.getLevel().isGreaterOrEqual(Level.WARN),
                    "logged at " + event.getLevel() + ": " + event.getFormattedMessage());
            assertTrue(event.getThrowableProxy() == null, "logged with a stack trace: " + event.getFormattedMessage());
        }
    }
}
