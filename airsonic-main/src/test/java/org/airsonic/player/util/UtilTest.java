
package org.airsonic.player.util;

import org.airsonic.player.domain.MediaLibraryStatistics;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class UtilTest {

    @Test
    public void objectToStringMapNull() {
        MediaLibraryStatistics statistics = null;
        Map<String, String> stringStringMap = Util.objectToStringMap(statistics);
        assertNull(stringStringMap);
    }

    @Test
    public void objectToStringMap() {
        MediaLibraryStatistics statistics = new MediaLibraryStatistics();
        statistics.incrementAlbums(5);
        statistics.incrementSongs(4);
        statistics.incrementArtists(910823);
        statistics.incrementTotalDurationInSeconds(30);
        statistics.incrementTotalLengthInBytes(2930491082L);
        Map<String, String> stringStringMap = Util.objectToStringMap(statistics);
        assertEquals("5", stringStringMap.get("albumCount"));
        assertEquals("4", stringStringMap.get("songCount"));
        assertEquals("910823", stringStringMap.get("artistCount"));
        assertEquals("30.0", stringStringMap.get("totalDurationInSeconds"));
        assertEquals("2930491082", stringStringMap.get("totalLengthInBytes"));
        assertEquals(statistics.getScanDate().getEpochSecond() + "." + StringUtils.leftPad(String.valueOf(statistics.getScanDate().getNano()), 9, "0"), stringStringMap.get("scanDate"));
    }

    @Test
    public void stringMapToObject() {
        Map<String, String> stringStringMap = new HashMap<>();
        stringStringMap.put("albumCount", "5");
        stringStringMap.put("songCount", "4");
        stringStringMap.put("artistCount", "910823");
        stringStringMap.put("totalDurationInSeconds", "30");
        stringStringMap.put("totalLengthInBytes", "2930491082");
        stringStringMap.put("scanDate", "1568350960.725");
        MediaLibraryStatistics statistics = Util.stringMapToObject(MediaLibraryStatistics.class, stringStringMap);
        assertEquals(5, statistics.getAlbumCount());
        assertEquals(4, statistics.getSongCount());
        assertEquals(910823, statistics.getArtistCount());
        assertEquals(30.0, statistics.getTotalDurationInSeconds(), 0.0001);
        assertEquals(2930491082L, statistics.getTotalLengthInBytes());
        assertEquals(Instant.ofEpochMilli(1568350960725L), statistics.getScanDate());
    }

    @Test
    public void stringMapToObjectWithExtraneousData() {
        Map<String, String> stringStringMap = new HashMap<>();
        stringStringMap.put("albumCount", "5");
        stringStringMap.put("songCount", "4");
        stringStringMap.put("artistCount", "910823");
        stringStringMap.put("totalDurationInSeconds", "30");
        stringStringMap.put("totalLengthInBytes", "2930491082");
        stringStringMap.put("scanDate", "1568350960.725");
        stringStringMap.put("extraneousData", "nothingHereToLookAt");
        MediaLibraryStatistics statistics = Util.stringMapToObject(MediaLibraryStatistics.class, stringStringMap);
        assertEquals(5, statistics.getAlbumCount());
        assertEquals(4, statistics.getSongCount());
        assertEquals(910823, statistics.getArtistCount());
        assertEquals(30.0, statistics.getTotalDurationInSeconds(), 0.0001);
        assertEquals(2930491082L, statistics.getTotalLengthInBytes());
        assertEquals(Instant.ofEpochMilli(1568350960725L), statistics.getScanDate());
    }

    @Test
    public void stringMapToObjectWithNoData() {
        Map<String, String> stringStringMap = new HashMap<>();
        MediaLibraryStatistics statistics = Util.stringMapToObject(MediaLibraryStatistics.class, stringStringMap);
        assertNotNull(statistics);
    }

    // subList carries @UnmodifiableResult: a read-only view of the requested window (#380)
    @SuppressWarnings("ImmutableListMutation") // the rejected add is the assertion
    @Test
    public void subListIsAnUnmodifiableViewOfTheWindow() {
        List<String> source = new ArrayList<>(List.of("a", "b", "c", "d", "e"));

        List<String> window = Util.subList(source, 1, 3);
        assertEquals(List.of("b", "c", "d"), window);
        assertThrows(UnsupportedOperationException.class, () -> window.add("x"));
        assertEquals(5, source.size());

        // offset and length are clamped to the list
        assertEquals(List.of("e"), Util.subList(source, 4, 10));
        List<String> beyond = Util.subList(source, 9, 3);
        assertTrue(beyond.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> beyond.add("x"));

        // still a view: a change to an element of the backing list shows through
        source.set(1, "B");
        assertEquals(List.of("B", "c", "d"), window);
    }

    private static MockHttpServletRequest requestFor(String path, String queryString) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setServerName("music.example.org");
        request.setQueryString(queryString);
        return request;
    }

    // an API key in the query string is a credential like p, t and s (#461)
    @Test
    public void anonymizedUrlHidesTheApiKey() {
        String url = Util.getAnonymizedURLForRequest(
                requestFor("/rest/stream", "id=42&apiKey=ap_secretKeyValue&c=client"));

        assertFalse(url.contains("ap_secretKeyValue"), url);
        assertTrue(url.contains("apiKey=<hidden>"), url);
    }

    // the token of a share, stream or cover art link gives access to what it was issued for
    @Test
    public void anonymizedUrlHidesTheJwt() {
        String url = Util.getAnonymizedURLForRequest(
                requestFor("/ext/stream", "id=42&jwt=eyJhbGciOi.secretTokenValue.sig"));

        assertFalse(url.contains("secretTokenValue"), url);
        assertTrue(url.contains("jwt=<hidden>"), url);
    }

    @Test
    public void anonymizedUrlLeavesOrdinaryParametersAlone() {
        String url = Util.getAnonymizedURLForRequest(
                requestFor("/rest/stream", "id=42&u=someone&p=secretPassword&t=secretToken&s=secretSalt&apiKey=k&jwt=j&maxBitRate=128"));

        assertTrue(url.contains("id=42"), url);
        assertTrue(url.contains("maxBitRate=128"), url);
        assertTrue(url.startsWith("http://music.example.org/rest/stream?"), url);
        // the four that were hidden before still are
        assertFalse(url.contains("someone"), url);
        assertFalse(url.contains("secretPassword"), url);
        assertFalse(url.contains("secretToken"), url);
        assertFalse(url.contains("secretSalt"), url);
    }

    @Test
    public void anonymizedUrlWorksWithoutQueryString() {
        assertEquals("http://music.example.org/rest/ping", Util.getAnonymizedURLForRequest(requestFor("/rest/ping", null)));
    }
}
