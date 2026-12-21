/*
 * Shared members of class Pc, kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines the body of the class below into
 * class Pc of both endpoints, at their `// @include-members` line, and
 * writes the deployable result under dist/. Edit the code here, never in
 * dist/, and regenerate. The class wrapper only makes this file valid Groovy
 * on its own; it is not inlined.
 */

class Pc {

    static final String NA = "\u2014"

    /* The single place the report version lives. The file header points here and
     * every output channel prints this constant, so a report always names the
     * build that produced it. */
    static final String VERSION = "0.7"

    /* Node states. A node is not just present or absent: it can be present but
     * unreadable, and the report has to keep those apart.
     *
     * REDACTED is the fifth, and it is not a variant of the other four. A value
     * withheld on purpose is neither missing nor broken, and a reader who cannot
     * tell those apart will go looking for a failure that never happened - or
     * worse, take a redaction for an absence and conclude nothing is stored
     * there. Only the Confluence report withholds values today. */
    static final String READ = "read"
    static final String UNREADABLE = "unreadable"
    static final String ABSENT = "absent"
    static final String TRUNCATED = "truncated"
    static final String REDACTED = "redacted"

    static String html(Object value) {
        if (value == null) {
            return ""
        }
        return value.toString()
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }

    static String csv(Object value) {
        if (value == null) {
            return "\"\""
        }
        return "\"" + value.toString().replace("\"", "\"\"") + "\""
    }

    static String text(Object value) {
        if (value == null) {
            return null
        }
        String out = value.toString().trim()
        return out.isEmpty() ? null : out
    }

    static String orNa(Object value) {
        String out = text(value)
        return out == null ? NA : out
    }

    /* URL-encoding for a path segment. A project key is uppercase alphanumeric in
     * practice, but the key of an archived or imported project is not guaranteed
     * to be, and a raw key in a path is how a link silently breaks. */
    static String urlPath(String value) {
        return urlQuery(value).replace("+", "%20")
    }

    /* The Charset overload cannot fail, unlike the one that names the charset
     * by a string, so there is no unreachable fallback to keep. */
    static String urlQuery(String value) {
        return value == null ? "" : URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8)
    }

    /* The base URL without its trailing slash, so every caller can concatenate a
     * path that starts with one and no link ends up with a double slash. */
    static String trimBase(String baseUrl) {
        String out = text(baseUrl)
        if (out == null) {
            return ""
        }
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1)
        }
        return out
    }

    /* queryParams is the JAX-RS MultivaluedMap, and naming that type would drag
     * either javax.ws.rs or jakarta.ws.rs into this file - the one dependency this
     * endpoint exists without, so that a single file runs on ScriptRunner 8 and
     * on ScriptRunner 10. The call is therefore made through the invoker, which is
     * both namespace-neutral and resolvable by the static type checker. */
    static String stringParam(Object queryParams, String name, String defaultValue) {
        Object raw = queryParams == null ? null : duck(queryParams, "getFirst", name)
        if (raw == null) {
            return defaultValue
        }
        String value = raw.toString().trim()
        return value.isEmpty() ? defaultValue : value
    }

    static boolean booleanParam(Object queryParams, String name, boolean defaultValue) {
        String value = stringParam(queryParams, name, null)
        if (value == null) {
            return defaultValue
        }
        value = value.toLowerCase(Locale.ROOT)
        if (value in ["true", "1", "yes", "on"]) {
            return true
        }
        if (value in ["false", "0", "no", "off"]) {
            return false
        }
        return defaultValue
    }

    /* Self-referencing report link. Keys with a null value drop out, so the URL
     * only ever carries the parameters that differ from the defaults. */
    static String link(Map<String, Object> base, Map<String, Object> overrides) {
        Map<String, Object> merged = new LinkedHashMap<String, Object>(base)
        if (overrides != null) {
            merged.putAll(overrides)
        }
        StringBuilder out = new StringBuilder("?")
        boolean first = true
        Iterator<Map.Entry<String, Object>> entryCursor = merged.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<String, Object> entry = entryCursor.next()
            if (entry.value == null) {
                continue
            }
            if (!first) {
                out.append("&")
            }
            out.append(urlQuery(entry.key)).append("=").append(urlQuery(entry.value.toString()))
            first = false
        }
        return out.length() == 1 ? "?" : out.toString()
    }

    /* "1 grants" is the kind of detail that makes a reader distrust the numbers next
     * to it. */
    /* A machine kind turned into a column header. Every node carries one, so the
     * headers come from the data rather than from a hand-maintained list that would
     * drift the moment a section gains a level. The prefix of the level above is
     * removed because the table already says it: serviceDeskRequestTypeFieldEntry
     * under serviceDeskRequestType reads as "Field entry", not as the whole chain
     * again. */
    static String humanKind(String kind, String prefix) {
        String rest = text(kind)
        if (rest == null) {
            return "Item"
        }
        /* Compared word by word rather than character by character. A container is
         * routinely the plural of what it holds - serviceDeskRequestTypeFields over
         * serviceDeskRequestTypeFieldEntry - and startsWith sees nothing in common
         * past the "s", so the header came out as the whole chain again. On word
         * boundaries the shared part is obvious and what remains is "Field entry". */
        List<String> mine = camelWords(rest)
        List<String> theirs = camelWords(text(prefix))
        int shared = 0
        while (shared < mine.size() && shared < theirs.size()
               && mine.get(shared).equalsIgnoreCase(theirs.get(shared))) {
            shared++
        }
        /* A kind that is entirely contained in the level above keeps its own name.
         * An empty header would say less than a repetitive one. So words is never
         * empty: rest is non-blank text, mine holds at least one word, and a prefix
         * that would consume all of them is not stripped. */
        List<String> words = (shared == 0 || shared >= mine.size())
            ? mine : mine.subList(shared, mine.size())
        StringBuilder out = new StringBuilder()
        Iterator<String> wordsCursor = words.iterator()
        while (wordsCursor.hasNext()) {
            String word = wordsCursor.next()
            if (out.length() > 0) {
                out.append(' ')
            }
            out.append(word.toLowerCase())
        }
        String joined = out.toString()
        return String.valueOf(Character.toUpperCase(joined.charAt(0))) + joined.substring(1)
    }

    private static List<String> camelWords(String value) {
        List<String> words = new ArrayList<String>()
        if (value == null) {
            return words
        }
        StringBuilder word = new StringBuilder()
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i)
            if (Character.isUpperCase(c) && word.length() > 0) {
                words.add(word.toString())
                word = new StringBuilder()
            }
            word.append(c)
        }
        // text() supplies either null or a non-empty value; every turn appends c.
        words.add(word.toString())
        return words
    }

    static String plural(int count, String noun) {
        return String.valueOf(count) + " " + noun + (count == 1 ? "" : "s")
    }

    static String flag(boolean value) {
        return value ? "yes" : "no"
    }

    /* Reading a bean property that may not exist on this Jira line. Everything
     * the report shows about scheme grants comes out of Jira's own type registry
     * rather than out of a hard-coded table of type strings, and the shape of
     * that registry differs between versions: what is an interface on one line is
     * an enum on another. Asking the object whether it answers a method, instead
     * of declaring which interface it must implement, is what lets one file serve
     * both. A miss returns null and the caller falls back to the raw value. */
    static Object duck(Object target, String method, Object argument) {
        return duckAll(target, method, argument == null ? new Object[0] : ([argument] as Object[]))
    }

    /* Written against InvokerHelper rather than as target."$name"() on purpose.
     * A dynamic method name is invisible to the static type checker and shows up
     * as an error in the ScriptRunner editor, which is the one place an
     * administrator reads this file before running it. This form does the same
     * thing and stays checkable. */
    static Object duckAll(Object target, String method, Object[] arguments) {
        if (target == null) {
            return null
        }
        try {
            return InvokerHelper.invokeMethod(target, method, arguments)
        } catch (MissingMethodException ignored) {
            return null
        } catch (Exception ignored) {
            return null
        }
    }

    static String timestamp() {
        return ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z"))
    }

}
