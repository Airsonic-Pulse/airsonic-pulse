package org.airsonic.player.security;

import com.auth0.jwt.exceptions.TokenExpiredException;
import com.auth0.jwt.interfaces.Claim;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.airsonic.player.service.JWTSecurityService;
import org.airsonic.player.util.Util;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.util.MultiValueMap;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class JWTAuthenticationProvider implements AuthenticationProvider {

    private static final Logger LOG = LoggerFactory.getLogger(JWTAuthenticationProvider.class);

    private final String jwtKey;

    public JWTAuthenticationProvider(String jwtSignAndVerifyKey) {
        this.jwtKey = jwtSignAndVerifyKey;
    }

    private Map<String, List<VerificationCheck>> additionalChecks = new HashMap<>();

    @Override
    public Authentication authenticate(Authentication auth) throws AuthenticationException {
        JWTAuthenticationToken authentication = (JWTAuthenticationToken) auth;
        if (authentication.getCredentials() == null || !(authentication.getCredentials() instanceof String)) {
            LOG.error("Credentials not present");
            return null;
        }
        String rawToken = (String) auth.getCredentials();
        DecodedJWT token = null;

        try {
            token = JWTSecurityService.verify(jwtKey, rawToken);
        } catch (TokenExpiredException ex) {
            throw new CredentialsExpiredException("Credentials have expired", ex);
        } catch (Exception ex) {
            throw new BadCredentialsException("Error verifying JWT", ex);
        }

        Claim path = token.getClaim(JWTSecurityService.CLAIM_PATH);

        if (!matchesIssuedLink(path.asString(), authentication.getRequestedPath())) {
            // the requested path carries the token itself: never repeat it
            throw new InsufficientAuthenticationException("Credentials not valid for path "
                    + withoutToken(authentication.getRequestedPath()) + ". They are valid for " + path.asString());
        }

        List<VerificationCheck> moreChecks = additionalChecks.get(UriComponentsBuilder.fromUriString(authentication.getRequestedPath()).build().getPath());
        if (moreChecks != null) {
            for (VerificationCheck check : moreChecks) {
                check.check(token);
            }
        }

        return new JWTAuthenticationToken(token.getSubject(), rawToken, authentication.getRequestedPath(), JWT_AUTHORITIES, token);
    }

    public static List<GrantedAuthority> JWT_AUTHORITIES = List.of(
            new SimpleGrantedAuthority("IS_AUTHENTICATED_FULLY"),
            new SimpleGrantedAuthority("ROLE_TEMP"));

    /**
     * The requested path as it may be logged or put into a message: the path a client asked
     * for carries the token itself. A path that cannot be parsed is not repeated at all.
     */
    private static String withoutToken(String requestedPath) {
        try {
            return Util.getAnonymizedURL(requestedPath);
        } catch (RuntimeException e) {
            return "<unparsable>";
        }
    }

    /**
     * Parameters a request may carry although the link was issued without them. They change
     * how the item of the link is served (format, bit rate, position, size), never which item.
     * Anything else that only the request carries is refused: in particular id, path, playlist,
     * player and captionId, which select what is served.
     */
    private static final Set<String> REQUEST_ONLY_PARAMETERS = Set.of(
            JWTSecurityService.JWT_PARAM_NAME, "format", "suffix", "maxBitRate", "timeOffset", "duration", "offset",
            "audioTrack", "c", "size");

    /** The one path where a parameter of the link may arrive changed: Sonos rewrites the size of artwork. */
    private static final Set<String> COVER_ART_PATHS = Set.of("ext/coverArt", "ext/coverArt.view");

    private static final String SIZE_PARAMETER = "size";

    /**
     * Whether a request fits the link it presents. The path must be the same. Every parameter
     * the link was issued with must be in the request with the same values, compared decoded
     * and as a whole list when a parameter repeats. Parameters only the request carries must
     * be among {@link #REQUEST_ONLY_PARAMETERS}.
     */
    private static boolean matchesIssuedLink(String expectedRaw, String requestedPathRaw) {
        if (LOG.isDebugEnabled()) {
            LOG.debug("Comparing expected [{}] vs requested [{}]", expectedRaw, withoutToken(requestedPathRaw));
        }
        if (StringUtils.isEmpty(expectedRaw)) {
            LOG.debug("False: empty expected");
            return false;
        }
        try {
            UriComponents expected = UriComponentsBuilder.fromUriString(expectedRaw).build();
            UriComponents requested = UriComponentsBuilder.fromUriString(requestedPathRaw).build();

            if (!Objects.equals(expected.getPath(), requested.getPath())) {
                LOG.debug("False: expected path [{}] does not match requested path [{}]",
                        expected.getPath(), requested.getPath());
                return false;
            }

            Map<String, List<String>> issued = decoded(expected.getQueryParams());
            Map<String, List<String>> asked = decoded(requested.getQueryParams());
            if (issued == null || asked == null) {
                LOG.debug("False: a parameter name or value cannot be decoded");
                return false;
            }
            boolean sizeIsFree = COVER_ART_PATHS.contains(expected.getPath());

            for (Map.Entry<String, List<String>> parameter : issued.entrySet()) {
                if (sizeIsFree && SIZE_PARAMETER.equals(parameter.getKey())) {
                    continue;
                }
                if (!parameter.getValue().equals(asked.get(parameter.getKey()))) {
                    LOG.debug("False: parameter [{}] of the link is missing from the request or has another value", parameter.getKey());
                    return false;
                }
            }
            for (String name : asked.keySet()) {
                if (!issued.containsKey(name) && !REQUEST_ONLY_PARAMETERS.contains(name)) {
                    LOG.debug("False: the request adds parameter [{}], which the link was not issued with", name);
                    return false;
                }
            }
            return true;

        } catch (Exception e) {
            LOG.warn("Exception encountered while comparing paths", e);
            return false;
        }
    }

    /**
     * Names and values as a handler would see them, so that a client may encode a value
     * differently. Returns null when a name or value is not validly encoded: such a request
     * cannot fit any link.
     */
    private static Map<String, List<String>> decoded(MultiValueMap<String, String> raw) {
        Map<String, List<String>> result = new HashMap<>();
        try {
            for (Map.Entry<String, List<String>> entry : raw.entrySet()) {
                List<String> values = new ArrayList<>();
                for (String value : entry.getValue()) {
                    values.add(value == null ? null : URLDecoder.decode(value, StandardCharsets.UTF_8));
                }
                result.computeIfAbsent(URLDecoder.decode(entry.getKey(), StandardCharsets.UTF_8), k -> new ArrayList<>()).addAll(values);
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
        return result;
    }

    public void addAdditionalCheck(String path, VerificationCheck check) {
        additionalChecks.computeIfAbsent(path, k -> new ArrayList<>()).add(check);
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return JWTAuthenticationToken.class.isAssignableFrom(authentication);
    }

    @FunctionalInterface
    public interface VerificationCheck {
        public void check(DecodedJWT jwt) throws AuthenticationException;
    }
}
