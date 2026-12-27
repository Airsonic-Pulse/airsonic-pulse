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
package org.airsonic.player.spring;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The resolver logs what goes wrong while a request is handled and resolves nothing. A request
 * the client got wrong (a value that cannot be bound, a missing parameter) is not a server
 * error and stays out of the ERROR log; everything else keeps its ERROR line, with the
 * credentials in the URL hidden.
 */
class LoggingExceptionResolverTest {

    private final LoggingExceptionResolver resolver = new LoggingExceptionResolver();

    private ch.qos.logback.classic.Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private Level previousLevel;

    @BeforeEach
    void setUp() {
        this.logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(LoggingExceptionResolver.class);
        this.previousLevel = this.logger.getLevel();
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

    private static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rest/getAlbum");
        request.setServerName("music.example.org");
        request.setQueryString("id=notanumber&u=someone&p=secretPassword&apiKey=ap_secretKeyValue");
        return request;
    }

    @Test
    void unrelatedException_isLoggedAtErrorWithTheMaskedUrl() {
        IllegalStateException failure = new IllegalStateException("something broke");

        assertNull(this.resolver.resolveException(request(), new MockHttpServletResponse(), null, failure));

        assertEquals(1, this.appender.list.size());
        ILoggingEvent event = this.appender.list.get(0);
        assertEquals(Level.ERROR, event.getLevel());
        String message = event.getFormattedMessage();
        assertTrue(message.contains("http://music.example.org/rest/getAlbum"), message);
        assertTrue(message.contains("p=<hidden>"), message);
        assertTrue(message.contains("apiKey=<hidden>"), message);
        assertFalse(message.contains("secretPassword"), message);
        assertFalse(message.contains("ap_secretKeyValue"), message);
        assertNotNull(event.getThrowableProxy(), "the stack trace is missing");
        assertEquals(IllegalStateException.class.getName(), event.getThrowableProxy().getClassName());
    }

    @Test
    void requestsThatCannotBeBound_areNotLoggedAboveDebug() {
        List<Exception> clientMistakes = List.of(
                new TypeMismatchException("notanumber", Integer.class),
                new ServletRequestBindingException("Required int parameter 'id' with value of 'notanumber' is not a valid number"),
                new MissingServletRequestParameterException("id", "int"));

        for (Exception mistake : clientMistakes) {
            assertNull(this.resolver.resolveException(request(), new MockHttpServletResponse(), null, mistake));
        }

        assertFalse(this.appender.list.isEmpty(), "nothing was logged, so the check proves nothing");
        for (ILoggingEvent event : this.appender.list) {
            String line = event.getLevel() + ": " + event.getFormattedMessage();
            assertFalse(event.getLevel().isGreaterOrEqual(Level.INFO), "logged above DEBUG: " + line);
            assertNull(event.getThrowableProxy(), "logged with a stack trace: " + line);
            assertFalse(event.getFormattedMessage().contains("secretPassword"), line);
        }
    }
}
