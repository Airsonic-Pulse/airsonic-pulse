package org.airsonic.player.service;

import org.airsonic.player.config.AirsonicHomeConfig;
import org.airsonic.player.domain.MediaFile;
import org.airsonic.player.domain.Player;
import org.airsonic.player.domain.Transcoding;
import org.airsonic.player.domain.VideoTranscodingSettings;
import org.airsonic.player.repository.PlayerRepository;
import org.airsonic.player.repository.TranscodingRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest
@Transactional
@EnableConfigurationProperties({AirsonicHomeConfig.class})
public class TranscodingServiceTest {

    @Autowired
    private TranscodingService transcodingService;

    @Autowired
    private SettingsService settingsService;

    @Autowired
    private PlayerRepository playerRepository;

    @Autowired
    private TranscodingRepository transcodingRepository;

    @TempDir
    private static Path tempDir;

    @BeforeAll
    public static void init() {
        System.setProperty("airsonic.home", tempDir.toString());
    }

    @Test
    public void testDeleteTranscoding() {
        // This test is to ensure that the deleteTranscoding method works correctly
        // It will be implemented in a way that it does not require any specific setup
        // and simply calls the method to verify it does not throw any exceptions.
        Player player = new Player();
        playerRepository.saveAndFlush(player);
        Transcoding transcoding = transcodingRepository.findAll().get(0);

        player.setTranscodings(new ArrayList<>(List.of(transcoding)));
        playerRepository.saveAndFlush(player);
        assertEquals(1, player.getTranscodings().size());

        transcodingService.deleteTranscoding(transcoding.getId()); // Assuming 1 is a valid transcoding ID for testing
        player = playerRepository.findById(player.getId()).orElseThrow();
        assertEquals(0, player.getTranscodings().size());

        List<Transcoding> transcodings = transcodingRepository.findByPlayersContaining(player);
        assertEquals(0, transcodings.size());
    }

    // Regression coverage for the offsetSeconds substitution path (fixes #181).
    // The %o slot drives ffmpeg's -ss argument. Prior to the fix, a Double offsetSeconds
    // was truncated to int before reaching the substitution map, silently dropping
    // sub-second precision. The path had no test coverage and the bug was latent.
    @Test
    public void testSubstitutionMapCarriesFractionalTimeOffset() {
        Map<String, String> vars = TranscodingService.generateTranscodingSubstitutionMap(
                "t", "a", "l", null, null,
                String.valueOf(12.5d),
                null, null, null, null, null, null, null, null, null, null);
        assertEquals("12.5", vars.get("%o"));
    }

    @Test
    public void testSubstitutionMapPreservesIntegerOffsetAsDecimal() {
        Map<String, String> vars = TranscodingService.generateTranscodingSubstitutionMap(
                "t", "a", "l", null, null,
                String.valueOf(12.0d),
                null, null, null, null, null, null, null, null, null, null);
        assertEquals("12.0", vars.get("%o"));
    }

    // #367: a variable without a value takes its token, and the flag in front of it, out of the
    // command. Variables with values are substituted as before.

    private static final String INPUT = "/music/in.flac";

    // every variable has a value
    private static Map<String, String> allVariables() {
        return TranscodingService.generateTranscodingSubstitutionMap(
                "Title", "Artist", "Album", "128", "flac", "30.0", "12.5", "640", "360",
                "96", "32", "1", "7", "seg7.ts", INPUT, "/tmp/out.m3u8");
    }

    private static Map<String, String> allVariablesExcept(String... placeholders) {
        Map<String, String> vars = allVariables();
        for (String placeholder : placeholders) {
            vars.put(placeholder, null);
        }
        return vars;
    }

    // the arguments after the executable, which is resolved against the transcode directory
    private List<String> arguments(String command, Map<String, String> vars) {
        List<String> built = transcodingService.transformTranscodingVariables(command, vars).command();
        return built.subList(1, built.size());
    }

    private String downsamplingCommandForIndexedTrack() {
        assertEquals("-ss %o -t %d", settingsService.getSplitOptions());
        return settingsService.getDownsamplingCommand().replace("%S", settingsService.getSplitOptions());
    }

    @Test
    public void nullDuration_defaultSplitOptionsLoseTheDurationLimitOnly() {
        assertEquals(
                List.of("-ss", "30.0", "-ss", "30.0", "-i", INPUT, "-map", "0:0", "-b:a", "128k", "-v", "0", "-f", "mp3", "-"),
                arguments(downsamplingCommandForIndexedTrack(), allVariablesExcept("%d")));
    }

    @Test
    public void nullDuration_templateCommandLosesTheDurationLimitOnly() {
        assertEquals(
                List.of("-ss", "30.0", "-i", INPUT, "-f", "mp3", "-"),
                arguments("ffmpeg -ss %o -i %s -t %d -f mp3 -", allVariablesExcept("%d")));
    }

    @Test
    public void knownDuration_isPassedAsBefore() {
        assertEquals(
                List.of("-ss", "30.0", "-t", "12.5", "-ss", "30.0", "-i", INPUT, "-map", "0:0", "-b:a", "128k", "-v", "0", "-f", "mp3", "-"),
                arguments(downsamplingCommandForIndexedTrack(), allVariables()));
        assertEquals(
                List.of("-ss", "30.0", "-i", INPUT, "-t", "12.5", "-f", "mp3", "-"),
                arguments("ffmpeg -ss %o -i %s -t %d -f mp3 -", allVariables()));
    }

    @Test
    public void durationVariable_isNullWhenNothingKnowsTheDuration() {
        assertNull(TranscodingService.durationVariable(null, new MediaFile()));
    }

    @Test
    public void durationVariable_comesFromVideoSettingsThenTheMediaFile() {
        MediaFile mediaFile = new MediaFile();
        mediaFile.setDuration(12.5);

        assertEquals("12.5", TranscodingService.durationVariable(null, mediaFile));
        assertEquals("10.0", TranscodingService.durationVariable(new VideoTranscodingSettings(640, 360, 0, 10.0), mediaFile));
    }

    @Test
    public void tokenWithoutValueAndWithoutFlag_isDroppedAlone() {
        // after another placeholder token
        assertEquals(
                List.of("-hls_segment_filename", "seg7.ts"),
                arguments("ffmpeg -hls_segment_filename %n %p", allVariablesExcept("%p")));
        // after a plain word
        assertEquals(
                List.of("-i", INPUT, "copy"),
                arguments("ffmpeg -i %s copy %p", allVariablesExcept("%p")));
        // a lone dash is the stdin/stdout marker, not a flag
        assertEquals(
                List.of("-i", INPUT, "-"),
                arguments("ffmpeg -i %s - %p", allVariablesExcept("%p")));
    }

    @Test
    public void tokenWithTwoPlaceholders_isDroppedWithItsFlagWhenOneHasNoValue() {
        assertEquals(
                List.of("-i", INPUT, "-v", "0", "-"),
                arguments("ffmpeg -i %s -s %wx%h -v 0 -", allVariablesExcept("%h")));
    }

    @Test
    public void placeholderWithSuffixOrInsideAToken_isSubstitutedAsBefore() {
        assertEquals(
                List.of("-b:a", "128k", "-s", "640x360", "-map", "0:1", "-"),
                arguments("ffmpeg -b:a %bk -s %wx%h -map 0:%i -", allVariables()));
    }

    @ParameterizedTest
    @CsvSource({
        "%b, -b:a %bk",
        "%f, -f %f",
        "%w, -s %wx%h",
        "%h, -s %wx%h",
        "%v, -b:v %vk",
        "%r, -b:a %rk",
        "%i, -map 0:%i",
        "%j, -start_number %j",
        "%n, -hls_segment_filename %n",
        "%p, -y %p"
    })
    public void variableWithoutValue_takesItsFlagAndTokenOut(String placeholder, String flagAndToken) {
        assertEquals(
                List.of("-i", INPUT, "-v", "0", "-"),
                arguments("ffmpeg -i %s " + flagAndToken + " -v 0 -", allVariablesExcept(placeholder)));
    }

    // Regression pins: with every variable set, these are the lists the builder produced before
    // #367 and must keep producing.

    @Test
    public void allVariablesSet_downsamplingCommandForIndexedTrack() {
        List<String> built = transcodingService.transformTranscodingVariables(downsamplingCommandForIndexedTrack(), allVariables()).command();

        assertEquals(settingsService.resolveTranscodeExecutable("ffmpeg", "ffmpeg"), built.get(0));
        assertEquals(
                List.of("-ss", "30.0", "-t", "12.5", "-ss", "30.0", "-i", INPUT, "-map", "0:0", "-b:a", "128k", "-v", "0", "-f", "mp3", "-"),
                built.subList(1, built.size()));
    }

    @Test
    public void allVariablesSet_hlsCommand() {
        assertEquals(
                List.of("-ss", "30.0", "-i", INPUT, "-s", "640x360", "-async", "1", "-c:v", "libx264", "-flags", "+cgop",
                        "-b:v", "96k", "-maxrate", "128k", "-preset", "superfast", "-copyts", "-b:a", "32k", "-bufsize", "256k",
                        "-map", "0:0", "-map", "0:1", "-ac", "2", "-ar", "44100", "-v", "0", "-threads", "0",
                        "-force_key_frames", "expr:gte(t,n_forced*10)", "-start_number", "7", "-hls_time", "12.5",
                        "-hls_list_size", "0", "-hls_segment_filename", "seg7.ts", "/tmp/out.m3u8"),
                arguments(settingsService.getHlsCommand(), allVariables()));
    }

    @Test
    public void allVariablesSet_lameStepWithTags() {
        assertEquals(
                List.of("-b", "128", "--tt", "Title", "--ta", "Artist", "--tl", "Album", "-S", "--resample", "44.1", "-", "-"),
                arguments("lame -b %b --tt %t --ta %a --tl %l -S --resample 44.1 - -", allVariables()));
    }
}
