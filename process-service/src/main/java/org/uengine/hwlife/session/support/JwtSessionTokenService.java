package org.uengine.hwlife.session.support;

import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.uengine.hwlife.session.config.SessionProperties;
import org.uengine.hwlife.session.entity.UserSessionEntity;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.fasterxml.jackson.databind.ObjectMapper;

@Component
public class JwtSessionTokenService {

    private final SessionProperties properties;
    private final ObjectMapper objectMapper;

    public JwtSessionTokenService(SessionProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public String issue(UserSessionEntity session, Map<String, Object> userClaims) {
        Algorithm algorithm = Algorithm.HMAC256(properties.getJwtSecret());
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(properties.getJwtTtlHours() * 3600L);

        var builder = JWT.create()
                .withIssuedAt(Date.from(now))
                .withExpiresAt(Date.from(exp))
                .withClaim("sid", session.getSessionToken())
                .withClaim("ltp", session.getLoginType())
                .withClaim("uid", session.getUserId())
                .withClaim("unm", session.getUserName());

        if (userClaims != null) {
            for (Map.Entry<String, Object> e : userClaims.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) {
                    continue;
                }
                putClaim(builder, e.getKey(), e.getValue());
            }
        }
        return builder.sign(algorithm);
    }

    @SuppressWarnings("unchecked")
    private void putClaim(com.auth0.jwt.JWTCreator.Builder builder, String key, Object value) {
        if (value instanceof String s) {
            builder.withClaim(key, s);
        } else if (value instanceof Integer i) {
            builder.withClaim(key, i);
        } else if (value instanceof Long l) {
            builder.withClaim(key, l);
        } else if (value instanceof Boolean b) {
            builder.withClaim(key, b);
        } else if (value instanceof Map<?, ?> map) {
            builder.withClaim(key, (Map<String, ?>) map);
        } else if (value instanceof List<?> list) {
            builder.withClaim(key, list);
        } else {
            // POJO → Map (예: UserSearchResponse → iam claim)
            Map<String, Object> asMap = objectMapper.convertValue(value, Map.class);
            builder.withClaim(key, asMap);
        }
    }

    public DecodedJWT verify(String token) {
        Algorithm algorithm = Algorithm.HMAC256(properties.getJwtSecret());
        return JWT.require(algorithm).build().verify(token);
    }

    public String extractSessionToken(String accessToken) {
        if (accessToken == null || accessToken.isBlank()) {
            return null;
        }
        String raw = accessToken.trim();
        if (raw.regionMatches(true, 0, "Bearer ", 0, 7)) {
            raw = raw.substring(7).trim();
        }
        DecodedJWT jwt = verify(raw);
        return jwt.getClaim("sid").asString();
    }

    public Map<String, Object> claimsAsMap(DecodedJWT jwt) {
        Map<String, Object> map = new HashMap<>();
        jwt.getClaims().forEach((k, v) -> {
            if (v == null) {
                return;
            }
            Object val = v.as(Object.class);
            if (val != null) {
                map.put(k, val);
            }
        });
        return map;
    }
}
