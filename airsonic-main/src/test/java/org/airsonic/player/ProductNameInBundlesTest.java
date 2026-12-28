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
package org.airsonic.player;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The texts of the web UI name the product "Airsonic-Pulse". This test finds a message that
 * still says "Airsonic" on its own.
 *
 * <p>Only the name as a word is looked for. A URL is skipped, and so are the all-lowercase and
 * all-uppercase spellings, which are identifiers (a property such as airsonic.scan.timeout, a
 * variable such as AIRSONIC_HOME, a host name, the example address in a help text).
 *
 * <p>Whatever else is allowed to keep the old name is listed below with its reason. An entry
 * that no longer matches anything fails the test, so the lists stay true.
 *
 * <p>The files are read from {@code src/main/resources}, like {@link I18nCompletenessTest} does.
 */
class ProductNameInBundlesTest {

    private static final Path I18N_DIR = Paths.get("src/main/resources/org/airsonic/player/i18n");
    private static final String PREFIX = "ResourceBundle";
    private static final String SUFFIX = ".properties";

    private static final Pattern URL = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://[^\\s\"'<>]+");
    private static final Pattern OLD_NAME = Pattern.compile("Airsonic(?!-Pulse)");

    /** Message keys that keep the old name in every language, with the reason. */
    private static final Map<String, String> KEPT_IN_EVERY_LANGUAGE = new HashMap<>();

    /**
     * language/key of messages where the name carries an ending or is the first part of a
     * hyphenated compound. Replacing it there would need someone who writes the language.
     */
    private static final Set<String> ATTACHED_FORMS = new TreeSet<>();

    static {
        KEPT_IN_EVERY_LANGUAGE.put("more.apps.text", "the name is the text of a link to the app list of the upstream project");
        KEPT_IN_EVERY_LANGUAGE.put("sonossettings.description", "names the Sonos music service, which registers as Airsonic");
        KEPT_IN_EVERY_LANGUAGE.put("sonossettings.sonoslink.success", "names the Sonos music service, which registers as Airsonic");
        KEPT_IN_EVERY_LANGUAGE.put("sonossettings.sonoslink.fail", "names the Sonos music service, which registers as Airsonic");
        KEPT_IN_EVERY_LANGUAGE.put("sonos.link.ok", "names the Sonos music service, which registers as Airsonic");

        attached("cs", "dlnasettings.description", "more.apps.title");
        attached("da", "credentialsettings.ldapauthenabledforuser", "gettingStarted.root", "helppopup.credentialsairsonic.text", "helppopup.importdb.text", "helppopup.smtpFrom.text", "sonossettings.linkMethod.anonymous.description");
        attached("de", "playersettings.technology.external_with_playlist.text", "playersettings.technology.jukebox.text");
        attached("et", "dlnasettings.description", "gettingStarted.root", "gettingStarted.step2.text", "gettingStarted.text", "more.apps.title", "playersettings.technology.external_with_playlist.text", "playersettings.technology.jukebox.text");
        attached("fi", "gettingStarted.step2.text", "gettingStarted.text");
        attached("nl", "gettingStarted.root", "helppopup.smtpFrom.text", "more.apps.title", "playersettings.technology.jukebox.text");
        attached("nn", "playersettings.technology.external_with_playlist.text", "playersettings.technology.jukebox.text");
        attached("no", "playersettings.technology.external_with_playlist.text", "playersettings.technology.jukebox.text");
        attached("sl", "gettingStarted.step2.text", "gettingStarted.text", "top.help");
    }

    private static void attached(String language, String... keys) {
        for (String key : keys) {
            ATTACHED_FORMS.add(language + "/" + key);
        }
    }

    @Test
    void baseAndEnglishBundlesNameTheProduct() throws IOException {
        Set<String> used = new TreeSet<>();
        List<String> findings = new ArrayList<>();
        findings.addAll(check("", used));
        findings.addAll(check("en", used));

        assertTrue(findings.isEmpty(), "Messages that still name the product Airsonic:\n" + String.join("\n", findings));
    }

    @Test
    void otherLanguageBundlesNameTheProduct() throws IOException {
        Set<String> used = new TreeSet<>();
        List<String> findings = new ArrayList<>();
        List<String> languages = new ArrayList<>();
        try (Stream<Path> files = Files.list(I18N_DIR)) {
            for (Path file : files.sorted().toList()) {
                String name = file.getFileName().toString();
                if (name.startsWith(PREFIX + "_") && name.endsWith(SUFFIX)) {
                    String language = name.substring(PREFIX.length() + 1, name.length() - SUFFIX.length());
                    if (!"en".equals(language)) {
                        languages.add(language);
                    }
                }
            }
        }
        assertTrue(languages.size() > 20, "Only " + languages.size() + " language bundles found in " + I18N_DIR.toAbsolutePath());
        for (String language : languages) {
            findings.addAll(check(language, used));
        }

        assertTrue(findings.isEmpty(), "Messages that still name the product Airsonic:\n" + String.join("\n", findings));

        Set<String> stale = new TreeSet<>(ATTACHED_FORMS);
        stale.removeAll(used);
        assertTrue(stale.isEmpty(), "Entries of ATTACHED_FORMS that match nothing any more: " + stale);
    }

    /** Returns one line per message of the bundle that names the old product name without being allowed to. */
    private static List<String> check(String language, Set<String> used) throws IOException {
        Path file = I18N_DIR.resolve(PREFIX + (language.isEmpty() ? "" : "_" + language) + SUFFIX);
        Properties bundle = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            bundle.load(in);
        }
        assertTrue(bundle.size() > 100, "Bundle not found or empty: " + file.toAbsolutePath());

        List<String> findings = new ArrayList<>();
        for (String key : new TreeSet<>(bundle.stringPropertyNames())) {
            if (KEPT_IN_EVERY_LANGUAGE.containsKey(key)) {
                continue;
            }
            String text = URL.matcher(bundle.getProperty(key)).replaceAll(" ");
            Matcher name = OLD_NAME.matcher(text);
            while (name.find()) {
                if (isAttached(text, name.end())) {
                    String entry = language + "/" + key;
                    if (ATTACHED_FORMS.contains(entry)) {
                        used.add(entry);
                        continue;
                    }
                }
                findings.add(file.getFileName() + ": " + key + " = " + text);
                break;
            }
        }
        return findings;
    }

    /** An ending written in Latin letters, or a hyphen that joins the name to another word. */
    private static boolean isAttached(String text, int end) {
        if (end >= text.length()) {
            return false;
        }
        char next = text.charAt(end);
        if (isLatinLetter(next)) {
            return true;
        }
        return next == '-' && end + 1 < text.length() && Character.isLetter(text.charAt(end + 1));
    }

    private static boolean isLatinLetter(char c) {
        return Character.isLetter(c) && Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN;
    }
}
