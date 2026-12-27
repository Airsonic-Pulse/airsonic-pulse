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
package org.airsonic.player.api;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import jakarta.servlet.RequestDispatcher;

import java.nio.file.Path;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A request the REST API cannot bind (a value that is not a number, a missing parameter) is
 * answered in the Subsonic envelope like every other REST error, not with the container's
 * error response, and the answer does not repeat what the client sent (#461).
 */
@SpringBootTest
@AutoConfigureMockMvc
class RestErrorResponseTest {

    private static final String USER = "admin";
    private static final String PASSWORD = "admin";
    private static final String API_VERSION = "1.16.1";
    private static final String BAD_VALUE = "notanumber461";

    @TempDir
    private static Path tempAirsonicHome;

    @BeforeAll
    static void beforeAll() {
        System.setProperty("airsonic.home", tempAirsonicHome.toString());
    }

    @Autowired
    private MockMvc mvc;

    private static MockHttpServletRequestBuilder rest(String endpoint) {
        return get(endpoint)
                .param("u", USER)
                .param("p", PASSWORD)
                .param("v", API_VERSION)
                .param("c", "restErrorResponseTest");
    }

    // stream declares id as a number, so the framework converts it before the handler runs
    @Test
    void convertedParameter_nonNumeric_json() throws Exception {
        this.mvc.perform(rest("/rest/stream").param("id", BAD_VALUE).param("f", "json"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.subsonic-response.status").value("failed"))
                .andExpect(jsonPath("$.subsonic-response.error.code").value(0));
    }

    @Test
    void convertedParameter_nonNumeric_xml() throws Exception {
        this.mvc.perform(rest("/rest/stream").param("id", BAD_VALUE))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_XML))
                .andExpect(content().string(containsString("<subsonic-response")))
                .andExpect(content().string(containsString("status=\"failed\"")))
                .andExpect(content().string(containsString("code=\"0\"")));
    }

    // getAlbum reads id itself, through ServletRequestUtils
    @Test
    void handParsedParameter_nonNumeric_json() throws Exception {
        this.mvc.perform(rest("/rest/getAlbum").param("id", BAD_VALUE).param("f", "json"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.subsonic-response.status").value("failed"))
                .andExpect(jsonPath("$.subsonic-response.error.code").value(0));
    }

    @Test
    void handParsedParameter_nonNumeric_xml() throws Exception {
        this.mvc.perform(rest("/rest/getAlbum").param("id", BAD_VALUE))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_XML))
                .andExpect(content().string(containsString("<subsonic-response")))
                .andExpect(content().string(containsString("status=\"failed\"")))
                .andExpect(content().string(containsString("code=\"0\"")));
    }

    @Test
    void errorMessage_namesTheParameterAndNeverTheValue() throws Exception {
        MvcResult converted = this.mvc.perform(rest("/rest/stream").param("id", BAD_VALUE).param("f", "json"))
                .andExpect(jsonPath("$.subsonic-response.error.message").value(containsString("(id)")))
                .andReturn();
        MvcResult handParsed = this.mvc.perform(rest("/rest/getAlbum").param("id", BAD_VALUE).param("f", "json"))
                .andExpect(jsonPath("$.subsonic-response.error.message").exists())
                .andReturn();

        for (MvcResult result : new MvcResult[] {converted, handParsed}) {
            String body = result.getResponse().getContentAsString();
            assertFalse(body.contains(BAD_VALUE), "the submitted value is repeated: " + body);
            assertFalse(body.contains("Exception"), "an exception class is named: " + body);
            assertFalse(body.contains("\tat "), "a stack trace is included: " + body);
            assertFalse(body.contains("trace"), "a trace field is included: " + body);
        }
    }

    @Test
    void missingParameter_stillAnswersWithCode10() throws Exception {
        this.mvc.perform(rest("/rest/getAlbum").param("f", "json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subsonic-response.status").value("failed"))
                .andExpect(jsonPath("$.subsonic-response.error.code").value(10))
                .andExpect(jsonPath("$.subsonic-response.error.message").value(containsString("(id)")));
    }

    // what the container hands to /error after a failure, asked for by a client that wants JSON
    @Test
    void containerErrorResponse_hasNoStackTrace() throws Exception {
        MvcResult result = this.mvc.perform(get("/error").accept(MediaType.APPLICATION_JSON)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
                        .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("probe")))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(content().string(not(containsString("IllegalStateException"))))
                .andReturn();

        assertEquals(500, result.getResponse().getStatus());
        assertTrue(result.getResponse().getContentAsString().contains("\"error\""));
    }

    // A request the client got wrong is the client's problem, not a server error: it must
    // not fill the log with ERROR lines and stack traces.
    @Test
    void convertedParameter_nonNumeric_isNotLoggedAsAnError() throws Exception {
        assertNothingAboveInfo(logEventsOf(rest("/rest/stream").param("id", BAD_VALUE).param("f", "json")));
    }

    @Test
    void handParsedParameter_nonNumeric_isNotLoggedAsAnError() throws Exception {
        assertNothingAboveInfo(logEventsOf(rest("/rest/getAlbum").param("id", BAD_VALUE).param("f", "json")));
    }

    @Test
    void missingParameter_isNotLoggedAsAnError() throws Exception {
        assertNothingAboveInfo(logEventsOf(rest("/rest/getAlbum").param("f", "json")));
    }

    /** Everything logged on this thread, at any level and by any logger, while the request runs. */
    private List<ILoggingEvent> logEventsOf(MockHttpServletRequestBuilder request) throws Exception {
        // the first legacy-auth request of a user and client logs a deprecation warning: get it out of the way
        this.mvc.perform(rest("/rest/ping")).andExpect(status().isOk());

        ch.qos.logback.classic.Logger root = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            this.mvc.perform(request).andExpect(status().isOk());
        } finally {
            root.detachAppender(appender);
        }
        String thread = Thread.currentThread().getName();
        List<ILoggingEvent> events = appender.list.stream().filter(e -> thread.equals(e.getThreadName())).toList();
        assertFalse(events.isEmpty(), "nothing was logged, so the check proves nothing");
        return events;
    }

    private static void assertNothingAboveInfo(List<ILoggingEvent> events) {
        for (ILoggingEvent event : events) {
            String line = event.getLevel() + " " + event.getLoggerName() + ": " + event.getFormattedMessage();
            assertFalse(event.getLevel().isGreaterOrEqual(Level.WARN), "logged at WARN or ERROR: " + line);
            if (event.getLevel().isGreaterOrEqual(Level.INFO)) {
                assertTrue(event.getThrowableProxy() == null, "stack trace above DEBUG: " + line);
            }
            assertFalse(event.getFormattedMessage().contains(BAD_VALUE) && event.getLevel().isGreaterOrEqual(Level.INFO),
                    "the submitted value is logged above DEBUG: " + line);
        }
    }
}
