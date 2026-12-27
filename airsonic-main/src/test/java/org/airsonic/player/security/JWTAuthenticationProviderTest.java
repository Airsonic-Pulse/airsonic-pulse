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
    private JWTAuthenticationProvider provider;

    private ch.qos.logback.classic.Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private Level previousLevel;

    @BeforeEach
    void setUp() {
        String key = JWTSecurityService.generateKey();
        SettingsService settingsService = mock(SettingsService.class);
        when(settingsService.getJWTKey()).thenReturn(key);
        this.token = new JWTSecurityService(settingsService)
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
}
