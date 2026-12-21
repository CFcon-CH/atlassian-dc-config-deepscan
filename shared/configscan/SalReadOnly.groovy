/*
 * SalReadOnly: kept once for confluence/confluenceDCspaceConfig.groovy,
 * confluence/confluenceDCspaceInfo.groovy and
 * confluence/tools/spaceConfigReachabilityProbe.groovy.
 *
 * tools/build-config-endpoints.mjs inlines everything below this comment into
 * all three, at their `// @include` line, and writes the deployable result
 * under dist/. Edit the code here, never in dist/, and regenerate.
 */

/* SAL's read-only database access, reached without naming a SAL or a product
 * type. Everything here takes what it works on as an argument, so it runs
 * offline against a fake connection and a fake callback interface. */
class SalReadOnly {

    static final String EXECUTOR_FACTORY = "com.atlassian.sal.api.rdbms.TransactionalExecutorFactory"
    static final String CONNECTION_CALLBACK = "com.atlassian.sal.api.rdbms.ConnectionCallback"

    /* The executor factory, or null with the reason in the returned map.
     * Acquisition and resolution are different questions: a type that resolves
     * and yields no component is a failed acquisition, not an empty database,
     * and noComponent is the endpoint's wording for it. locate is the
     * platform's component lookup, passed in so this compiles offline. */
    static Map<String, Object> factory(Closure locate, String noComponent) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("factory", null)
        out.put("failure", null)
        try {
            Object component = locate.call(Class.forName(EXECUTOR_FACTORY))
            out.put(component == null ? "failure" : "factory", component == null ? noComponent : component)
        } catch (Throwable error) {
            out.put("failure", "The SAL read-only executor factory could not be obtained: " + why(error) +
                ". No statement was attempted.")
        }
        return out
    }

    /* An error as one line a report can carry: its type and its message, cut
     * at 300 characters. */
    static String why(Throwable error) {
        if (error == null) {
            return null
        }
        String message = error.getMessage() == null ? "" : error.getMessage().trim()
        String detail = error.getClass().getSimpleName() + (message.isEmpty() ? "" : " - " + message)
        return detail.length() > 300 ? detail.substring(0, 300) + " [clamped]" : detail
    }

    /* A ConnectionCallback whose execute runs body on the connection SAL hands
     * it. The interface is loaded by name and implemented by a JDK proxy, so no
     * endpoint names a SAL rdbms type statically and each still compiles where
     * the package is absent. label is what the callback answers to toString. */
    static Object callback(Class callbackType, String label, Closure body) {
        return java.lang.reflect.Proxy.newProxyInstance(
            callbackType.getClassLoader(), [callbackType] as Class[],
            new java.lang.reflect.InvocationHandler() {
                Object invoke(Object proxy, java.lang.reflect.Method method, Object[] arguments) {
                    String name = method.getName()
                    if (name == "execute") {
                        return body.call(arguments[0])
                    }
                    if (name == "toString") {
                        return label
                    }
                    if (name == "hashCode") {
                        return Integer.valueOf(System.identityHashCode(proxy))
                    }
                    if (name == "equals") {
                        return Boolean.valueOf(proxy.is(arguments[0]))
                    }
                    return null
                }
            })
    }

    /* The columns the database catalogue lists for a table, lower case. The
     * Confluence schema is not a public API, so a column can vanish in an
     * upgrade; asking the catalogue rather than running the statement is what
     * lets a missing column be named instead of turning into an empty result.
     *
     * Identifier case is a property of the database, not of this file. Postgres
     * folds unquoted names down, other engines fold up, so both spellings are
     * asked for and the first that answers wins. A failed catalogue read throws:
     * the caller tells it apart from a table that lacks a column. */
    static Set<String> columns(java.sql.Connection connection, String table) {
        Set<String> present = new LinkedHashSet<String>()
        java.sql.DatabaseMetaData meta = connection.getMetaData()
        Iterator<String> candidateCursor = ([table.toLowerCase(Locale.ROOT), table.toUpperCase(Locale.ROOT)]).iterator()
        while (candidateCursor.hasNext()) {
            String candidate = candidateCursor.next()
            java.sql.ResultSet listed = meta.getColumns(null, null, candidate, null)
            try {
                while (listed.next()) {
                    String name = listed.getString("COLUMN_NAME")
                    if (name != null) {
                        present.add(name.toLowerCase(Locale.ROOT))
                    }
                }
            } finally {
                listed.close()
            }
            if (!present.isEmpty()) {
                break
            }
        }
        return present
    }

    /* The required columns the catalogue does not list, in the order asked. */
    static List<String> missing(Set<String> present, List<String> required) {
        List<String> out = new ArrayList<String>()
        Iterator<String> requiredCursor = required.iterator()
        while (requiredCursor.hasNext()) {
            String column = requiredCursor.next()
            if (!present.contains(column.toLowerCase(Locale.ROOT))) {
                out.add(column)
            }
        }
        return out
    }
}
