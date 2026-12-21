/*
 * Shared members of class Report, kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines the body of the class below into
 * class Report of both endpoints, at their `// @include-members` line, and
 * writes the deployable result under dist/. Edit the code here, never in
 * dist/, and regenerate. The class wrapper only makes this file valid Groovy
 * on its own; it is not inlined.
 */

class Report {

    String version = Pc.VERSION

    String generatedAt = Pc.timestamp()

    long executionMs = 0L

    String instanceTitle

    String instanceBaseUrl

    /* The export log entry of this project, or why it could not be read. Shown on
     * the export form only; it is not part of the report model or its JSON. */
    Map<String, Object> lastExport

    String lastExportProblem

    /* Top-level sections, each the root of one subtree. */
    List<Nd> sections = new ArrayList<Nd>()

    /* Failures that could not be attached to any single node, e.g. a component
     * that could not be obtained at all. Deliberately small: a diagnostic that
     * belongs to a node lives on that node. */
    List<String> globalDiagnostics = new ArrayList<String>()

    Nd section(String kind, String label) {
        Nd node = Nd.of(kind, label)
        sections.add(node)
        return node
    }

    int nodeCount() {
        int total = 0
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            total += 1 + node.countDescendants()
        }
        return total
    }

    int unreadableCount() {
        int total = 0
        Iterator<Nd> nodeCursor = sections.iterator()
        while (nodeCursor.hasNext()) {
            Nd node = nodeCursor.next()
            total += countUnreadable(node)
        }
        return total
    }

    /* Only UNREADABLE counts. ABSENT is a measured absence - a transition with no
     * screen, a project with no category - and counting those as failures made a
     * healthy project report dozens of reads that never failed, on the summary card,
     * in the JSON totals and on the exported page, while the diagnostics list right
     * next to it correctly said nothing had been suppressed. Claiming failures that
     * did not happen is the same defect as hiding ones that did. */
    private int countUnreadable(Nd node) {
        int total = Pc.UNREADABLE.equals(node.state) ? 1 : 0
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            total += countUnreadable(child)
        }
        return total
    }

    int unlinkedCount() {
        int total = 0
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            total += countUnlinked(node)
        }
        return total
    }

    private int countUnlinked(Nd node) {
        int total = node.linkNote != null ? 1 : 0
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            total += countUnlinked(child)
        }
        return total
    }

    /* A link that repeats the link of an enclosing node sends the reader to the
     * page they already have one level up, so the member carries none: no link,
     * no note, no label. Run once over the finished report, before any rendering,
     * so that the tree, the table, the CSV and the JSON all show the same thing.
     * The note is cleared along with the link, which keeps unlinkedCount meaning
     * "a link was expected and is unavailable": a dropped repeat was never
     * unavailable. (OP-1458) */
    static void dropRepeatedLinks(Report report) {
        Iterator<Nd> sectionCursor = report.sections.iterator()
        while (sectionCursor.hasNext()) {
            Nd section = sectionCursor.next()
            dropRepeatedLink(section, new ArrayList<String>())
        }
    }

    static void dropRepeatedLink(Nd node, List<String> above) {
        if (node.deepLink != null && above.contains(node.deepLink)) {
            node.deepLink = null
            node.linkNote = null
            node.linkLabel = null
        }
        /* The link this node keeps is pushed for its subtree and popped after it,
         * so a sibling is never compared against another sibling's link. */
        String kept = node.deepLink
        if (kept != null) {
            above.add(kept)
        }
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            dropRepeatedLink(child, above)
        }
        if (kept != null) {
            above.remove(above.size() - 1)
        }
    }

    Map<String, List<String>> notesByText() {
        Map<String, List<String>> out = new LinkedHashMap<String, List<String>>()
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            node.collectNotes("", out)
        }
        return out
    }

    Map<String, List<String>> diagnosticsByText() {
        Map<String, List<String>> out = new LinkedHashMap<String, List<String>>()
        /* A global diagnostic belongs to the run rather than to a node, so it carries
         * no path. The empty path is what says so. */
        Iterator<String> globalDiagnosticsCursor = globalDiagnostics.iterator()
        while (globalDiagnosticsCursor.hasNext()) {
            String entry = globalDiagnosticsCursor.next()
            Nd.group(out, entry, "")
        }
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            node.collectDiagnostics("", out)
        }
        return out
    }

    /* The flat form every output channel other than the tree uses. It is a summary,
     * and it says so: a text that occurred more than once carries its count and the
     * first place it occurred rather than being repeated. The tree in the same
     * payload still carries each note on its own node, so this loses nothing. */
    static List<String> summarise(Map<String, List<String>> grouped) {
        List<String> out = new ArrayList<String>()
        Iterator<Map.Entry<String, List<String>>> entryCursor = grouped.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<String, List<String>> entry = entryCursor.next()
            List<String> where = entry.getValue()
            String first = where.isEmpty() ? "" : Pc.orNa(where.get(0))
            if (where.size() == 1) {
                out.add(first.isEmpty() || Pc.NA.equals(first) ? entry.getKey() : first + ": " + entry.getKey())
                continue
            }
            out.add(entry.getKey() + " [" + String.valueOf(where.size()) + " items, first: " + first + "]")
        }
        return out
    }

    List<String> allNotes() {
        return summarise(notesByText())
    }

    List<String> allDiagnostics() {
        return summarise(diagnosticsByText())
    }

    Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("reportVersion", version)
        out.put("generatedAt", generatedAt)
        out.put("executionMs", Long.valueOf(executionMs))
        Map<String, Object> instance = new LinkedHashMap<String, Object>()
        instance.put("title", instanceTitle)
        instance.put("baseUrl", instanceBaseUrl)
        putProductVersion(instance)
        out.put("instance", instance)
        out.put(Pc.SUBJECT, subjectMap())
        List<Map<String, Object>> nodes = new ArrayList<Map<String, Object>>()
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            nodes.add(node.toMap())
        }
        out.put("sections", nodes)
        out.put("diagnostics", allDiagnostics())
        out.put("notes", allNotes())
        Map<String, Object> totals = new LinkedHashMap<String, Object>()
        totals.put("nodes", Integer.valueOf(nodeCount()))
        totals.put("unreadable", Integer.valueOf(unreadableCount()))
        totals.put("unlinked", Integer.valueOf(unlinkedCount()))
        out.put("totals", totals)
        return out
    }

}
