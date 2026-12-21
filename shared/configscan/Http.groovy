/*
 * Http: kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines everything below this comment into
 * both endpoints, at their `// @include` line, and writes the deployable
 * result under dist/. Edit the code here, never in dist/, and regenerate.
 */

class Http {

    static final String HTML = "text/html; charset=UTF-8"
    static final String JSON = "application/json; charset=UTF-8"
    static final String CSV = "text/csv; charset=UTF-8"

    static Class resolveResponseClass() {
        try {
            return Class.forName("jakarta.ws.rs.core.Response")
        } catch (ClassNotFoundException ignored) {
            return Class.forName("javax.ws.rs.core.Response")
        }
    }

    /* status 200 goes through ok(entity), anything else through
     * status(code).entity(entity), because that is the shape JAX-RS offers. */
    static Object build(Class responseClass, int status, String entity,
                        String contentType, Map<String, String> headers) {
        Object builder
        if (status == 200) {
            builder = Pc.duckAll(responseClass, "ok", [entity] as Object[])
        } else {
            builder = Pc.duckAll(responseClass, "status", [Integer.valueOf(status)] as Object[])
            builder = Pc.duckAll(builder, "entity", [entity] as Object[])
        }
        builder = Pc.duckAll(builder, "type", [contentType] as Object[])
        if (headers != null) {
            Iterator<Map.Entry<String, String>> headerCursor = headers.entrySet().iterator()
            while (headerCursor.hasNext()) {
                Map.Entry<String, String> header = headerCursor.next()
                builder = Pc.duckAll(builder, "header",
                    [header.getKey(), header.getValue()] as Object[])
            }
        }
        return Pc.duckAll(builder, "build", new Object[0])
    }

    static Object ok(Class responseClass, String entity, String contentType) {
        return build(responseClass, 200, entity, contentType, null)
    }

    /* A JSON answer with any status. */
    static Object json(Class responseClass, int status, Map<String, Object> payload) {
        return build(responseClass, status, JsonOutput.prettyPrint(JsonOutput.toJson(payload)), JSON, null)
    }

    /* The refusal every stage of the POST branch answers with: nothing was
     * written, the stage it stopped at, why, and how long it took to get there. */
    static Object failure(Class responseClass, int status, String stage, String message, long started) {
        Map<String, Object> payload = new LinkedHashMap<String, Object>()
        payload.put("ok", Boolean.FALSE)
        payload.put("written", Boolean.FALSE)
        payload.put("stage", stage)
        payload.put("error", message)
        payload.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
        return json(responseClass, status, payload)
    }

    /* A successful stage of the POST branch: its data plus the time it took. */
    static Object answer(Class responseClass, Map<String, Object> data, long started) {
        data.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
        return ok(responseClass, JsonOutput.prettyPrint(JsonOutput.toJson(data)), JSON)
    }
}
