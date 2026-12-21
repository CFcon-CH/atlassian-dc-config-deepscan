/*
 * Shared members of class Nd, kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines the body of the class below into
 * class Nd of both endpoints, at their `// @include-members` line, and
 * writes the deployable result under dist/. Edit the code here, never in
 * dist/, and regenerate. The class wrapper only makes this file valid Groovy
 * on its own; it is not inlined.
 */

class Nd {

    /* Machine-readable node type, e.g. "issueTypeScheme", "screen", "field". Used
     * by the JSON consumer and by the CSV path column, never shown as a label. */
    String kind = "node"

    /* What the administrator reads. */
    String label

    /* Optional scalar value of this node, e.g. "required" or a date. */
    String value

    /* The Jira-internal id, when the object has one. Printed because it is what
     * an administrator needs when they go looking in the database. */
    String id

    /* Absolute URL, or null. */
    String deepLink

    /* Set exactly when deepLink is null and the node could have had one. Says in
     * plain words where the item is maintained. */
    String linkNote

    /* read, unreadable, absent or truncated. A node whose children could not be
     * read is NOT the same as a node without children, and this field is the only
     * thing keeping those apart. */
    String state = Pc.READ

    /* Suppressed read errors at this node. They travel with the node, so a
     * failure surfaces exactly where it happened rather than in a global list
     * nobody reads. */
    List<String> diagnostics = new ArrayList<String>()

    /* Things worth saying that are NOT failures: an inactive role actor, a grant
     * type the registry did not know, a workflow layer for an issue type this
     * project does not carry. They used to share the diagnostics list, which made
     * the report announce "3 reads were suppressed" when nothing had failed. A
     * report that cries wolf about its own reliability is worse than one that says
     * nothing, because the next real failure is then read as noise. */
    List<String> notes = new ArrayList<String>()

    List<Nd> children = new ArrayList<Nd>()

    Nd(String kind, String label) {
        this.kind = kind
        this.label = label
    }

    static Nd of(String kind, String label) {
        return new Nd(kind, label)
    }

    Nd val(Object value) {
        this.value = Pc.text(value)
        return this
    }

    Nd ident(Object id) {
        this.id = Pc.text(id)
        return this
    }

    /* A link is attached with the note that applies when it is absent, so the two
     * can never drift apart: passing a null link without a note is what produces
     * an unexplained missing link. */
    /* What the link is called. Left unset it reads "open in Jira" on a section and
     * "open" on a node, which is right when the link lands exactly on the item.
     * When it can only land nearby, that difference belongs in the text a reader
     * clicks. */
    String linkLabel

    Nd linkAs(String label) {
        this.linkLabel = Pc.text(label)
        return this
    }

    Nd link(String url, String noteIfMissing) {
        String candidate = Pc.text(url)
        if (candidate == null) {
            this.deepLink = null
            this.linkNote = Pc.text(noteIfMissing)
        } else {
            this.deepLink = candidate
            this.linkNote = null
        }
        return this
    }

    Nd add(Nd child) {
        if (child != null) {
            children.add(child)
        }
        return this
    }

    Nd addAll(Collection<Nd> items) {
        if (items != null) {
            Iterator<Nd> itemsCursor = items.iterator()
            while (itemsCursor.hasNext()) {
                Nd item = itemsCursor.next()
                add(item)
            }
        }
        return this
    }

    Nd note(String text) {
        String out = Pc.text(text)
        if (out != null) {
            notes.add(out)
        }
        return this
    }

    /* The failure reason belongs to the node, not only to the log. */
    Nd failed(String reason) {
        this.state = Pc.UNREADABLE
        if (Pc.text(reason) != null) {
            diagnostics.add(reason)
        }
        return this
    }

    Nd absent(String reason) {
        this.state = Pc.ABSENT
        if (Pc.text(reason) != null) {
            this.value = reason
        }
        return this
    }

    boolean isReadable() {
        return Pc.READ.equals(state)
    }

    /* The distinct ids of one node kind anywhere below here. Distinct, because the
     * same screen scheme is reached once per issue type that maps to it, and a
     * summary that counted those visits would report six screen schemes where the
     * project has two. */
    Set<String> idsOfKind(String wanted) {
        Set<String> found = new LinkedHashSet<String>()
        collectIds(wanted, found)
        return found
    }

    private void collectIds(String wanted, Set<String> found) {
        if (wanted.equals(kind)) {
            found.add(id == null ? label : id)
        }
        Iterator<Nd> childrenCursor = children.iterator()
        while (childrenCursor.hasNext()) {
            Nd child = childrenCursor.next()
            child.collectIds(wanted, found)
        }
    }

    int countDescendants() {
        int total = children.size()
        Iterator<Nd> childCursor = children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            total += child.countDescendants()
        }
        return total
    }

    /* Every diagnostic in the subtree, prefixed with the path it sits on, so the
     * report can show one honest list without losing where each entry came from. */
    /* Grouped by text, not listed one per node. A note that is true of one item is a
     * finding; the same sentence repeated four hundred times is a property of the
     * instance, and printing it four hundred times buries every other finding on the
     * page. Nothing is lost by grouping: the path of every occurrence is kept, and
     * the note itself still sits on its own node in the tree. */
    void collectNotes(String path, Map<String, List<String>> into) {
        String here = path == null || path.isEmpty() ? Pc.orNa(label) : path + " > " + Pc.orNa(label)
        Iterator<String> notesCursor = notes.iterator()
        while (notesCursor.hasNext()) {
            String entry = notesCursor.next()
            group(into, entry, here)
        }
        Iterator<Nd> childrenCursor = children.iterator()
        while (childrenCursor.hasNext()) {
            Nd child = childrenCursor.next()
            child.collectNotes(here, into)
        }
    }

    void collectDiagnostics(String path, Map<String, List<String>> into) {
        String here = path == null || path.isEmpty() ? Pc.orNa(label) : path + " > " + Pc.orNa(label)
        Iterator<String> diagnosticsCursor = diagnostics.iterator()
        while (diagnosticsCursor.hasNext()) {
            String entry = diagnosticsCursor.next()
            group(into, entry, here)
        }
        Iterator<Nd> childrenCursor = children.iterator()
        while (childrenCursor.hasNext()) {
            Nd child = childrenCursor.next()
            child.collectDiagnostics(here, into)
        }
    }

    static void group(Map<String, List<String>> into, String text, String path) {
        List<String> where = into.get(text)
        if (where == null) {
            where = new ArrayList<String>()
            into.put(text, where)
        }
        where.add(path)
    }

    Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("kind", kind)
        out.put("label", label)
        if (value != null) {
            out.put("value", value)
        }
        if (id != null) {
            out.put("id", id)
        }
        if (deepLink != null) {
            out.put("deepLink", deepLink)
        }
        if (linkNote != null) {
            out.put("linkNote", linkNote)
        }
        if (linkLabel != null) {
            out.put("linkLabel", linkLabel)
        }
        out.put("state", state)
        if (!diagnostics.isEmpty()) {
            out.put("diagnostics", new ArrayList<String>(diagnostics))
        }
        if (!notes.isEmpty()) {
            out.put("notes", new ArrayList<String>(notes))
        }
        if (!children.isEmpty()) {
            List<Map<String, Object>> kids = new ArrayList<Map<String, Object>>()
            Iterator<Nd> childrenCursor = children.iterator()
            while (childrenCursor.hasNext()) {
                Nd child = childrenCursor.next()
                kids.add(child.toMap())
            }
            out.put("children", kids)
        }
        return out
    }

}
