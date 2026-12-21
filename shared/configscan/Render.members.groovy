/*
 * Shared members of class Render, kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines the body of the class below into
 * class Render of both endpoints, at their `// @include-members` line, and
 * writes the deployable result under dist/. Edit the code here, never in
 * dist/, and regenerate. The class wrapper only makes this file valid Groovy
 * on its own; it is not inlined.
 */

class Render {

    static String json(Report report) {
        return JsonOutput.prettyPrint(JsonOutput.toJson(report.toMap()))
    }

    /* One row per node. A tree in CSV is never pretty, but this is the shape that
     * goes into a spreadsheet and into an audit record. */
    static String csv(Report report) {
        StringBuilder out = new StringBuilder()
        out.append("path;kind;label;value;id;state;deepLink;linkNote;diagnostics\n")
        Iterator<Nd> nodeCursor = report.sections.iterator()
        while (nodeCursor.hasNext()) {
            Nd node = nodeCursor.next()
            csvNode(out, node, "")
        }
        return out.toString()
    }

    private static void csvNode(StringBuilder out, Nd node, String parentPath) {
        String path = parentPath.isEmpty() ? Pc.orNa(node.label) : parentPath + " > " + Pc.orNa(node.label)
        out.append(Pc.csv(path)).append(";")
        out.append(Pc.csv(node.kind)).append(";")
        out.append(Pc.csv(node.label)).append(";")
        out.append(Pc.csv(node.value)).append(";")
        out.append(Pc.csv(node.id)).append(";")
        out.append(Pc.csv(node.state)).append(";")
        out.append(Pc.csv(node.deepLink)).append(";")
        out.append(Pc.csv(node.linkNote)).append(";")
        out.append(Pc.csv(node.diagnostics.isEmpty() ? null : node.diagnostics.join(" | "))).append("\n")
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            csvNode(out, child, path)
        }
    }

    private static String summaryCards(Report report) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"summary-grid\">")
        out.append(card(String.valueOf(report.sections.size()), "sections"))
        out.append(card(String.valueOf(report.nodeCount()), "configuration items"))
        out.append(card(String.valueOf(report.unreadableCount()), "could not be read"))
        out.append(card(String.valueOf(report.unlinkedCount()), "without a deep link"))
        out.append("</div>\n")
        return out.toString()
    }

    private static String card(String value, String label) {
        return "<div class=\"summary-card\"><div class=\"summary-value\">" + Pc.html(value) +
            "</div><div class=\"summary-label\">" + Pc.html(label) + "</div></div>"
    }

    private static String button(String href, String label, boolean on) {
        return "<a class=\"button" + (on ? " on" : "") + "\" href=\"" + Pc.html(href) + "\">" +
            Pc.html(label) + "</a>"
    }

    /* Both cards summarise rather than enumerate. A report that lists one line per
     * occurrence is unreadable the moment a single sentence is true of hundreds of
     * items, which is the normal case on an instance with hundreds of custom fields.
     * One line per distinct text, with how many items it is true of and the first few
     * of them, is the same information in a form somebody can actually read. */
    private static final int MAX_CARD_ENTRIES = 200

    private static final int MAX_CARD_PATHS = 3

    private static String diagnosticsCard(Report report) {
        return summaryCard("diag diag-warn", report.diagnosticsByText(),
            "Each one is also marked at the item it belongs to. " +
            "A suppressed read is not a measured absence.",
            "read was suppressed", "reads were suppressed")
    }

    private static String summaryCard(String css, Map<String, List<String>> grouped,
                                      String lead, String singular, String plural) {
        if (grouped.isEmpty()) {
            return ""
        }
        int total = 0
        Iterator<List<String>> whereCursor = grouped.values().iterator()
        while (whereCursor.hasNext()) {
            List<String> where = whereCursor.next()
            total += where.size()
        }
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"").append(css).append("\"><strong>")
        out.append(String.valueOf(total)).append(" ").append(total == 1 ? singular : plural)
        if (grouped.size() < total) {
            out.append(", ").append(String.valueOf(grouped.size())).append(" of them distinct")
        }
        out.append(".</strong> ").append(lead).append("<ul>")
        int shown = 0
        Iterator<Map.Entry<String, List<String>>> entryCursor = grouped.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<String, List<String>> entry = entryCursor.next()
            if (shown >= MAX_CARD_ENTRIES) {
                break
            }
            shown++
            List<String> where = entry.getValue()
            out.append("<li>")
            if (where.size() > 1) {
                out.append("<strong>").append(String.valueOf(where.size())).append("&#215;</strong> ")
            }
            out.append(Pc.html(entry.getKey()))
            out.append(pathList(where))
            out.append("</li>")
        }
        if (grouped.size() > shown) {
            out.append("<li class=\"muted\">").append(String.valueOf(grouped.size() - shown))
            out.append(" further kinds are not listed here. Every one of them is still marked ")
            out.append("at its own item, and all of them are in the JSON output.</li>")
        }
        out.append("</ul></div>\n")
        return out.toString()
    }

    /* Where a text occurred. A global entry carries no path, and an empty list is
     * then correct rather than missing. */
    private static String pathList(List<String> where) {
        List<String> named = new ArrayList<String>()
        Iterator<String> pathCursor = where.iterator()
        while (pathCursor.hasNext()) {
            String path = pathCursor.next()
            if (path != null && !path.trim().isEmpty()) {
                named.add(path)
            }
        }
        if (named.isEmpty()) {
            return ""
        }
        StringBuilder out = new StringBuilder("<div class=\"muted\">")
        int shown = 0
        Iterator<String> namedCursor = named.iterator()
        while (namedCursor.hasNext()) {
            String path = namedCursor.next()
            if (shown >= MAX_CARD_PATHS) {
                break
            }
            if (shown > 0) {
                out.append("; ")
            }
            out.append(Pc.html(path))
            shown++
        }
        if (named.size() > shown) {
            out.append(" and ").append(String.valueOf(named.size() - shown)).append(" more")
        }
        return out.append("</div>").toString()
    }

    /* A section is closed until it is asked for. A project of any size produces
     * twelve sections and thousands of nodes, and a page that opens with all of them
     * unfolded cannot be read at all: the first thing an administrator needs is the
     * list of sections and how much sits in each. What matters while a section is
     * closed is written on its header, so a closed section is never mistaken for an
     * empty or a broken one. */
    /* Kept apart from the diagnostics card on purpose. These are observations, not
     * failures, and mixing them made the report announce suppressed reads that never
     * happened. */
    private static String notesCard(Report report) {
        return summaryCard("diag diag-info", report.notesByText(),
            "Nothing failed to read here. Each one is also marked at the item it belongs to.",
            "observation", "observations")
    }

    /* The same subtree as a flat table. A tree is the honest shape of this data and
     * stays the default, but a table is what gets scanned for one value, sorted in a
     * spreadsheet and pasted into a hand-over document. Both are rendered into the
     * page and the toggle only switches which one is shown, so neither view can go
     * stale against the other. */
    private static String sectionTable(Nd node, boolean expandAll) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"view-table hidden\">")
        /* Children that carry a value of their own rather than a subtree share one
         * table under the section's own name. Every other child gets a table to
         * itself, because its subtree is a set of records of one kind and that is
         * what a table can actually hold. */
        List<Nd> loose = new ArrayList<Nd>()
        List<Nd> branches = new ArrayList<Nd>()
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            if (child.children.isEmpty() || !child.isReadable()) {
                loose.add(child)
            } else {
                branches.add(child)
            }
        }
        /* The section heading is already on the page, so the pooled children need no
         * heading of their own. Every branch names itself once, and everything below
         * it is nested under that name rather than prefixed with it. */
        if (!loose.isEmpty()) {
            out.append(subTable(loose, node.kind))
        }
        Iterator<Nd> branchesCursor = branches.iterator()
        while (branchesCursor.hasNext()) {
            Nd branch = branchesCursor.next()
            out.append(recordOpen(0, expandAll))
            out.append(tableHeading(branch, 0))
            emitTables(branch.children, 0, branch.kind, expandAll, out)
            out.append("</details>")
        }
        if (loose.isEmpty() && branches.isEmpty()) {
            out.append("<p class=\"linknote\">Nothing to tabulate.</p>")
        }
        out.append("</div>")
        return out.toString()
    }

    /* How deep the cut goes. One table per record, not one table listing every
     * record with its name repeated down the first column: the name only means
     * something inside its own record, and a collection table over all of them
     * cannot be read as documentation.
     *
     * Split when every member is a container AND at least one of them contains a
     * container of its own. Measured against the four nodes of a Service Management
     * section, which is why it is this condition and not a row threshold:
     *
     *   Request types    all seven are containers, each holds "Fields on the
     *                    customer form"                      -> split, seven tables
     *   Queues           all twelve are containers, but a queue holds only leaves
     *                    -> do NOT split, or you get twelve tables of two rows
     *   Customer portal  its member is a leaf                 -> do not split
     *   one request type five leaves and one container        -> do not split, the
     *                    levels below stay columns
     *
     * A row threshold would have been the obvious alternative and the worse one: it
     * needs a number per section and drifts the moment a section grows. */
    private static boolean shouldSplit(List<Nd> members) {
        boolean anyLeaf = false
        boolean anyContainer = false
        boolean holdsContainer = false
        Iterator<Nd> membersCursor = members.iterator()
        while (membersCursor.hasNext()) {
            Nd member = membersCursor.next()
            if (member.children.isEmpty() || !member.isReadable()) {
                anyLeaf = true
                continue
            }
            anyContainer = true
            Iterator<Nd> childCursor = member.children.iterator()
            while (childCursor.hasNext()) {
                Nd child = childCursor.next()
                if (!child.children.isEmpty()) {
                    holdsContainer = true
                }
            }
        }
        /* Mixed membership is the clearest case of all: a container sitting among
         * leaves is a different kind of record than its neighbours, and a table may
         * hold one kind. A request type carries five properties and one group of
         * form fields; leaving them together is what put "Fields on the customer
         * form" on fifteen consecutive rows. */
        if (anyLeaf && anyContainer) {
            return true
        }
        return anyContainer && holdsContainer
    }

    /* Emits the tables for one group. The group's own name is printed once, as a
     * heading, and never again - not on every row, which was the first defect, and
     * not as a breadcrumb on every table heading, which is the same defect one level
     * up and was the second. Each level names itself exactly once. */
    private static void emitTables(List<Nd> members, int depth, String ownerKind,
                                   boolean expandAll, StringBuilder out) {
        if (members.isEmpty()) {
            return
        }
        if (!shouldSplit(members)) {
            out.append(subTable(members, ownerKind))
            return
        }
        /* A member that cannot be read, or that has nothing below it, has no table of
         * its own to fill. Those are pooled rather than dropped - a failed read must
         * never disappear because of where it happened to sit. They come first
         * because they are the record's own properties; the groups follow. */
        List<Nd> pooled = new ArrayList<Nd>()
        Iterator<Nd> memberCursor = members.iterator()
        while (memberCursor.hasNext()) {
            Nd member = memberCursor.next()
            if (member.children.isEmpty() || !member.isReadable()) {
                pooled.add(member)
            }
        }
        if (!pooled.isEmpty()) {
            out.append(subTable(pooled, ownerKind))
        }
        Iterator<Nd> membersCursor = members.iterator()
        while (membersCursor.hasNext()) {
            Nd member = membersCursor.next()
            if (member.children.isEmpty() || !member.isReadable()) {
                continue
            }
            /* Wrapped, not merely indented. An indent is a claim that these things
             * belong together; an element that encloses them is the thing itself,
             * and it lets a single rule run down the whole record so the reader sees
             * where it starts and ends without counting pixels. It also takes the
             * indentation off an adjacent-sibling selector, which only ever reached
             * the one table that happened to follow the heading. */
            int level = depth + 1
            out.append(recordOpen(level, expandAll))
            out.append(tableHeading(member, level))
            emitTables(member.children, level, member.kind, expandAll, out)
            out.append("</details>")
        }
    }

    /* Each record encloses its own tables and can be collapsed. An indent is a claim
     * that things belong together; a collapsed record IS the thing, so nobody has to
     * read a margin to see where it starts and ends. It is also what the Confluence
     * export already does with expand macros, so the two channels agree in shape and
     * not only in content.
     *
     * Only the record level starts collapsed. The group above it stays open, or a
     * reader would need two clicks to see anything, and the group below it stays
     * open, because opening a record should show what hangs off it - that is the
     * whole point of opening it. Expand all still reaches every one of them. */
    private static String recordOpen(int level, boolean expandAll) {
        boolean open = expandAll || level != 1
        StringBuilder out = new StringBuilder()
        out.append("<details class=\"rec lvl-").append(String.valueOf(level > 2 ? 2 : level))
        out.append("\"").append(open ? " open" : "").append(">")
        return out.toString()
    }

    /* The heading is the summary, so it is also the click target. Written as a
     * heading element inside it, so the document still has an outline for anyone
     * navigating by structure. Capped at h6 because HTML has no deeper heading and a
     * fabricated one would not be one. */
    private static String tableHeading(Nd node, int depth) {
        int level = 4 + depth
        String tag = "h" + String.valueOf(level > 6 ? 6 : level)
        StringBuilder out = new StringBuilder()
        out.append("<summary class=\"table-head lvl-")
        out.append(String.valueOf(depth > 2 ? 2 : depth)).append("\">")
        out.append("<span class=\"twisty tw-closed\">&#9656;</span>")
        out.append("<span class=\"twisty tw-open\">&#9662;</span>")
        out.append("<").append(tag).append(">").append(Pc.html(Pc.orNa(node.label)))
        out.append(" <span class=\"muted\">").append(Pc.plural(node.countDescendants(), "item")).append("</span>")
        out.append("</").append(tag).append(">")
        /* A container is a node like any other: the tree prints its value, state,
         * id, link and notes beside its label, and a heading that showed only the
         * label made the table the poorer of two views of the same data. Inline
         * after the heading element, so the outline stays a list of names. */
        if (node.value != null) {
            out.append(" <span class=\"node-value\">")
            out.append(valueHtml(node.value, SECTION_VALUE_CLAMP)).append("</span>")
        }
        out.append(tableState(node))
        out.append(tableId(node))
        out.append(tableLink(node))
        out.append(tableRemarks(node, true))
        out.append("</summary>")
        return out.toString()
    }

    /* The link of a node as the tree prints it: the deep link under its label, or
     * the reason there is none. Leading space included, empty when neither. */
    private static String tableLink(Nd node) {
        StringBuilder out = new StringBuilder()
        if (node.deepLink != null) {
            out.append(" <a href=\"").append(Pc.html(node.deepLink))
            out.append("\" target=\"_blank\" rel=\"noreferrer\">")
            out.append(Pc.html(node.linkLabel == null ? "open" : node.linkLabel)).append("</a>")
        } else if (node.linkNote != null) {
            out.append(" <span class=\"node-nolink\" title=\"").append(Pc.html(node.linkNote))
            out.append("\">no link</span>")
        }
        return out.toString()
    }

    /* The id of a node as the tree prints it. Leading space included, empty when
     * the node has none. */
    private static String tableId(Nd node) {
        if (node.id == null) {
            return ""
        }
        return " <span class=\"node-id mono\">id " + Pc.html(node.id) + "</span>"
    }

    /* The state badge, only for a node that was not read. */
    private static String tableState(Nd node) {
        if (node.isReadable()) {
            return ""
        }
        StringBuilder out = new StringBuilder()
        out.append(" <span class=\"state state-").append(Pc.html(node.state)).append("\">")
        out.append(Pc.html(stateLabel(node.state))).append("</span>")
        return out.toString()
    }

    /* Diagnostics and notes, muted beneath the value. Spans, not divs: a heading
     * lives in a summary, which may only hold phrasing content. withDiagnostics is
     * false where the diagnostics already stand in for a missing value. */
    private static String tableRemarks(Nd node, boolean withDiagnostics) {
        StringBuilder out = new StringBuilder()
        if (withDiagnostics) {
            Iterator<String> diagnosticsCursor = node.diagnostics.iterator()
            while (diagnosticsCursor.hasNext()) {
                String entry = diagnosticsCursor.next()
                out.append("<span class=\"node-diag table-remark\">").append(Pc.html(entry)).append("</span>")
            }
        }
        Iterator<String> notesCursor = node.notes.iterator()
        while (notesCursor.hasNext()) {
            String entry = notesCursor.next()
            out.append("<span class=\"node-note table-remark\">").append(Pc.html(entry)).append("</span>")
        }
        return out.toString()
    }

    /* The header of one level. Level zero is the record itself, so the table's own
     * name is the honest header for it. Below that the kind decides, and a level
     * whose nodes do not agree on a kind is a mixed level: "Aspect" is what such a
     * level is, and inventing a more specific word for it would be a guess. */
    private static String levelHeader(List<List<Nd>> chains, int level, String ownerKind) {
        /* Always from the kind, never from the heading above. The heading sits
         * directly over the table and says what the group is; a first column that
         * repeated it would be the same word twice on the same screen. */
        String kind = null
        String parent = null
        boolean mixed = false
        boolean parentMixed = false
        Iterator<List<Nd>> chainsCursor = chains.iterator()
        while (chainsCursor.hasNext()) {
            List<Nd> chain = chainsCursor.next()
            if (chain.size() <= level) {
                continue
            }
            String here = chain.get(level).kind
            if (kind == null) {
                kind = here
            } else if (!kind.equals(here)) {
                mixed = true
            }
            /* The first level has no ancestor inside the chain, but it does have
             * one: the container this table belongs to. Without it the header of a
             * split-off group came out as the whole chain again, because there was
             * nothing left to strip against. */
            if (level == 0) {
                if (parent == null) {
                    parent = ownerKind
                }
            } else {
                String above = chain.get(level - 1).kind
                if (parent == null) {
                    parent = above
                } else if (!parent.equals(above)) {
                    parentMixed = true
                }
            }
        }
        if (kind == null || mixed) {
            return "Aspect"
        }
        return Pc.humanKind(kind, parentMixed ? null : parent)
    }

    /* One row per configuration value. A container contributes no row of its own:
     * its label becomes a column on the rows beneath it, and a summary value such as
     * "15 fields" is an aggregate that a table computes rather than stores.
     *
     * The exception is not negotiable. A node that could not be read stays a row even
     * when it has children, because a failure that vanishes because it happened to
     * sit on a branch is precisely the absence-that-was-never-measured this report
     * exists to prevent. */
    private static void collectRows(Nd node, List<Nd> trail, List<List<Nd>> chains, List<Nd> rows) {
        List<Nd> here = new ArrayList<Nd>(trail)
        here.add(node)
        boolean leaf = node.children.isEmpty()
        if (leaf || !node.isReadable()) {
            rows.add(node)
            chains.add(here)
        }
        if (leaf) {
            return
        }
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            collectRows(child, here, chains, rows)
        }
    }

    private static String treeNode(Nd node, boolean expandAll, int level) {
        StringBuilder out = new StringBuilder()
        boolean hasChildren = !node.children.isEmpty()
        /* Collapsed is the default. A deep scan of a real project is thousands of
         * nodes, and a page that opens with all of them expanded is a wall, not a
         * report. Every twisty is one click, and Expand all is one click for the
         * whole page. */
        boolean collapse = hasChildren && !expandAll
        out.append("<li class=\"node node-").append(Pc.html(node.kind)).append("\">")
        out.append("<div class=\"node-line\">")
        if (hasChildren) {
            out.append("<button class=\"twisty\" type=\"button\" aria-expanded=\"")
            out.append(collapse ? "false" : "true").append("\">")
            out.append(collapse ? "&#9656;" : "&#9662;").append("</button>")
        } else {
            out.append("<span class=\"twisty-spacer\"></span>")
        }
        out.append("<span class=\"node-label\">").append(Pc.html(Pc.orNa(node.label))).append("</span>")
        if (hasChildren) {
            /* A collapsed node that does not say how much it hides invites the
             * reader to assume it hides nothing. */
            out.append("<span class=\"node-count muted\">")
            out.append(String.valueOf(node.countDescendants())).append("</span>")
        }
        if (node.value != null) {
            out.append("<span class=\"node-value\">").append(valueHtml(node.value)).append("</span>")
        }
        if (node.id != null) {
            out.append("<span class=\"node-id mono\">id ").append(Pc.html(node.id)).append("</span>")
        }
        if (node.deepLink != null) {
            out.append("<a class=\"node-link\" href=\"").append(Pc.html(node.deepLink))
            out.append("\" target=\"_blank\" rel=\"noreferrer\">")
            out.append(Pc.html(node.linkLabel == null ? "open" : node.linkLabel)).append("</a>")
        } else if (node.linkNote != null) {
            out.append("<span class=\"node-nolink\" title=\"").append(Pc.html(node.linkNote))
            out.append("\">no link</span>")
        }
        if (!node.isReadable()) {
            out.append("<span class=\"state state-").append(Pc.html(node.state)).append("\">")
            out.append(Pc.html(stateLabel(node.state))).append("</span>")
        }
        out.append("</div>")
        Iterator<String> diagnosticsCursor = node.diagnostics.iterator()
        while (diagnosticsCursor.hasNext()) {
            String entry = diagnosticsCursor.next()
            out.append("<div class=\"node-diag\">").append(Pc.html(entry)).append("</div>")
        }
        Iterator<String> notesCursor = node.notes.iterator()
        while (notesCursor.hasNext()) {
            String entry = notesCursor.next()
            out.append("<div class=\"node-note\">").append(Pc.html(entry)).append("</div>")
        }
        if (hasChildren) {
            out.append("<ul class=\"tree").append(collapse ? " hidden" : "").append("\">")
            Iterator<Nd> childCursor = node.children.iterator()
            while (childCursor.hasNext()) {
                Nd child = childCursor.next()
                out.append(treeNode(child, expandAll, level + 1))
            }
            out.append("</ul>")
        }
        out.append("</li>")
        return out.toString()
    }

    /* A configuration value is whatever an administrator or another app put there.
     * The Scalpel scheme merger, for example, writes its whole provenance record
     * into a scheme description, participant id list included: several thousand
     * characters with no space in them. Rendered raw that has no break opportunity
     * and runs straight out of the card, taking the layout with it.
     *
     * Long values are therefore clamped into a details element. Nothing is dropped
     * - the full text is one click away and is in the JSON and the CSV either way -
     * but the page stays readable. Truncating without saying so would be the other,
     * worse answer. */
    static final int VALUE_CLAMP = 200

    /* A section heading is a heading. Its value is the scheme description, which on a
     * scheme maintained by a tool is a fingerprint blob thousands of characters long,
     * and two hundred of those pushed the table another line down the page before the
     * reader had seen a single row. The rest is one click away, unchanged. */
    static final int SECTION_VALUE_CLAMP = 120

    static String valueHtml(Object value) {
        return valueHtml(value, VALUE_CLAMP)
    }

    static String valueHtml(Object value, int clamp) {
        String text = Pc.text(value)
        if (text == null) {
            return ""
        }
        if (text.length() <= clamp) {
            return Pc.html(text)
        }
        StringBuilder out = new StringBuilder()
        out.append("<details class=\"long\"><summary>")
        out.append("<span class=\"clamped\">").append(Pc.html(text.substring(0, clamp)))
        out.append("&#8230;</span>")
        out.append("<span class=\"more\">show all (").append(String.valueOf(text.length()))
        out.append(" characters)</span></summary>")
        out.append("<div class=\"long-body\">").append(Pc.html(text)).append("</div>")
        out.append("</details>")
        return out.toString()
    }

    /* The export log mark of one row. Rendered empty and hidden when the project is
     * not in the log, so the bulk export can fill it in after it wrote the page. */
    static String logMark(String label, String detail) {
        StringBuilder out = new StringBuilder()
        out.append("<span class=\"log-mark").append(label == null ? " hidden" : "").append("\"")
        if (detail != null) {
            out.append(" title=\"").append(Pc.html(detail)).append("\"")
        }
        out.append(">").append(label == null ? "" : Pc.html(label)).append("</span>")
        return out.toString()
    }

    static String html(Report report, Map<String, Object> activeParams, boolean expandAll) {
        StringBuilder out = new StringBuilder()
        out.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n")
        out.append("<meta charset=\"UTF-8\">\n")
        out.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        out.append("<title>").append(Pc.SUBJECT_TITLE).append(" configuration - ")
        out.append(Pc.html(report.subjectKey())).append("</title>\n")
        out.append(style())
        out.append("</head>\n<body>\n<div class=\"page\">\n")
        out.append(header(report))
        out.append(instanceCard(report))
        out.append(summaryCards(report))
        out.append(toolbar(activeParams, expandAll))
        out.append(exportCardFor(report, activeParams))
        out.append(diagnosticsCard(report))
        out.append(notesCard(report))
        Iterator<Nd> nodeCursor = report.sections.iterator()
        while (nodeCursor.hasNext()) {
            Nd node = nodeCursor.next()
            out.append(section(node, expandAll))
        }
        out.append(footer(report))
        out.append("</div>\n").append(script()).append("</body>\n</html>\n")
        return out.toString()
    }

    private static String header(Report report) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"page-header\"><div>")
        out.append("<h1 class=\"page-title\">").append(Pc.html(Pc.orNa(report.subjectName())))
        out.append(" <span class=\"muted\">(").append(Pc.html(Pc.orNa(report.subjectKey()))).append(")</span></h1>")
        out.append("<div class=\"page-subtitle\">Complete configuration of this ").append(Pc.SUBJECT).append(". ")
        out.append("Every item is expanded to its own configuration and linked to the screen where it is maintained.")
        out.append("</div></div></div>\n")
        return out.toString()
    }

    private static String instanceCard(Report report) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"instance\">")
        out.append("<div><strong>Instance</strong> ").append(Pc.html(Pc.orNa(report.instanceTitle))).append("</div>")
        /* The base URL is what identifies the instance once the report has left it.
         * An exported page or a printed PDF that names a title and a version but not
         * the address describes some instance of the product, not this one. */
        String baseUrl = Pc.text(report.instanceBaseUrl)
        out.append("<div><strong>Address</strong> ")
        if (baseUrl == null) {
            out.append("<span class=\"state state-unreadable\">could not be read</span>")
        } else {
            out.append("<a href=\"").append(Pc.html(baseUrl))
            out.append("\" target=\"_blank\" rel=\"noreferrer\">").append(Pc.html(baseUrl)).append("</a>")
        }
        out.append("</div>")
        out.append(productVersion(report))
        out.append("<div><strong>Report</strong> v").append(Pc.html(report.version)).append("</div>")
        out.append("<div><strong>Generated</strong> ").append(Pc.html(report.generatedAt)).append("</div>")
        out.append("<div><strong>Runtime</strong> ").append(Pc.html(String.valueOf(report.executionMs))).append(" ms</div>")
        out.append("</div>\n")
        return out.toString()
    }

    private static String toolbar(Map<String, Object> activeParams, boolean expandAll) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"actions\">")
        /* Expanding and collapsing happens in the page. The link below is the
         * bookmarkable variant of the same thing, for a URL that should open fully
         * expanded for somebody else. */
        out.append("<button class=\"button\" type=\"button\" onclick=\"expandAll(true)\">Expand all</button>")
        out.append("<button class=\"button\" type=\"button\" onclick=\"expandAll(false)\">Collapse all</button>")
        out.append("<button id=\"viewTree\" class=\"button on\" type=\"button\" onclick=\"setView('tree')\">Tree</button>")
        out.append("<button id=\"viewTable\" class=\"button\" type=\"button\" onclick=\"setView('table')\">Table</button>")
        /* There is deliberately no button that turns depth=full ON. It used to be
         * one click away, and one click was enough to pin "everything expanded"
         * into the URL, into a bookmark, and into every later visit - at which
         * point the collapsed default is simply never seen again. Expanding is a
         * thing you do to the page in front of you, not a setting you carry around,
         * so Expand all above does it and leaves the URL alone. The parameter still
         * exists for a link somebody hands to somebody else, and when it is active
         * the way back out of it is right here. The same holds for every other
         * parameter an endpoint adds through modeButtons. */
        if (expandAll) {
            out.append(button(Pc.link(activeParams, [depth: null]),
                "Leave always-expanded mode", true))
        }
        out.append(modeButtons(activeParams))
        out.append(button(Pc.link(activeParams, [format: "json"]), "JSON", false))
        out.append(button(Pc.link(activeParams, [format: "csv"]), "CSV", false))
        out.append(button(Pc.link([:], [:]), "Pick another " + Pc.SUBJECT, false))
        out.append("</div>\n")
        return out.toString()
    }

    private static String section(Nd node, boolean expandAll) {
        StringBuilder out = new StringBuilder()
        boolean open = expandAll
        out.append("<div class=\"section\">")
        out.append("<div class=\"section-head\" role=\"button\" tabindex=\"0\" aria-expanded=\"")
        out.append(open ? "true" : "false").append("\">")
        out.append("<button class=\"twisty section-twisty\" type=\"button\" tabindex=\"-1\">")
        out.append(open ? "&#9662;" : "&#9656;").append("</button>")
        out.append("<h2 class=\"section-title\">").append(Pc.html(Pc.orNa(node.label))).append("</h2>")
        if (!node.children.isEmpty()) {
            /* The section counts itself, the way the headline figure and the exported
             * page do. Counting only the descendants made every section header one
             * short of what the page above it claimed: on a real project the fourteen
             * headers added up to 11 657 while the headline said 11 671, and the same
             * section then showed a different number in Confluence than in the report
             * it came from. Inside the tree the count on an inner node stays the number
             * of things it hides, which is what a reader of a collapsed node asks. */
            out.append("<span class=\"section-count muted\">")
            out.append(String.valueOf(1 + node.countDescendants())).append(" items</span>")
        }
        /* A section that could not be read says so on its header, where it stays
         * visible while the section is closed. Behind the fold, a failed read turns
         * into something the reader has to go looking for. */
        if (!node.isReadable()) {
            out.append("<span class=\"state state-").append(Pc.html(node.state)).append("\">")
            out.append(Pc.html(stateLabel(node.state))).append("</span>")
        } else if (node.children.isEmpty()) {
            out.append("<span class=\"muted empty\">nothing configured</span>")
        }
        if (node.deepLink != null) {
            out.append("<a class=\"jump\" href=\"").append(Pc.html(node.deepLink))
            out.append("\" target=\"_blank\" rel=\"noreferrer\">")
            out.append(Pc.html(node.linkLabel == null ? "open in " + Pc.PRODUCT : node.linkLabel)).append("</a>")
        }
        out.append("</div>")

        out.append("<div class=\"section-body").append(open ? "" : " hidden").append("\">")
        if (node.value != null) {
            out.append("<div class=\"section-value\">")
            out.append(valueHtml(node.value, SECTION_VALUE_CLAMP)).append("</div>")
        }
        if (node.linkNote != null) {
            out.append("<div class=\"linknote\">").append(Pc.html(node.linkNote)).append("</div>")
        }
        out.append(sectionNotes(node))
        if (node.children.isEmpty()) {
            if (node.isReadable()) {
                out.append("<div class=\"muted empty\">Nothing configured here.</div>")
            }
        } else {
            out.append("<ul class=\"tree view-tree\">")
            Iterator<Nd> childCursor = node.children.iterator()
            while (childCursor.hasNext()) {
                Nd child = childCursor.next()
                out.append(treeNode(child, expandAll, 1))
            }
            out.append("</ul>")
            out.append(sectionTable(node, expandAll))
        }
        out.append("</div>")
        out.append("</div>\n")
        return out.toString()
    }

    /* One table over one set of like records. members are the records; everything
     * below each of them becomes columns, not a longer string in one cell. */
    private static String subTable(List<Nd> members, String ownerKind) {
        List<Nd> rows = new ArrayList<Nd>()
        List<List<Nd>> chains = new ArrayList<List<Nd>>()
        Iterator<Nd> membersCursor = members.iterator()
        while (membersCursor.hasNext()) {
            Nd member = membersCursor.next()
            collectRows(member, new ArrayList<Nd>(), chains, rows)
        }
        if (rows.isEmpty()) {
            return ""
        }
        int depth = 0
        Iterator<List<Nd>> chainCursor = chains.iterator()
        while (chainCursor.hasNext()) {
            List<Nd> chain = chainCursor.next()
            if (chain.size() > depth) {
                depth = chain.size()
            }
        }
        StringBuilder out = new StringBuilder()
        /* No heading of its own. The caller printed the name of the group this table
         * belongs to, once, and repeating it here would be the third place the same
         * word appears. */
        out.append("<table class=\"flat\"><thead><tr>")
        for (int level = 0; level < depth; level++) {
            out.append("<th class=\"col-level\">")
            out.append(Pc.html(levelHeader(chains, level, ownerKind))).append("</th>")
        }
        /* A column that is empty on every row says nothing and reads like a
         * measurement, so State and the link column appear only when some row in
         * this table has something to put there. */
        boolean anyState = false
        boolean anyLink = false
        Iterator<Nd> rowsCursor = rows.iterator()
        while (rowsCursor.hasNext()) {
            Nd row = rowsCursor.next()
            anyState = anyState || !row.isReadable()
            anyLink = anyLink || row.deepLink != null || row.linkNote != null
        }
        out.append("<th class=\"col-value\">Value</th>")
        if (anyState) {
            out.append("<th class=\"col-state\">State</th>")
        }
        if (anyLink) {
            out.append("<th class=\"col-link\">In ").append(Pc.PRODUCT).append("</th>")
        }
        out.append("</tr></thead><tbody>")
        for (int i = 0; i < rows.size(); i++) {
            Nd row = rows.get(i)
            List<Nd> chain = chains.get(i)
            out.append("<tr>")
            for (int level = 0; level < depth; level++) {
                out.append("<td class=\"col-level\">")
                if (chain.size() > level) {
                    /* Written out on every row on purpose. A repeated ancestor down a
                     * column is what a sort, a filter and a pivot consume; the same
                     * repetition inside one text cell was the defect. An empty cell
                     * here means the level does not apply to this record, not that
                     * something was not read - the State column is what says that. */
                    out.append(Pc.html(Pc.orNa(chain.get(level).label)))
                }
                out.append("</td>")
            }
            /* A failed read records its reason as a diagnostic rather than a value,
             * and the tree prints it at the node. A table row that said only "could
             * not be read" would be poorer than the tree at the one point where it
             * matters most, so the reason takes the value cell when there is no
             * value. What is never allowed is a blank cell: blank cannot be told
             * apart from a value nobody managed to read, which is the distinction
             * this whole report rests on. */
            String cell = valueHtml(row.value)
            boolean diagnosed = cell.isEmpty() && !row.diagnostics.isEmpty()
            if (diagnosed) {
                cell = valueHtml(String.join("; ", row.diagnostics))
            }
            out.append("<td class=\"col-value\">")
            out.append(cell.isEmpty() ? Pc.html(Pc.NA) : cell).append(tableId(row))
            /* A value does not make the reason of a failed read any less true, and a
             * note belongs at its node, not only in the card at the top. */
            out.append(tableRemarks(row, !diagnosed)).append("</td>")
            if (anyState) {
                out.append("<td class=\"col-state\">").append(tableState(row).trim()).append("</td>")
            }
            if (anyLink) {
                out.append("<td class=\"col-link\">").append(tableLink(row).trim()).append("</td>")
            }
            out.append("</tr>")
        }
        out.append("</tbody></table>")
        return out.toString()
    }

    static String stateLabel(String state) {
        if (Pc.UNREADABLE.equals(state)) {
            return "could not be read"
        }
        if (Pc.ABSENT.equals(state)) {
            return "not configured"
        }
        if (Pc.TRUNCATED.equals(state)) {
            return "shortened"
        }
        if (Pc.REDACTED.equals(state)) {
            return "withheld"
        }
        return "read"
    }

    private static String footer(Report report) {
        return "<div class=\"footer muted\">" + Pc.SUBJECT_TITLE + " configuration report v" + Pc.html(report.version) +
            ". Read-only: producing this report changes nothing and contacts nothing outside this instance.</div>\n"
    }

}
