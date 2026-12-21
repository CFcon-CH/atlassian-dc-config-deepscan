/*
 * Shared members of class Cx, kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines the body of the class below into
 * class Cx of both endpoints, at their `// @include-members` line, and
 * writes the deployable result under dist/. Edit the code here, never in
 * dist/, and regenerate. The class wrapper only makes this file valid Groovy
 * on its own; it is not inlined.
 */

class Cx {

    static final String COL_PATH = "Path"

    static final String COL_ITEM = "Item"

    static final String COL_VALUE = "Value"

    static final String COL_STATE = "State"

    static final String COL_REMARK = "Remark"

    static final int MAX_PAYLOAD_CHARS = 4000000

    static final int MAX_TITLE_CHARS = 255

    static final int MAX_ROWS = 5000

    /* A request carries either the id of a picked parent or the title of one to
     * be created, never both. The refusal text is a constant so the offline
     * suite can assert on the contract rather than on a copy of the sentence. */
    static final String PARENT_BOTH = "The request carries a parent page id and a parent page title at the same time. " +
        "Exactly one of them is expected: the id of a page that was picked, or the title of a page to create. " +
        "Nothing is written."

    static String parentProblem(String parentId, String parentTitle, String reportTitle) {
        String id = parentId == null ? "" : parentId.trim()
        String parent = parentTitle == null ? "" : parentTitle.trim()
        String report = reportTitle == null ? "" : reportTitle.trim()
        if (!id.isEmpty() && !parent.isEmpty()) {
            return PARENT_BOTH
        }
        if (parent.length() > MAX_TITLE_CHARS) {
            return "The parent page title exceeds " + String.valueOf(MAX_TITLE_CHARS) + " characters."
        }
        /* A page cannot be its own parent, and Confluence titles are unique per
         * space, so the two titles being equal has no outcome that works. Caught
         * here rather than halfway through: otherwise the container page is
         * created first and the report write then fails on the duplicate title,
         * leaving a page behind that nothing was ever filed under. */
        if (!parent.isEmpty() && parent.equalsIgnoreCase(report)) {
            return "The parent page and the report page carry the same title \"" + parent +
                "\". A page cannot be its own parent. Nothing is written."
        }
        return ""
    }

    /* What this run does about the position of the report page.
     *
     * A parent named in THIS run - picked from the search or created from a typed
     * title - is an instruction, and it is carried out even when the report page
     * already exists. That is the defect this replaces: the parent was applied on
     * the create branch only, so a second run rewrote the report and left it
     * wherever it was, while the response still reported the parent.
     *
     * The protection the old guard was built for is kept, narrowed to the case it
     * actually covers: a run that names no parent does not touch the position, so
     * a page an administrator moved by hand stays moved. */
    static final String MOVE_REQUESTED = "move"

    static final String MOVE_NOT_REQUESTED = "not-requested"

    static final String MOVE_ALREADY_THERE = "already-there"

    /* Pure decision, no instance needed, so the offline suite checks the rule and
     * not a run that happened to behave. An unknown current position resolves to
     * "move": carrying out the instruction is the safe direction, and only a
     * positive match skips. The skip exists so an unchanged repeat run does not
     * rewrite the page into the position it already holds. */
    static String moveDecision(String requestedParentId, String currentParentId) {
        String requested = requestedParentId == null ? "" : requestedParentId.trim()
        if (requested.isEmpty()) {
            return MOVE_NOT_REQUESTED
        }
        String current = currentParentId == null ? "" : currentParentId.trim()
        if (!current.isEmpty() && current.equals(requested)) {
            return MOVE_ALREADY_THERE
        }
        return MOVE_REQUESTED
    }

    /* Three states and no fourth. They are strings rather than a JSON boolean with
     * a special case, because a browser that writes if (!body.parentApplied) reads
     * a mixed boolean-or-string field as a success - which is exactly the silent
     * mismatch this measurement exists to prevent. */
    static final String PARENT_APPLIED_TRUE = "true"

    static final String PARENT_APPLIED_FALSE = "false"

    static final String PARENT_APPLIED_UNKNOWN = "unknown"

    /* The verdict on the position, and it is a measurement or it is nothing.
     *
     * "true"    - the read-back answered and named the requested parent.
     * "false"   - the read-back answered and named something else, or nothing.
     * "unknown" - the read-back itself did not answer.
     *
     * A failed or empty read is never reported as a successful move, and never as
     * a failed one either: neither was measured, so neither is claimed. applied
     * stays null when this run named no parent, because then there is no question
     * to answer and the position was deliberately left alone.
     *
     * A move call that returned without throwing is a report about itself and is
     * deliberately not an input here. moveError only sharpens the wording of a
     * verdict that was measured either way. */
    static Map<String, Object> parentOutcome(String requestedParentId, boolean readBackOk,
                                             String actualParentId, String moveError) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("applied", null)
        out.put("reason", null)

        String requested = requestedParentId == null ? "" : requestedParentId.trim()
        if (requested.isEmpty()) {
            return out
        }

        String failure = moveError == null ? "" : moveError.trim()

        if (!readBackOk) {
            out.put("applied", PARENT_APPLIED_UNKNOWN)
            out.put("reason", "The report page was written, but its position could not be read back" +
                (failure.isEmpty() ? "" : " and the move reported \"" + failure + "\"") +
                ", so whether it sits under the parent page was not measured. Open the parent page and " +
                "check before relying on this run.")
            return out
        }

        String actual = actualParentId == null ? "" : actualParentId.trim()
        if (actual.equals(requested)) {
            out.put("applied", PARENT_APPLIED_TRUE)
            return out
        }

        out.put("applied", PARENT_APPLIED_FALSE)
        out.put("reason", "The report page was written, but it does not sit under the parent page that was " +
            "requested: it sits " + (actual.isEmpty() ? "at the top level of the space" : "under page " + actual) +
            "." + (failure.isEmpty() ? "" : " The move reported \"" + failure + "\"."))
        return out
    }

    /* Search stages. The page search asks Confluence for at most this many titles
     * and refuses a shorter term, so a single keystroke never pulls a whole space
     * back. The space list is filtered against the same minimum in the browser. */
    static final int SEARCH_LIMIT = 25

    static final int MIN_SEARCH_CHARS = 2

    /* Idle pause before a typed title is searched for. The parent field has no
     * button, so the search is what typing does - but not once per keystroke:
     * that is a call per character and a list that is rebuilt faster than it can
     * be read. */
    static final int SEARCH_IDLE_MS = 300

    /* Confluence hands empty cells back self-closed after an editor round trip,
     * so both forms are matched. The self-closing alternative has to come first,
     * otherwise <td/> is consumed by the open-tag branch and swallows the row. */
    static final java.util.regex.Pattern TBODY = java.util.regex.Pattern.compile("(?s)<tbody[^>]*>(.*?)</tbody>")

    static final java.util.regex.Pattern ROW = java.util.regex.Pattern.compile("(?s)<tr[^>]*>(.*?)</tr>")

    static final java.util.regex.Pattern CELL = java.util.regex.Pattern.compile("(?s)<t[hd][^>]*/>|<t[hd][^>]*>(.*?)</t[hd]>")

    static final java.util.regex.Pattern TAG = java.util.regex.Pattern.compile("<[^>]+>")

    static String plainText(String cellHtml) {
        if (cellHtml == null) {
            return ""
        }
        String value = TAG.matcher(cellHtml).replaceAll(" ")
        value = value.replace("&nbsp;", " ").replace("&#160;", " ").replace("\u00A0", " ")
        value = value.replace("&lt;", "<").replace("&gt;", ">")
        value = value.replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        value = value.replace("&amp;", "&")
        return value.replaceAll("\\s+", " ").trim()
    }

    /* Whitespace, a non-breaking space and the wrappers an editor leaves behind
     * carry no remark. Anything else that is still a tag does: a status
     * lozenge, an image, an emoticon, a link. */
    static final java.util.regex.Pattern LAYOUT_TAG =
        java.util.regex.Pattern.compile("(?i)</?(?:p|br|div|span)(?:\\s[^>]*)?/?>")

    /* A cell is empty only when it holds neither text nor element content.
     * Deciding that on the plain text alone dropped every cell whose markup
     * carries no text node, and the row was not even counted as read. */
    static boolean isEmptyCell(String cellHtml) {
        if (cellHtml == null) {
            return true
        }
        if (!plainText(cellHtml).isEmpty()) {
            return false
        }
        String rest = LAYOUT_TAG.matcher(cellHtml).replaceAll("")
        rest = rest.replace("&nbsp;", "").replace("&#160;", "").replace("\u00A0", "")
        return rest.trim().isEmpty()
    }

    /* The placeholder written into a row that carries no remark: a grey status
     * lozenge the administrator edits instead of building one. The Confluence
     * status macro takes a colour and a title and carries no body. */
    static final String REMARK_SEED =
        "<ac:structured-macro ac:name=\"status\" ac:schema-version=\"1\">" +
        "<ac:parameter ac:name=\"colour\">Grey</ac:parameter>" +
        "<ac:parameter ac:name=\"title\">TBD</ac:parameter>" +
        "</ac:structured-macro>"

    static final java.util.regex.Pattern MACRO_ID =
        java.util.regex.Pattern.compile("\\s+ac:macro-id=\"[^\"]*\"")

    /* The seed is this export's own markup, never an administrator's note, so it
     * reads back as no remark. An editor round trip stamps a macro-id onto
     * every macro and may wrap the cell in a paragraph, so the comparison is made
     * on the normalised form. Change the colour or the title and it is a remark
     * again, carried over verbatim like any other. */
    static boolean isRemarkSeed(String cellHtml) {
        if (cellHtml == null) {
            return false
        }
        String value = cellHtml.trim()
        if (value.startsWith("<p>") && value.endsWith("</p>")) {
            value = value.substring(3, value.length() - 4).trim()
        }
        value = MACRO_ID.matcher(value).replaceAll("")
        return value.replaceAll(">\\s+<", "><").trim() == REMARK_SEED
    }

    static List<String> cellsOf(String rowHtml) {
        List<String> cells = new ArrayList<String>()
        if (rowHtml == null) {
            return cells
        }
        java.util.regex.Matcher matcher = CELL.matcher(rowHtml)
        while (matcher.find()) {
            String inner = matcher.group(1)
            cells.add(inner == null ? "" : inner)
        }
        return cells
    }

    static int headerIndex(List<String> header, String name) {
        for (int i = 0; i < header.size(); i++) {
            if (plainText(header.get(i)).equalsIgnoreCase(name)) {
                return i
            }
        }
        return -1
    }

    /* Exception class plus message. Both the remark read and the write path
     * report a failure in exactly this wording. */
    static String errorDetail(Throwable error) {
        String detail = error.getClass().getSimpleName()
        String message = error.getMessage()
        if (message != null && !message.trim().isEmpty()) {
            detail = detail + ": " + message.trim()
        }
        return detail
    }

    /* The read is a set of regular expressions over the page markup, and a regular
     * expression cannot see nesting. A table placed inside a Remark cell therefore
     * ends the enclosing table early: every remark below it is dropped, seeded again
     * on the next write, and an administrator's text is gone without anything having
     * reported a failure. That is the one outcome this export must never produce, so
     * nesting is detected before the read starts and refused. */
    static boolean hasNestedTableBody(String storage) {
        int depth = 0
        int at = 0
        while (at < storage.length()) {
            int open = storage.indexOf("<tbody", at)
            int close = storage.indexOf("</tbody", at)
            if (open < 0 && close < 0) {
                return false
            }
            if (open >= 0 && (close < 0 || open < close)) {
                depth++
                if (depth > 1) {
                    return true
                }
                at = open + 6
            } else {
                depth--
                at = close + 7
            }
        }
        return false
    }

    static String str(Map<String, Object> source, String key, String fallback) {
        Object raw = source == null ? null : source.get(key)
        if (raw == null) {
            return fallback
        }
        String value = raw.toString().trim()
        return value.isEmpty() ? fallback : value
    }

    static boolean flag(Map<String, Object> source, String key) {
        Object raw = source == null ? null : source.get(key)
        if (raw instanceof Boolean) {
            return ((Boolean) raw).booleanValue()
        }
        return raw != null && raw.toString().trim().equalsIgnoreCase("true")
    }

    static Map<String, Object> sub(Map<String, Object> source, String key) {
        Object raw = source == null ? null : source.get(key)
        return raw instanceof Map ? copyMap((Map<?, ?>) raw) : new LinkedHashMap<String, Object>()
    }

    static Map<String, Object> copyMap(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<String, Object>()
        if (source == null) {
            return result
        }
        Iterator<?> entryCursor = source.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) entryCursor.next()
            Object rawKey = entry.getKey()
            if (rawKey != null) {
                result.put(rawKey.toString(), entry.getValue())
            }
        }
        return result
    }

    static List<Map<String, Object>> rowsOf(Map<String, Object> source, String key) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>()
        Object raw = source == null ? null : source.get(key)
        if (!(raw instanceof List)) {
            return result
        }
        Iterator<?> rawCursor = ((List<?>) raw).iterator()
        while (rawCursor.hasNext()) {
            Object element = rawCursor.next()
            if (element instanceof Map) {
                result.add(copyMap((Map<?, ?>) element))
            }
        }
        return result
    }

    static String linkCell(String deepLink, String linkNote) {
        if (deepLink != null && !deepLink.trim().isEmpty()) {
            return "<a href=\"" + esc(deepLink) + "\">open</a>"
        }
        if (linkNote != null && !linkNote.trim().isEmpty()) {
            return esc(linkNote)
        }
        return ""
    }

    /* The row budget belongs to the page, and spending it in section order let the
     * first big section starve every section behind it. A starved section did not
     * appear at all, not even by name, so a reader could not tell a section that is
     * not configured from one that was cut away - which is the single thing this
     * report exists not to do.
     *
     * The budget is shared instead. Every section is offered an equal part; a section
     * that needs less than its part gives the remainder back, and the remainder is
     * offered to the sections that want more. Smallest first, so the giving back
     * happens before the taking. A section that is still cut keeps its heading and
     * says what was cut, on the heading and above its table. */
    static List<Integer> shareBudget(List<Integer> sizes, int total) {
        List<Integer> allowance = new ArrayList<Integer>()
        for (int i = 0; i < sizes.size(); i++) {
            allowance.add(Integer.valueOf(0))
        }
        List<Integer> order = new ArrayList<Integer>()
        for (int i = 0; i < sizes.size(); i++) {
            order.add(Integer.valueOf(i))
        }
        order.sort { Integer left, Integer right ->
            return sizes.get(left.intValue()).intValue() - sizes.get(right.intValue()).intValue()
        }
        int left = total
        int remaining = sizes.size()
        /* remaining counts the sizes still to serve, one per pass, so it is at
         * least 1 in every pass and the division below is always defined. */
        Iterator<Integer> orderCursor = order.iterator()
        while (orderCursor.hasNext()) {
            Integer index = orderCursor.next()
            /* Math.floorDiv, not "/". Groovy divides two ints into a BigDecimal, which
             * the static type checker rejects here and which would otherwise hand out
             * fractional rows. */
            int share = Math.floorDiv(left, remaining)
            int want = sizes.get(index.intValue()).intValue()
            int give = want < share ? want : share
            allowance.set(index.intValue(), Integer.valueOf(give))
            left -= give
            remaining--
        }
        return allowance
    }

    /* This page is long by design, and a long page is read by nobody. Every table
     * therefore sits inside Confluence's own Expand macro, which renders collapsed.
     * It is storage-format markup of a bundled macro, so nothing has to be installed
     * for the page to work, and the body of an expand is indexed like any other
     * content - the page stays searchable while it is closed. The body stays a plain
     * table, which is what the remark read looks for. */
    static String expandOpen(String title) {
        return "<ac:structured-macro ac:name=\"expand\"><ac:parameter ac:name=\"title\">" +
            esc(title) + "</ac:parameter><ac:rich-text-body>"
    }

    static String expandClose() {
        return "</ac:rich-text-body></ac:structured-macro>"
    }

    static String headerRow(List<String> names) {
        StringBuilder out = new StringBuilder("<tr>")
        Iterator<String> namesCursor = names.iterator()
        while (namesCursor.hasNext()) {
            String name = namesCursor.next()
            out.append("<th>").append(esc(name)).append("</th>")
        }
        return out.append("</tr>").toString()
    }

    static String cell(String html) {
        return "<td>" + (html == null || html.isEmpty() ? "" : html) + "</td>"
    }

    /* Storage format is XHTML, so an unescaped angle bracket from a scheme name is
     * not a cosmetic problem: it produces a page Confluence refuses to save. */
    static String esc(Object value) {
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

    /* ---- the POST body ------------------------------------------------------ */

    /* The POST body as the export expects it, or why it is refused: a map that
     * holds "request" when the body is usable, and "status" and "error" when it
     * is not. The size is checked before the parse, so an oversized body never
     * reaches the JSON parser. */
    static Map<String, Object> readRequest(Object body) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        String requestBody = body == null ? null : body.toString()
        if (requestBody == null || requestBody.trim().isEmpty()) {
            return refusedRequest(out, 400, "The request body is empty. The export payload is expected as JSON.")
        }
        if (requestBody.length() > MAX_PAYLOAD_CHARS) {
            return refusedRequest(out, 413, "The export payload exceeds " +
                String.valueOf(MAX_PAYLOAD_CHARS) + " characters.")
        }
        Object parsed
        try {
            parsed = new groovy.json.JsonSlurper().parseText(requestBody)
        } catch (Exception error) {
            return refusedRequest(out, 400, "The request body is not valid JSON: " + error.getClass().getSimpleName())
        }
        if (!(parsed instanceof Map)) {
            return refusedRequest(out, 400, "The request body must be a JSON object.")
        }
        out.put("request", copyMap((Map<?, ?>) parsed))
        return out
    }

    private static Map<String, Object> refusedRequest(Map<String, Object> out, int status, String error) {
        out.put("status", Integer.valueOf(status))
        out.put("error", error)
        return out
    }

    /* ---- the answer of a write ---------------------------------------------- */

    /* The answer of a page search in spaceKey: the pages found and whether the
     * search limit cut the list. */
    static Map<String, Object> pagesAnswer(String spaceKey, Map<String, Object> found) {
        Map<String, Object> answer = new LinkedHashMap<String, Object>()
        answer.put("ok", Boolean.TRUE)
        answer.put("action", "pages")
        answer.put("spaceKey", spaceKey)
        answer.put("pages", found.get("pages"))
        answer.put("truncated", found.get("truncated"))
        return answer
    }

    /* The 409 of a write that a failed remark read stopped. This is the only path
     * to a write and a FAILED read never passes it: no create, no update, and the
     * reason in the answer. */
    static Map<String, Object> readRefusal(RemarkRead read, String spaceKey, String title, long started) {
        Map<String, Object> refusal = new LinkedHashMap<String, Object>()
        refusal.put("ok", Boolean.FALSE)
        refusal.put("written", Boolean.FALSE)
        refusal.put("stage", "read")
        refusal.put("error", read.reason)
        refusal.put("remarkRead", read.outcome)
        refusal.put("remarkReadDetail", read.asMap())
        refusal.put("spaceKey", spaceKey)
        refusal.put("title", title)
        refusal.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
        return refusal
    }

    /* What the answer of a written page says about its parent and the remarks it
     * carried, in the order the export form reads them. */
    static void putWriteOutcome(Map<String, Object> response, String moveDecision, Map parentVerdict,
                                RemarkRead read, ExportOutcome outcome) {
        response.put("parentMove", moveDecision)
        response.put("parentApplied", parentVerdict.get("applied"))
        response.put("parentAppliedReason", parentVerdict.get("reason"))
        response.put("remarkRead", read.outcome)
        response.put("remarkReadDetail", read.asMap())
        response.put("remarksRead", Integer.valueOf(outcome.remarksRead))
        response.put("remarksCarried", Integer.valueOf(outcome.remarksCarried))
        response.put("orphanedRemarks", Integer.valueOf(outcome.orphanKeys.size()))
        response.put("orphanedKeys", outcome.orphanKeys)
    }

    /* ---- reading a page back, the steps both layouts share ----------------- */

    /* What every remark read refuses before it looks at a single table: a page
     * this export did not write, and a table nested inside a cell, which the read
     * cannot attribute to a row. Null when the page may be read. */
    static String unreadablePage(String storage) {
        if (storage == null || storage.trim().isEmpty()) {
            return "The existing page has an empty body. It was not produced by this export, so it is not overwritten."
        }
        if (!storage.contains(MARKER)) {
            return "The existing page does not carry the export marker \"" + MARKER + "\". It was not produced by this export, so it is not overwritten."
        }
        if (hasNestedTableBody(storage)) {
            return "A table is nested inside another table on the existing page. This read " +
                "works on the page markup and cannot tell which row such a remark belongs to, so " +
                "nothing is written. Take the nested table out of the Remark cell and export again."
        }
        return null
    }

    static List<String> tableRows(String tableBody) {
        List<String> rows = new ArrayList<String>()
        java.util.regex.Matcher rowMatcher = ROW.matcher(tableBody)
        while (rowMatcher.find()) {
            rows.add(rowMatcher.group(1))
        }
        return rows
    }

    /* A row with fewer cells than the columns the read needs means the table was
     * edited out of shape. Null when the row is wide enough. */
    static String shortRow(int index, List<String> cells, int required) {
        if (cells.size() >= required) {
            return null
        }
        return "Row " + String.valueOf(index) + " of a remark table carries " + String.valueOf(cells.size()) +
            " cell(s) where " + String.valueOf(required) + " are needed. The table structure was changed; nothing is written."
    }

    static List<String> textsOf(Map<String, Object> source, String key) {
        List<String> result = new ArrayList<String>()
        Object raw = source == null ? null : source.get(key)
        if (!(raw instanceof List)) {
            return result
        }
        Iterator<?> elementCursor = ((List<?>) raw).iterator()
        while (elementCursor.hasNext()) {
            Object element = elementCursor.next()
            if (element != null) {
                result.add(element.toString())
            }
        }
        return result
    }

    /* The payload is the report the GET branch serialised for this run, so the page
     * shows exactly the tree the administrator saw. It travels through the browser,
     * which means an administrator could tamper with it - the same administrator
     * who may edit any page they can reach anyway. Everything is escaped on the way
     * into storage format, and the remark carry-over is unaffected by it: remarks
     * come from the existing page and are read there. */
    static ExportOutcome render(Map<String, Object> request, RemarkRead read) {
        ExportOutcome outcome = new ExportOutcome()
        outcome.remarksRead = read == null ? 0 : read.remarks.size()

        Map<String, Object> subject = sub(request, Pc.SUBJECT)
        Map<String, Object> instance = sub(request, "instance")
        Map<String, Object> totals = sub(request, "totals")
        Map<String, Object> options = sub(request, "options")
        boolean valuesRequested = flag(options, "values")

        StringBuilder out = new StringBuilder()

        out.append("<p>Complete configuration of ").append(Pc.SUBJECT).append(" <strong>")
        out.append(esc(str(subject, "name", "unknown"))).append("</strong> (")
        out.append(esc(str(subject, "key", "?"))).append(") on ")
        out.append(esc(str(instance, "title", "this instance")))
        out.append(", ").append(Pc.PRODUCT).append(" ")
        out.append(esc(str(instance, Pc.PRODUCT.toLowerCase(Locale.ROOT) + "Version", "unknown version")))
        out.append(". Generated ").append(esc(str(request, "generatedAt", "unknown")))
        out.append(" by the ").append(Pc.SUBJECT).append(" configuration report v")
        out.append(esc(str(request, "reportVersion", "?"))).append(".</p>")

        out.append("<p>")
        out.append(esc(str(totals, "nodes", "0"))).append(" configuration items, ")
        out.append(esc(str(totals, "unreadable", "0"))).append(" of them unreadable, ")
        out.append(esc(str(totals, "unlinked", "0"))).append(" without a deep link. ")
        out.append("An unreadable item is not an empty one: it is an item whose configuration ")
        out.append("could not be read, and it is marked as such in the State column.</p>")

        out.append(pageIntro(valuesRequested))

        out.append("<p>The <strong>").append(esc(COL_REMARK)).append("</strong> column belongs to you. ")
        out.append("It is read back and carried over on every later run of this export. ")
        out.append("Everything else on this page is overwritten each time.</p>")

        /* Rows first, so the truncation notice can be placed above the tables it
         * applies to rather than below them, where it would be read too late. Rows
         * are grouped by section so that each section gets its own table, but the
         * paths are made unique across the whole page rather than per table: a
         * remark is carried over by its path, and the read refuses a path that
         * carries text more than once anywhere on the page. */
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>()
        List<List<Map<String, Object>>> grouped = new ArrayList<List<Map<String, Object>>>()
        List<Map<String, Object>> sections = rowsOf(request, "sections")
        List<Map<String, Object>> kept = new ArrayList<Map<String, Object>>()
        /* A section never flattens to nothing: a node without children is a row
         * itself, and a node with children yields the rows of each of them. */
        Iterator<Map<String, Object>> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Map<String, Object> section = sectionsCursor.next()
            List<Map<String, Object>> sectionRows = flattenSection(section)
            grouped.add(sectionRows)
            kept.add(section)
            /* The same row objects, not copies: making the paths unique below has to
             * be visible in both views. */
            rows.addAll(sectionRows)
        }
        makePathsUnique(rows)

        List<Integer> sizes = new ArrayList<Integer>()
        Iterator<List<Map<String, Object>>> groupedCursor = grouped.iterator()
        while (groupedCursor.hasNext()) {
            List<Map<String, Object>> sectionRows = groupedCursor.next()
            sizes.add(Integer.valueOf(sectionRows.size()))
        }
        List<Integer> allowance = shareBudget(sizes, MAX_ROWS)

        List<String> cutSections = new ArrayList<String>()
        for (int i = 0; i < grouped.size(); i++) {
            if (grouped.get(i).size() > allowance.get(i).intValue()) {
                cutSections.add(str(kept.get(i), "label", "Section"))
            }
        }
        if (!cutSections.isEmpty()) {
            outcome.warnings.add("Cut to " + String.valueOf(MAX_ROWS) + " of " +
                String.valueOf(rows.size()) + " rows, in: " + cutSections.join(", "))
            out.append("<p><strong>This page is not complete.</strong> It carries ")
            out.append(String.valueOf(MAX_ROWS)).append(" of ").append(String.valueOf(rows.size()))
            out.append(" configuration items. Every section is on the page and keeps its ")
            out.append("heading; the ones whose rows were cut say so on their own heading, and ")
            out.append("those are: ").append(esc(cutSections.join(", "))).append(". ")
            out.append("What is cut is in the report itself and in its CSV and JSON output; it ")
            out.append("is missing from this page, not from the ").append(Pc.SUBJECT).append(".</p>")
        }

        Set<String> used = new LinkedHashSet<String>()
        for (int i = 0; i < grouped.size(); i++) {
            List<Map<String, Object>> sectionRows = grouped.get(i)
            int allowed = allowance.get(i).intValue()
            List<Map<String, Object>> visible = sectionRows.size() > allowed
                ? sectionRows.subList(0, allowed) : sectionRows
            boolean sectionCut = visible.size() < sectionRows.size()

            /* The heading is taken from the section node, because a section cut
             * to nothing still has to carry its own name. How it is worded and
             * what goes under it beside the table is each endpoint's own layout. */
            Map<String, Object> member = kept.get(i)
            String heading = sectionHeading(member)
            String countText = sectionCut
                ? String.valueOf(visible.size()) + " of " + Pc.plural(sectionRows.size(), "item") + ", the rest is cut"
                : Pc.plural(visible.size(), "item")
            Map<String, String> summary = ConfigOverview.section(member, i, heading, countText)
            outcome.sections.add(summary)
            out.append(ConfigOverview.anchor(summary.get("anchor")))
            out.append(expandOpen(headingText(heading, countText)))
            out.append(sectionLead(member))
            if (sectionCut) {
                out.append("<p><strong>This section is not complete.</strong> It carries ")
                out.append(String.valueOf(visible.size())).append(" of ")
                out.append(String.valueOf(sectionRows.size())).append(" items.</p>")
            }
            out.append(sectionNotes(member))
            out.append(rowTableFor(visible, read, used, outcome, valuesRequested))
            out.append(expandClose())
        }

        /* A page with no table at all cannot be read back, and an unreadable page is
         * never overwritten - so an empty report would brick its own export on the
         * next run. The header alone is enough for the read to succeed. */
        if (grouped.isEmpty()) {
            out.append(rowTableFor(new ArrayList<Map<String, Object>>(), read, used, outcome, valuesRequested))
        }

        /* A remark whose row is gone is not deleted. The configuration it commented
         * on may come back, and even if it does not, an administrator's own words
         * are not this export's to discard. */
        List<String> orphans = new ArrayList<String>()
        if (read != null) {
            Iterator<Map.Entry<String, String>> entryCursor = read.remarks.entrySet().iterator()
            while (entryCursor.hasNext()) {
                Map.Entry<String, String> entry = entryCursor.next()
                if (!used.contains(entry.getKey())) {
                    orphans.add(entry.getKey())
                }
            }
        }
        if (!orphans.isEmpty()) {
            outcome.orphanKeys.addAll(orphans)
            out.append("<h2>Remarks without a matching item</h2>")
            out.append("<p>These remarks were carried over from the previous version of this page, ")
            out.append(orphanExplanation())
            out.append("They are kept here rather than dropped. Delete a row to be rid of it.</p>")
            out.append(expandOpen("Remarks without a matching item (" +
                Pc.plural(orphans.size(), "remark") + ")"))
            out.append("<table><tbody>")
            out.append(headerRow([COL_PATH, COL_REMARK]))
            Iterator<String> orphansCursor = orphans.iterator()
            while (orphansCursor.hasNext()) {
                String key = orphansCursor.next()
                out.append("<tr>").append(cell(esc(key)))
                out.append(cell(read.remarks.get(key))).append("</tr>")
            }
            out.append("</tbody></table>")
            out.append(expandClose())
        }

        List<String> notes = textsOf(request, "notes")
        if (!notes.isEmpty()) {
            out.append("<h2>Observations</h2>")
            out.append("<p>Nothing failed to read here. These are things worth knowing about ")
            out.append("the configuration itself.</p>")
            out.append(expandOpen("Observations (" + Pc.plural(notes.size(), "note") + ")"))
            out.append("<ul>")
            Iterator<String> notesCursor = notes.iterator()
            while (notesCursor.hasNext()) {
                String entry = notesCursor.next()
                out.append("<li>").append(esc(entry)).append("</li>")
            }
            out.append("</ul>")
            out.append(expandClose())
        }

        List<String> diagnostics = textsOf(request, "diagnostics")
        if (!diagnostics.isEmpty()) {
            out.append("<h2>Suppressed reads</h2>")
            out.append("<p>Each entry is a read that failed. It is not an absence of configuration.</p>")
            out.append(expandOpen("Suppressed reads (" + Pc.plural(diagnostics.size(), "failed read") + ")"))
            out.append("<ul>")
            Iterator<String> diagnosticsCursor = diagnostics.iterator()
            while (diagnosticsCursor.hasNext()) {
                String entry = diagnosticsCursor.next()
                out.append("<li>").append(esc(entry)).append("</li>")
            }
            out.append("</ul>")
            out.append(expandClose())
        }

        out.append("<p><em>").append(esc(pageMarker())).append("</em></p>")

        outcome.storage = out.toString()
        return outcome
    }

    /* Two sibling nodes can carry the same label - two grants of the same type under
     * one permission produce the identical path - and the path is the key a remark is
     * carried over by. Left alone, that key stamped one administrator's remark onto
     * every row sharing the path, counted it once per row, and on the run after that
     * the parser found the same path twice with text in both and refused to write
     * anything ever again. Fail-closed, so no text was lost, but the export bricked
     * itself two runs after the first remark. A repeated path therefore gets an
     * ordinal, which is stable as long as the configuration is. Where the rows of
     * an endpoint carry level labels too, suffixLevels moves the ordinal there. */
    static void makePathsUnique(List<Map<String, Object>> rows) {
        Map<String, Integer> seen = new LinkedHashMap<String, Integer>()
        Iterator<Map<String, Object>> rowsCursor = rows.iterator()
        while (rowsCursor.hasNext()) {
            Map<String, Object> row = rowsCursor.next()
            String path = str(row, "path", "")
            Integer count = seen.get(path)
            if (count == null) {
                seen.put(path, Integer.valueOf(1))
                continue
            }
            int next = count.intValue() + 1
            seen.put(path, Integer.valueOf(next))
            String suffix = " #" + String.valueOf(next)
            row.put("path", path + suffix)
            suffixLevels(row, suffix)
        }
    }

}
