package structuredoctor

import groovy.json.JsonSlurper
import groovy.transform.Immutable

import java.nio.charset.StandardCharsets
import java.util.function.Supplier

@Immutable(copyWith = true)
class DoctorHttpDecision {
    boolean allowed
    int status
    String error
}

/* The POST routes and the largest JSON body each accepts. Analyze carries
 * Automation exports and has its own, larger limit. */
enum DoctorPostRoute {
    ANALYZE(DoctorHttpGuard.MAX_ANALYZE_JSON_BYTES),
    PLAN(DoctorHttpGuard.MAX_JSON_BYTES),
    APPLY(DoctorHttpGuard.MAX_JSON_BYTES),
    FIX(DoctorHttpGuard.MAX_JSON_BYTES)

    final int maxJsonBytes

    DoctorPostRoute(int maxJsonBytes) {
        this.maxJsonBytes = maxJsonBytes
    }
}

final class DoctorHttpGuard {
    static final int MAX_JSON_BYTES = 65_536
    static final int MAX_ANALYZE_JSON_BYTES = 23_068_672

    /* The boundary every POST route checks before it reads its body: no
     * query-string configuration, then a JSON request within the route's
     * limit. The first rejection wins; the request's content type is only
     * asked for once the query passed. */
    static DoctorHttpDecision requirePost(DoctorPostRoute route, Collection<?> queryKeys,
                                          Supplier<String> contentType, String body) {
        DoctorHttpDecision query = requireQueryKeys(queryKeys, [])
        query.allowed ? requireJson(contentType.get(), body, route.maxJsonBytes) : query
    }

    static DoctorHttpDecision requireJson(String contentType, String body) {
        requireJson(contentType, body, MAX_JSON_BYTES)
    }

    static DoctorHttpDecision requireJson(String contentType, String body,
                                          int maxBytes) {
        String mediaType = contentType?.split(';', 2)?.first()?.trim()
        if (!'application/json'.equalsIgnoreCase(mediaType)) {
            return reject(415, 'UNSUPPORTED_MEDIA_TYPE')
        }
        if (maxBytes <= 0) return reject(413, 'REQUEST_TOO_LARGE')
        int size = (body ?: '').getBytes(StandardCharsets.UTF_8).length
        size > maxBytes ? reject(413, 'REQUEST_TOO_LARGE') : allow()
    }

    static DoctorHttpDecision requireQueryKeys(Collection<?> actual,
                                               Collection<String> allowed) {
        Set<String> keys = (actual ?: []).collect { String.valueOf(it) } as Set<String>
        keys.every { String key -> (allowed ?: []).contains(key) } ?
            allow() : reject(400, 'UNSUPPORTED_QUERY_PARAMETER')
    }

    static Map<String, Object> parseJsonObject(String body) {
        try {
            Object parsed = body?.trim() ? new JsonSlurper().parseText(body) : null
            if (!(parsed instanceof Map)) throw new IllegalArgumentException('JSON object required')
            (Map<String, Object>) parsed
        } catch (Exception ignored) {
            throw new DoctorBoundaryException(400, 'INVALID_JSON')
        }
    }

    private static DoctorHttpDecision allow() {
        new DoctorHttpDecision(allowed: true, status: 0, error: null)
    }

    private static DoctorHttpDecision reject(int status, String error) {
        new DoctorHttpDecision(allowed: false, status: status, error: error)
    }
}

final class DoctorBoundaryException extends IllegalArgumentException {
    final int status
    final String code

    DoctorBoundaryException(int status, String code) {
        super()
        this.status = status
        this.code = code
    }

    @Override
    String getMessage() {
        code
    }
}
