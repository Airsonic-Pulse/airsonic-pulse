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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Requests every page that can be requested without input and fails when one of them answers
 * with a server error or cannot be rendered. The pages are taken from the handler mappings, so
 * a new page is covered without being listed here.
 *
 * A mapping is requested when it answers GET, returns a view (a ModelAndView or a view name,
 * not a response body), has no variable or wildcard in its path and no required request
 * parameter. Anything left out beyond that is named in {@link #EXCLUDED} with its reason.
 *
 * The outcome of every request is written to target/page-render-sweep.txt.
 */
@SpringBootTest(properties = {
    // the test application.properties replaces the main one and leaves these out
    "spring.messages.basename=org.airsonic.player.i18n.ResourceBundle",
    "spring.thymeleaf.servlet.produce-partial-output-while-processing=false"})
@AutoConfigureMockMvc
class PageRenderSweepTest {

    /** Path pattern to the reason it is not requested. One entry per line. */
    private static final Map<String, String> EXCLUDED = new LinkedHashMap<>();

    static {
        EXCLUDED.put("/error", "answers 500 by design when requested directly; TemplateRenderTest renders it with a status");
        EXCLUDED.put("/coverArtJsp", "fails independently of Thymeleaf 3.1.5, reported: the controller parses the coverArtSize parameter without a check");
        EXCLUDED.put("/coverArtJsp.view", "fails independently of Thymeleaf 3.1.5, reported: the controller parses the coverArtSize parameter without a check");
        EXCLUDED.put("/ratingJsp", "fails independently of Thymeleaf 3.1.5, reported: the controller parses the rating parameter without a check");
        EXCLUDED.put("/ratingJsp.view", "fails independently of Thymeleaf 3.1.5, reported: the controller parses the rating parameter without a check");
        EXCLUDED.put("/sonoslink", "fails independently of Thymeleaf 3.1.5, reported: the controller puts a missing linkCode into Map.of");
        EXCLUDED.put("/sonoslink.view", "fails independently of Thymeleaf 3.1.5, reported: the controller puts a missing linkCode into Map.of");
        EXCLUDED.put("/more", "fails independently of Thymeleaf 3.1.5, reported: the controller resolves the upload folder from the first music folder and there is none");
        EXCLUDED.put("/more.view", "fails independently of Thymeleaf 3.1.5, reported: the controller resolves the upload folder from the first music folder and there is none");
    }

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
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    @WithMockUser(username = "admin", roles = {"USER", "ADMIN", "SETTINGS", "PLAYLIST", "DOWNLOAD", "UPLOAD",
        "SHARE", "COVERART", "COMMENT", "PODCAST"})
    void everyPageWithoutInputRenders() throws Exception {
        // a fresh install sends the admin from the home page to the getting started page
        this.settingsService.setGettingStartedEnabled(false);

        Map<String, HandlerMethod> candidates = new TreeMap<>();
        Map<String, Integer> leftOut = new TreeMap<>();
        int mappings = 0;

        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : this.handlerMapping.getHandlerMethods().entrySet()) {
            mappings++;
            RequestMappingInfo info = entry.getKey();
            HandlerMethod handler = entry.getValue();

            String reason = reasonToLeaveOut(info, handler);
            if (reason != null) {
                leftOut.merge(reason, 1, Integer::sum);
                continue;
            }
            boolean anyPattern = false;
            for (String pattern : patternsOf(info)) {
                if (pattern.contains("{") || pattern.contains("*")) {
                    continue;
                }
                anyPattern = true;
                candidates.put(pattern, handler);
            }
            if (!anyPattern) {
                leftOut.merge("path has a variable or a wildcard", 1, Integer::sum);
            }
        }

        Set<String> unusedExclusions = new TreeSet<>(EXCLUDED.keySet());
        List<String> report = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        int requested = 0;
        int rendered = 0;

        for (Map.Entry<String, HandlerMethod> candidate : candidates.entrySet()) {
            String path = candidate.getKey();
            String handlerName = candidate.getValue().getBeanType().getSimpleName() + "#"
                    + candidate.getValue().getMethod().getName();
            if (EXCLUDED.containsKey(path)) {
                unusedExclusions.remove(path);
                report.add("EXCLUDED   " + path + "  " + handlerName + "  " + EXCLUDED.get(path));
                continue;
            }
            requested++;
            try {
                MvcResult result = this.mockMvc.perform(get(path).accept(MediaType.TEXT_HTML)).andReturn();
                int status = result.getResponse().getStatus();
                ModelAndView mav = result.getModelAndView();
                String view = mav == null ? "-" : String.valueOf(mav.getViewName());
                String redirect = result.getResponse().getRedirectedUrl();
                if (status >= 500) {
                    failures.add(path + "  " + handlerName + "  status " + status);
                    report.add("FAILED     " + path + "  " + handlerName + "  status " + status);
                } else if (status < 300 && mav != null && redirect == null) {
                    rendered++;
                    report.add("RENDERED   " + path + "  " + handlerName + "  " + status + "  view " + view);
                } else {
                    report.add("ANSWERED   " + path + "  " + handlerName + "  " + status
                            + (redirect == null ? "" : "  redirect " + redirect) + "  view " + view);
                }
            } catch (Exception | AssertionError e) {
                String description = describe(e);
                failures.add(path + "  " + handlerName + "  " + description);
                report.add("FAILED     " + path + "  " + handlerName + "  " + description);
            }
        }

        List<String> lines = new ArrayList<>();
        lines.add("mappings found: " + mappings);
        lines.add("paths requested: " + requested);
        lines.add("pages rendered (2xx with a view): " + rendered);
        lines.add("failures: " + failures.size());
        lines.add("excluded by the list: " + (EXCLUDED.size() - unusedExclusions.size()));
        leftOut.forEach((reason, count) -> lines.add("left out, " + reason + ": " + count));
        lines.addAll(report);
        Files.createDirectories(Path.of("target"));
        Files.write(Path.of("target", "page-render-sweep.txt"), lines, StandardCharsets.UTF_8);

        assertTrue(unusedExclusions.isEmpty(), "Exclusions that match no page: " + unusedExclusions);
        assertTrue(requested > 0, "No page was requested");
        assertTrue(failures.isEmpty(), "Pages that answered with a server error or could not be rendered:\n"
                + String.join("\n", failures));
    }

    private static String reasonToLeaveOut(RequestMappingInfo info, HandlerMethod handler) {
        Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
        if (!methods.isEmpty() && !methods.contains(RequestMethod.GET)) {
            return "does not answer GET";
        }
        Class<?> returnType = handler.getMethod().getReturnType();
        if (!ModelAndView.class.isAssignableFrom(returnType) && !String.class.equals(returnType)) {
            return "does not return a view";
        }
        if (AnnotatedElementUtils.hasAnnotation(handler.getMethod(), ResponseBody.class)
                || AnnotatedElementUtils.hasAnnotation(handler.getBeanType(), ResponseBody.class)) {
            return "returns a response body";
        }
        if (!info.getParamsCondition().getExpressions().isEmpty()) {
            return "requires a request parameter";
        }
        for (MethodParameter parameter : handler.getMethodParameters()) {
            RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
            if (requestParam != null && requestParam.required()
                    && ValueConstants.DEFAULT_NONE.equals(requestParam.defaultValue())
                    && !Optional.class.equals(parameter.getParameterType())
                    && !Map.class.isAssignableFrom(parameter.getParameterType())) {
                return "requires a request parameter";
            }
        }
        return null;
    }

    private static Set<String> patternsOf(RequestMappingInfo info) {
        Set<String> patterns = new TreeSet<>();
        if (info.getPathPatternsCondition() != null) {
            info.getPathPatternsCondition().getPatterns()
                    .forEach(pattern -> patterns.add(pattern.getPatternString()));
        } else if (info.getPatternsCondition() != null) {
            patterns.addAll(info.getPatternsCondition().getPatterns());
        }
        return patterns;
    }

    /** The template engine's own message when there is one, and always the root cause. */
    private static String describe(Throwable thrown) {
        String templateMessage = null;
        Throwable root = thrown;
        Throwable current = thrown;
        while (current != null) {
            if (templateMessage == null && current.getClass().getName().startsWith("org.thymeleaf")) {
                templateMessage = current.getClass().getSimpleName() + ": " + current.getMessage();
            }
            root = current;
            current = current.getCause() == current ? null : current.getCause();
        }
        String rootMessage = root.getClass().getName() + ": " + root.getMessage();
        return templateMessage == null ? rootMessage : templateMessage + " | root cause " + rootMessage;
    }
}
